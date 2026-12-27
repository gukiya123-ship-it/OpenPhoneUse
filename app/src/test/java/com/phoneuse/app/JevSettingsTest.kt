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

    @Test fun aNewInstallStartsOnTheFreeModelOfTheDefaultServer() = runBlocking {
        // v0.0.85: the defaults moved to APIMaster; v0.0.97: to UnoRouter (gpt-6.2-sol; the helper is gpt-6-luna).
        assertEquals(AuthMode.COMPATIBLE, settings.authMode.first())
        assertEquals(CompatibleEndpoints.UNOROUTER_BASE_URL, settings.compatibleBaseUrl.first())
        assertEquals(CompatibleEndpoints.UNOROUTER_MODEL, settings.model.first())
        assertEquals("gpt-6.2-sol", settings.model.first())
        assertEquals(CompatibleEndpoints.UNOROUTER_LIGHT_MODEL, settings.lightModel.first())
        assertEquals("gpt-6-luna", settings.lightModel.first())
        // v0.0.97: a fresh APIMaster install starts on gpt-6.2-sol · high.
        assertEquals(ReasoningEffort.HIGH, settings.reasoningEffort.first())
        assertEquals(AuthMode.COMPATIBLE, SettingsStore.DEFAULT_AUTH_MODE)
        assertEquals(CompatibleEndpoints.DEFAULT_MODEL, settings.model.first())
    }

    @Test fun aPhoneOnTheFreeModelStaysOnIt() = runBlocking {
        // The v0.0.60 move off `muse-ember-1.1` is gone: a phone on it keeps it (v0.0.61).
        val phone = SettingsStore(prefs, PlainBox())
        phone.setAuthMode(AuthMode.COMPATIBLE)
        phone.setModel(CompatibleEndpoints.DEFAULT_MODEL)
        assertEquals(AuthMode.COMPATIBLE, phone.authMode.first())
        assertEquals(CompatibleEndpoints.DEFAULT_MODEL, phone.model.first())
        // A model of his own picked afterwards is left alone too.
        phone.setModel("minimax-m4")
        assertEquals(AuthMode.COMPATIBLE, phone.authMode.first())
        assertEquals("minimax-m4", phone.model.first())
    }

    @Test fun aPhoneTheLastBuildMovedToGeminiComesBackToTheFreeModel() = runBlocking {
        // A phone v0.0.60 moved to Gemini holds `gemini-3-flash-preview`, a model nobody chose (the build wrote it).
        val moved = MemoryPrefs()
        val last = SettingsStore(moved, PlainBox())
        last.setAuthMode(AuthMode.GEMINI)
        last.setModel(SettingsStore.PREVIOUS_GEMINI_DEFAULT)
        // v0.0.61 puts it back on the default server's free model, once.
        val phone = SettingsStore(moved, PlainBox())
        assertEquals(AuthMode.COMPATIBLE, phone.authMode.first())
        assertEquals(CompatibleEndpoints.DEFAULT_MODEL, phone.model.first())
        // A model the owner picked himself in Gemini is not touched.
        val picked = MemoryPrefs()
        val his = SettingsStore(picked, PlainBox())
        his.setAuthMode(AuthMode.GEMINI)
        his.setModel("gemini-3.1-pro")
        val kept = SettingsStore(picked, PlainBox())
        assertEquals(AuthMode.GEMINI, kept.authMode.first())
        assertEquals("gemini-3.1-pro", kept.model.first())
        // An automatic pick that is that same preview model is no pick of his either: it comes back too.
        val auto = MemoryPrefs()
        val autoPhone = SettingsStore(auto, PlainBox())
        autoPhone.setAuthMode(AuthMode.GEMINI)
        autoPhone.setModel(SettingsStore.PREVIOUS_GEMINI_DEFAULT)
        auto.updateData { prefs ->
            prefs.toMutablePreferences().apply {
                this[ModelProviders.autoPref(AuthMode.GEMINI)] = SettingsStore.PREVIOUS_GEMINI_DEFAULT
            }
        }
        val back = SettingsStore(auto, PlainBox())
        assertEquals(AuthMode.COMPATIBLE, back.authMode.first())
        assertEquals(CompatibleEndpoints.DEFAULT_MODEL, back.model.first())
    }

    @Test fun aPaidCompatibleModelIsNotMovedOffTheServer() = runBlocking {
        val phone = SettingsStore(MemoryPrefs(), PlainBox())
        phone.setAuthMode(AuthMode.COMPATIBLE)
        // v0.0.97's one-time move runs on the first reading of the settings; a pick made afterwards stays.
        phone.model.first()
        phone.setModel("glm-5.4")
        assertEquals(AuthMode.COMPATIBLE, phone.authMode.first())
        assertEquals("glm-5.4", phone.model.first())
    }

    @Test fun theStartingModelOfTheLastTwoBuildsGoesBackOnceAndAChoiceIsKept() = runBlocking {
        val phone = SettingsStore(MemoryPrefs(), PlainBox())
        phone.setAuthMode(AuthMode.COMPATIBLE)
        // A phone holding gemini-3-flash, which 0.0.49 and 0.0.50 moved the starting model to (nobody chose it), is
        // put back to this build's starting model.
        phone.setModel(CompatibleEndpoints.OLD_DEFAULT_MODEL)
        assertEquals("gemini-3-flash", CompatibleEndpoints.OLD_DEFAULT_MODEL)
        assertEquals(AuthMode.COMPATIBLE, phone.authMode.first())
        assertEquals(CompatibleEndpoints.DEFAULT_MODEL, phone.model.first())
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
