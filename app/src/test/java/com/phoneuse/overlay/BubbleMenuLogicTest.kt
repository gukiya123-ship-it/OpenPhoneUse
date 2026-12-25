package com.phoneuse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two buttons the floating button unfolds: where they go, and that a tap toggles them. */
class BubbleMenuLogicTest {

    private fun place(
        bubbleX: Int,
        bubbleY: Int,
        width: Int = 400,
        height: Int = 300,
        left: Int = 0,
        top: Int = 0,
        right: Int = 1080,
        bottom: Int = 2400,
    ) = BubbleMenuLogic.place(bubbleX, bubbleY, 100, width, height, 15, left, top, right, bottom)

    @Test fun opensToTheInsideOfTheButton() {
        // Against the left edge the menu goes to its right, clear of the edge.
        assertEquals(125, place(10, 600).x)
        // Against the right edge it goes to its left.
        assertEquals(970 - 15 - 400, place(970, 600).x)
    }

    @Test fun staysBesideTheButtonInTheMiddleOfTheScreen() {
        assertEquals(615, place(500, 600).x)
        // Just barely enough room on the right: it takes it rather than jumping to the other side.
        assertEquals(675, place(560, 600).x)
        // A few pixels further and the right side no longer takes it whole: it opens to the left instead.
        assertEquals(570 - 15 - 400, place(570, 600).x)
    }

    @Test fun slidesInsideWhenNeitherSideHasRoom() {
        // A narrow area that fits the menu nowhere: it is kept on screen against the left edge.
        val box = place(200, 600, width = 400, height = 300, right = 500)
        assertEquals(100, box.x)
        assertTrue(box.right <= 500)
    }

    @Test fun keepsTheMenuOnScreenVertically() {
        assertEquals(600, place(10, 600).y)
        // Below the last row it would run off the bottom: it stops above the edge instead.
        assertEquals(2400 - 300, place(10, 2350).y)
        assertEquals(100, place(10, 100, top = 100).y)
        assertEquals(100, place(10, 20, top = 100).y)
    }

    @Test fun theFrameCarriesItsFarEdges() {
        val box = place(10, 600)
        assertEquals(125 + 400, box.right)
        assertEquals(600 + 300, box.bottom)
    }

    @Test fun theRunAddsItsOwnRowsWhileItWorks() {
        // v0.0.72: pause/resume and stop live on the button while a task runs — the dock no longer covers the screen.
        // v0.0.85: the [화면] row (background screen preview, system-overlay PIP) is always there, one tap from any app.
        assertEquals(
            listOf(BubbleMenuLogic.Row.ORDER, BubbleMenuLogic.Row.SCREEN, BubbleMenuLogic.Row.CALL),
            BubbleMenuLogic.rows(running = false),
        )
        assertEquals(
            listOf(
                BubbleMenuLogic.Row.ORDER,
                BubbleMenuLogic.Row.PAUSE,
                BubbleMenuLogic.Row.STOP,
                BubbleMenuLogic.Row.SCREEN,
                BubbleMenuLogic.Row.CALL,
            ),
            BubbleMenuLogic.rows(running = true),
        )
    }

    @Test fun theFrameGrowsWithEachRow() {
        // The placement clamps against the frame's height, so the rows a run adds must be in it or the menu would run
        // off the bottom of the screen on exactly those.
        assertEquals(74, BubbleMenuLogic.frameHeight(74, 1))
        assertEquals(74 + BubbleMenuLogic.ROW_DP * 2, BubbleMenuLogic.frameHeight(74, 3))
        assertEquals(74, BubbleMenuLogic.frameHeight(74, 0))
        val box = place(10, 2400 - 10, height = BubbleMenuLogic.frameHeight(74, 3))
        assertTrue(box.bottom <= 2400)
    }

    @Test fun aTapOnTheButtonTogglesTheMenu() {
        assertTrue(BubbleMenuLogic.toggled(false))
        assertFalse(BubbleMenuLogic.toggled(true))
        assertTrue(BubbleMenuLogic.toggled(BubbleMenuLogic.toggled(true)))
    }
}
