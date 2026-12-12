package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelException
import com.phoneuse.model.ModelTurn
import com.phoneuse.model.ToolSpec
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The direct Gemini lane in front of the chosen provider: it must never make a run fail that the provider would have
 * finished, and it must never say the same words twice.
 */
class FallbackModelClientTest {

    private class Fake(private val answer: String?, private val failure: Throwable? = null, private val stream: String? = null) : ModelClient {
        var calls = 0
            private set
        override suspend fun next(
            instructions: String,
            input: List<InputItem>,
            tools: List<ToolSpec>,
            onTextDelta: (String) -> Unit,
        ): ModelTurn {
            calls++
            stream?.let { onTextDelta(it) }
            failure?.let { throw it }
            return ModelTurn(answer, emptyList(), null)
        }
    }

    private suspend fun client(primary: Fake, fallback: Fake, state: AtomicBoolean = AtomicBoolean(false)): ModelTurn =
        FallbackModelClient(primary, fallback, state).next("instructions", emptyList(), emptyList())

    @Test fun aRateLimitedDirectLaneHandsTheStepToTheProvider() = runTest {
        val direct = Fake(answer = null, failure = ModelException(429, "Resource has been exhausted (quota)."))
        val provider = Fake(answer = "done")
        val turn = client(direct, provider)
        assertEquals("done", turn.text)
        assertEquals(1, direct.calls)
        assertEquals(1, provider.calls)
    }

    @Test fun aBrokenConnectionOrABadKeyAlsoFallsBack() = runTest {
        assertEquals("done", client(Fake(null, IOException("connection reset")), Fake("done")).text)
        assertEquals("done", client(Fake(null, ModelException(403, "API key not valid")), Fake("done")).text)
        assertEquals("done", client(Fake(null, ModelException(503, "overloaded")), Fake("done")).text)
    }

    @Test fun theSwitchLastsForTheWholeRun() = runTest {
        val state = AtomicBoolean(false)
        val direct = Fake(answer = null, failure = ModelException(429, "rate limited"))
        val provider = Fake(answer = "done")
        val first = FallbackModelClient(direct, provider, state)
        first.next("i", emptyList(), emptyList())
        assertTrue(first.switched)
        // The next level's client of the same run goes straight to the provider, without a failed call first.
        val second = FallbackModelClient(direct, provider, state)
        second.next("i", emptyList(), emptyList())
        assertEquals(1, direct.calls)
        assertEquals(2, provider.calls)
    }

    @Test fun anAnswerAlreadyStreamedIsNeverSentAgain() = runTest {
        // Gemini answered a few characters and the stream then broke: the fallback must not repeat them.
        val direct = Fake(answer = null, failure = IOException("stream ended"), stream = "쿠팡에서 ")
        val provider = Fake(answer = "쿠팡에서 찾아볼게요")
        var thrown: Throwable? = null
        try {
            client(direct, provider)
        } catch (e: Throwable) {
            thrown = e
        }
        assertTrue(thrown is IOException)
        assertEquals(0, provider.calls)
    }

    @Test fun aContextOverflowGoesUpSoTheRunShortensItsOwnInput() = runTest {
        val direct = Fake(null, ModelException(400, "This model's maximum context length is 1048576 tokens", code = "context_length_exceeded"))
        val provider = Fake("done")
        var thrown: Throwable? = null
        try {
            client(direct, provider)
        } catch (e: Throwable) {
            thrown = e
        }
        assertTrue(thrown is ModelException)
        assertEquals(0, provider.calls)
    }

    @Test fun aDirectAnswerIsUsedAsItIs() = runTest {
        val direct = Fake("바로 답")
        val provider = Fake("provider answer")
        assertEquals("바로 답", client(direct, provider).text)
        assertEquals(0, provider.calls)
    }

    @Test fun withoutADirectLaneTheProviderIsTheOnlyOne() = runTest {
        // HybridModel.lane with no key hands out the provider's own client: nothing is wrapped and nothing is tried.
        val provider = Fake("provider answer")
        val turn = FallbackModelClient(provider, provider, AtomicBoolean(false)).next("i", emptyList(), emptyList())
        assertEquals("provider answer", turn.text)
        assertFalse(provider.calls == 0)
    }
}
