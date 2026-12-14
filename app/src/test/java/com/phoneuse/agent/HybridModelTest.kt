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

    @Test fun aRotationFieldGivesOneCleanKeyAndNeverTheWholeList() {
        // v0.0.56: the Live field may hold several keys, one per line. v0.0.55 passed the field whole into the
        // failsafe's `Authorization: Bearer`, so the second key rode along as a 0x0a the server refused.
        val field = "$KEY\nAIzaSySecondKeySecondKeySecondKeySecond"
        assertEquals(KEY, HybridModel.key(field, null))
        assertEquals(KEY, HybridModel.key("$KEY\n", "provider"))
    }

    @Test fun theFastLaneIsStillInFrontWhenTheFailsafeIsSet() {
        // v0.0.55 returned the failsafe client before the fast-lane branch, so every step of a run with a Gemini key
        // went to the chosen server: a simple click took seconds instead of half a second ("속도도 개구려지고").
        // v0.0.56 wraps the chosen lane only, so a simple step still goes to gemini-3.5-flash-lite first and falls
        // back to the failsafe-wrapped chosen server, and only a step that has to judge starts on the chosen server.
        val lane = HybridModel.lane(
            com.phoneuse.app.ModelBackend.Chat(
                com.phoneuse.app.AuthMode.COMPATIBLE,
                com.phoneuse.model.ChatCompletionsClient.Endpoint("https://api.cheaperinference.com/v1/", "check"),
                "ci_key",
            ),
            okhttp3.OkHttpClient(),
            intercept = KEY,
            failsafe = KEY,
        )
        val simple = lane.client(
            com.phoneuse.model.ModelOptions(model = "muse-ember-1.1", fast = false, effort = StepEffort.MINIMAL),
        )
        assertTrue("simple step: ${simple.javaClass.simpleName}", simple is FallbackModelClient)
        val judging = lane.client(
            com.phoneuse.model.ModelOptions(model = "muse-ember-1.1", fast = false, effort = StepEffort.MAX),
        )
        assertTrue("judging step: ${judging.javaClass.simpleName}", judging is GeminiFailsafeClient)
    }

    @Test fun aRunWithoutAKeyHasNoFastLaneButKeepsItsFailsafe() {
        val lane = HybridModel.lane(
            com.phoneuse.app.ModelBackend.Chat(
                com.phoneuse.app.AuthMode.COMPATIBLE,
                com.phoneuse.model.ChatCompletionsClient.Endpoint("https://api.cheaperinference.com/v1/", "check"),
                "ci_key",
            ),
            okhttp3.OkHttpClient(),
            intercept = "",
            failsafe = "",
        )
        val client = lane.client(
            com.phoneuse.model.ModelOptions(model = "muse-ember-1.1", fast = false, effort = StepEffort.MINIMAL),
        )
        // No Gemini key: the chosen server alone, with no wrapper in between.
        assertTrue("${client.javaClass.simpleName}", client is com.phoneuse.model.ChatCompletionsClient)
        assertFalse(lane.direct)
    }

    private companion object {
        const val KEY = "AQ.Ab8RN6KvP1abcDEFghiJKLmnoPQRstuVWXyz0123456789ABCDE"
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
