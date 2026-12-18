package com.phoneuse.agent

import com.phoneuse.model.ModelException
import com.phoneuse.model.ModelFailure
import com.phoneuse.app.NetworkGate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two guards that keep a run from wasting its steps: a call repeated past its third try, and a lost connection
 * that should pause the run rather than end it.
 */
class RunGuardsTest {
    @Test fun aFourthIdenticalActionIsRefusedButScrollingIsNot() {
        assertFalse(RepeatGuard.blocked("tap", 3))
        assertTrue(RepeatGuard.blocked("tap", 4))
        assertTrue(RepeatGuard.blocked("type_text", 9))
        for (n in 2..20) assertFalse(n.toString(), RepeatGuard.blocked("scroll", n))
        assertFalse(RepeatGuard.blocked("wait_for", 15))
    }

    @Test fun theRefusalSaysWhatHappenedAndWhatToDoInstead() {
        val text = RepeatGuard.refusal("tap", 4)
        assertTrue(text.startsWith("STOPPED"))
        assertTrue(text.contains("3번"))
        assertTrue(text.contains("get_screen"))
        assertTrue(text.contains("ask_user"))
    }

    @Test fun onlyRemoteReadsRunBesideTheAction() {
        assertTrue(ParallelCalls.safe("web_search"))
        assertTrue(ParallelCalls.safe("web_read"))
        assertTrue(ParallelCalls.safe("mcp__notion__search"))
        assertTrue(ParallelCalls.safe("gmail_list"))
        assertTrue(ParallelCalls.safe("pc_aside"))
        for (screen in listOf("tap", "type_text", "scroll", "open_app", "get_screen", "batch", "finish", "delegate")) {
            assertFalse(screen, ParallelCalls.safe(screen))
        }
    }

    @Test fun anOnlinePhoneNeverWaits() = runBlocking {
        NetworkGate.reset()
        var waited = 0
        val started = System.currentTimeMillis()
        // A gate that says "online" must return at once, not sleep out the timeout.
        assertTrue(NetworkGate.awaitOnline(5_000))
        assertEquals(0, waited)
        assertTrue(System.currentTimeMillis() - started < 1_000)
    }

    @Test fun aConnectionThatIsGoneIsWaitedForThenGivenUpOn() = runBlocking {
        var online = false
        NetworkGate.setSource { online }
        try {
            assertFalse(NetworkGate.awaitOnline(300))
        } finally {
            NetworkGate.reset()
        }
    }

    @Test fun aLostConnectionIsNotCountedAsAFailedModelCall() {
        // The retry table itself: no status is a connection error; a retry is allowed, a refusal is not.
        val dropped = ModelException(null, "timeout", failure = ModelFailure.NETWORK)
        val refused = ModelException(401, "bad key", retryable = false)
        assertTrue(ModelRetry.shouldRetry(dropped, 0))
        assertFalse(ModelRetry.shouldRetry(refused, 0))
        assertEquals(2, ModelRetry.NETWORK_RESUMES)
    }

    @Test fun aStreamThatBrokeIsResentOnceAndWithoutABackoff() {
        // v0.0.55 made this three retries with 1 s, 2 s, 4 s of backoff and three whole prompt re-uploads: a server
        // that kept dropping long answers made every step crawl ("속도도 개구려지고", v0.0.56).
        val broke = ModelException(null, "stream ended early", afterOutput = true, failure = ModelFailure.STREAM_ENDED)
        assertEquals(1, ModelRetry.STREAM_RETRIES)
        assertTrue("the one re-send is allowed", ModelRetry.shouldRetry(broke, 0))
        assertFalse("and only that one", ModelRetry.shouldRetry(broke, 1))
        assertTrue("no backoff: ${ModelRetry.delayMs(broke, 0)}", ModelRetry.delayMs(broke, 0) <= ModelRetry.STREAM_RETRY_MS)
        // A server that asked for a wait still gets it.
        val asked = ModelException(null, "slow down", retryAfterMs = 3_000, afterOutput = true)
        assertEquals(3_000L, ModelRetry.delayMs(asked, 0))
        // A first-attempt connection error keeps its ordinary retries and backoff.
        val never = ModelException(null, "connect", failure = ModelFailure.NETWORK)
        assertTrue(ModelRetry.shouldRetry(never, ModelRetry.NETWORK_RETRIES - 1))
        assertFalse(ModelRetry.shouldRetry(never, ModelRetry.NETWORK_RETRIES))
        assertTrue(ModelRetry.delayMs(never, 0) >= ModelRetry.BASE_MS)
    }

    @Test fun aTtftTimeoutIsNotRetriedInsideModelRetry() {
        // v0.0.78: the loop resumes a timeout once itself (MAX_TIMEOUT_RESUMES = 1); multiplying it 2 + 10 times
        // here would hold the screen for minutes on a dead server.
        val timedOut = ModelException(null, "The model did not start answering in time", failure = ModelFailure.TIMEOUT)
        assertFalse(ModelRetry.shouldRetry(timedOut, 0))
        assertTrue(ModelRetry.shouldRetry(ModelException(null, "connect", failure = ModelFailure.NETWORK), 0))
        assertTrue(
            ModelRetry.message(timedOut),
            ModelRetry.message(timedOut).contains("제때 답을 시작하지"),
        )
    }
}
