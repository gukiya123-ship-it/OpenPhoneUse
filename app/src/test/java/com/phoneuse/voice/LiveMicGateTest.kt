package com.phoneuse.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The live call's quiet-frame gate: a sentence keeps its tail, and a silent room stops spending tokens. */
class LiveMicGateTest {

    @Test fun speechIsAlwaysSent() {
        val gate = LiveMicGate()
        assertTrue(gate.allows(0.30f))
        assertTrue(gate.allows(0.80f))
        assertTrue(gate.allows(0.056f))
    }

    @Test fun silenceAfterSpeechIsSentForTheHangoverThenStops() {
        val gate = LiveMicGate(hangoverFrames = 25)
        assertTrue(gate.allows(0.5f))
        // Half a second of quiet (25 frames) still goes: the end of the last word reaches the model.
        repeat(25) { assertTrue("frame ${it + 1}", gate.allows(0.001f)) }
        // After that the room is not sent any more.
        repeat(40) { assertFalse(gate.allows(0.001f)) }
    }

    @Test fun speechReopensTheGateAtOnce() {
        val gate = LiveMicGate(hangoverFrames = 5)
        assertTrue(gate.allows(0.4f))
        repeat(20) { gate.allows(0f) }
        assertFalse(gate.allows(0f))
        // The first syllable of the next sentence is not swallowed.
        assertTrue(gate.allows(0.2f))
        assertEqualsZeroQuiet(gate, 0)
    }

    @Test fun aQuietRoomFromTheStartIsMostlySkipped() {
        val gate = LiveMicGate(hangoverFrames = 25)
        val sent = (0 until 300).count { gate.allows(0.01f) }
        // 6 seconds of room: only the first half second is sent.
        assertTrue(sent <= 26)
    }

    @Test fun resetSendsTheNextFrameWhateverItIs() {
        val gate = LiveMicGate(hangoverFrames = 2)
        repeat(10) { gate.allows(0f) }
        gate.reset()
        assertTrue(gate.allows(0f))
    }

    private fun assertEqualsZeroQuiet(gate: LiveMicGate, expected: Int) {
        org.junit.Assert.assertEquals(expected, gate.quietFrames())
    }
}
