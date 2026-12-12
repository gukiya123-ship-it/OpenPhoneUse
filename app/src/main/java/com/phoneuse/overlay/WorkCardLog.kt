package com.phoneuse.overlay

/**
 * The working card's log lines. Three rows, always: the card is drawn in a window that is as tall as its content and
 * pinned to the bottom of the screen, so a block that grew and shrank with the number of lines moved the whole card
 * (and the instruction field in it) up and down on every step. A row with nothing to say keeps its height instead.
 *
 * Kept apart from the composable so the rule can be checked without a device.
 */
object WorkCardLog {
    /** The rows the card shows (and always keeps room for). */
    const val ROWS = 3

    /**
     * The newest [ROWS] of [lines], oldest first, padded with empty rows at the top so there are always exactly
     * [ROWS] entries: the first line a run writes starts at the bottom row and the block never changes height.
     */
    fun slots(lines: List<String>, rows: Int = ROWS): List<String> {
        if (rows <= 0) return emptyList()
        val tail = lines.takeLast(rows)
        if (tail.size == rows) return tail
        return List(rows - tail.size) { "" } + tail
    }

    /** Whether the row at [index] is the newest line of [slots] (the one drawn in full strength). */
    fun isLatest(slots: List<String>, index: Int): Boolean =
        index == slots.indexOfLast { it.isNotEmpty() }
}
