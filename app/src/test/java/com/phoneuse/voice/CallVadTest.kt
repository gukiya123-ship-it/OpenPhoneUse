package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The call's silence gate: where a sentence begins and ends, and when speaking over the assistant counts as a
 * barge-in. The numbers are the ones the class ships with; one frame is 20 ms.
 */
class CallVadTest {
    private fun feed(vad: CallVad, frames: Int, rms: Double, playing: Boolean = false): List<CallVad.Event> =
        (1..frames).map { vad.frame(rms, playing) }

    @Test
    fun `speech starts after a short steady stretch`() {
        val vad = CallVad()
        // 140 ms of a voice is not yet a sentence; the frame that crosses 160 ms opens it.
        assertTrue(feed(vad, 7, 600.0).all { it == CallVad.Event.NONE })
        assertEquals(listOf(CallVad.Event.SPEECH_START), feed(vad, 1, 600.0))
    }

    @Test
    fun `a quiet room never opens the microphone`() {
        val vad = CallVad()
        val events = feed(vad, 500, 120.0)
        assertTrue(events.all { it == CallVad.Event.NONE })
        assertFalse(vad.heard)
    }

    @Test
    fun `a sentence ends after a pause and is worth recognising`() {
        val vad = CallVad()
        feed(vad, 30, 700.0) // 600 ms of speech
        val events = feed(vad, 60, 100.0) // 1.2 s of quiet
        assertEquals(44, events.indexOf(CallVad.Event.UTTERANCE_END)) // 900 ms after the last word
        assertTrue(vad.heard)
    }

    @Test
    fun `a knock that is too short is dropped instead of sent`() {
        val vad = CallVad()
        feed(vad, 9, 700.0) // just over the start threshold: 180 ms
        val events = feed(vad, 60, 100.0)
        assertTrue(events.none { it == CallVad.Event.UTTERANCE_END })
        assertFalse(vad.heard)
    }

    @Test
    fun `talking over the assistant barges in, louder and longer than ordinary speech`() {
        val vad = CallVad()
        // Ordinary speech loudness does not interrupt the assistant's own voice coming back through the mic.
        assertTrue(feed(vad, 40, 500.0, playing = true).none { it == CallVad.Event.BARGE_IN })
        val over = feed(vad, 40, 1200.0, playing = true)
        assertEquals(14, over.indexOf(CallVad.Event.BARGE_IN)) // 300 ms of a voice louder than the echo
        assertTrue(vad.heard)
    }

    @Test
    fun `a barge-in is a new take, and it ends on its own pause`() {
        val vad = CallVad()
        feed(vad, 20, 1400.0, playing = true)
        val ended = feed(vad, 60, 100.0, playing = true)
        assertTrue(ended.contains(CallVad.Event.UTTERANCE_END))
    }

    @Test
    fun `a very long sentence is cut so recognition still comes back`() {
        val vad = CallVad(maxMs = 1_000)
        feed(vad, 10, 700.0)
        val events = feed(vad, 60, 700.0)
        assertEquals(39, events.indexOf(CallVad.Event.UTTERANCE_END)) // the 1000 ms cap
    }

    @Test
    fun `reset forgets the take in progress`() {
        val vad = CallVad()
        feed(vad, 10, 700.0)
        vad.reset()
        assertFalse(vad.heard)
        assertEquals(listOf(CallVad.Event.SPEECH_START), feed(vad, 9, 700.0).filter { it != CallVad.Event.NONE })
    }
}
