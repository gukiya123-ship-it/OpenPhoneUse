package com.phoneuse.service

import org.junit.Assert.assertEquals
import org.junit.Test

/** The fastest control-speed preset must not read a screen before an app can have shown its new one. */
class SettleFloorTest {
    private val quick = SettlePolicy(firstEventMs = 220, quietMs = 150, capMs = 500, animatedCapMs = 350)

    @Test fun turboKeepsEnoughTimeToSeeAChange() {
        val turbo = quick.scaled(0.55).floored()
        // 220 × 0.55 = 121 ms and 500 × 0.55 = 275 ms: less than an app needs to show its new screen.
        assertEquals(SettlePolicy.MIN_FIRST_EVENT_MS, turbo.firstEventMs)
        assertEquals(SettlePolicy.MIN_CAP_MS, turbo.capMs)
    }

    @Test fun theFastPresetIsHeldAtTheSameFloor() {
        val fast = quick.scaled(0.7).floored()
        assertEquals(SettlePolicy.MIN_FIRST_EVENT_MS, fast.firstEventMs)
        assertEquals(SettlePolicy.MIN_CAP_MS, fast.capMs)
    }

    @Test fun normalAndSlowPresetsAreUnchanged() {
        assertEquals(quick, quick.scaled(1.0).floored())
        val slow = quick.scaled(1.4).floored()
        assertEquals(308, slow.firstEventMs)
        assertEquals(700, slow.capMs)
    }

    @Test fun theQuietGapNeverShrinksWithSpeed() {
        assertEquals(150, quick.scaled(0.55).quietMs)
        assertEquals(150, quick.scaled(0.7).quietMs)
        assertEquals(210, quick.scaled(1.4).quietMs)
    }
}
