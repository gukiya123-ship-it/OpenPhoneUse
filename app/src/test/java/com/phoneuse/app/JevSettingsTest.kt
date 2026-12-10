package com.phoneuse.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.phoneuse.memory.MemoryRanker
import com.phoneuse.memory.MemorySecrets
import com.phoneuse.security.SecretBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 0.0.28 defaults and settings: CheaperInference as the model server with muse-ember-1.1, the Jev assistant on,
 * the TypeSafe key stored like the provider keys, and what the agent learns from a screen used right away.
 */
class JevSettingsTest {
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

    @Test fun aNewInstallStartsOnCheaperInferenceWithItsFreeModel() = runBlocking {
        assertEquals(AuthMode.COMPATIBLE, settings.authMode.first())
        assertEquals("https://api.cheaperinference.com/v1/", settings.compatibleBaseUrl.first())
        assertEquals("muse-ember-1.1", settings.model.first())
        assertEquals(AuthMode.COMPATIBLE, SettingsStore.DEFAULT_AUTH_MODE)
    }

    @Test fun anotherServerKeepsItsOwnModelList() = runBlocking {
        settings.setCompatibleBaseUrl("http://localhost:11434/v1/")
        assertEquals("", settings.model.first())
    }

    @Test fun theAssistantIsOnByDefaultAndNeedsNoSeparateKey() = runBlocking {
        assertTrue(settings.jevAssist.first())
        assertEquals("", settings.typesafeApiKey.first())
        // The model server's key alone is enough for the assistant (see AgentRunner).
        settings.setProviderKey(AuthMode.COMPATIBLE, "ci_live_test")
        assertEquals("ci_live_test", settings.providerKey(AuthMode.COMPATIBLE).first())
    }

    @Test fun aTypeSafeKeyIsSealedAndKept() = runBlocking {
        settings.setTypesafeApiKey("  ts_live_test\n")
        // Whitespace from a wrapped copy is dropped before it is sealed.
        assertEquals("ts_live_test", settings.typesafeApiKey.first())
        assertEquals("ts_live_test", settings.readSecret(SettingsStore.KEY_TYPESAFE))
        settings.setTypesafeApiKey("")
        assertEquals("", settings.typesafeApiKey.first())
    }

    @Test fun whatTheAgentLearnsIsUsedRightAwayByDefault() = runBlocking {
        assertTrue(settings.learnLive.first())
        settings.setLearnLive(false)
        assertTrue(!settings.learnLive.first())
    }

    @Test fun aTaskSummaryMemoryIsNotASecretAndALearnedOneIsMarked() {
        val text = "‘쿠팡 생수 주문’ 작업: 생수 2박스를 주문했어요."
        assertNull(MemorySecrets.refusal(text))
        val learned = com.phoneuse.memory.Memory(
            id = 1, text = text, kind = com.phoneuse.memory.MemoryKind.TASK,
            confidence = com.phoneuse.memory.Confidence.LEARNED, createdAt = 0, updatedAt = 0,
        )
        assertTrue(MemoryRanker.line(learned).contains("참고용"))
    }
}
