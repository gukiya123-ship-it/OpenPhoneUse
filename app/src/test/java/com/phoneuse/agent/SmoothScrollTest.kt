package com.phoneuse.agent

import com.phoneuse.screen.Bounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The numbers behind a scroll: over half a screen per flick, 260-360 ms of ease-out and settle, and no jump. */
class SmoothScrollTest {
    private val viewport = Bounds(0, 0, 1080, 2400)

    @Test
    fun aStepCoversHalfTheScreenAndTheLongestCoversSixtyPercent() {
        assertEquals(0.58f, SmoothScroll.stepFraction(0, 2400), 0.001f)
        assertEquals(0.58f, SmoothScroll.stepFraction(60, 2400), 0.001f)
        assertEquals(0.58f, SmoothScroll.stepFraction(1320, 2400), 0.001f)
        assertEquals(0.68f, SmoothScroll.stepFraction(2400, 2400), 0.001f)
        // A viewport it cannot measure falls back to the default step, not to a jump.
        assertEquals(SmoothScroll.STEP, SmoothScroll.stepFraction(600, 0), 0.001f)
    }

    @Test
    fun aFlickLastsBetween260And360Ms() {
        assertEquals(260L, SmoothScroll.durationFor(SmoothScroll.STEP_MIN))
        assertEquals(300L, SmoothScroll.durationFor(0.63f))
        assertEquals(360L, SmoothScroll.durationFor(SmoothScroll.STEP_MAX))
        // Outside the range it is clamped, so no caller can ask for a crawl or for an instant jump.
        assertEquals(260L, SmoothScroll.durationFor(0.1f))
        assertEquals(360L, SmoothScroll.durationFor(5f))
        // Long enough for the controller's ease-out and settle: the straight, under-180 ms stroke is never used.
        assertTrue("${SmoothScroll.SWIPE_MS_MIN}", SmoothScroll.SWIPE_MS_MIN >= 180L)
        assertEquals(300L, SmoothScroll.SWIPE_MS)
    }

    @Test
    fun aDownSwipeTravelsTheStepShareOfTheBoxWithTheFingerGoingUp() {
        val s = SmoothScroll.stroke(viewport, "down")
        val travel = s.y1 - s.y2
        assertTrue("$travel", kotlin.math.abs(travel - 2400 * s.fraction) <= 2f)
        assertTrue("$s", s.y2 < s.y1)
        assertTrue("$s", s.y1 < 2400 && s.y2 > 0)
        // Centred, so a swipe never starts on the status or navigation bar.
        assertTrue("${(s.y1 + s.y2) / 2}", kotlin.math.abs((s.y1 + s.y2) / 2 - 1200) <= 2)
    }

    @Test
    fun aScanFlickMovesTheSameHalfScreenInAboutAThirdOfASecond() {
        val s = SmoothScroll.scanStroke(viewport, "down")
        assertTrue("${s.fraction}", s.fraction in SmoothScroll.SCAN_STEP_MIN..SmoothScroll.SCAN_STEP_MAX)
        assertTrue("${s.ms}", s.ms in 260L..360L)
        assertEquals(0.63f, s.fraction, 0.001f)
        assertEquals(300L, s.ms)
        // "left" reveals content to the left: the finger travels right, as with one scroll.
        val left = SmoothScroll.scanStroke(viewport, "left")
        assertTrue("${left.x1} -> ${left.x2}", left.x2 > left.x1)
    }

    @Test
    fun anElementJustBelowTheFoldIsBroughtInByOneFlick() {
        val justBelow = Bounds(100, 2380, 900, 2390)
        val s = SmoothScroll.revealStroke(justBelow, viewport)
        assertTrue(s != null)
        assertTrue("${s!!.fraction}", s.fraction in 0.58f..0.68f)
        // One flick of half the screen puts it well inside the safe middle instead of the very edge.
        val moved = justBelow.top - (2400 * s.fraction).toInt()
        assertTrue("$moved", moved in 100..2000)
    }

    @Test
    fun anElementInsideTheSafeMiddleIsLeftAlone() {
        assertNull(SmoothScroll.revealStroke(Bounds(100, 1200, 900, 1400), viewport))
    }

    @Test
    fun aRevealPlanTakesAtMostThreeFlicksAndEachIsAStep() {
        val plan = SmoothScroll.planReveal(Bounds(100, 5200, 900, 5400), viewport)
        assertTrue("$plan", plan.isNotEmpty() && plan.size <= SmoothScroll.MAX_REVEAL_SWIPES)
        assertTrue(plan.all { it.fraction in SmoothScroll.STEP_MIN..SmoothScroll.STEP_MAX })
        assertTrue(plan.all { it.ms in SmoothScroll.SWIPE_MS_MIN..SmoothScroll.SWIPE_MS_MAX })
        assertTrue(plan.all { it.ms >= 180L })
    }

    @Test
    fun aSwipeLaneAvoidsTheControlTheUserJustChose() {
        val list = Bounds(0, 300, 1080, 2400)
        val chosen = Bounds(90, 900, 990, 1050)
        val lane = SmoothScroll.laneBox(list, chosen)
        assertTrue("$lane", lane.bottom <= chosen.top || lane.top >= chosen.bottom)
        assertTrue("$lane", lane.bottom - lane.top > (list.bottom - list.top) * SmoothScroll.LANE_MIN)
        // No clear band at all (a control covering the list): the whole box, as before.
        assertEquals(list, SmoothScroll.laneBox(list, Bounds(0, 300, 1080, 2400)))
        assertEquals(list, SmoothScroll.laneBox(list, null))
    }

    @Test
    fun theJumpLineSitsAboveTheLongestStep() {
        // A step is at most 60% of the screen; only something past 75% is a jump the report should mention.
        assertEquals(0.75f, SmoothScroll.JUMP_SHARE, 0.001f)
        assertTrue(SmoothScroll.JUMP_SHARE > SmoothScroll.STEP_MAX)
    }
}
