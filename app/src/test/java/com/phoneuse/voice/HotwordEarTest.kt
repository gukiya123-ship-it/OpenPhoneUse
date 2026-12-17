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

    /** v0.0.75: a voice that keeps ending sessions cannot restart the loop for ever at zero milliseconds. */
    @Test fun instantRestartsAreCappedAndThenTakeABreath() {
        val ear = HotwordEar()
        // A quiet room first, so the floor is the room and a 9 dB reading is a voice over it (the first reading of a
        // session is the floor itself).
        repeat(20) { ear.onLevel(0.0f) }
        val gaps = (1..5).map {
            ear.reset()
            ear.onLevel(9.0f)
            ear.gapFor(900L)
        }
        assertEquals(listOf(0L, 0L, 0L, 500L, 0L), gaps)
        // The breath comes after every three in a row, not once: a room that keeps sounding like a voice is slowed
        // down all evening, and a name said straight after one is heard a moment later.
        assertEquals(3, HotwordEar.MAX_INSTANT)
        assertEquals(1, ear.instantRestarts())
    }

    @Test fun aQuietSessionClearsTheInstantStreak() {
        val ear = HotwordEar()
        repeat(20) { ear.onLevel(0.0f) }
        repeat(3) {
            ear.reset()
            ear.onLevel(9.0f)
            assertEquals(0L, ear.gapFor(900L))
        }
        assertEquals(3, ear.instantRestarts())
        // Nothing heard: the ordinary rhythm, and the count starts over for the next voice.
        ear.reset()
        repeat(20) { ear.onLevel(0.0f) }
        assertEquals(900L, ear.gapFor(900L))
        assertEquals(0, ear.instantRestarts())
        ear.reset()
        ear.onLevel(9.0f)
        assertEquals(0L, ear.gapFor(900L))
    }

    /**
     * v0.0.75: in a loud room the fixed 6 dB bar sits under the room itself, so every reading of a fan or a bus was a
     * voice — and a session that heard a voice restarts at once. The bar lifts with the measured floor.
     */
    @Test fun aLoudRoomDoesNotReadItsOwnNoiseAsAVoice() {
        val ear = HotwordEar()
        // A bus at about 7 dB: a steady roar, no voice over it.
        repeat(120) { ear.onLevel(7.0f) }
        assertTrue("floor ${ear.floorDb}", ear.floorDb > 6.5f)
        // The fixed bar alone would call this a voice; the lifted one does not, so the loop keeps its quiet rhythm.
        assertTrue(ear.loudThreshold() > HotwordEar.LOUD_DB)
        ear.reset()
        repeat(50) { ear.onLevel(7.0f) }
        assertFalse(ear.heardVoice())
        assertEquals(700L, ear.gapFor(700L))
    }

    @Test fun aQuietRoomKeepsTheFixedLoudBar() {
        val ear = HotwordEar()
        repeat(40) { ear.onLevel(0.0f) }
        assertEquals(HotwordEar.LOUD_DB, ear.loudThreshold(), 0.001f)
        ear.onLevel(6.0f)
        assertTrue(ear.heardVoice())
    }
}
