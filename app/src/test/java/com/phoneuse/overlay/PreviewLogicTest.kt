package com.phoneuse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The floating screen preview: its shape, its smallest and largest size, its folds and its place on screen. */
class PreviewLogicTest {

    /** A portrait screen: twice as tall as it is wide. */
    private val aspect = 2f
    private val bounds = PreviewBounds(minWidth = 200, minHeight = 400, maxWidth = 1000, maxHeight = 2000)

    @Test fun keepsTheScreensShape() {
        assertEquals(800, PreviewLogic.heightFor(400, aspect))
        assertEquals(400, PreviewLogic.widthFor(800, aspect))
        assertEquals(PreviewSize(400, 800), PreviewLogic.fit(400, aspect, bounds))
    }

    @Test fun fitsInsideTheSmallestAndLargestSize() {
        assertEquals(PreviewSize(200, 400), PreviewLogic.fit(20, aspect, bounds))
        assertEquals(PreviewSize(1000, 2000), PreviewLogic.fit(5000, aspect, bounds))
    }

    @Test fun aWidthThatWouldBeTooTallIsBroughtBack() {
        // The height runs out before the width does: the window stops where it still fits on the screen.
        val short = PreviewBounds(minWidth = 200, minHeight = 400, maxWidth = 1000, maxHeight = 1200)
        assertEquals(PreviewSize(600, 1200), PreviewLogic.fit(5000, aspect, short))
    }

    @Test fun theHandleDragsInEitherDirection() {
        val start = PreviewSize(400, 800)
        // Pulled across: the width follows the finger.
        assertEquals(PreviewSize(450, 900), PreviewLogic.dragResize(start, 50, 0, aspect, bounds))
        // Pulled down: the same growth, through the height.
        assertEquals(PreviewSize(450, 900), PreviewLogic.dragResize(start, 0, 100, aspect, bounds))
        // Pulled back in: it shrinks, whichever way moved further.
        assertEquals(PreviewSize(350, 700), PreviewLogic.dragResize(start, -50, -20, aspect, bounds))
        assertEquals(PreviewSize(350, 700), PreviewLogic.dragResize(start, -10, -100, aspect, bounds))
    }

    @Test fun theHandleCannotDragPastTheLimits() {
        val start = PreviewSize(400, 800)
        assertEquals(PreviewSize(1000, 2000), PreviewLogic.dragResize(start, 5000, 0, aspect, bounds))
        assertEquals(PreviewSize(200, 400), PreviewLogic.dragResize(start, -5000, 0, aspect, bounds))
    }

    @Test fun thePlusAndMinusButtonsStepTheSize() {
        val start = PreviewSize(400, 800)
        assertEquals(PreviewSize(450, 900), PreviewLogic.zoom(start, 50, aspect, bounds))
        assertEquals(PreviewSize(350, 700), PreviewLogic.zoom(start, -50, aspect, bounds))
        assertEquals(PreviewSize(1000, 2000), PreviewLogic.zoom(start, 5000, aspect, bounds))
        assertEquals(PreviewSize(200, 400), PreviewLogic.zoom(start, -5000, aspect, bounds))
    }

    @Test fun opensInsideTheUsableArea() {
        val state = PreviewLogic.open(2000, 3000, 400, aspect, bounds, 0, 100, 1080, 2400)
        assertEquals(400, state.width)
        assertEquals(800, state.height)
        assertEquals(1080 - 400, state.x)
        assertEquals(2400 - 800, state.y)
        assertFalse(state.folded)
    }

    @Test fun dragsAnywhereButNotOffScreen() {
        val state = PreviewWindowState(100, 200, 400, 800)
        assertEquals(150 to 250, PreviewLogic.moved(state, 50, 50, 0, 100, 1080, 2400).let { it.x to it.y })
        assertEquals(0 to 100, PreviewLogic.moved(state, -500, -500, 0, 100, 1080, 2400).let { it.x to it.y })
        assertEquals(680 to 1600, PreviewLogic.moved(state, 5000, 5000, 0, 100, 1080, 2400).let { it.x to it.y })
    }

    @Test fun foldingKeepsTheSizeToComeBackTo() {
        val state = PreviewWindowState(100, 200, 400, 800)
        val chip = PreviewLogic.fold(state, 300, 90, 0, 100, 1080, 2400)
        assertTrue(chip.folded)
        assertEquals(300, chip.width)
        assertEquals(90, chip.height)
        assertEquals(400, chip.unfoldedWidth)
        assertEquals(800, chip.unfoldedHeight)
        // Folding again changes nothing.
        assertEquals(chip, PreviewLogic.fold(chip, 100, 40, 0, 100, 1080, 2400))
    }

    @Test fun theChipIsKeptOnScreenToo() {
        val chip = PreviewLogic.fold(PreviewWindowState(900, 2200, 400, 800), 300, 90, 0, 100, 1080, 2400)
        assertEquals(780, chip.x)
        assertEquals(2200, chip.y)
    }

    @Test fun tappingTheChipBringsBackTheSamePreview() {
        val state = PreviewWindowState(100, 200, 400, 800)
        val chip = PreviewLogic.fold(state, 300, 90, 0, 100, 1080, 2400)
        val back = PreviewLogic.unfold(chip, aspect, bounds, 0, 100, 1080, 2400)
        assertFalse(back.folded)
        assertEquals(400, back.width)
        assertEquals(800, back.height)
        assertEquals(100, back.x)
        assertEquals(200, back.y)
    }

    @Test fun aChipNearTheEdgeUnfoldsInsideTheScreen() {
        val chip = PreviewLogic.fold(PreviewWindowState(900, 2200, 400, 800), 300, 90, 0, 100, 1080, 2400)
        val back = PreviewLogic.unfold(chip, aspect, bounds, 0, 100, 1080, 2400)
        assertEquals(1080 - 400, back.x)
        assertEquals(2400 - 800, back.y)
    }

    @Test fun aResizeWhileFoldedIsKeptForTheNextUnfold() {
        val chip = PreviewLogic.fold(PreviewWindowState(100, 200, 400, 800), 300, 90, 0, 100, 1080, 2400)
        val bigger = PreviewLogic.resized(chip, PreviewSize(600, 1200))
        assertTrue(bigger.folded)
        assertEquals(300, bigger.width)
        assertEquals(600, bigger.unfoldedWidth)
        assertEquals(PreviewSize(600, 1200), PreviewLogic.workingSize(bigger))
        val back = PreviewLogic.unfold(bigger, aspect, bounds, 0, 100, 1080, 2400)
        assertEquals(600, back.width)
        assertEquals(1200, back.height)
    }

    @Test fun aResizeWhileOpenIsTheWindowItself() {
        val state = PreviewLogic.resized(PreviewWindowState(100, 200, 400, 800), PreviewSize(500, 1000))
        assertEquals(500, state.width)
        assertEquals(1000, state.height)
        assertEquals(PreviewSize(500, 1000), PreviewLogic.workingSize(state))
    }
}
