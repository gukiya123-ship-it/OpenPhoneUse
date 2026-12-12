package com.phoneuse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The dock's breathing dot and glow. They were infinite Compose animations (a new value every frame, sixty times a
 * second, of a full-screen border layer); the same curve stepped a few times a second looks the same and costs ~8×
 * less of the frame the app underneath needs.
 */
class PulseTest {

    @Test fun thePulseGoesFromDimToBrightAndBackOverItsPeriod() {
        assertEquals(Pulse.MIN, Pulse.alpha(0), 0.001f)
        assertEquals(0.75f, Pulse.alpha(Pulse.PERIOD_MS / 4), 0.001f)
        assertEquals(Pulse.MAX, Pulse.alpha(Pulse.PERIOD_MS / 2), 0.001f)
        assertEquals(Pulse.MIN, Pulse.alpha(Pulse.PERIOD_MS), 0.001f)
        // And it repeats.
        assertEquals(Pulse.alpha(Pulse.STEP_MS), Pulse.alpha(Pulse.PERIOD_MS + Pulse.STEP_MS), 0.001f)
    }

    @Test fun itStaysWithinItsRange() {
        for (t in 0L..3 * Pulse.PERIOD_MS step 37) {
            val a = Pulse.alpha(t)
            assertTrue("alpha at $t was $a", a in Pulse.MIN..Pulse.MAX)
        }
    }

    @Test fun aFewStepsASecondIsAllTheLookNeeds() {
        // Eight steps a second: what is drawn between them is a pulse of under 2 s that nobody can tell apart.
        assertTrue(Pulse.STEP_MS >= 100L)
        assertTrue(Pulse.STEP_MS * 4 < Pulse.PERIOD_MS)
    }
}
