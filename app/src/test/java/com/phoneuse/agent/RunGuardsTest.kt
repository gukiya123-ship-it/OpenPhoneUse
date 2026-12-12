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
}
