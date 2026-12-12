package com.phoneuse.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Talking over Daisy: when the reply gives way, and when the room's own noise does not. */
class BargeInTest {
    @Test fun aDoorOrABreathDoesNotCutTheReply() {
        assertFalse(BargeIn.cuts(level = 0.05f, speaking = true, frames = 9))
        assertFalse(BargeIn.cuts(level = 0.21f, speaking = true, frames = 9))
        assertTrue(BargeIn.speaks(0.05f) == false)
    }

    @Test fun speechForThreeFramesCutsIt() {
        assertFalse(BargeIn.cuts(level = 0.4f, speaking = true, frames = 2))
        assertTrue(BargeIn.cuts(level = 0.4f, speaking = true, frames = 3))
    }

    @Test fun silenceWhileDaisySpeaksIsNotBargeIn() {
        // Not speaking: a loud room is never "the user taking the turn".
        assertFalse(BargeIn.cuts(level = 0.9f, speaking = false, frames = 9))
    }

    @Test fun theSpeechLevelIsAboveAnOrdinaryRoom() {
        assertTrue(BargeIn.LEVEL in 0.15f..0.35f)
        assertTrue(BargeIn.FRAMES in 2..5)
    }
}
