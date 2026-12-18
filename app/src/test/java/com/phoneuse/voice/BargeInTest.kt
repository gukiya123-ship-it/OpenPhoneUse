package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Talking over Daisy: when the reply gives way, and when the room's own noise or speaker echo does not. */
class BargeInTest {
    @Test fun aDoorOrABreathDoesNotCutTheReply() {
        assertFalse(BargeIn.cuts(level = 0.05f, speaking = true, frames = 9))
        assertFalse(BargeIn.cuts(level = 0.30f, speaking = true, frames = 9))
        assertFalse(BargeIn.speaks(0.05f))
    }

    @Test fun speakerEchoAroundTheOldThresholdNoLongerCutsDaisyOff() {
        // v0.0.71: the old bar (0.22, 3 frames) let loud speaker echo cut Daisy off mid-sentence.
        assertFalse(BargeIn.cuts(level = 0.22f, speaking = true, frames = 20))
        assertFalse(BargeIn.cuts(level = 0.35f, speaking = true, frames = 20))
        assertFalse(BargeIn.cuts(level = 0.41f, speaking = true, frames = 20))
        // And five loud frames are not enough either: the voice has to be steady for six frames (120 ms).
        assertFalse(BargeIn.cuts(level = 0.5f, speaking = true, frames = 5))
    }

    @Test fun steadySpeechForSixFramesCutsIt() {
        assertTrue(BargeIn.cuts(level = 0.45f, speaking = true, frames = BargeIn.FRAMES))
        assertTrue(BargeIn.cuts(level = 0.8f, speaking = true, frames = 8))
        assertEquals(6, BargeIn.FRAMES)
    }

    @Test fun silenceWhileDaisySpeaksIsNotBargeIn() {
        // Not speaking: a loud room is never "the user taking the turn".
        assertFalse(BargeIn.cuts(level = 0.9f, speaking = false, frames = 9))
    }

    @Test fun aLouderRoomLiftsTheBarButCapped() {
        // A silent room keeps the base bar; a noisy room raises it a little above its floor; it never becomes absurd.
        assertEquals(BargeIn.LEVEL, BargeIn.threshold(0f), 0.0001f)
        assertEquals(BargeIn.LEVEL, BargeIn.threshold(0.10f), 0.0001f)
        assertEquals(BargeIn.LEVEL + 0.03f, BargeIn.threshold(BargeIn.LEVEL - 0.05f), 0.0001f)
        assertTrue(BargeIn.threshold(0.60f) <= BargeIn.MAX_LEVEL)
        assertEquals(BargeIn.MAX_LEVEL, BargeIn.threshold(5f), 0.0001f)
        // A negative or garbage ambient reading cannot lower the bar.
        assertEquals(BargeIn.LEVEL, BargeIn.threshold(-1f), 0.0001f)
    }

    @Test fun theSpeechLevelIsAboveAnOrdinaryRoomAndEcho() {
        assertTrue(BargeIn.LEVEL in 0.36f..0.60f)
        assertTrue(BargeIn.FRAMES in 4..10)
        assertTrue(LiveAudioOut.BUFFER_FACTOR >= LiveAudioOut.MIN_BUFFER_FACTOR)
        // v0.0.77: four times the platform minimum buffer (was 8 / 6): less audio waiting ahead of the speaker.
        assertTrue(LiveAudioOut.MIN_BUFFER_FACTOR in 2..4)
    }
}
