package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelException
import com.phoneuse.model.ModelTurn
import com.phoneuse.model.ToolSpec
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * The failsafe behind the chosen server, and what counts as a failure it can answer better. v0.0.68: an account with
 * no balance left (OpenLux unfunded answers `403 user quota is not enough`) is that kind of failure — a refused key or
 * bad input is not, and is never sent to another model.
 */
class GeminiFailsafeClientTest {

    private class Fake(private val answer: String?, private val failure: Throwable? = null) : ModelClient {
        var calls = 0
            private set

        override suspend fun next(
            instructions: String,
            input: List<InputItem>,
            tools: List<ToolSpec>,
            onTextDelta: (String) -> Unit,
        ): ModelTurn {
            calls++
            failure?.let { throw it }
            return ModelTurn(answer, emptyList(), null)
        }
    }

    private fun client(primary: Fake, fallback: Fake, failures: AtomicInteger = AtomicInteger(0)) =
        GeminiFailsafeClient(primary, fallback, failures = failures, state = AtomicBoolean(false))

    @Test fun anUnfundedAccountMovesTheRunAndStaysThere() = runTest {
        // OpenLux with an empty balance: 403, `local:insufficient_quota`. No retry there can pay for it, so the second
        // failure in a row moves the run onto the Gemini key and it stays there.
        val primary = Fake(null, ModelException(403, "user quota is not enough", code = "local:insufficient_quota"))
        val fallback = Fake("했어요")
        val failsafe = client(primary, fallback)
        try {
            failsafe.next("i", emptyList(), emptyList())
            fail("the first failure reaches the run")
        } catch (_: ModelException) {
        }
        assertEquals("했어요", failsafe.next("i", emptyList(), emptyList()).text)
        assertTrue(failsafe.switched)
        // The rest of the run does not go back to the empty account.
        assertEquals("했어요", failsafe.next("i", emptyList(), emptyList()).text)
        assertEquals(2, primary.calls)
        assertEquals(2, fallback.calls)
    }

    @Test fun aRefusedKeyOrBadInputIsNotSentToAnotherModel() = runTest {
        // A wrong key is the user's to fix, and a bad argument is this request's: the other lane would refuse too.
        for (failure in listOf(
            ModelException(401, "API key not valid. Please pass a valid API key."),
            ModelException(403, "Forbidden"),
            ModelException(400, "invalid tools: expected an object"),
        )) {
            val primary = Fake(null, failure)
            val fallback = Fake("not this")
            val failsafe = client(primary, fallback)
            try {
                failsafe.next("i", emptyList(), emptyList())
                fail("expected the failure to reach the run: ${failure.message}")
            } catch (e: ModelException) {
                assertEquals(failure.message, e.message)
            }
            assertEquals(0, fallback.calls)
            // Two attempts before the run gives up, and still no switch.
            assertTrue(!failsafe.switched)
        }
    }

    @Test fun aServerThatIsDownMovesOverAfterTwoFailures() = runTest {
        val primary = Fake(null, ModelException(503, "overloaded"))
        val fallback = Fake("했어요")
        val failsafe = client(primary, fallback)
        try {
            failsafe.next("i", emptyList(), emptyList())
            fail("the first failure reaches the run")
        } catch (_: ModelException) {
        }
        assertEquals("했어요", failsafe.next("i", emptyList(), emptyList()).text)
        assertTrue(failsafe.switched)
    }
}
