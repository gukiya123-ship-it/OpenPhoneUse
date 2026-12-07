package com.phoneuse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingBubbleTest {

    @Test fun clampKeepsTheButtonInsideTheUsableArea() {
        assertEquals(BubbleSpot(0, 100), BubbleLogic.clamp(-40, 100, 60, 0, 0, 1080, 2400))
        assertEquals(BubbleSpot(1020, 2340), BubbleLogic.clamp(5000, 5000, 60, 0, 0, 1080, 2400))
        // A screen smaller than the button still puts it at the top-left corner, not off-screen.
        assertEquals(BubbleSpot(10, 20), BubbleLogic.clamp(999, 999, 60, 10, 20, 50, 60))
    }

    @Test fun snapMovesToTheNearerEdge() {
        assertEquals(6, BubbleLogic.snapX(10, 60, 0, 1080, 6))
        assertEquals(1080 - 6 - 60, BubbleLogic.snapX(900, 60, 0, 1080, 6))
        // The middle goes to the side it is on, not the one it came from.
        assertEquals(1080 - 6 - 60, BubbleLogic.snapX(560, 60, 0, 1080, 6))
        assertEquals(6, BubbleLogic.snapX(480, 60, 0, 1080, 6))
    }

    @Test fun spotSurvivesAScreenOfAnotherSize() {
        val f = BubbleLogic.fractions(1020, 1200, 60, 0, 0, 1080, 2400)
        assertTrue(f.first > 0.99f)
        assertEquals(1020, BubbleLogic.fromFractions(f.first, f.second, 60, 0, 0, 1080, 2400).x)
        // Rotated to landscape: the same fraction, clamped inside the new area.
        val turned = BubbleLogic.fromFractions(f.first, f.second, 60, 0, 0, 2400, 1080)
        assertTrue(turned.y <= 1080 - 60)
        assertTrue(turned.x >= 0 && turned.x <= 2400)
    }

    @Test fun aPointOutsideTheAreaComesBackInside() {
        val p = BubbleLogic.fromFractions(2f, -1f, 60, 0, 100, 1080, 2400)
        assertEquals(1020, p.x)
        assertEquals(100, p.y)
    }

    @Test fun panelSendingFollowsTheRun() {
        assertEquals(BubbleCommand.NONE, BubbleLogic.command(running = false, paused = false, text = "  "))
        assertEquals(BubbleCommand.START, BubbleLogic.command(running = false, paused = false, text = "카톡 보내줘"))
        assertEquals(BubbleCommand.STEER, BubbleLogic.command(running = true, paused = false, text = "그만"))
        assertEquals(BubbleCommand.STEER_AND_RESUME, BubbleLogic.command(running = true, paused = true, text = "다음으로"))
        // A paused flag without a run means nothing is paused: the text starts a task.
        assertEquals(BubbleCommand.START, BubbleLogic.command(running = false, paused = true, text = "알람"))
    }
}
