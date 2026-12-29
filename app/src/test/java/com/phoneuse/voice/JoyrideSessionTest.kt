package com.phoneuse.voice

import org.junit.Assert.*
import org.junit.Test

class JoyrideSessionTest {
    @Test fun allowedDurationsAndDefault() {
        assertEquals(listOf(10, 30, 60), LiveWindow.choices)
        for (invalid in listOf(null, 0, -1, 20, 90)) assertEquals(60, LiveWindow.limit(invalid))
        for (limit in LiveWindow.choices) {
            val window = LiveWindow.start(1234, limit)
            assertEquals(limit * 60_000L + 1234, window.deadline)
            assertEquals("$limit:00", window.clock(1234))
        }
    }

    @Test fun countdownRoundsUpUntilDeadline() {
        val window = LiveWindow(100_000)
        assertEquals(2L, window.minutesLeft(39_999))
        assertEquals(1L, window.minutesLeft(40_000))
        assertEquals("00:01", window.clock(99_999))
        assertEquals("00:00", window.clock(100_000))
        assertEquals(0L, window.minutesLeft(100_001))
    }

    @Test fun tileNeverTakesOverAnOrdinaryCall() {
        assertEquals(LiveTile.START, liveTile(false, false))
        assertEquals(LiveTile.BUSY, liveTile(false, true))
        assertEquals(LiveTile.STOP, liveTile(true, true))
    }

    @Test fun permissionRequiresTheSameWindowAndEngine() {
        val window = LiveWindow(100)
        assertTrue(window.permits(window, true, 99))
        assertFalse(window.permits(window, true, 100))
        assertFalse(window.permits(window.copy(), true, 99))
        assertFalse(window.permits(null, true, 99))
        assertFalse(window.permits(window, false, 99))
    }

    @Test fun replacementEngineReceivesMuteBeforeOpening() {
        val events = mutableListOf<String>()
        val engine = object : LiveVoiceCall {
            override fun start() { events += "start" }
            override fun setMuted(value: Boolean) { events += "mute=$value" }
            override fun close() = Unit
            override fun stopSpeaking() = Unit
            override fun tell(text: String) = Unit
            override fun seed(turns: List<Pair<Boolean, String>>) = Unit
        }
        engine.startWithMic(true)
        engine.startWithMic(false)
        assertEquals(listOf("mute=true", "start", "mute=false", "start"), events)
    }
}
