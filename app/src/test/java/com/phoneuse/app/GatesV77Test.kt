package com.phoneuse.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.phoneuse.security.SecretBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.77, the owner: "속도 성능 최상급으로 올려놔" · "그리고 비번 결제 송금 다 풀어놔" — and v0.0.78's move of the
 * default from LOW to NONE (the reasoning field left out, 2.46 s a call against 5.42 s for low): the one-time
 * SPEED_V77/SPEED_V78 moves run one after the other and a choice the user makes afterwards stands.
 */
class GatesV77Test {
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

    private val REASONING = stringPreferencesKey("reasoning_effort")
    private val CONFIRM_SEND = booleanPreferencesKey("confirm_send")
    private val RISK_JUDGE = booleanPreferencesKey("risk_judge")
    private val JEV_ASSIST = booleanPreferencesKey("jev_assist")
    private val PLAN_PAUSED_UNTIL = longPreferencesKey("plan_paused_until")

    @Test fun anUpdatedInstallDropsFromHighOrMaxToNone() = runBlocking {
        // v0.0.77 sent HIGH/EXTRA_HIGH/MAX/null to LOW; v0.0.78 then sends LOW to NONE.
        for (stored in listOf("HIGH", "EXTRA_HIGH", "MAX", null)) {
            val prefs = MemoryPrefs()
            if (stored != null) prefs.edit { it[REASONING] = stored }
            val settings = SettingsStore(prefs, PlainBox())
            assertEquals("stored=$stored", ReasoningEffort.NONE, settings.reasoningEffort.first())
        }
    }

    @Test fun aStepTheUserChoseThatIsNotOneOfTheOldDefaultsStands() = runBlocking {
        val prefs = MemoryPrefs()
        prefs.edit { it[REASONING] = "MIDDLE" }
        val settings = SettingsStore(prefs, PlainBox())
        assertEquals(ReasoningEffort.MIDDLE, settings.reasoningEffort.first())
    }

    @Test fun theMoveHappensOnceSoALaterChoiceOfTheUserStands() = runBlocking {
        val prefs = MemoryPrefs()
        prefs.edit { it[REASONING] = "HIGH" }
        val settings = SettingsStore(prefs, PlainBox())
        assertEquals(ReasoningEffort.NONE, settings.reasoningEffort.first())
        settings.setReasoningEffort(ReasoningEffort.LOW)
        assertEquals(ReasoningEffort.LOW, settings.reasoningEffort.first())
        // A new process reading the same store keeps the user's choice (SPEED_V78 is set).
        val again = SettingsStore(prefs, PlainBox())
        assertEquals(ReasoningEffort.LOW, again.reasoningEffort.first())
        settings.setReasoningEffort(ReasoningEffort.HIGH)
        assertEquals(ReasoningEffort.HIGH, settings.reasoningEffort.first())
    }

    @Test fun v78LowersTheV77DefaultLowToNoneAndKeepsAHigherChoice() = runBlocking {
        // The phone that ran v0.0.77 has LOW stored (SPEED_V77 already set): v0.0.78 moves it to NONE once.
        val low = MemoryPrefs()
        low.edit { it[REASONING] = "LOW"; it[booleanPreferencesKey("speed_v77")] = true }
        assertEquals(ReasoningEffort.NONE, SettingsStore(low, PlainBox()).reasoningEffort.first())
        assertTrue(low.data.first()[booleanPreferencesKey("speed_v78")] == true)
        // A level the user picked in v0.0.77's top sheet (보통 = MIDDLE, HIGH) is left where they put it.
        for (kept in listOf("MIDDLE" to ReasoningEffort.MIDDLE, "HIGH" to ReasoningEffort.HIGH, "MAX" to ReasoningEffort.MAX)) {
            val prefs = MemoryPrefs()
            prefs.edit {
                it[REASONING] = kept.first
                it[booleanPreferencesKey("speed_v77")] = true
            }
            val settings = SettingsStore(prefs, PlainBox())
            assertEquals(kept.second, settings.reasoningEffort.first())
        }
    }

    @Test fun everyConfirmAndAiCheckGateAnOlderBuildLeftOnIsOpenedOnce() = runBlocking {
        val prefs = MemoryPrefs()
        val future = System.currentTimeMillis() + 3_600_000L
        prefs.edit {
            it[CONFIRM_SEND] = true
            it[RISK_JUDGE] = true
            it[JEV_ASSIST] = true
            it[PLAN_PAUSED_UNTIL] = future
        }
        val settings = SettingsStore(prefs, PlainBox())
        assertFalse(settings.confirmSend.first())
        assertFalse(settings.riskJudge.first())
        assertFalse(settings.jevAssist.first())
        assertEquals(0L, settings.planPausedUntil.first())

        // A switch the user turns back on afterwards is respected — the migration does not run a second time.
        settings.setConfirmSend(true)
        settings.setRiskJudge(true)
        assertTrue(settings.confirmSend.first())
        assertTrue(settings.riskJudge.first())
        val again = SettingsStore(prefs, PlainBox())
        assertTrue(again.confirmSend.first())
        assertTrue(again.riskJudge.first())
    }

    @Test fun aFreshInstallStartsWithEveryGateOffAndOneNoneStep() = runBlocking {
        val settings = SettingsStore(MemoryPrefs(), PlainBox())
        assertFalse(settings.confirmSend.first())
        assertFalse(settings.riskJudge.first())
        assertFalse(settings.jevAssist.first())
        assertEquals(ReasoningEffort.NONE, settings.reasoningEffort.first())
        assertEquals(ReasoningEffort.NONE, ReasoningEffort.DEFAULT)
        assertEquals("none", CompatibleEndpoints.OPENLUX_EFFORT)
    }
}
