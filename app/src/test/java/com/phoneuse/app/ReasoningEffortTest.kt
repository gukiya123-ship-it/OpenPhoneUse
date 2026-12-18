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
        // v0.0.77, the owner's "속도 성능 최상급으로 올려놔": a fresh install starts on low, not max — the deepest
        // step made every step wait 5-15 seconds on a reasoning model.
        assertEquals(ReasoningEffort.LOW, ReasoningEffort.DEFAULT)
        // And every step keeps its name: the user can still pick the deeper ones.
        assertEquals(5, ReasoningEffort.entries.size)
    }
}
