package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun theLadderIsRaisedOneStepAndStopsAtHigh() {
        assertEquals("medium", EffortPolicy.raise("low"))
        assertEquals("high", EffortPolicy.raise("medium"))
        assertEquals("high", EffortPolicy.raise("high"))
    }
}
