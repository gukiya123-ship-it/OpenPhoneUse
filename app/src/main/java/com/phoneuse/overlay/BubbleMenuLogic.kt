package com.phoneuse.overlay

/** A rectangle on screen in raw pixels. */
data class OverlayBox(val x: Int, val y: Int, val width: Int, val height: Int) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height
}

/**
 * Where the floating button's two-button menu goes when the button is tapped: beside the button, on the side that
 * has room for it, and inside the usable area. Kept apart from the window code so the placement can be checked
 * without a device.
 *
 * Coordinates are raw screen pixels; [left], [top], [right], [bottom] are the usable area inside the system bars
 * and the cutout.
 */
object BubbleMenuLogic {

    /**
     * The menu's frame for a button of [size] at ([bubbleX], [bubbleY]). It opens on the button's outside edge (the
     * side away from the screen edge the button is snapped to) when that side has room, and is otherwise slid back
     * inside the usable area so no part of it is off screen.
     */
    fun place(
        bubbleX: Int,
        bubbleY: Int,
        bubbleSize: Int,
        width: Int,
        height: Int,
        gap: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): OverlayBox {
        val roomRight = right - (bubbleX + bubbleSize + gap)
        val roomLeft = bubbleX - gap - left
        val opensRight = when {
            roomRight >= width -> true
            roomLeft >= width -> false
            // Neither side takes it whole: the roomier one, so it covers as little of the button as possible.
            else -> roomRight >= roomLeft
        }
        val wanted = if (opensRight) bubbleX + bubbleSize + gap else bubbleX - gap - width
        val maxX = (right - width).coerceAtLeast(left)
        val x = wanted.coerceIn(left, maxX)
        val maxY = (bottom - height).coerceAtLeast(top)
        val y = bubbleY.coerceIn(top, maxY)
        return OverlayBox(x, y, width, height)
    }

    /** A tap on the button: the two buttons unfold when they are away, and fold when they are out. */
    fun toggled(open: Boolean): Boolean = !open
}
