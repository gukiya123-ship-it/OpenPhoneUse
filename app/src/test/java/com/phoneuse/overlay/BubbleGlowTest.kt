package com.phoneuse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The floating button's edge light: when it turns, when it only holds, and the shape of the comet it draws. */
class BubbleGlowTest {

    @Test fun noRunLightsNothing() {
        assertEquals(BubbleGlowMode.NONE, BubbleGlow.mode(running = false, paused = false))
        // A paused flag left over from an earlier run means nothing once that run has ended.
        assertEquals(BubbleGlowMode.NONE, BubbleGlow.mode(running = false, paused = true))
        assertFalse(BubbleGlow.turns(BubbleGlowMode.NONE))
        assertEquals(0f, BubbleGlow.strength(BubbleGlowMode.NONE), 0f)
    }

    @Test fun aWorkingRunTurns() {
        val mode = BubbleGlow.mode(running = true, paused = false)
        assertEquals(BubbleGlowMode.SWEEP, mode)
        // The animation exists exactly for the turning modes, so a finished or paused run spends no frames.
        assertTrue(BubbleGlow.turns(mode))
        assertEquals(1f, BubbleGlow.strength(mode), 0f)
    }

    @Test fun aPausedRunHoldsADimmerRing() {
        val mode = BubbleGlow.mode(running = true, paused = true)
        assertEquals(BubbleGlowMode.HELD, mode)
        assertFalse(BubbleGlow.turns(mode))
        val strength = BubbleGlow.strength(mode)
        assertTrue(strength > 0f && strength < 1f)
    }

    @Test fun oneTurnIsSlowEnoughToReadAsAGlow() {
        // Not a spinner: a turn takes over a second and not so long that it looks stuck.
        assertTrue(BubbleGlow.TURN_MS in 1200..4000)
    }

    @Test fun theCometRunsFromATailToItsHeadAroundTheCircle() {
        val stops = BubbleGlow.STOPS
        assertEquals(0f, stops.first().first, 0f)
        assertEquals(1f, stops.last().first, 0f)
        assertEquals("the tail starts invisible", 0f, stops.first().second, 0f)
        assertEquals("the head is the brightest", 1f, stops.maxOf { it.second }, 0f)
        // The bright head sits near the end of the turn, so the long dim ramp behind it is the tail.
        val head = stops.first { it.second == 1f }
        assertTrue("the head is just before the wrap", head.first >= 0.9f && head.first <= 1f)
        // Positions and strengths both climb towards the head; a stop outside 0..1 would wrap wrongly.
        stops.zipWithNext { tail, ahead ->
            assertTrue("stops ascend", ahead.first > tail.first)
            assertTrue("strength is a share", tail.second in 0f..1f && ahead.second in 0f..1f)
            if (ahead.first <= head.first) assertTrue("the tail builds up to the head", ahead.second >= tail.second)
        }
    }

    @Test fun theRingsFitInsideTheButtonWidestFirst() {
        val rings = BubbleGlow.RINGS
        assertTrue(rings.size >= 2)
        rings.forEach {
            assertTrue("a ring narrower than the button", it.widthFrac > 0f && it.widthFrac < 0.25f)
            assertTrue("a share of the tint", it.alpha in 0f..1f)
        }
        rings.zipWithNext { wide, crisp ->
            assertTrue("widest first", crisp.widthFrac < wide.widthFrac)
            assertTrue("the crisp edge line is the strongest", crisp.alpha > wide.alpha)
        }
        // The halo reaches no further than the button's edge: the widest ring still leaves the centre clear.
        assertTrue(rings.sumOf { it.widthFrac.toDouble() } < 0.5)
    }

    @Test fun theLightRunsOnAnInkRimOfItsOwn() {
        // The disc is aqua, so the aqua light needs a darker band to read against: every ring fits on the rim.
        assertTrue(BubbleGlow.RIM_WIDTH_FRAC > 0f && BubbleGlow.RIM_WIDTH_FRAC < 0.35f)
        assertTrue(BubbleGlow.RINGS.maxOf { it.widthFrac } <= BubbleGlow.RIM_WIDTH_FRAC)
        // Dark enough to carry the brand aqua, not so solid that the button loses its shape.
        assertTrue(BubbleGlow.RIM_ALPHA in 0.5f..1f)
    }
}
