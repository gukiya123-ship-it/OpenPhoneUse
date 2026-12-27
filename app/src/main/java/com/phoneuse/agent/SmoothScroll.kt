package com.phoneuse.agent

import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import kotlin.math.abs

/**
 * How the agent scrolls: like a finger, never like a jump.
 *
 * A list that is moved with a real swipe of 50%-60% of its height, over 260-360 ms with an ease-out and a short
 * settle at the end (the controller draws it with three stroke segments and a settle, never the straight branch of
 * `line()`, which only takes strokes under 180 ms, see `line()`), keeps the screen readable while it moves and keeps
 * a form's earlier choice where it was. The 110-150 ms flick of v0.0.70 was shorter than 180 ms, so it fell into the
 * straight stroke and read as a small jump: the flick is 260-360 ms again, same reach, ease-out and settle kept.
 * Nothing here touches Android: the arithmetic is shared by the controller (which draws the strokes), the
 * reveal-before-tap step (which brings an element that is off-screen into the safe middle first) and the run's
 * report (which says when a screen moved far more than asked).
 */
object SmoothScroll {
    /** One swipe lasts this long; longer for a longer move, never outside [SWIPE_MS_MIN]..[SWIPE_MS_MAX]. */
    const val SWIPE_MS = 300L
    const val SWIPE_MS_MIN = 260L
    const val SWIPE_MS_MAX = 360L

    /**
     * Share of the scrollable box one swipe moves: a little over half the screen, so a long list crosses in one or
     * two flicks, with the other half still on screen either side of it. The reach is longer than a page's third
     * because the finger's own glide carries it further, and the glide is drawn as a decelerating curve
     * (the controller's [line] strokes), not a jump.
     */
    const val STEP_MIN = 0.58f
    const val STEP_MAX = 0.68f
    const val STEP = 0.63f

    /** The middle of the screen an element is brought into, away from the bars and the very edges. */
    const val SAFE_TOP = 0.10f
    const val SAFE_BOTTOM = 0.90f

    /**
     * Content that moved this share of the screen more than the swipe asked for jumped (a list reset, a redraw).
     * Above the longest step ([STEP_MAX]), so an ordinary swipe is never mistaken for a jump.
     */
    const val JUMP_SHARE = 0.75f

    /** Swipes one reveal may take before it gives the screen back to the model. */
    const val MAX_REVEAL_SWIPES = 3

    /**
     * A scan's swipe (see [com.phoneuse.agent.ScrollUntil]): the same reach as a single scroll (50%-60% of the
     * viewport) over 260-360 ms, so a long feed moves between reads at a steady flick instead of a crawl, and each
     * flick is long enough for the controller's ease-out and settle. Half the
     * screen still overlaps between two reads, so an item that was visible is never carried past unseen.
     */
    const val SCAN_STEP_MIN = 0.58f
    const val SCAN_STEP_MAX = 0.68f
    const val SCAN_STEP = 0.63f
    const val SCAN_MS_MIN = 260L
    const val SCAN_MS_MAX = 360L

    /** A lane a swipe may use stays clear of a control; shorter than this and it cannot hold a swipe of its own. */
    const val LANE_MIN = 0.30f

    /** A smooth swipe to dispatch: where the finger starts and ends, how long it takes, and how it was chosen. */
    data class Stroke(
        val x1: Int,
        val y1: Int,
        val x2: Int,
        val y2: Int,
        val ms: Long,
        /** "up" | "down" | "left" | "right": the content direction it reveals. */
        val direction: String,
        /** Share of the scrollable box it moves. */
        val fraction: Float,
    )

    /** A scroll the run actually performed: what a recorded route replays with the same numbers. */
    data class Move(val direction: String, val fraction: Float, val ms: Long)

    /** The middle band of [viewport] an element is brought into. */
    fun safeArea(viewport: Bounds): Bounds {
        val top = viewport.top + ((viewport.bottom - viewport.top) * SAFE_TOP).toInt()
        val bottom = viewport.top + ((viewport.bottom - viewport.top) * SAFE_BOTTOM).toInt()
        return Bounds(viewport.left, top, viewport.right, bottom)
    }

    fun isInside(area: Bounds, b: Bounds): Boolean =
        b.top >= area.top && b.bottom <= area.bottom && b.left >= area.left && b.right <= area.right

    /** The share of the viewport to move for a [remainingPx] distance: 50%-60%, never a whole page. */
    fun stepFraction(remainingPx: Int, viewportPx: Int): Float {
        if (viewportPx <= 0) return STEP
        return (remainingPx.toFloat() / viewportPx).coerceIn(STEP_MIN, STEP_MAX)
    }

    /** How long that move takes: 110 ms for the shortest step, 150 ms for the longest. */
    fun durationFor(fraction: Float): Long {
        val share = ((fraction - STEP_MIN) / (STEP_MAX - STEP_MIN)).coerceIn(0f, 1f)
        return (SWIPE_MS_MIN + share * (SWIPE_MS_MAX - SWIPE_MS_MIN)).toLong()
    }

    /**
     * A smooth swipe of [fraction] of [box] (at most 60%) in [direction], over [durationFor]'s time. The finger
     * starts and ends well inside the box, so no edge gesture of the system is triggered.
     */
    fun stroke(box: Bounds, direction: String, fraction: Float = STEP): Stroke {
        val f = fraction.coerceIn(STEP_MIN, STEP_MAX)
        return strokeAt(box, direction, f, durationFor(f))
    }

    /** One swipe of a scan: 50%-60% of [box] over 110-150 ms, for scrolling on between local reads. */
    fun scanStroke(box: Bounds, direction: String, fraction: Float = SCAN_STEP): Stroke {
        val f = fraction.coerceIn(SCAN_STEP_MIN, SCAN_STEP_MAX)
        val share = ((f - SCAN_STEP_MIN) / (SCAN_STEP_MAX - SCAN_STEP_MIN)).coerceIn(0f, 1f)
        return strokeAt(box, direction, f, (SCAN_MS_MIN + share * (SCAN_MS_MAX - SCAN_MS_MIN)).toLong())
    }

    private fun strokeAt(box: Bounds, direction: String, f: Float, ms: Long): Stroke {
        val cx = box.centerX
        val cy = box.centerY
        val horizontal = direction == "left" || direction == "right"
        val span = if (horizontal) box.right - box.left else box.bottom - box.top
        val reach = (span * f).toInt().coerceAtLeast(1)
        return when (direction) {
            // "down" reveals content further down: the finger goes up, the content follows it.
            "down" -> Stroke(cx, cy + reach / 2, cx, cy - reach / 2, ms, "down", f)
            "up" -> Stroke(cx, cy - reach / 2, cx, cy + reach / 2, ms, "up", f)
            "right" -> Stroke(cx + reach / 2, cy, cx - reach / 2, cy, ms, "right", f)
            else -> Stroke(cx - reach / 2, cy, cx + reach / 2, cy, ms, "left", f)
        }
    }

    /**
     * The next smooth swipe that brings [target] into [viewport]'s safe middle, or null when it is already there.
     * The distance is the gap to the safe edge plus a sixth of the band, so the element lands well inside instead of
     * only just crossing the line.
     */
    fun revealStroke(target: Bounds, viewport: Bounds): Stroke? {
        val safe = safeArea(viewport)
        if (isInside(safe, target)) return null
        val band = (safe.bottom - safe.top).coerceAtLeast(1)
        val beyondBottom = target.bottom > safe.bottom || target.centerY > safe.bottom
        val beyondTop = target.centerY < safe.top || target.top < safe.top
        if (beyondBottom) {
            val distance = (target.centerY - safe.bottom) + band / 6
            val fraction = stepFraction(distance, viewport.bottom - viewport.top)
            return stroke(scrollBox(viewport), "down", fraction)
        }
        if (beyondTop) {
            val distance = (safe.top - target.centerY) + band / 6
            val fraction = stepFraction(distance, viewport.bottom - viewport.top)
            return stroke(scrollBox(viewport), "up", fraction)
        }
        // Off to one side (a wide carousel): move it sideways by the same rules.
        if (target.centerX < safe.left) return stroke(scrollBox(viewport), "right", stepFraction(safe.left - target.centerX, viewport.right - viewport.left))
        return stroke(scrollBox(viewport), "left", stepFraction(target.centerX - safe.right, viewport.right - viewport.left))
    }

    /** Every swipe [revealStroke] would take for [target], for a recorded route or a test; each one is 50%-60%. */
    fun planReveal(target: Bounds, viewport: Bounds): List<Stroke> {
        val out = ArrayList<Stroke>()
        var t = target
        var guard = 0
        while (guard++ < MAX_REVEAL_SWIPES) {
            val stroke = revealStroke(t, viewport) ?: break
            out += stroke
            val travel = (stroke.fraction * (viewport.bottom - viewport.top).toFloat()).toInt()
            t = when (stroke.direction) {
                "down" -> Bounds(t.left, t.top - travel, t.right, t.bottom - travel)
                "up" -> Bounds(t.left, t.top + travel, t.right, t.bottom + travel)
                "right" -> Bounds(t.left - travel, t.top, t.right - travel, t.bottom)
                else -> Bounds(t.left + travel, t.top, t.right + travel, t.bottom)
            }
        }
        return out
    }

    /**
     * The part of a scrollable box a swipe may run in without touching [avoid] (the option or field the user just
     * chose): a form that treats a drag on its own control as a new choice must not lose it to our scroll. The
     * control's band splits the box, so the taller clear part is used; the box itself when there is no clear part.
     */
    fun laneBox(scrollable: Bounds, avoid: Bounds?): Bounds {
        if (avoid == null) return scrollable
        if (avoid.bottom <= scrollable.top || avoid.top >= scrollable.bottom) return scrollable
        if (avoid.right <= scrollable.left || avoid.left >= scrollable.right) return scrollable
        val above = Bounds(scrollable.left, scrollable.top, scrollable.right, avoid.top)
        val below = Bounds(scrollable.left, avoid.bottom, scrollable.right, scrollable.bottom)
        // A lane shorter than this cannot hold a swipe of its own.
        val minLane = ((scrollable.bottom - scrollable.top) * LANE_MIN).toInt().coerceAtLeast(1)
        return listOf(above, below)
            .filter { it.bottom - it.top >= minLane && it.right - it.left > 0 }
            .maxByOrNull { it.bottom - it.top }
            ?: scrollable
    }

    /**
     * Whether [after] moved far more than a smooth step asked for: the same visible labels sat this many pixels
     * higher or lower, by more than [JUMP_SHARE] of the screen. A list that resets, a form that redraws or a page
     * that jumps is worth telling the user (and the model) about.
     */
    fun jumpDetected(before: CompressedScreen?, after: CompressedScreen?): Boolean {
        if (before == null || after == null) return false
        if (before.packageName != after.packageName) return false
        val was = labelTops(before)
        val now = labelTops(after)
        val shared = was.keys.intersect(now.keys)
        if (shared.size < 2) return false
        val deltas = shared.map { now[it]!! - was[it]!! }.sorted()
        val median = deltas[deltas.size / 2]
        return abs(median) > (after.displayHeight * JUMP_SHARE).toInt()
    }

    /** Every visible label with its top edge (the first occurrence of each), for comparing two screens. */
    private fun labelTops(screen: CompressedScreen): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for ((index, node) in screen.elements) {
            val label = (screen.fullLabels[index] ?: node.text ?: node.contentDescription ?: continue).trim()
            if (label.length < 2) continue
            out.putIfAbsent(label, node.bounds.top)
        }
        return out
    }

    /** The display with the status and navigation bars' share taken off, as the box a swipe runs in. */
    private fun scrollBox(viewport: Bounds): Bounds = Bounds(
        viewport.left + (viewport.right - viewport.left) / 20,
        viewport.top + (viewport.bottom - viewport.top) / 20,
        viewport.right - (viewport.right - viewport.left) / 20,
        viewport.bottom - (viewport.bottom - viewport.top) / 20,
    )
}
