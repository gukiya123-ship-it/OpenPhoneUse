package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/** The per-step reasoning budget: ordinary steps are cheap, the steps that have to think keep the setting. */
class StepEffortTest {
    @Test fun anOrdinaryStepUsesTheCheapEffort() {
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.MEDIUM))
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.MEDIUM, planning = false))
    }

    @Test fun theFirstStepPlansAtTheSetting() {
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.MEDIUM, planning = true))
    }

    @Test fun aStepAfterOneThatWentWrongGetsTheFullerBudget() {
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.MEDIUM, recovering = true))
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.MEDIUM, complex = true))
    }

    @Test fun aHighSettingIsKeptOnEveryStep() {
        assertEquals(StepEffort.HIGH, StepEffort.of(StepEffort.HIGH))
        assertEquals(StepEffort.HIGH, StepEffort.of(StepEffort.HIGH, planning = true))
    }

    @Test fun aLowSettingIsNeverRaised() {
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, planning = true, recovering = true, complex = true))
    }

    @Test fun anUnknownSettingBehavesLikeMedium() {
        assertEquals(StepEffort.LOW, StepEffort.of(""))
        assertEquals(StepEffort.MEDIUM, StepEffort.of("MEDIUM", planning = true))
    }
}
