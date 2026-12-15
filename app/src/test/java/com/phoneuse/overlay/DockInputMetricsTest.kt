package com.phoneuse.overlay

import androidx.compose.ui.unit.dp
import com.phoneuse.overlay.DockInputMetrics.Row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The dock's input field is the one the owner types into while the agent works, so its width and its buttons are
 * checked as numbers.
 *
 * v0.0.62: the clear × is counted in every state (it was missing from the dock altogether), and the 우선 chip is not
 * counted at all because it moved to its own line — the field keeps the row's width while a task runs.
 */
class DockInputMetricsTest {

    @Test fun theClearButtonIsPartOfEveryRow() {
        Row.entries.forEach { row ->
            assertTrue("$row has no clear button", DockInputMetrics.buttons(row).contains(DockInputMetrics.Clear))
        }
    }

    @Test fun wordsTypedDuringARunKeepTheSameWidthAsThePriorityChipMovedOffTheRow() {
        // What the row looked like until 0.0.61: field, 🎤, 우선 (~48dp) and send — and no ×.
        val before = DockInputMetrics.fieldWidth(320.dp, Row.WORKING) - 48.dp - DockInputMetrics.Clear
        val now = DockInputMetrics.fieldWidth(320.dp, Row.WORKING_WITH_WORDS)
        assertTrue("320dp dock left only $now", now >= 160.dp)
        assertTrue("the field grew by only ${now - before}", now - before >= 50.dp)
    }

    @Test fun aNarrowDockStillHasRoomToReadASentence() {
        assertTrue(DockInputMetrics.fieldWidth(280.dp, Row.WORKING_WITH_WORDS) >= 130.dp)
        assertTrue(DockInputMetrics.fieldWidth(280.dp, Row.PAUSED) >= 120.dp)
    }

    @Test fun thePausedBarAndTheWorkingCardAgreeOnTheOrder() {
        // × first, then the microphone, then send/stop: the same order in both inputs of the dock.
        assertEquals(
            listOf(DockInputMetrics.Clear, DockInputMetrics.PillMic, DockInputMetrics.PillCommit),
            DockInputMetrics.buttons(Row.WORKING_WITH_WORDS),
        )
        assertEquals(
            listOf(DockInputMetrics.Clear, DockInputMetrics.BarMic, DockInputMetrics.BarCommit),
            DockInputMetrics.buttons(Row.PAUSED),
        )
    }

    @Test fun theTextGetsEverythingTheButtonsDoNot() {
        val row = 336.dp
        val buttons = DockInputMetrics.buttons(Row.WORKING_WITH_WORDS)
        val expected = row - (DockInputMetrics.PillFrame * 2 + DockInputMetrics.Gap * buttons.size +
            DockInputMetrics.TextStart + DockInputMetrics.TextEnd + buttons.fold(0.dp) { s, b -> s + b })
        assertEquals(expected, DockInputMetrics.fieldWidth(row, Row.WORKING_WITH_WORDS))
    }
}
