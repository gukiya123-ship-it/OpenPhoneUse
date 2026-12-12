package com.phoneuse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The working card's log block: three rows, always the same height. A block whose height followed its lines moved the
 * dock (and the instruction field in it) up and down on every step, which is the shaking the user saw.
 */
class WorkCardLogTest {

    @Test fun aRunWithoutALineStillKeepsItsThreeRows() {
        assertEquals(listOf("", "", ""), WorkCardLog.slots(emptyList()))
        assertEquals(WorkCardLog.ROWS, WorkCardLog.slots(emptyList()).size)
    }

    @Test fun theFirstLineStartsAtTheBottomAndTheBlockKeepsItsHeight() {
        val one = WorkCardLog.slots(listOf("Reading the screen"))
        assertEquals(listOf("", "", "Reading the screen"), one)
        // A step that adds a line only fills the row above; the block itself never grows.
        assertEquals(listOf("", "Reading the screen", "Opening Coupang"), WorkCardLog.slots(listOf("Reading the screen", "Opening Coupang")))
        assertEquals(one.size, WorkCardLog.slots(listOf("Reading the screen", "Opening Coupang")).size)
    }

    @Test fun theNewestThreeLinesAreShown() {
        val lines = listOf("one", "two", "three", "four")
        assertEquals(listOf("two", "three", "four"), WorkCardLog.slots(lines))
    }

    @Test fun theLatestLineIsTheNewestOneThatHasWords() {
        assertTrue(WorkCardLog.isLatest(listOf("", "", "last"), 2))
        assertFalse(WorkCardLog.isLatest(listOf("", "", "last"), 0))
        assertFalse(WorkCardLog.isLatest(listOf("", "", ""), 0))
    }
}
