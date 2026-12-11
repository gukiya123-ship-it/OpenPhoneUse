package com.phoneuse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The calling button after the redesign: the daisy on its face, and the aqua light of a working run untouched.
 */
class DaisyBubbleTest {

    @Test fun theButtonShowsTheDaisyAndNotThePhone() {
        assertEquals(BubbleMark.DAISY, BubbleLogic.mark())
        // The face is a rule of its own, so no other mark can slip in without this test failing.
        assertEquals(1, BubbleMark.entries.size)
    }

    @Test fun theButtonDrawingPaintsTheDaisy() {
        val source = source("src/main/java/com/phoneuse/overlay/FloatingBubble.kt")
        assertTrue("the button must draw DaisyLogo", source.contains("DaisyLogo("))
        assertTrue("the button must ask BubbleLogic for its face", source.contains("BubbleLogic.mark()"))
        // The phone mark it replaced is gone from the button's file.
        assertTrue("the old phone mark is still drawn", !source.contains("PuIcons.Phone"))
    }

    @Test fun theButtonTurnsItsPetalsAndDrawsNoOuterRing() {
        // The brief: no ring turning around the button; only the seven petals move, clear against the face.
        assertEquals(BubbleGlowMode.SWEEP, BubbleGlow.mode(running = true, paused = false))
        assertEquals(BubbleGlowMode.HELD, BubbleGlow.mode(running = true, paused = true))
        assertEquals(BubbleGlowMode.NONE, BubbleGlow.mode(running = false, paused = false))
        val source = source("src/main/java/com/phoneuse/overlay/FloatingBubble.kt")
        assertFalse("the outer ring is still drawn", source.contains("BubbleEdgeGlow("))
        assertTrue(source.contains("DaisyLogo(size = 27.dp, description = null, spinning = running)"))
    }

    @Test fun theButtonStillCallsPausesAndStops() {
        // The panel's commands (start, steer, steer-and-carry-on) are the ones the button had before the redesign.
        assertEquals(BubbleCommand.START, BubbleLogic.command(running = false, paused = false, text = "카톡 보내줘"))
        assertEquals(BubbleCommand.STEER, BubbleLogic.command(running = true, paused = false, text = "다음으로"))
        assertEquals(BubbleCommand.STEER_AND_RESUME, BubbleLogic.command(running = true, paused = true, text = "계속"))
        assertEquals(BubbleCommand.NONE, BubbleLogic.command(running = false, paused = false, text = ""))
    }

    private fun source(path: String): String {
        val candidates = listOf(File(path), File("app/$path"))
        return candidates.firstOrNull { it.isFile }?.readText() ?: error("not found: $path")
    }
}
