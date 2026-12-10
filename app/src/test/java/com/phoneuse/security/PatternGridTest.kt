package com.phoneuse.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternGridTest {
    private val square = GridFrame(left = 0f, top = 0f, width = 900f, height = 900f)

    @Test
    fun dotsSitInTheMiddleOfNineEqualCells() {
        assertEquals(GridPoint(150f, 150f), PatternGrid.center(0, square))
        assertEquals(GridPoint(450f, 150f), PatternGrid.center(1, square))
        assertEquals(GridPoint(750f, 150f), PatternGrid.center(2, square))
        assertEquals(GridPoint(150f, 450f), PatternGrid.center(3, square))
        assertEquals(GridPoint(450f, 450f), PatternGrid.center(4, square))
        assertEquals(GridPoint(750f, 750f), PatternGrid.center(8, square))
        assertNull(PatternGrid.center(-1, square))
        assertNull(PatternGrid.center(9, square))
    }

    @Test
    fun aFrameAnywhereOnScreenOffsetsEveryDot() {
        val frame = GridFrame(left = 100f, top = 400f, width = 300f, height = 300f)
        assertEquals(GridPoint(150f, 450f), PatternGrid.center(0, frame))
        assertEquals(GridPoint(250f, 550f), PatternGrid.center(4, frame))
        assertEquals(GridPoint(350f, 550f), PatternGrid.center(5, frame))
    }

    @Test
    fun centresKeepReadingOrder() {
        val centers = PatternGrid.centers(GridFrame(10f, 20f, 60f, 90f))
        assertEquals(9, centers.size)
        // Reading order: left to right, then the next row down.
        assertEquals(GridPoint(20f, 35f), centers[0])
        assertEquals(GridPoint(60f, 35f), centers[2])
        assertEquals(GridPoint(20f, 95f), centers[6])
        assertEquals(GridPoint(60f, 95f), centers[8])
    }

    @Test
    fun aTapFindsTheDotItIsCloseTo() {
        assertEquals(0, PatternGrid.pointAt(150f, 150f, square, radius = 100f))
        assertEquals(8, PatternGrid.pointAt(755f, 745f, square, radius = 100f))
        // Halfway between two dots is neither.
        assertNull(PatternGrid.pointAt(300f, 150f, square, radius = 100f))
    }

    @Test
    fun fallbackIsASquareInTheMiddleOfTheScreen() {
        val frame = PatternGrid.fallbackFrame(1080, 2400)
        assertEquals(frame.width, frame.height, 0.001f)
        assertEquals(540f, frame.centerX, 0.001f)
        assertEquals(960f, frame.centerY, 0.001f)
        assertTrue(frame.width <= 1080 * 0.78f + 0.01f)
        assertTrue(frame.top > 0f && frame.bottom < 2400f)
        // A wide, short screen keeps the square inside the height too.
        val wide = PatternGrid.fallbackFrame(2400, 1080)
        assertTrue(wide.width <= 2400f && wide.height <= 1080f && wide.top >= 0f && wide.bottom <= 1080f)
    }

    @Test
    fun onlyThePatternViewIsShapedLikeOne() {
        // A phone's pattern view: most of the width, roughly square.
        assertTrue(PatternGrid.looksLikePattern(GridFrame(100f, 900f, 880f, 880f), 1080, 2400))
        // A hint line or a settings row that mentions a pattern is wide and short.
        assertFalse(PatternGrid.looksLikePattern(GridFrame(0f, 600f, 1080f, 90f), 1080, 2400))
        // A single dot or icon.
        assertFalse(PatternGrid.looksLikePattern(GridFrame(500f, 900f, 80f, 80f), 1080, 2400))
        // The whole window.
        assertFalse(PatternGrid.looksLikePattern(GridFrame(0f, 0f, 1080f, 2400f), 1080, 2400))
        assertFalse(PatternGrid.looksLikePattern(GridFrame(0f, 0f, 0f, 0f), 1080, 2400))
    }

    @Test
    fun thePatternNodeIsFoundByWhatLockScreensCallIt() {
        assertTrue(PatternGrid.isPatternNode("com.android.systemui:id/lockPatternView", null, null))
        assertTrue(PatternGrid.isPatternNode(null, "com.android.internal.widget.LockPatternView", null))
        assertTrue(PatternGrid.isPatternNode(null, "android.view.View", "Pattern"))
        assertTrue(PatternGrid.isPatternNode(null, null, "패턴"))
        assertFalse(PatternGrid.isPatternNode("com.app:id/ok", "android.widget.Button", "OK"))
        assertFalse(PatternGrid.isPatternNode(null, null, null))
    }
}
