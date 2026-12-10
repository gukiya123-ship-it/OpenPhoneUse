package com.phoneuse.security

/** A pixel on the screen. */
data class GridPoint(val x: Float, val y: Float)

/** A rectangle in pixels: where the 3×3 dots are drawn. */
data class GridFrame(val left: Float, val top: Float, val width: Float, val height: Float) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val centerX: Float get() = left + width / 2f
    val centerY: Float get() = top + height / 2f
}

/**
 * Where the nine dots of a lock screen's pattern are: the centre of each dot inside the area the pattern is drawn
 * in, and a sensible area when the lock screen does not expose the pattern view to accessibility.
 *
 * A lock screen lays the dots out as a 3×3 grid of equal cells with a dot in the middle of each cell, so a point's
 * centre is a fixed fraction of the frame — no measuring of individual dots is needed. Pure: coordinates only, so
 * the maths is tested without a device.
 */
object PatternGrid {
    /** Dots per side. */
    const val SIDE = 3

    /** The centre of [point] (0–8, reading order) inside [frame]; null when [point] is not on the grid. */
    fun center(point: Int, frame: GridFrame): GridPoint? {
        if (point < 0 || point > PatternLock.LAST_POINT) return null
        val col = point % SIDE
        val row = point / SIDE
        return GridPoint(
            x = frame.left + frame.width * (2 * col + 1) / (2f * SIDE),
            y = frame.top + frame.height * (2 * row + 1) / (2f * SIDE),
        )
    }

    /** All nine centres, reading order (0 top-left … 8 bottom-right). */
    fun centers(frame: GridFrame): List<GridPoint> = (0..PatternLock.LAST_POINT).map { center(it, frame)!! }

    /** The dot [x], [y] is nearest to, when the touch is close enough to be that dot; null when it is between dots. */
    fun pointAt(x: Float, y: Float, frame: GridFrame, radius: Float): Int? {
        var best = -1
        var bestDistance = Float.MAX_VALUE
        for (point in 0..PatternLock.LAST_POINT) {
            val c = center(point, frame) ?: continue
            val d = (c.x - x) * (c.x - x) + (c.y - y) * (c.y - y)
            if (d < bestDistance) {
                bestDistance = d
                best = point
            }
        }
        return if (best >= 0 && bestDistance <= radius * radius) best else null
    }

    /**
     * Whether a node in the accessibility tree is the lock screen's pattern view. Lock screens name it "pattern"
     * (AOSP and Samsung use `…:id/lockPatternView`) or a class such as `LockPatternView`; a few expose only a
     * spoken description ("pattern", "패턴").
     */
    fun isPatternNode(viewId: String?, className: String?, contentDescription: String?): Boolean {
        val id = viewId?.lowercase().orEmpty()
        val cls = className?.lowercase().orEmpty()
        val desc = contentDescription?.lowercase().orEmpty()
        return id.contains("pattern") ||
            cls.contains("lockpattern") || cls.contains("patternview") ||
            desc.contains("pattern") || desc.contains("패턴")
    }

    /**
     * Whether [frame] is shaped like the pattern view: roughly square, most of the screen's width, and not a
     * full-screen window. Used to prefer a real pattern view over a node that merely mentions a pattern (a hint
     * line, a settings row).
     */
    fun looksLikePattern(frame: GridFrame, screenWidth: Int, screenHeight: Int): Boolean {
        if (screenWidth <= 0 || screenHeight <= 0) return false
        if (frame.width <= 0f || frame.height <= 0f) return false
        val larger = maxOf(frame.width, frame.height)
        val smaller = minOf(frame.width, frame.height)
        if (larger / smaller > 1.6f) return false
        if (frame.width < screenWidth * 0.35f || frame.width > screenWidth * 0.98f) return false
        if (frame.height < screenHeight * 0.12f) return false
        return true
    }

    /**
     * Where the pattern is on a lock screen that shows nothing to accessibility. Android's own lock screen draws a
     * square of dots across most of the width, a little above the middle of the screen, so the same area is assumed
     * here: square, at most 78% of the width, centred horizontally, its centre at 40% of the height.
     */
    fun fallbackFrame(screenWidth: Int, screenHeight: Int): GridFrame {
        val w = screenWidth.coerceAtLeast(1).toFloat()
        val h = screenHeight.coerceAtLeast(1).toFloat()
        val side = minOf(w * 0.78f, h * 0.36f)
        return GridFrame(left = w / 2f - side / 2f, top = h * 0.40f - side / 2f, width = side, height = side)
    }
}
