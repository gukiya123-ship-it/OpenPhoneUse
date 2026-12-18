package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The call's silence gate: where a sentence begins and ends, and when speaking over the assistant counts as a
 * barge-in. The numbers are the ones the class ships with; one frame is 20 ms.
 *
 * The microphone runs on `VOICE_RECOGNITION`, which hands the room over as it is, so the gate is a quiet-room bar of
 * 180 lifted by the room's own noise (2.2 times it, never past 600). These tests guard the v0.0.47 bug from both
 * sides: a room louder than the bar may not hold a take open for fifteen or twenty seconds, and a voice above the bar
 * must still end 350 ms after the user stops talking.
 */
class CallVadTest {
    private fun feed(vad: CallVad, frames: Int, rms: Double, playing: Boolean = false): List<CallVad.Event> =
        (1..frames).map { vad.frame(rms, playing) }

    @Test
    fun `speech starts after a short steady stretch`() {
        val vad = CallVad()
        // v0.0.77: 100 ms of a voice is not yet a sentence; the frame that crosses 120 ms (was 160) opens it.
        assertTrue(feed(vad, 5, 600.0).all { it == CallVad.Event.NONE })
        assertEquals(listOf(CallVad.Event.SPEECH_START), feed(vad, 1, 600.0))
    }

    @Test
    fun `a quiet room never opens the microphone`() {
        val vad = CallVad()
        val events = feed(vad, 500, 100.0)
        assertTrue(events.all { it == CallVad.Event.NONE })
        assertFalse(vad.heard)
        // The room was learned (100), so the bar sits at 2.2 times it rather than at the quiet-room 180.
        assertEquals(220.0, vad.gate, 1.0)
    }

    @Test
    fun `a room louder than the bar ends its take in a second and is never sent`() {
        val vad = CallVad()
        // A fan at 260 for four seconds: the take it opens is closed as soon as the bar rises over the fan.
        val events = feed(vad, 200, 260.0)
        val ended = events.indexOf(CallVad.Event.UTTERANCE_END)
        assertTrue("the take ends at all: $ended", ended in 20..100)
        // And it is the room, not a voice: nothing is sent to be recognised.
        assertFalse(vad.heard)
        assertTrue(vad.gate > 260.0)

        // The user talks over the fan: heard, and ended 250 ms after the words stop.
        assertEquals(listOf(CallVad.Event.SPEECH_START), feed(vad, 20, 900.0).filter { it != CallVad.Event.NONE })
        assertEquals(12, feed(vad, 40, 260.0).indexOf(CallVad.Event.UTTERANCE_END))
        assertTrue(vad.heard)
    }

    @Test
    fun `a voice over the room's noise is heard, and ends 250 ms after it stops`() {
        val vad = CallVad()
        feed(vad, 50, 120.0)
        assertEquals(listOf(CallVad.Event.SPEECH_START), feed(vad, 20, 900.0).filter { it != CallVad.Event.NONE })
        assertEquals(12, feed(vad, 40, 120.0).indexOf(CallVad.Event.UTTERANCE_END))
        assertTrue(vad.heard)
    }

    @Test
    fun `a sentence ends after a short pause and is worth recognising`() {
        val vad = CallVad()
        feed(vad, 30, 700.0) // 600 ms of speech
        val events = feed(vad, 60, 120.0) // 1.2 s of quiet
        assertEquals(12, events.indexOf(CallVad.Event.UTTERANCE_END)) // 250 ms after the last word
        assertTrue(vad.heard)
    }

    @Test
    fun `a knock that is too short is dropped instead of sent`() {
        val vad = CallVad()
        feed(vad, 9, 700.0) // just over the start threshold: 180 ms
        val events = feed(vad, 60, 120.0)
        assertTrue(events.none { it == CallVad.Event.UTTERANCE_END })
        assertFalse(vad.heard)
    }

    @Test
    fun `talking over the assistant barges in, louder and longer than ordinary speech`() {
        val vad = CallVad()
        // Ordinary speech loudness does not interrupt the assistant's own voice coming back through the mic.
        assertTrue(feed(vad, 40, 500.0, playing = true).none { it == CallVad.Event.BARGE_IN })
        val over = feed(vad, 40, 1200.0, playing = true)
        assertEquals(9, over.indexOf(CallVad.Event.BARGE_IN)) // 200 ms of a voice louder than the echo
        assertTrue(vad.heard)
    }

    @Test
    fun `a voice just above the echo cuts the reply off`() {
        val vad = CallVad()
        // The echo canceller leaves part of the assistant's voice in the signal: a normal voice over it still counts.
        val over = feed(vad, 40, 600.0, playing = true)
        assertEquals(9, over.indexOf(CallVad.Event.BARGE_IN))
    }

    @Test
    fun `a barge-in is a new take, and it ends on its own pause`() {
        val vad = CallVad()
        feed(vad, 20, 1400.0, playing = true)
        val ended = feed(vad, 60, 100.0, playing = true)
        assertTrue(ended.contains(CallVad.Event.UTTERANCE_END))
    }

    @Test
    fun `a very long take is cut so recognition still comes back`() {
        val vad = CallVad(maxMs = 1_000)
        feed(vad, 10, 700.0)
        val events = feed(vad, 60, 700.0)
        assertEquals(39, events.indexOf(CallVad.Event.UTTERANCE_END)) // the 1000 ms cap
    }

    @Test
    fun `a take that never ends is cut at twelve seconds`() {
        // The shipped cap bounds a stuck take at twelve seconds, not at the half minute a dictation allowed.
        val vad = CallVad()
        feed(vad, 10, 700.0)
        val ended = feed(vad, 600, 700.0).indexOf(CallVad.Event.UTTERANCE_END) // twelve more seconds of one level
        assertTrue("cut at the cap: $ended", ended in 570..600)
    }

    @Test
    fun `reset forgets the take in progress and the room`() {
        val vad = CallVad()
        feed(vad, 30, 900.0)
        vad.reset()
        assertFalse(vad.heard)
        assertEquals(180.0, vad.gate, 0.001)
        assertEquals(listOf(CallVad.Event.SPEECH_START), feed(vad, 9, 700.0).filter { it != CallVad.Event.NONE })
    }
}
