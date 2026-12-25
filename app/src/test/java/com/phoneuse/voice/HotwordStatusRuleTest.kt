package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.86: the wake word notification's state line — the transitions the v0.0.85 device check saw stuck at "켜는 중…"
 * (STARTING) while Settings already showed the service's state had moved on (APP_OPEN → listening).
 */
class HotwordStatusRuleTest {

    @Test fun theIdleLineSaysWhyTheMicrophoneIsClosed() {
        assertEquals(HotwordStatus.Kind.OFF, HotwordStatusRule.idle(settingOn = false, hasMic = true, appInFront = false))
        assertEquals(HotwordStatus.Kind.NO_PERMISSION, HotwordStatusRule.idle(settingOn = true, hasMic = false, appInFront = false))
        assertEquals(HotwordStatus.Kind.APP_OPEN, HotwordStatusRule.idle(settingOn = true, hasMic = true, appInFront = true))
        assertEquals(HotwordStatus.Kind.MIC_BUSY, HotwordStatusRule.idle(settingOn = true, hasMic = true, appInFront = false))
    }

    @Test fun startingIsLeftForListeningAndTheTextsAreWhatTheShadeShows() {
        assertEquals(HotwordStatus.Kind.STARTING, HotwordStatusRule.starting())
        assertEquals(HotwordStatus.Kind.LISTENING, HotwordStatusRule.listening())
        assertEquals("켜는 중…", HotwordStatus(HotwordStatus.Kind.STARTING).text())
        assertTrue(HotwordStatus(HotwordStatus.Kind.LISTENING).text().contains("듣고 있어요"))
        assertTrue(HotwordStatus(HotwordStatus.Kind.LISTENING).text().contains(Hotword.SPOKEN))
        assertEquals("앱 화면을 보는 동안은 쉬어요", HotwordStatus(HotwordStatus.Kind.APP_OPEN).text())
        assertTrue(HotwordStatus(HotwordStatus.Kind.ENGINE_ERROR, "no response").text().contains("no response"))
        // Starting and listening are different lines, so the notification changes the moment the mic opens.
        assertTrue(HotwordStatus(HotwordStatus.Kind.STARTING).text() != HotwordStatus(HotwordStatus.Kind.LISTENING).text())
    }

    @Test fun aSessionThatNeverSaysReadyIsADeadEngineOnlyAfterTheTimeout() {
        val timeout = 5_000L
        assertFalse(HotwordStatusRule.neverBecameReady(ready = false, kind = HotwordStatus.Kind.LISTENING, sinceMs = 1_000, nowMs = 5_999, timeoutMs = timeout))
        assertTrue(HotwordStatusRule.neverBecameReady(ready = false, kind = HotwordStatus.Kind.LISTENING, sinceMs = 1_000, nowMs = 6_000, timeoutMs = timeout))
        // A session the engine confirmed is never timed out, nor is any state other than listening.
        assertFalse(HotwordStatusRule.neverBecameReady(ready = true, kind = HotwordStatus.Kind.LISTENING, sinceMs = 0, nowMs = 60_000, timeoutMs = timeout))
        assertFalse(HotwordStatusRule.neverBecameReady(ready = false, kind = HotwordStatus.Kind.APP_OPEN, sinceMs = 0, nowMs = 60_000, timeoutMs = timeout))
        assertFalse(HotwordStatusRule.neverBecameReady(ready = false, kind = HotwordStatus.Kind.STARTING, sinceMs = 0, nowMs = 60_000, timeoutMs = timeout))
    }
}
