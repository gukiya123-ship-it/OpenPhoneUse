package com.phoneuse.service

import com.phoneuse.screen.Bounds

/**
 * Chooses which scrollable view a one-screen accessibility scroll should move when the model named no element
 * inside a list (v0.0.70).
 *
 * The node tree walk itself touches Android and lives in [AccessibilityDeviceController]; this object keeps the
 * decision pure so it is unit-tested: among the nodes seen, only visible, enabled-by-bounds scrollable nodes count,
 * the largest one wins (a full-screen list over a small carousel), and for an up/down scroll a taller-than-wide view
 * is preferred over a sideways one (and the other way round for left/right) when both exist.
 */
object ScrollPick {
    /** One node seen while walking the window tree: its screen bounds, depth, visit order and flags. */
    data class Candidate(
        val bounds: Bounds,
        val depth: Int,
        val order: Int,
        val scrollable: Boolean,
        val visible: Boolean,
    )

    fun area(b: Bounds): Long = if (b.isEmpty) 0L else (b.right - b.left).toLong() * (b.bottom - b.top)

    /** Index into [candidates] of the scrollable node to move, or null when none can scroll. */
    fun choose(candidates: List<Candidate>, direction: String): Int? {
        val eligible = candidates.withIndex().filter {
            it.value.scrollable && it.value.visible && area(it.value.bounds) > 0L
        }
        if (eligible.isEmpty()) return null
        val horizontal = direction == "left" || direction == "right"
        val oriented = eligible.filter {
            val b = it.value.bounds
            if (horizontal) b.right - b.left >= b.bottom - b.top else b.bottom - b.top >= b.right - b.left
        }
        val pool = if (oriented.isNotEmpty()) oriented else eligible
        return pool.maxWithOrNull(
            compareBy<IndexedValue<Candidate>>({ area(it.value.bounds) }, { -it.value.order }),
        )?.index
    }
}
