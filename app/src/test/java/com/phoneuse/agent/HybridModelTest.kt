package com.phoneuse.agent

import com.phoneuse.app.HybridModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which steps the free fast lane may take: only the ones with nothing to decide. */
class HybridModelTest {

    @Test fun onlyTheObviousStepsGoToTheFastLane() {
        assertTrue(HybridModel.simpleStep(StepEffort.MINIMAL))
        assertTrue(HybridModel.simpleStep(StepEffort.NONE))
        assertTrue(HybridModel.simpleStep(" MINIMAL "))
    }

    @Test fun everyJudgementStepStaysWithTheChosenModel() {
        for (level in listOf(
            StepEffort.LOW, StepEffort.MEDIUM, StepEffort.HIGH, StepEffort.XHIGH, StepEffort.MAX,
            "", null, "nonsense",
        )) {
            assertFalse("$level", HybridModel.simpleStep(level))
        }
    }

    @Test fun theFastModelIsTheSameOneAsBefore() {
        assertEquals("gemini-3.5-flash-lite", HybridModel.DIRECT_MODEL)
    }

    @Test fun aKeyIsTakenFromTheLiveFieldFirst() {
        assertEquals("live", HybridModel.key("live", "provider"))
        assertEquals("provider", HybridModel.key("", "provider"))
        assertEquals("provider", HybridModel.key(null, "provider"))
        assertEquals("", HybridModel.key("  ", " "))
    }

    @Test fun theStepLevelDecidesTheLaneNotTheSetting() {
        // The two facts are read together: an obvious step is MINIMAL/NONE, and only those reach the fast lane.
        for (setting in listOf(StepEffort.LOW, StepEffort.MEDIUM, StepEffort.HIGH, StepEffort.MAX)) {
            val obvious = StepEffort.of(setting, simple = true)
            assertTrue("$setting -> $obvious", HybridModel.simpleStep(obvious))
            // A recovery or a risky step never lands in the fast lane, whatever the setting.
            assertFalse(HybridModel.simpleStep(StepEffort.of(setting, recovering = true)))
            assertFalse(HybridModel.simpleStep(StepEffort.of(setting, risky = true)))
            assertFalse(HybridModel.simpleStep(StepEffort.of(setting, complex = true)))
        }
    }
}
