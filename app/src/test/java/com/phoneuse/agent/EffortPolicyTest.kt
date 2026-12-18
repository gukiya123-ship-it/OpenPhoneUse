package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a run spends more thinking: repeated failures, a screen that stopped changing, a riskier step. */
class EffortPolicyTest {
    @Test fun anOrdinaryStepKeepsTheChosenEffort() {
        assertFalse(EffortPolicy.escalate(consecutiveFailures = 0, unchangedSteps = 0, riskyStep = false))
        assertFalse(EffortPolicy.escalate(consecutiveFailures = 1, unchangedSteps = 2, riskyStep = false))
    }

    @Test fun twoFailuresOrThreeStillScreensEscalate() {
        assertTrue(EffortPolicy.escalate(consecutiveFailures = 2, unchangedSteps = 0, riskyStep = false))
        assertTrue(EffortPolicy.escalate(consecutiveFailures = 0, unchangedSteps = 3, riskyStep = false))
    }

    @Test fun aRiskyStepIsWorthThinkingAboutRightAway() {
        assertTrue(EffortPolicy.escalate(consecutiveFailures = 0, unchangedSteps = 0, riskyStep = true))
    }

    @Test fun theLadderIsRaisedOneStepAndStopsAtMax() {
        // v0.0.78: raising none goes to low, never to minimal (8.38 s against 2.46 s for none on muse-ember-1.1).
        assertEquals("low", EffortPolicy.raise("none"))
        assertEquals("low", EffortPolicy.raise("minimal"))
        assertEquals("medium", EffortPolicy.raise("low"))
        assertEquals("high", EffortPolicy.raise("medium"))
        assertEquals("xhigh", EffortPolicy.raise("high"))
        assertEquals("max", EffortPolicy.raise("xhigh"))
        assertEquals("max", EffortPolicy.raise("max"))
    }

    @Test fun theOlderMiddleNameStillClimbsFromTheMiddle() {
        assertEquals("high", EffortPolicy.raise("middle"))
        assertEquals("medium", EffortPolicy.raise("something else"))
    }

    @Test fun aRefusedStepComesDownOneAtATime() {
        assertEquals("xhigh", EffortPolicy.down("max"))
        assertEquals("high", EffortPolicy.down("xhigh"))
        assertEquals("medium", EffortPolicy.down("high"))
        assertEquals("low", EffortPolicy.down("medium"))
        // The app's two fast steps sit below low; past them the backend takes no effort at all.
        assertNull(EffortPolicy.down("low"))
        assertNull(EffortPolicy.down("minimal"))
        assertNull(EffortPolicy.down("not a step"))
    }

    @Test fun aBackendCapHoldsTheStepItTook() {
        assertEquals("high", EffortPolicy.atMost("max", "high"))
        assertEquals("high", EffortPolicy.atMost("xhigh", "high"))
        assertEquals("high", EffortPolicy.atMost("high", "high"))
        assertEquals("low", EffortPolicy.atMost("low", "high"))
        // A value the backend named itself is left alone.
        assertEquals("minimal", EffortPolicy.atMost("minimal", "high"))
    }
}
