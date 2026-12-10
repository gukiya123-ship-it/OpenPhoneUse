package com.phoneuse.overlay

import kotlin.math.abs
import kotlin.math.roundToInt

/** A size in raw pixels. */
data class PreviewSize(val width: Int, val height: Int)

/** How small and how big the floating screen preview may get, in raw pixels. */
data class PreviewBounds(val minWidth: Int, val minHeight: Int, val maxWidth: Int, val maxHeight: Int)

/**
 * The floating screen preview's place and size, and whether it is folded to its chip.
 *
 * [unfoldedWidth] and [unfoldedHeight] are what the chip remembers: folding keeps the window the user chose, so
 * tapping the chip brings back the same preview instead of the default one.
 */
data class PreviewWindowState(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val folded: Boolean = false,
    val unfoldedWidth: Int = width,
    val unfoldedHeight: Int = height,
)

/**
 * The screen preview's geometry apart from the window code, so the parts that are easy to get wrong — keeping the
 * screen's shape while resizing, the smallest and largest size, the folded chip remembering its size, the window
 * never leaving the screen — can be checked without a device.
 *
 * [aspect] is the screen's height divided by its width, so a window of 400 px across is 400 · aspect tall.
 */
object PreviewLogic {

    /** The height that keeps the screen's shape for a window [width] across. */
    fun heightFor(width: Int, aspect: Float): Int = (width * aspect).roundToInt().coerceAtLeast(1)

    /** The width that keeps the screen's shape for a window [height] tall. */
    fun widthFor(height: Int, aspect: Float): Int = (height / aspect).roundToInt().coerceAtLeast(1)

    /** [width] brought inside [bounds], with the height that keeps the screen's shape. */
    fun fit(width: Int, aspect: Float, bounds: PreviewBounds): PreviewSize {
        val maxWidth = bounds.maxWidth.coerceAtLeast(bounds.minWidth)
        val maxHeight = bounds.maxHeight.coerceAtLeast(bounds.minHeight)
        // A width whose height would run off the screen is brought back to what the height allows.
        val byHeight = widthFor(maxHeight, aspect)
        val wanted = width.coerceIn(bounds.minWidth, maxWidth).coerceAtMost(byHeight.coerceAtLeast(bounds.minWidth))
        return PreviewSize(wanted, heightFor(wanted, aspect))
    }

    /** Where a window of [width] × [height] may sit, kept fully inside the usable area. */
    fun place(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): Pair<Int, Int> {
        val maxX = (right - width).coerceAtLeast(left)
        val maxY = (bottom - height).coerceAtLeast(top)
        return x.coerceIn(left, maxX) to y.coerceIn(top, maxY)
    }

    /** The preview as it opens: [width] across, at ([x], [y]), inside [bounds] and the usable area. */
    fun open(
        x: Int,
        y: Int,
        width: Int,
        aspect: Float,
        bounds: PreviewBounds,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): PreviewWindowState {
        val size = fit(width, aspect, bounds)
        val (cx, cy) = place(x, y, size.width, size.height, left, top, right, bottom)
        return PreviewWindowState(cx, cy, size.width, size.height)
    }

    /**
     * A drag of the corner handle: the axis that moved further decides the new size, so dragging across or down
     * both grow the window, and the screen's shape is kept either way.
     */
    fun dragResize(
        start: PreviewSize,
        dx: Int,
        dy: Int,
        aspect: Float,
        bounds: PreviewBounds,
    ): PreviewSize {
        val across = abs(dx)
        val down = abs((dy / aspect).roundToInt())
        val wanted = if (across >= down) start.width + dx else start.width + (dy / aspect).roundToInt()
        return fit(wanted, aspect, bounds)
    }

    /** One press of the − ([step] < 0) or + ([step] > 0) button: [step] pixels of width. */
    fun zoom(start: PreviewSize, step: Int, aspect: Float, bounds: PreviewBounds): PreviewSize =
        fit(start.width + step, aspect, bounds)

    /** The window moved by a drag's delta, kept on screen. */
    fun moved(
        state: PreviewWindowState,
        dx: Int,
        dy: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): PreviewWindowState {
        val (x, y) = place(state.x + dx, state.y + dy, state.width, state.height, left, top, right, bottom)
        return state.copy(x = x, y = y)
    }

    /** The size the − / + buttons and the handle work from (the last size the user chose, even while folded). */
    fun workingSize(state: PreviewWindowState): PreviewSize =
        if (state.folded) PreviewSize(state.unfoldedWidth, state.unfoldedHeight) else PreviewSize(state.width, state.height)

    /** A resize while folded changes what the chip brings back, not the chip. */
    fun resized(state: PreviewWindowState, size: PreviewSize): PreviewWindowState =
        if (state.folded) state.copy(unfoldedWidth = size.width, unfoldedHeight = size.height)
        else state.copy(width = size.width, height = size.height)

    /** Folded to a chip of [chipWidth] × [chipHeight], remembering the size to come back to. */
    fun fold(
        state: PreviewWindowState,
        chipWidth: Int,
        chipHeight: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): PreviewWindowState {
        if (state.folded) return state
        val (x, y) = place(state.x, state.y, chipWidth, chipHeight, left, top, right, bottom)
        return state.copy(
            x = x,
            y = y,
            width = chipWidth,
            height = chipHeight,
            folded = true,
            unfoldedWidth = state.width,
            unfoldedHeight = state.height,
        )
    }

    /** Unfolded again to the size the chip remembered, inside [bounds] and the usable area. */
    fun unfold(
        state: PreviewWindowState,
        aspect: Float,
        bounds: PreviewBounds,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): PreviewWindowState {
        if (!state.folded) return state
        val size = fit(state.unfoldedWidth, aspect, bounds)
        val (x, y) = place(state.x, state.y, size.width, size.height, left, top, right, bottom)
        return state.copy(x = x, y = y, width = size.width, height = size.height, folded = false)
    }
}
