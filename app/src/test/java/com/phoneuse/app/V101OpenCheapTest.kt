package com.phoneuse.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.phoneuse.security.SecretBox
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.01 — the owner's "오픈 칩에서 연결가능한 모델 다 연결해줘" and "API 바꿀때 키도 자동으로 바뀌게해줘":
 *
 * 1. OpenCheap's `/v1/models` (753 ids on 2026-12-30) is listed unfiltered, and its measured picks sit at the top
 *    of the model sheet.
 * 2. The default model is the server's own bare id `gpt-6.1-terra` (the v0.1.00 phone's namespaced id moves once).
 * 3. Switching the OpenAI-compatible server brings that server's own key (its slot first, else the build's key).
 */
class V101OpenCheapTest {
    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    private class MemoryPrefs : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val lock = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            lock.withLock { transform(state.value).also { state.value = it } }
    }

    private class PlainBox : SecretBox {
        override fun seal(plain: String) = "sealed:$plain"
        override fun open(sealed: String): String? = sealed.removePrefix("sealed:").takeIf { sealed.startsWith("sealed:") }
    }

    /** The Keystore after its key was lost or reset: nothing opens or seals any more. */
    private class FlakyBox : SecretBox {
        @Volatile var broken = false
        override fun seal(plain: String) = if (broken) throw IllegalStateException("keystore gone") else "sealed:$plain"
        override fun open(sealed: String): String? = when {
            broken -> null
            sealed.startsWith("sealed:") -> sealed.removePrefix("sealed:")
            else -> null
        }
    }

    @Test fun openCheapListsItsWholeServerListAndItsMeasuredPicks() {
        val providers = main("app/ModelProviders.kt")
        assertTrue(providers.contains("if (CompatibleEndpoints.isOpenCheap(baseUrl)) listed else listed.filter(::chatCapable)"))
        val endpoints = main("app/CompatibleEndpoints.kt")
        assertTrue(endpoints.contains("\"api.opencheap.si\" to OPENCHEAP_MODELS"))
        assertEquals("gpt-6.1-terra", CompatibleEndpoints.OPENCHEAP_MODEL)
        val picks = CompatibleEndpoints.OPENCHEAP_MODELS
        assertEquals(
            listOf(
                "gpt-6.1-terra", "gpt-6.3-astra", "gpt-6.2-sol", "claude-sonnet-5.6", "claude-opus-5.6",
                "claude-haiku-5.5", "gemini-3.8-flash", "gemini-4-argon", "deepseek-v4.1-flash",
            ),
            picks,
        )
        // Every pick is an id the server itself lists (no `opencheap/` namespace).
        assertTrue(picks.none { it.startsWith("opencheap/") })
        assertEquals(picks, CompatibleEndpoints.modelPresets(CompatibleEndpoints.OPENCHEAP_BASE_URL))
        val prefs = mutablePreferencesOf(ModelProviders.BASE_URL to CompatibleEndpoints.OPENCHEAP_BASE_URL)
        assertEquals("gpt-6.1-terra", ModelProviders.defaultModel(prefs, AuthMode.COMPATIBLE))
        // A public build carries no key for a server.
        assertEquals("", CompatibleEndpoints.carriedKey(CompatibleEndpoints.OPENCHEAP_BASE_URL))
    }

    @Test fun theModelSheetPinsTheServersPicksAtTheTop() {
        val sheet = main("ui/chat/ModelSheet.kt")
        assertTrue(sheet.contains("val pinned = choices.presets.filter { it in everyId }"))
        assertTrue(
            sheet.contains(
                "val all = (pinned + FAST_SCREEN_MODELS.filter { it in everyId } + ModelCatalog.latest(everyId, keep = model).filter { it !in FAST_SCREEN_MODELS }).distinct()",
            ),
        )
    }

    @Test fun switchingTheServerBringsThatServersKeyBack() = runBlocking {
        val settings = SettingsStore(MemoryPrefs(), PlainBox())
        settings.setCompatibleBaseUrl(CompatibleEndpoints.OPENCHEAP_BASE_URL)
        settings.setProviderKey(AuthMode.COMPATIBLE, "key-opencheap")
        assertEquals("key-opencheap", settings.providerKey(AuthMode.COMPATIBLE).first())
        assertEquals("key-opencheap", settings.compatibleKeyFor(CompatibleEndpoints.OPENCHEAP_BASE_URL))

        // Another server in a public build carries no key: the old server's key must not follow it.
        settings.setCompatibleBaseUrl("https://kuaiapi.net/v1/")
        assertEquals("", settings.providerKey(AuthMode.COMPATIBLE).first())
        settings.setProviderKey(AuthMode.COMPATIBLE, "key-kuai")
        assertEquals("key-kuai", settings.providerKey(AuthMode.COMPATIBLE).first())

        // Back to OpenCheap: its own slot brings the key it had.
        settings.setCompatibleBaseUrl(CompatibleEndpoints.OPENCHEAP_BASE_URL)
        assertEquals("key-opencheap", settings.providerKey(AuthMode.COMPATIBLE).first())
        settings.setCompatibleBaseUrl("https://kuaiapi.net/v1/")
        assertEquals("key-kuai", settings.providerKey(AuthMode.COMPATIBLE).first())
    }

    @Test fun aPerServerKeySlotSurvivesABrokenKeystoreLikeTheProviderKey() = runBlocking {
        val box = FlakyBox()
        val settings = SettingsStore(MemoryPrefs(), box)
        settings.setCompatibleBaseUrl(CompatibleEndpoints.OPENCHEAP_BASE_URL)
        settings.setProviderKey(AuthMode.COMPATIBLE, "key-opencheap")
        box.broken = true
        assertEquals("key-opencheap", settings.compatibleKeyFor(CompatibleEndpoints.OPENCHEAP_BASE_URL))
    }

    @Test fun theOldNamespacedOpenCheapModelMovesToTheBareIdOnce() = runBlocking {
        val settings = SettingsStore(MemoryPrefs(), PlainBox())
        settings.setAuthMode(AuthMode.COMPATIBLE)
        settings.setCompatibleBaseUrl(CompatibleEndpoints.OPENCHEAP_BASE_URL)
        // A v0.1.00 phone holds the namespaced id the old preset wrote.
        settings.setModel("opencheap/gpt-6.1-terra")
        assertEquals("gpt-6.1-terra", settings.model.first())
        // A pick made afterwards stands.
        settings.setModel("claude-opus-5.6")
        assertEquals("claude-opus-5.6", settings.model.first())
    }
}
