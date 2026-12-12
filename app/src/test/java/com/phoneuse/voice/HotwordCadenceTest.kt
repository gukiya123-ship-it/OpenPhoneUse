package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rhythm of the listening loop: how long it waits between sessions, and how often it looks at a held mic. */
class HotwordCadenceTest {

    @Test
    fun theFirstGapIsShort() {
        assertEquals(HotwordCadence.FIRST_MS, HotwordCadence.quietGap(0, screenOn = true))
        // The screen-on cap stays under a second: the notification says "듣고 있어요" while the mic is closed.
        assertTrue(HotwordCadence.MAX_MS < 1_000L)
        assertEquals(HotwordCadence.FIRST_MS, HotwordCadence.quietGap(0, screenOn = false))
    }

    @Test
    fun everyQuietSessionInARowStretchesTheGapAndThenItStops() {
        val gaps = (0..10).map { HotwordCadence.quietGap(it, screenOn = true) }
        assertEquals(gaps.sorted(), gaps)
        assertEquals(HotwordCadence.MAX_MS, gaps.last())
        // Never longer than the cap, whatever the count.
        assertEquals(HotwordCadence.MAX_MS, HotwordCadence.quietGap(10_000, screenOn = true))
        // A step, not a jump: the second quiet session is not already at the cap.
        assertTrue(gaps[1] < HotwordCadence.MAX_MS)
    }

    @Test
    fun screenOffMayWaitALittleLongerButStillNotLong() {
        val off = HotwordCadence.quietGap(10, screenOn = false)
        val on = HotwordCadence.quietGap(10, screenOn = true)
        assertTrue("$off vs $on", off > on)
        assertEquals(HotwordCadence.MAX_SCREEN_OFF_MS, off)
        // The phone may miss a phrase for at most this long, so it stays a breath rather than a pause.
        assertTrue("$off", off <= 2_000L)
    }

    @Test
    fun aNegativeCountBehavesLikeTheFirstGap() {
        assertEquals(HotwordCadence.FIRST_MS, HotwordCadence.quietGap(-3, screenOn = true))
    }

    @Test
    fun aHeldMicrophoneIsLookedAtLessAndLessOften() {
        assertEquals(HotwordCadence.HOLD_POLL_MS, HotwordCadence.micHoldPoll(0))
        assertEquals(HotwordCadence.HOLD_POLL_MS, HotwordCadence.micHoldPoll(1))
        assertEquals(HotwordCadence.HOLD_POLL_MS * 2, HotwordCadence.micHoldPoll(2))
        assertEquals(HotwordCadence.HOLD_POLL_MAX_MS, HotwordCadence.micHoldPoll(100))
        // A ten-minute call is polled a handful of times a minute, not thirty.
        assertTrue(HotwordCadence.micHoldPoll(4) >= 6_000L)
    }
}
