package com.phoneuse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.78: a streaming model call whose server accepted the connection and sent nothing used to sit on the shared
 * OkHttp client's 120 s read / 180 s call timeout — the "screen keeps freezing" wait. The TTFT limit is set per
 * effort from the measured answers (2.46 s none, 5.42 s low, 8.38 s minimal on muse-ember-1.1).
 */
class ModelTimeoutsTest {
    @Test fun theFirstTokenLimitFollowsTheEffort() {
        assertEquals(ModelTimeouts.NONE_MS, ModelTimeouts.ttftMs("none"))
        assertEquals(ModelTimeouts.NONE_MS, ModelTimeouts.ttftMs(null))
        assertEquals(ModelTimeouts.NONE_MS, ModelTimeouts.ttftMs(""))
        assertEquals(ModelTimeouts.LOW_MS, ModelTimeouts.ttftMs("low"))
        assertEquals(ModelTimeouts.LOW_MS, ModelTimeouts.ttftMs("minimal"))
        assertEquals(ModelTimeouts.DEEP_MS, ModelTimeouts.ttftMs("medium"))
        assertEquals(ModelTimeouts.DEEP_MS, ModelTimeouts.ttftMs("max"))
    }

    @Test fun theLimitsLeaveHeadroomAndStayWellUnderMinutes() {
        assertTrue("none: 4x the 2.46 s measured", ModelTimeouts.NONE_MS >= 10_000L)
        assertTrue("low: 3x the 5.42 s measured", ModelTimeouts.LOW_MS >= 15_000L)
        assertTrue("deep still under a minute", ModelTimeouts.DEEP_MS <= 30_000L)
        assertTrue("idle read timeout after the first event is under a minute", ModelTimeouts.READ_SECONDS in 30..60)
    }
}
