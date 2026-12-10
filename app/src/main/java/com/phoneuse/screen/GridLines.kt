package com.phoneuse.screen

/**
 * Where to draw the coordinate grid on a screenshot. The picture is scaled down from the display, but taps use real
 * screen pixels, so every line carries its real pixel value and the model can read a position off the image without
 * doing the maths.
 *
 * Used by the screenshot tool's `grid` option and by get_screen on a screen whose element tree is empty or unhelpful
 * (a game, a canvas, a photo editor).
 */
object GridLines {
    private val STEPS = listOf(50, 100, 200, 250, 500, 1000)

    /** One round step for both axes, so the squares stay square: the largest of [STEPS] that still gives about [target] lines on the long side. */
    fun stepFor(longSide: Int, target: Int = 12): Int = STEPS.firstOrNull { longSide / it <= target } ?: STEPS.last()

    /** Real pixel positions of the lines for a side of [extent] pixels, every [step] pixels. */
    fun marks(extent: Int, step: Int): List<Int> =
        if (extent <= 0 || step <= 0) emptyList() else (step until extent step step).toList()

    /** The value written at a line: the real pixel position, which is what a tap takes. */
    fun label(value: Int): String = value.toString()

    /** The note added to the tool output so the model knows the picture carries real pixel coordinates. */
    fun note(width: Int, height: Int): String {
        val step = stepFor(maxOf(width, height))
        return "Grid: lines every ${step}px, labelled with real screen pixels; the screen is ${width}x$height."
    }
}
