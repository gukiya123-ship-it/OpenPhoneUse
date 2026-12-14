package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The per-step reasoning policy: an ordinary step runs at the user's own level (LOW stays LOW through a long message or
 * one still screen), a real block raises it one level, recovery and a planned start at MEDIUM, and the step after a
 * payment at HIGH (v0.0.57: the spikes to HIGH/MAX on every recovery and every risky step were the delay the user felt),
 * all kept inside what the provider takes. */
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

    @Test fun theSpeedSettingStaysFastUntilTheRunIsReallyBlocked() {
        // A long message and one still screen are not a reason to leave the user's fastest level.
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, complex = true))
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, recovering = true))
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, planning = true))
        // A plainly simple step goes below LOW now: the fastest thought, or none at all for a scroll.
        assertEquals(StepEffort.MINIMAL, StepEffort.of(StepEffort.LOW, simple = true))
        assertEquals(StepEffort.NONE, StepEffort.of(StepEffort.LOW, simple = true, trivial = true))
        // Two failures or two unchanged screens in a row: one level up (MEDIUM), then back to LOW.
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.LOW, blocked = true))
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, blocked = false))
        // The check after a risky step is one level up too, never the top (v0.0.57).
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.LOW, risky = true))
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.LOW, risky = true, blocked = true))
    }

    @Test fun blockedMeansTwoInARowEitherWay() {
        assertTrue(StepEffort.blocked(StepEffort.BLOCKED_FAILURES, 0))
        assertTrue(StepEffort.blocked(0, StepEffort.BLOCKED_UNCHANGED))
        assertFalse(StepEffort.blocked(1, 1))
        assertFalse(StepEffort.blocked(0, 0))
    }

    @Test fun recoveryAndAPlannedStartStayAtMedium() {
        // v0.0.57: MEDIUM is enough for a recovery, a planned start and a long request; it was HIGH before, which
        // made one ordinary step cost like a plan.
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.MEDIUM, recovering = true))
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.MEDIUM, planning = true))
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.MEDIUM, complex = true))
        // Only a real block goes above the setting.
        assertEquals(StepEffort.HIGH, StepEffort.of(StepEffort.MEDIUM, blocked = true))
    }

    @Test fun anObviousStepKeepsTheFastLaneAtEverySetting() {
        // v0.0.52: a step with nothing to decide (a scroll, a tap on a plain list) stays fast even at MAX, so the
        // deeper thinking is spent where there is a decision to make.
        assertEquals(StepEffort.MINIMAL, StepEffort.of(StepEffort.MEDIUM, simple = true))
        assertEquals(StepEffort.MINIMAL, StepEffort.of(StepEffort.HIGH, simple = true))
        assertEquals(StepEffort.NONE, StepEffort.of(StepEffort.MAX, simple = true, trivial = true))
        assertEquals(StepEffort.MAX, StepEffort.of(StepEffort.MAX, complex = true))
        // A block raises a lower level to HIGH and never lowers a higher one.
        assertEquals(StepEffort.HIGH, StepEffort.of(StepEffort.HIGH, blocked = true))
        assertEquals(StepEffort.MAX, StepEffort.of(StepEffort.MAX, blocked = true))
    }

    @Test fun theSettingAboveHighIsKept() {
        assertEquals(StepEffort.XHIGH, StepEffort.of(StepEffort.XHIGH))
        assertEquals(StepEffort.MAX, StepEffort.of(StepEffort.MAX))
    }

    @Test fun theStepAfterAPaymentThinksHarderNotHardest() {
        assertEquals(StepEffort.HIGH, StepEffort.of(StepEffort.MEDIUM, risky = true))
        // A level the user chose higher than HIGH keeps it.
        assertEquals(StepEffort.XHIGH, StepEffort.of(StepEffort.XHIGH, risky = true))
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

    @Test fun theCommanderPlansAtItsOwnLevelAndUnsticksOneLevelAbove() {
        // v0.0.57: the commander plans and checks at MEDIUM unless the user chose higher (MAX before).
        assertEquals(StepEffort.MEDIUM, CommanderEffort.plan(null))
        assertEquals(StepEffort.HIGH, CommanderEffort.plan(StepEffort.HIGH))
        assertEquals(StepEffort.MAX, CommanderEffort.plan(StepEffort.MAX))
        // A level that is not offered reads as the default, MEDIUM.
        assertEquals(StepEffort.MEDIUM, CommanderEffort.plan(StepEffort.LOW))
        // Unsticking and a re-plan are one level up, HIGH, not the top of the ladder.
        assertEquals(StepEffort.HIGH, CommanderEffort.escalate(StepEffort.MEDIUM))
        assertEquals(StepEffort.HIGH, CommanderEffort.escalate(StepEffort.HIGH))
        assertEquals(StepEffort.XHIGH, CommanderEffort.escalate(StepEffort.XHIGH))
        assertEquals(StepEffort.MAX, CommanderEffort.escalate(StepEffort.MAX))
        assertEquals(StepEffort.HIGH, CommanderEffort.replan(StepEffort.HIGH))
        assertEquals(StepEffort.HIGH, CommanderEffort.replan(null))
    }
}
