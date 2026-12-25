package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The per-step reasoning policy (v0.0.78): the default is NONE (the reasoning field is left out of the request,
 * 2.46 s a call on the phone's server against 5.42 s for low and 8.38 s for minimal); a plainly simple step is NONE
 * and never MINIMAL; a really blocked step goes ONE level up (NONE → LOW) and the next ordinary step drops back.
 */
class StepEffortTest {

    @Test fun anUnknownOrBlankSettingReadsAsMedium() {
        assertEquals(StepEffort.MEDIUM, StepEffort.normalize(null))
        assertEquals(StepEffort.MEDIUM, StepEffort.normalize(""))
        assertEquals(StepEffort.MEDIUM, StepEffort.normalize("nonsense"))
        assertEquals(StepEffort.MAX, StepEffort.normalize(" MAX "))
        assertEquals(StepEffort.NONE, StepEffort.normalize(StepEffort.NONE))
    }

    @Test fun anOrdinaryStepUsesWhatTheUserChose() {
        assertEquals(StepEffort.NONE, StepEffort.of(StepEffort.NONE))
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW))
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.MEDIUM))
    }

    @Test fun theDefaultNoneStaysNoneUntilTheRunIsReallyBlocked() {
        // A long message, a recovery, a plan and risky steps at NONE stay at the user's fastest level.
        assertEquals(StepEffort.NONE, StepEffort.of(StepEffort.NONE, complex = true))
        assertEquals(StepEffort.NONE, StepEffort.of(StepEffort.NONE, recovering = true))
        assertEquals(StepEffort.NONE, StepEffort.of(StepEffort.NONE, planning = true))
        assertEquals(StepEffort.NONE, StepEffort.of(StepEffort.NONE, blocked = false))
        // Really blocked (two failures or two unchanged screens): one level up to LOW, then straight back to NONE.
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.NONE, blocked = true))
        assertEquals(StepEffort.NONE, StepEffort.of(StepEffort.NONE, blocked = false))
        // The check after a risky step is one level up too, never MEDIUM straight from NONE.
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.NONE, risky = true))
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.NONE, risky = true, blocked = true))
    }

    @Test fun theSpeedSettingStaysFastUntilTheRunIsReallyBlocked() {
        // A long message and one still screen are not a reason to leave the user's fastest level.
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, complex = true))
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, recovering = true))
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, planning = true))
        // Two failures or two unchanged screens in a row: one level up (MEDIUM), then back to LOW.
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.LOW, blocked = true))
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, blocked = false))
        // The check after a risky step is one level up too, never the top (v0.0.57).
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.LOW, risky = true))
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.LOW, risky = true, blocked = true))
    }

    @Test fun aSimpleStepIsNoneNeverMinimal() {
        // v0.0.78: `minimal` measured 8.38 s against 2.46 s with no reasoning field — it is never sent again.
        for (setting in listOf(StepEffort.NONE, StepEffort.MEDIUM, StepEffort.HIGH, StepEffort.MAX)) {
            assertEquals(setting, StepEffort.NONE, StepEffort.of(setting, simple = true))
            assertEquals(setting, StepEffort.NONE, StepEffort.of(setting, simple = true, trivial = true))
        }
        // v0.0.94: 추론 강도를 '낮음'으로 고르면 간단한 단계에서도 낮음이 유지된다(gpt-6-luna 탭 정확도 설정).
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, simple = true))
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, simple = true, trivial = true))
        // MINIMAL is never returned for any combination, even a blocked or risky simple step.
        assertFalse(StepEffort.of(StepEffort.MAX, simple = true, blocked = true) == StepEffort.MINIMAL)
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
        // v0.0.52: a step with nothing to decide stays fast even at MAX, so the deeper thinking is spent where
        // there is a decision to make. Since v0.0.78 it is NONE, not MINIMAL.
        assertEquals(StepEffort.NONE, StepEffort.of(StepEffort.MEDIUM, simple = true))
        assertEquals(StepEffort.NONE, StepEffort.of(StepEffort.HIGH, simple = true))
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
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.NONE, risky = true))
        assertEquals(StepEffort.HIGH, StepEffort.of(StepEffort.MEDIUM, risky = true))
        // A level the user chose higher than HIGH keeps it.
        assertEquals(StepEffort.XHIGH, StepEffort.of(StepEffort.XHIGH, risky = true))
    }

    @Test fun oneLevelUpSkipsMinimal() {
        assertEquals(StepEffort.LOW, StepEffort.oneUp(StepEffort.NONE))
        assertEquals(StepEffort.LOW, StepEffort.oneUp(StepEffort.MINIMAL))
        assertEquals(StepEffort.MEDIUM, StepEffort.oneUp(StepEffort.LOW))
        assertEquals(StepEffort.HIGH, StepEffort.oneUp(StepEffort.MEDIUM))
        assertEquals(StepEffort.MAX, StepEffort.oneUp(StepEffort.MAX))
    }

    @Test fun aLevelIsKeptInsideWhatTheProviderTakes() {
        assertEquals(StepEffort.MAX, StepEffort.clamp(StepEffort.MAX, null))
        assertEquals(StepEffort.HIGH, StepEffort.clamp(StepEffort.MAX, "high"))
        assertEquals(StepEffort.HIGH, StepEffort.clamp(StepEffort.XHIGH, "high"))
        assertEquals(StepEffort.LOW, StepEffort.clamp(StepEffort.LOW, "high"))
        assertEquals(StepEffort.NONE, StepEffort.clamp(StepEffort.NONE, "high"))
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
        assertEquals(StepEffort.MEDIUM, CommanderEffort.plan(StepEffort.NONE))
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
