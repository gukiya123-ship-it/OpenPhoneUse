package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/** The per-step reasoning policy: a fast worker never runs below MEDIUM, recovery and a planned start at HIGH, and the
 * step after a payment at MAX, all kept inside what the provider takes. */
class StepEffortTest {

    @Test fun anUnknownOrBlankSettingReadsAsMedium() {
        assertEquals(StepEffort.MEDIUM, StepEffort.normalize(null))
        assertEquals(StepEffort.MEDIUM, StepEffort.normalize(""))
        assertEquals(StepEffort.MEDIUM, StepEffort.normalize("nonsense"))
        assertEquals(StepEffort.MAX, StepEffort.normalize(" MAX "))
    }

    @Test fun anOrdinaryStepUsesWhatTheUserChose() {
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW))
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.MEDIUM))
    }

    @Test fun theSpeedSettingIsStillRaisedWhereAStepNeedsIt() {
        assertEquals(StepEffort.HIGH, StepEffort.of(StepEffort.LOW, recovering = true))
        assertEquals(StepEffort.MAX, StepEffort.of(StepEffort.LOW, risky = true))
    }

    @Test fun recoveryAndAPlannedStartThinkHarder() {
        assertEquals(StepEffort.HIGH, StepEffort.of(StepEffort.MEDIUM, recovering = true))
        assertEquals(StepEffort.HIGH, StepEffort.of(StepEffort.MEDIUM, planning = true))
        assertEquals(StepEffort.HIGH, StepEffort.of(StepEffort.MEDIUM, complex = true))
    }

    @Test fun theSettingAboveHighIsKept() {
        assertEquals(StepEffort.XHIGH, StepEffort.of(StepEffort.XHIGH))
        assertEquals(StepEffort.MAX, StepEffort.of(StepEffort.MAX))
    }

    @Test fun theStepAfterAPaymentThinksHardest() {
        assertEquals(StepEffort.MAX, StepEffort.of(StepEffort.MEDIUM, risky = true))
        assertEquals(StepEffort.MAX, StepEffort.of(StepEffort.XHIGH, risky = true))
    }

    @Test fun aLevelIsKeptInsideWhatTheProviderTakes() {
        assertEquals(StepEffort.MAX, StepEffort.clamp(StepEffort.MAX, null))
        assertEquals(StepEffort.HIGH, StepEffort.clamp(StepEffort.MAX, "high"))
        assertEquals(StepEffort.HIGH, StepEffort.clamp(StepEffort.XHIGH, "high"))
        assertEquals(StepEffort.LOW, StepEffort.clamp(StepEffort.LOW, "high"))
    }

    @Test fun theHigherOfTwoLevelsWins() {
        assertEquals(StepEffort.XHIGH, StepEffort.atLeast(StepEffort.MEDIUM, StepEffort.XHIGH))
        assertEquals(StepEffort.MAX, StepEffort.atLeast(StepEffort.MAX, StepEffort.HIGH))
    }

    @Test fun theCommanderRunsPlanAtHighAndUnstickOneLevelAbove() {
        assertEquals(StepEffort.HIGH, CommanderEffort.plan(null))
        assertEquals(StepEffort.MAX, CommanderEffort.plan(StepEffort.MAX))
        // A commander setting below HIGH is not offered: HIGH is its floor.
        assertEquals(StepEffort.HIGH, CommanderEffort.plan(StepEffort.LOW))
        assertEquals(StepEffort.XHIGH, CommanderEffort.escalate(StepEffort.HIGH))
        assertEquals(StepEffort.XHIGH, CommanderEffort.escalate(StepEffort.XHIGH))
        assertEquals(StepEffort.MAX, CommanderEffort.replan(StepEffort.HIGH))
    }
}
