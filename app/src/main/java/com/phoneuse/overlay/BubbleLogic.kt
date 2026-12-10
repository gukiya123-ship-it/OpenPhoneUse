package com.phoneuse.overlay

/** Where the floating button sits, in raw screen pixels. */
data class BubbleSpot(val x: Int, val y: Int)

/** What the floating button's panel does with the text the user sent. */
enum class BubbleCommand {
    /** No run is going: the text starts a new conversation (a new task). */
    START,

    /** A run is going: the text joins it as the user's next instruction. */
    STEER,

    /** The run is paused: the text joins it and the run carries on from the screen in front. */
    STEER_AND_RESUME,

    /** Nothing to send (blank text). */
    NONE,
}

/** What the floating button shows on its face. It is the daisy now, not the fork's phone mark. */
enum class BubbleMark { DAISY }

/**
 * The floating button's geometry and its panel's sending rule, apart from the window code so both can be
 * checked without a device. Coordinates are raw screen pixels; [left], [top], [right], [bottom] are the
 * usable area inside the system bars and the cutout.
 */
object BubbleLogic {
    /**
     * The mark on the button: the app's daisy ([BubbleMark.DAISY]). Kept as a rule here so a change of face is a
     * change of this one answer, which the button's drawing and the tests both read.
     */
    fun mark(): BubbleMark = BubbleMark.DAISY

    /** Keeps a dragged button of [size] square inside the usable area. */
    fun clamp(x: Int, y: Int, size: Int, left: Int, top: Int, right: Int, bottom: Int): BubbleSpot {
        val maxX = (right - size).coerceAtLeast(left)
        val maxY = (bottom - size).coerceAtLeast(top)
        return BubbleSpot(x.coerceIn(left, maxX), y.coerceIn(top, maxY))
    }

    /** The x that puts the button against the nearer edge, [edge] pixels in from it. */
    fun snapX(x: Int, size: Int, left: Int, right: Int, edge: Int): Int {
        val center = x + size / 2
        return if (center * 2 <= left + right) left + edge else right - edge - size
    }

    /**
     * The button's place as fractions of the area it can move in (0..1, 0 is the top-left corner), so it comes
     * back to the same spot on a screen of another size or after a rotation.
     */
    fun fractions(x: Int, y: Int, size: Int, left: Int, top: Int, right: Int, bottom: Int): Pair<Float, Float> {
        val spanX = (right - left - size).coerceAtLeast(1)
        val spanY = (bottom - top - size).coerceAtLeast(1)
        return ((x - left).toFloat() / spanX).coerceIn(0f, 1f) to ((y - top).toFloat() / spanY).coerceIn(0f, 1f)
    }

    /** The stored fractions as a clamped screen position. */
    fun fromFractions(
        fractionX: Float,
        fractionY: Float,
        size: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): BubbleSpot {
        val spanX = (right - left - size).coerceAtLeast(1)
        val spanY = (bottom - top - size).coerceAtLeast(1)
        val x = left + (fractionX.coerceIn(0f, 1f) * spanX).toInt()
        val y = top + (fractionY.coerceIn(0f, 1f) * spanY).toInt()
        return clamp(x, y, size, left, top, right, bottom)
    }

    /**
     * What sending [text] from the panel means right now: a paused run takes it as the instruction that carries
     * on, a running one as an instruction to steer with, and with nothing running it starts a task.
     */
    fun command(running: Boolean, paused: Boolean, text: String): BubbleCommand = when {
        text.isBlank() -> BubbleCommand.NONE
        running && paused -> BubbleCommand.STEER_AND_RESUME
        running -> BubbleCommand.STEER
        else -> BubbleCommand.START
    }
}
