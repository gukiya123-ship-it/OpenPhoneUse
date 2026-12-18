package com.phoneuse.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The six steps of Settings "추론 강도" and what each sends to a provider (v0.0.78: NONE first). */
class ReasoningEffortTest {
    @Test fun theSixStepsCarryTheProviderNames() {
        assertEquals(listOf("none", "low", "medium", "high", "xhigh", "max"), ReasoningEffort.entries.map { it.wire })
    }

    @Test fun theOldMiddleStepStillReadsAsTheMiddle() {
        assertEquals(ReasoningEffort.MIDDLE, ReasoningEffort.parse("MEDIUM"))
        assertEquals(ReasoningEffort.HIGH, ReasoningEffort.parse("HIGH"))
        assertEquals(ReasoningEffort.NONE, ReasoningEffort.parse("NONE"))
    }

    @Test fun aStoredFutureStepReadsBackAndNonsenseFallsToTheDefault() {
        assertEquals(ReasoningEffort.EXTRA_HIGH, ReasoningEffort.parse("EXTRA_HIGH"))
        assertEquals(ReasoningEffort.MAX, ReasoningEffort.parse("MAX"))
        assertNull(ReasoningEffort.parse("NONSENSE"))
        assertNull(ReasoningEffort.parse(null))
        // v0.0.78: a fresh install starts at NONE (the reasoning field left out — 2.46 s a call on muse-ember-1.1
        // against 5.42 s for low and 8.38 s for minimal).
        assertEquals(ReasoningEffort.NONE, ReasoningEffort.DEFAULT)
        assertEquals("none", ReasoningEffort.NONE.wire)
        // And every step keeps its name: the user can still pick the deeper ones.
        assertEquals(6, ReasoningEffort.entries.size)
    }
}
