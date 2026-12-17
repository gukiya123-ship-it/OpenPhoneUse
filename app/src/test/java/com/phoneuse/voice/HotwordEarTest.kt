package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wake word's ear (v0.0.73): a session that heard a voice is replaced at once, a quiet one keeps the breathing room
 * the cadence gives it, and the room's own floor is measured rather than assumed.
 */
class HotwordEarTest {

    @Test fun aQuietSessionKeepsTheQuietGap() {
        val ear = HotwordEar()
        // A pocket: readings at or below the floor, nothing that sounds like a voice.
        repeat(20) { ear.onLevel(0.0f) }
        assertFalse(ear.heardVoice())
        assertEquals(900L, ear.gapFor(900L))
    }

    @Test fun aSessionThatHeardSomeoneStartsAgainAtOnce() {
        val ear = HotwordEar()
        repeat(10) { ear.onLevel(0.0f) }
        ear.onLevel(8.0f)
        assertTrue(ear.heardVoice())
        // The person is still there and may say the name again: no gap at all.
        assertEquals(0L, ear.gapFor(900L))
    }

    @Test fun aVoiceOverALoudRoomIsHeardToo() {
        val ear = HotwordEar()
        // A bus: the floor climbs to about 4 dB, so a "quiet" reading here is not 0.
        repeat(40) { ear.onLevel(4.0f) }
        assertTrue(ear.floorDb in 3.9f..4.1f)
        ear.onLevel(10.0f)
        assertTrue(ear.heardVoice())
    }

    @Test fun aLittleNoiseOverTheFloorIsNotAVoice() {
        val ear = HotwordEar()
        repeat(40) { ear.onLevel(-1.0f) }
        // A rustle a couple of dB above the floor is not someone speaking.
        ear.onLevel(1.0f)
        assertFalse(ear.heardVoice())
    }

    @Test fun aNewSessionForgetsWhatWasHeardButNotTheRoom() {
        val ear = HotwordEar()
        repeat(20) { ear.onLevel(0.0f) }
        ear.onLevel(9.0f)
        val floor = ear.floorDb
        ear.reset()
        assertFalse(ear.heardVoice())
        assertEquals(0, ear.voiceCount())
        assertEquals(floor, ear.floorDb)
        assertEquals(700L, ear.gapFor(700L))
    }

    @Test fun theFloorFallsFasterThanItRises() {
        val falling = HotwordEar()
        repeat(60) { falling.onLevel(8.0f) }
        val high = falling.floorDb
        falling.onLevel(0.0f)
        val afterFall = high - falling.floorDb

        val rising = HotwordEar()
        repeat(60) { rising.onLevel(0.0f) }
        val low = rising.floorDb
        rising.onLevel(8.0f)
        val afterRise = rising.floorDb - low

        assertTrue("fell $afterFall, rose $afterRise", afterFall > afterRise)
    }

    @Test fun nanReadingsAreIgnored() {
        val ear = HotwordEar()
        ear.onLevel(Float.NaN)
        assertEquals(0, ear.readings())
    }
}
