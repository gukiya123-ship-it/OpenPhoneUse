package com.phoneuse.service

import com.phoneuse.app.ControlSpeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shorter wait after a scroll (v0.0.70): settled sooner than a tap, and tighter still at 터보 speed. */
class ScrollSettleTest {
    @Test fun aScrollSettlesFasterThanATap() {
        val tap = SettlePolicy()
        assertTrue("first ${ScrollSettle.FULL.firstEventMs}", ScrollSettle.FULL.firstEventMs < tap.firstEventMs)
        assertTrue("quiet ${ScrollSettle.FULL.quietMs}", ScrollSettle.FULL.quietMs < tap.quietMs)
        assertTrue("gap ${ScrollSettle.FULL.stableGapMs}", ScrollSettle.FULL.stableGapMs < tap.stableGapMs)
        assertTrue("cap ${ScrollSettle.FULL.capMs}", ScrollSettle.FULL.capMs < tap.capMs)
        assertTrue("animated ${ScrollSettle.FULL.animatedCapMs}", ScrollSettle.FULL.animatedCapMs < tap.animatedCapMs)
        // v0.0.77: 55 / 36 (was 65 / 40); v0.1.02: 42 / 28 — a scroll settles one beat sooner again.
        assertEquals(42L, ScrollSettle.FULL.quietMs)
        assertEquals(28L, ScrollSettle.FULL.stableGapMs)
        assertTrue(ScrollSettle.QUICK.quietMs <= ScrollSettle.FULL.quietMs)
        assertTrue(ScrollSettle.QUICK.capMs < ScrollSettle.FULL.capMs)
    }

    @Test fun turboScaleTightensTheScrollDeadlinesButNeverTheGaps() {
        val turbo = ScrollSettle.QUICK.scaled(ControlSpeed.TURBO.waitScale)
        val s = ControlSpeed.TURBO.waitScale
        assertEquals(Math.round(ScrollSettle.QUICK.firstEventMs * s), turbo.firstEventMs)
        assertEquals(Math.round(ScrollSettle.QUICK.capMs * s), turbo.capMs)
        assertEquals(ScrollSettle.QUICK.quietMs, turbo.quietMs)
        assertEquals(ScrollSettle.QUICK.stableGapMs, turbo.stableGapMs)
        assertTrue("cap ${turbo.capMs}", turbo.capMs <= 200L)
    }
}
