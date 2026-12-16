package com.phoneuse.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsDefaultsTest {
    @Test
    fun defaultModelIsTerra() {
        assertEquals("gpt-6.1-terra", SettingsStore.DEFAULT_MODEL)
        assertEquals(SettingsStore.DEFAULT_MODEL, MODEL_PRESETS.first())
    }

    @Test
    fun nothingPostsOnItsOwnUntilTheUserAsks() {
        // v0.0.68: the daily summary and the 알아서 챙기기 nudges are off until the user turns one on — a fresh install
        // used to post an evening summary and keep a 15-minute nudge check running ("알람 계속 뜨게 하는거 없애줘").
        org.junit.Assert.assertEquals(-1, SettingsStore.DEFAULT_SUMMARY_MINUTE)
        org.junit.Assert.assertFalse(com.phoneuse.proactive.NudgePrefs.DEFAULT_ON)
    }

    @Test
    fun dailySummaryDoesNotLandOnTheSpendingNudge() {
        // Two proactive notifications in the same minute; the summary keeps an hour away by default.
        val spending = com.phoneuse.proactive.ProactiveEngine.SPENDING_AT.let { it.hour * 60 + it.minute }
        org.junit.Assert.assertTrue(kotlin.math.abs(SettingsStore.DEFAULT_SUMMARY_MINUTE - spending) >= 60)
        org.junit.Assert.assertTrue(SettingsStore.DEFAULT_SUMMARY_MINUTE in com.phoneuse.ui.settings.SUMMARY_OPTIONS)
    }
}
