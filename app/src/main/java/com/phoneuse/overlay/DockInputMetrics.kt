package com.phoneuse.overlay

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The widths the dock's two input rows are drawn with (v0.0.62), kept in one place so the typing area can be measured
 * as a number instead of judged by eye.
 *
 * The field is what the user reads and types into, and it is the only item of the row that may shrink. Every button
 * beside it takes its width away, so the buttons are as small as a thumb still finds them, the clear × is counted in
 * every state (it is never the thing that pushes the field around), and the 우선 chip is not counted at all: since
 * v0.0.62 it is drawn on its own line above the pill, so words typed while a task runs keep the same width they have
 * when nothing is running — and wrap downward instead of scrolling sideways.
 */
object DockInputMetrics {
    /** The clear × in every state: the dock's answer to "where do I wipe this". */
    val Clear = 28.dp

    /** 🎤 and send in the working card's pill. */
    val PillMic = 40.dp
    val PillCommit = 40.dp

    /** The same two in the paused bar, which sits one line tall over the app. */
    val BarMic = 36.dp
    val BarCommit = 36.dp

    /** Space between two items of a row. */
    val Gap = 4.dp

    /** The pill's own frame around its row. */
    val PillFrame = 2.dp

    /** The text insets inside the field: first character after the pill's edge, last before the ×. */
    val TextStart = 12.dp
    val TextEnd = 6.dp

    /** Which row an input is drawing; it decides what sits beside the field. */
    enum class Row {
        /** Working, nothing typed: 🎤 and send. */
        WORKING,

        /** Working with words typed: the × joins them, and 우선 has moved to its own line. */
        WORKING_WITH_WORDS,

        /** The paused bar: ×, 🎤 and send. */
        PAUSED,
    }

    /** The buttons beside the field, in the order they are drawn. [Clear] is always among them. */
    fun buttons(row: Row): List<Dp> = when (row) {
        Row.WORKING -> listOf(PillMic, PillCommit)
        Row.WORKING_WITH_WORDS -> listOf(Clear, PillMic, PillCommit)
        Row.PAUSED -> listOf(Clear, BarMic, BarCommit)
    }

    /**
     * The width the text itself gets in a pill [rowWidth] wide: the field and [buttons] are siblings of one row, so
     * there is one gap between each pair of items (one per item, including the field).
     */
    fun fieldWidth(rowWidth: Dp, row: Row): Dp {
        val buttons = buttons(row)
        val used = PillFrame * 2 + Gap * buttons.size + TextStart + TextEnd +
            buttons.fold(0.dp) { sum, b -> sum + b }
        return rowWidth - used
    }
}
