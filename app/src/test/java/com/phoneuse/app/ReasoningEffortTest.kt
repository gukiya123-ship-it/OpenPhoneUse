package com.phoneuse.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The five steps of Settings "추론 강도" and what each sends to a provider. */
class ReasoningEffortTest {
    @Test fun theFiveStepsCarryTheProviderNames() {
        assertEquals(listOf("low", "medium", "high", "xhigh", "max"), ReasoningEffort.entries.map { it.wire })
    }

    @Test fun theOldMiddleStepStillReadsAsTheMiddle() {
        assertEquals(ReasoningEffort.MIDDLE, ReasoningEffort.parse("MEDIUM"))
        assertEquals(ReasoningEffort.HIGH, ReasoningEffort.parse("HIGH"))
    }

    @Test fun aStoredFutureStepReadsBackAndNonsenseFallsToTheDefault() {
        assertEquals(ReasoningEffort.EXTRA_HIGH, ReasoningEffort.parse("EXTRA_HIGH"))
        assertEquals(ReasoningEffort.MAX, ReasoningEffort.parse("MAX"))
        assertNull(ReasoningEffort.parse("NONSENSE"))
        assertNull(ReasoningEffort.parse(null))
        // A fresh install runs the fastest level; StepEffort raises it per step (plan, recovery, money).
        assertEquals(ReasoningEffort.LOW, ReasoningEffort.DEFAULT)
    }
}
