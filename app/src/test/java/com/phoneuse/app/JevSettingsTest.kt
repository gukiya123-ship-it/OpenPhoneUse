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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The defaults and settings: CheaperInference as the model server with muse-ember-1.1 at low effort, the Jev assistant
 * off (it is a network round trip per judgement), the TypeSafe key stored like the provider keys, and what the agent
 * learns from a screen used right away.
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

    @Test fun aNewInstallStartsOnGeminiWithItsFastPreview() = runBlocking {
        // v0.0.60: CheaperInference's free `muse-ember-1.1` was retired, so a fresh install talks to Gemini — the model
        // the owner's key answered in about a second (`gemini-3-flash-preview`).
        assertEquals(AuthMode.GEMINI, settings.authMode.first())
        assertEquals("https://api.cheaperinference.com/v1/", settings.compatibleBaseUrl.first())
        assertEquals("gemini-3-flash-preview", settings.model.first())
        // v0.0.52: a fresh install thinks at MAX.
        assertEquals(ReasoningEffort.MAX, settings.reasoningEffort.first())
        assertEquals(AuthMode.GEMINI, SettingsStore.DEFAULT_AUTH_MODE)
        assertEquals(ModelProviders.GEMINI_DEFAULT, settings.model.first())
    }

    @Test fun aPhoneOnTheRetiredFreeModelMovesToGeminiOnce() = runBlocking {
        // v0.0.60: a phone still pointing at `muse-ember-1.1` (its key also served the Jev assistant) would fail every
        // step, so it is moved to Gemini on the build's own model, once.
        val phone = SettingsStore(prefs, PlainBox())
        phone.setAuthMode(AuthMode.COMPATIBLE)
        phone.setModel(SettingsStore.RETIRED_MUSE)
        assertEquals(AuthMode.GEMINI, phone.authMode.first())
        assertEquals(ModelProviders.GEMINI_DEFAULT, phone.model.first())
        // A model of his own picked afterwards is left alone: the move is made only once.
        phone.setAuthMode(AuthMode.COMPATIBLE)
        phone.setModel("minimax-m4")
        assertEquals(AuthMode.COMPATIBLE, phone.authMode.first())
        assertEquals("minimax-m4", phone.model.first())
    }

    @Test fun aPaidCompatibleModelIsNotMovedOffTheServer() = runBlocking {
        val phone = SettingsStore(MemoryPrefs(), PlainBox())
        phone.setAuthMode(AuthMode.COMPATIBLE)
        phone.setModel("glm-5.4")
        assertEquals(AuthMode.COMPATIBLE, phone.authMode.first())
        assertEquals("glm-5.4", phone.model.first())
    }

    @Test fun theStartingModelOfTheLastTwoBuildsGoesBackOnceAndAChoiceIsKept() = runBlocking {
        val phone = SettingsStore(MemoryPrefs(), PlainBox())
        phone.setAuthMode(AuthMode.COMPATIBLE)
        // A phone holding gemini-3-flash, which 0.0.49 and 0.0.50 moved the starting model to (nobody chose it), is
        // put back to this build's starting model first and then (v0.0.60) moved off the retired `muse-ember-1.1`.
        phone.setModel(CompatibleEndpoints.OLD_DEFAULT_MODEL)
        assertEquals("gemini-3-flash", CompatibleEndpoints.OLD_DEFAULT_MODEL)
        assertEquals(AuthMode.GEMINI, phone.authMode.first())
        assertEquals(ModelProviders.GEMINI_DEFAULT, phone.model.first())
        // A deliberate pick afterwards stays where it was put, because each move is made only once.
        phone.setAuthMode(AuthMode.COMPATIBLE)
        phone.setModel(CompatibleEndpoints.OLD_DEFAULT_MODEL)
        assertEquals(CompatibleEndpoints.OLD_DEFAULT_MODEL, phone.model.first())
    }

    @Test fun theStartingModelOfTheLastTwoBuildsIsOnlyPutBackOnTheDefaultServer() = runBlocking {
        val elsewhere = SettingsStore(MemoryPrefs(), PlainBox())
        elsewhere.setAuthMode(AuthMode.COMPATIBLE)
        elsewhere.setCompatibleBaseUrl("https://openrouter.ai/api/v1/")
        elsewhere.setModel(CompatibleEndpoints.OLD_DEFAULT_MODEL)
        // Another server keeps the id it has; the move is for the starting model of the default server only.
        assertEquals(CompatibleEndpoints.OLD_DEFAULT_MODEL, elsewhere.model.first())
    }

    @Test fun anotherServerKeepsItsOwnModelList() = runBlocking {
        settings.setAuthMode(AuthMode.COMPATIBLE)
        settings.setCompatibleBaseUrl("http://localhost:11434/v1/")
        assertEquals("", settings.model.first())
    }

    @Test fun theAssistantIsOffByDefaultAndNeedsNoSeparateKey() = runBlocking {
        assertFalse(settings.jevAssist.first())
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
