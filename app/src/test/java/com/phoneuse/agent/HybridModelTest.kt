package com.phoneuse.agent

import com.phoneuse.app.AuthMode
import com.phoneuse.app.HybridModel
import com.phoneuse.app.ModelBackend
import com.phoneuse.app.ModelProviders
import com.phoneuse.model.ChatCompletionsClient
import com.phoneuse.model.ModelOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which model answers a step (v0.0.58): the one the user chose, every step, with the CheaperInference failsafe behind
 * it. The free `gemini-3.5-flash-lite` lane that v0.0.56 put in front of the mechanical-looking steps is gone — on an
 * ordinary app screen it took almost every step, which the user saw as the assistant getting stupid.
 */
class HybridModelTest {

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

    @Test fun everyStepIsJudgedByTheChosenModelAndOnlyTheFailsafeWrapsIt() {
        val lane = laneWith(failsafe = KEY)
        // An obvious step (MINIMAL) used to go to gemini-3.5-flash-lite first; it now reaches the chosen server, with
        // the Gemini key behind it only as the failsafe.
        val simple = lane.client(ModelOptions(model = "muse-ember-1.1", fast = false, effort = StepEffort.MINIMAL))
        assertTrue("simple step: ${simple.javaClass.simpleName}", simple is GeminiFailsafeClient)
        val judging = lane.client(ModelOptions(model = "muse-ember-1.1", fast = false, effort = StepEffort.MAX))
        assertTrue("judging step: ${judging.javaClass.simpleName}", judging is GeminiFailsafeClient)
        // Same wrapper for both: the effort no longer picks a different model.
        assertEquals(simple.javaClass, judging.javaClass)
    }

    @Test fun theEmergencyBackupAsksGeminiForItsOwnModelNotTheChosenOne() {
        // v0.0.59 handed the failsafe the run's own options, so a run on CheaperInference's `muse-ember-1.1` sent that
        // id to Google and the backup died too: "models/muse-ember-1.1 is not found for API version v1main, or is not
        // supported for generateContent". The spare lane always asks for Gemini's own default (v0.0.60).
        val client = laneWith(failsafe = KEY).client(
            ModelOptions(model = "muse-ember-1.1", fast = false, effort = StepEffort.MINIMAL),
        ) as GeminiFailsafeClient
        val backup = client.fallback as ChatCompletionsClient
        assertEquals(ModelProviders.GEMINI_DEFAULT, backup.model)
        assertEquals("gemini-3-flash-preview", backup.model)
    }

    @Test fun aRunWithoutAFailsafeKeyUsesTheChosenServerAlone() {
        val client = laneWith(failsafe = "").client(
            ModelOptions(model = "muse-ember-1.1", fast = false, effort = StepEffort.MINIMAL),
        )
        assertTrue("${client.javaClass.simpleName}", client is ChatCompletionsClient)
    }

    @Test fun theChosenProviderBeingGeminiNeedsNoFailsafe() {
        val lane = HybridModel.lane(
            ModelBackend.Chat(AuthMode.GEMINI, ChatCompletionsClient.Endpoint("https://example.invalid/v1/", "check"), "g_key"),
            okhttp3.OkHttpClient(),
            failsafe = KEY,
        )
        val client = lane.client(ModelOptions(model = "gemini-3.1-pro", fast = false, effort = StepEffort.LOW))
        assertTrue("${client.javaClass.simpleName}", client is ChatCompletionsClient)
    }

    private fun laneWith(failsafe: String): HybridModel.Lane = HybridModel.lane(
        ModelBackend.Chat(
            AuthMode.COMPATIBLE,
            ChatCompletionsClient.Endpoint("https://api.cheaperinference.com/v1/", "check"),
            "ci_key",
        ),
        okhttp3.OkHttpClient(),
        failsafe = failsafe,
    )

    private companion object {
        const val KEY = "AQ.Ab8RN6KvP1abcDEFghiJKLmnoPQRstuVWXyz0123456789ABCDE"
    }
}
