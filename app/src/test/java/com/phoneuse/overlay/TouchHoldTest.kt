package com.phoneuse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The user's hand on the phone while the agent works: the run waits under the finger, and goes on by itself after
 * the hand leaves — unless the user pressed Pause, which is theirs to keep.
 */
class TouchHoldTest {

    @Test fun aFingerHoldsTheRunAndLettingGoResumesAfterTheGrace() {
        val hold = TouchHold(graceMs = 1_200)
        assertFalse(hold.holding)
        assertTrue(hold.down(now = 0))
        assertTrue(hold.holding)
        // A second finger (or a caret on top of the touch) does not ask the run to hold a second time.
        assertFalse(hold.down(now = 100))
        assertEquals(1_200L, hold.up(now = 0))
        assertFalse(hold.holding)
        // Just before the grace the run is still held; at the grace it goes on.
        assertFalse(hold.due(now = 1_199))
        assertTrue(hold.due(now = 1_200))
        // The timer fires once.
        assertFalse(hold.due(now = 2_000))
    }

    @Test fun aTouchInsideTheGraceCancelsTheResume() {
        val hold = TouchHold(graceMs = 1_200)
        hold.down(0)
        hold.up(1_000)
        // The second tap comes before the resume: the agent must not act between the two touches.
        assertTrue(hold.down(1_100))
        assertFalse(hold.due(1_200))
        assertEquals(2_300L, hold.up(1_100))
        assertTrue(hold.due(2_300))
    }

    @Test fun aReleaseWithoutADownDoesNothing() {
        val hold = TouchHold()
        assertNull(hold.up(now = 5))
        assertFalse(hold.due(now = 10_000))
        assertFalse(hold.holding)
    }

    @Test fun theHoldIsForgottenWhenTheRunEndsUnderIt() {
        val hold = TouchHold(graceMs = 1_200)
        hold.down(0)
        hold.cancel()
        assertFalse(hold.holding)
        assertEquals(null, hold.pendingAt)
        assertNull(hold.up(10))
        assertFalse(hold.due(5_000))
    }

    @Test fun theGraceIsLongEnoughForASecondTapAndShortEnoughNotToLeaveTheTaskWaiting() {
        assertTrue(TouchHold.GRACE_MS in 1_000L..1_500L)
    }
}
