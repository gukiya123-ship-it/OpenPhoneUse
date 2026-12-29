package com.phoneuse.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.phoneuse.security.SecretBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * APIMaster (v0.0.85): the server this build starts on ("api 마스터로 싹다 바꿔놔"), its `gpt-6.1-terra` / `gpt-6-luna`,
 * and the rule that the move happens once — never over a server, model or key the user chose.
 */
class ApiMasterSeedTest {
    private val prefs = MemoryPrefs()
    private val settings = SettingsStore(prefs, PlainBox())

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

    private val buildKeys = setOf("cheaper-key", "openlux-key", "apimaster-key")

    @Test fun terraMovesTheBuildKeyAndServerTogetherOnlyOnce() = runBlocking {
        settings.setCompatibleBaseUrl(CompatibleEndpoints.UNOROUTER_BASE_URL)
        settings.setProviderKey(AuthMode.COMPATIBLE, "uno")
        settings.applyTerra("uno", "", "mix")
        assertEquals(TerraSeed.MIX, settings.compatibleBaseUrl.first())
        assertNull(settings.lightModel.first())
        assertEquals("mix", settings.providerKey(AuthMode.COMPATIBLE).first())
        assertEquals("gpt-6.1-terra", settings.model.first())
        assertEquals(ReasoningEffort.HIGH, settings.reasoningEffort.first())
        assertTrue(settings.terraSeeded.first())
        settings.setModel("custom")
        settings.applyTerra("uno", "master", "mix")
        assertEquals("custom", settings.model.first())
        assertEquals(TerraSeed.MIX, settings.compatibleBaseUrl.first())
    }

    @Test fun apiMasterIsTheServersOwnOpenAiShape() {
        assertEquals("https://apimaster.ai/v1/", CompatibleEndpoints.APIMASTER_BASE_URL)
        assertEquals("gpt-6.1-terra", CompatibleEndpoints.APIMASTER_MODEL)
        assertEquals("gpt-6-luna", CompatibleEndpoints.APIMASTER_LIGHT_MODEL)
        assertEquals("high", CompatibleEndpoints.APIMASTER_EFFORT)
        // v0.0.97: default server is UnoRouter; APIMaster stays as a preset the user can pick again.
        assertEquals(CompatibleEndpoints.APIMASTER_BASE_URL, CompatibleEndpoints.DEFAULT_BASE_URL)
        assertEquals(CompatibleEndpoints.APIMASTER_MODEL, CompatibleEndpoints.DEFAULT_MODEL)
        assertTrue(CompatibleEndpoints.PRESETS.any { it.name == "APIMaster" && it.baseUrl == CompatibleEndpoints.APIMASTER_BASE_URL })
        assertTrue(CompatibleEndpoints.PRESETS.any { it.name == "KuaiAPI Mix" && it.baseUrl == "https://kuaiapi.net/v1/" })
        // It is a preset the Settings screen offers, and its model ids are chips there.
        assertTrue(CompatibleEndpoints.PRESETS.any { it.name == "APIMaster" && it.baseUrl == CompatibleEndpoints.APIMASTER_BASE_URL })
        assertTrue(CompatibleEndpoints.modelPresets(CompatibleEndpoints.APIMASTER_BASE_URL).containsAll(listOf("gpt-6.1-terra", "gpt-6-luna")))
        assertTrue(CompatibleEndpoints.isApiMaster("https://apimaster.ai/v1"))
        assertFalse(CompatibleEndpoints.isApiMaster(CompatibleEndpoints.OPENLUX_BASE_URL))
        assertTrue(CompatibleEndpoints.hasNoTranscription(CompatibleEndpoints.APIMASTER_BASE_URL))
        assertTrue(CompatibleEndpoints.hasNoTranscription(CompatibleEndpoints.OPENLUX_BASE_URL))
        assertFalse(CompatibleEndpoints.hasNoTranscription(ApiMasterSeed.LEGACY_CHEAPER_BASE))
    }

    @Test fun theEndpointAndTheModelsAreTheOnesACallUses() {
        val apimaster = androidx.datastore.preferences.core.mutablePreferencesOf(
            ModelProviders.BASE_URL to CompatibleEndpoints.APIMASTER_BASE_URL,
        )
        assertEquals("gpt-6.1-terra", ModelProviders.chosenModel(apimaster, AuthMode.COMPATIBLE))
        assertEquals("gpt-6-luna", ModelProviders.lightModel(apimaster, AuthMode.COMPATIBLE))
        // Another server has no helper of its own: the chosen model is used.
        val other = androidx.datastore.preferences.core.mutablePreferencesOf(
            ModelProviders.BASE_URL to "https://api.example.com/v1/",
        )
        assertNull(ModelProviders.lightModel(other, AuthMode.COMPATIBLE))
    }

    @Test fun aPhoneOnApiMasterWithNoKeyOnlyGetsItsKeyAndSolAtHigh() = runBlocking {
        val plan = ApiMasterSeed.plan(
            seeded = false,
            baseUrl = CompatibleEndpoints.APIMASTER_BASE_URL,
            storedKey = "",
            buildKeys = buildKeys,
            apimasterKey = "apimaster-key",
        )!!
        // v0.0.85: on APIMaster already, so only the key is written; v0.0.97: effort HIGH. The new default server
        // (UnoRouter) is moved by UnoRouterSeed, not here.
        assertFalse(plan.useApiMaster)
        assertEquals(true, plan.writeKey)
        assertEquals(ReasoningEffort.HIGH, plan.effort)
        assertEquals("gpt-6.1-terra", plan.model)

        settings.setCompatibleBaseUrl(CompatibleEndpoints.APIMASTER_BASE_URL)
        settings.applyApiMaster(plan, "apimaster-key")
        assertEquals(AuthMode.COMPATIBLE, settings.authMode.first())
        assertEquals(CompatibleEndpoints.APIMASTER_BASE_URL, settings.compatibleBaseUrl.first())
        assertEquals("gpt-6.1-terra", settings.model.first())
        assertEquals("gpt-6-luna", settings.lightModel.first())
        assertEquals(ReasoningEffort.HIGH, settings.reasoningEffort.first())
        assertEquals("apimaster-key", settings.providerKey(AuthMode.COMPATIBLE).first())
        assertTrue(settings.apimasterSeeded.first())
        // And a run on it resolves a backend rather than nothing.
        assertTrue(settings.compatibleBaseUrl.first().isNotBlank())
        assertTrue(settings.model.first().isNotBlank())
        assertTrue(settings.providerKey(AuthMode.COMPATIBLE).first().isNotBlank())
    }

    @Test fun aPhoneOnOpenLuxOrTheBuildsOwnCheaperKeyMovesToo() = runBlocking {
        // OpenLux from v0.0.68 (balance ran out): the field holds the build's key, so the move happens — once.
        val onOpenLux = ApiMasterSeed.plan(
            seeded = false,
            baseUrl = CompatibleEndpoints.OPENLUX_BASE_URL,
            storedKey = "openlux-key",
            buildKeys = buildKeys,
            apimasterKey = "apimaster-key",
        )!!
        assertEquals(true, onOpenLux.useApiMaster)
        assertEquals(true, onOpenLux.writeKey)
        // v0.0.85: a phone left on OpenLux holds the key the OLD build's personal.properties carried, which the new
        // file does not contain any more — it still moves (the server is the build's old default, not the user's).
        val oldKey = ApiMasterSeed.plan(
            seeded = false,
            baseUrl = CompatibleEndpoints.OPENLUX_BASE_URL,
            storedKey = "old-openlux-key-not-in-new-file",
            buildKeys = buildKeys,
            apimasterKey = "apimaster-key",
        )!!
        assertEquals(true, oldKey.useApiMaster)
        assertEquals(true, oldKey.writeKey)
        // Old CheaperInference default, same.
        val onCheaper = ApiMasterSeed.plan(
            seeded = false,
            baseUrl = ApiMasterSeed.LEGACY_CHEAPER_BASE,
            storedKey = "cheaper-key",
            buildKeys = buildKeys,
            apimasterKey = "apimaster-key",
        )!!
        assertEquals(true, onCheaper.useApiMaster)

        settings.setCompatibleBaseUrl(CompatibleEndpoints.OPENLUX_BASE_URL)
        settings.setProviderKey(AuthMode.COMPATIBLE, "openlux-key")
        settings.applyApiMaster(onOpenLux, "apimaster-key")
        assertEquals(CompatibleEndpoints.APIMASTER_BASE_URL, settings.compatibleBaseUrl.first())
        assertEquals("gpt-6.1-terra", settings.model.first())
        assertEquals("apimaster-key", settings.providerKey(AuthMode.COMPATIBLE).first())
        // The next start leaves it alone.
        assertNull(
            ApiMasterSeed.plan(
                seeded = settings.apimasterSeeded.first(),
                baseUrl = settings.compatibleBaseUrl.first(),
                storedKey = settings.providerKey(AuthMode.COMPATIBLE).first(),
                buildKeys = buildKeys,
                apimasterKey = "apimaster-key",
            ),
        )
    }

    @Test fun theUsersOwnServerOrKeyIsNeverTakenOver() {
        // Pointed at another server: not ours to change.
        assertNull(
            ApiMasterSeed.plan(
                seeded = false,
                baseUrl = "https://openrouter.ai/api/v1/",
                storedKey = "",
                buildKeys = buildKeys,
                apimasterKey = "apimaster-key",
            ),
        )
        // A key the build did not put there: the user typed it.
        assertNull(
            ApiMasterSeed.plan(
                seeded = false,
                baseUrl = CompatibleEndpoints.APIMASTER_BASE_URL,
                storedKey = "sk-user-own",
                buildKeys = buildKeys,
                apimasterKey = "apimaster-key",
            ),
        )
        // A public build carries no APIMaster key: nothing to move to.
        assertNull(
            ApiMasterSeed.plan(
                seeded = false,
                baseUrl = CompatibleEndpoints.APIMASTER_BASE_URL,
                storedKey = "",
                buildKeys = buildKeys,
                apimasterKey = "",
            ),
        )
    }

    @Test fun aPhoneAlreadyOnApiMasterWithTheBuildsKeyOnlyFillsWhatIsMissing() = runBlocking {
        val plan = ApiMasterSeed.plan(
            seeded = false,
            baseUrl = CompatibleEndpoints.APIMASTER_BASE_URL,
            storedKey = "apimaster-key",
            buildKeys = buildKeys,
            apimasterKey = "apimaster-key",
        )!!
        assertFalse(plan.useApiMaster)
        assertFalse(plan.writeKey)
        settings.setProviderKey(AuthMode.COMPATIBLE, "apimaster-key")
        settings.setModel("gpt-6.2-sol")
        settings.applyApiMaster(plan, "apimaster-key")
        assertEquals("apimaster-key", settings.providerKey(AuthMode.COMPATIBLE).first())
        assertEquals("gpt-6.1-terra", settings.model.first())
    }
}
