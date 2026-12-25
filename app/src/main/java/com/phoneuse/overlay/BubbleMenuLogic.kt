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

    /** What one row of the menu does. */
    enum class Row {
        /** An order in the chat (a hold on it speaks instead). */
        ORDER,

        /** The run in progress: hold it where it stands, or let it go on. */
        PAUSE,

        /** The run in progress: stop it. */
        STOP,

        /** A live voice call: start one, or go back to the one that is up. */
        CALL,

        /** v0.0.85: the background screen preview (system-overlay PIP) — one tap opens it, another closes it. */
        SCREEN,
    }

    /** One more row is this tall (a 22dp mark, its padding and the gap between rows). */
    const val ROW_DP = 40

    /**
     * The rows the menu shows now (v0.0.72). The order is always there; the run's pause and stop join it only while a
     * task is in progress — that is what makes the button the run's own control now that the dock no longer covers the
     * bottom of the screen (the owner: "플로팅 버튼 안에 일시정지, 중단 버튼 추가로 만들어주고" and, later, a call
     * button too). The call row is always there: a call is one tap from wherever the user is. The [Row.SCREEN] row
     * (v0.0.85: "플로팅 버튼 [화면] 1탭으로 백그라운드 오버레이 PIP를 바로 열고 닫게") is always there too, so the preview
     * opens and closes from above any app without going back to Daisy.
     */
    fun rows(running: Boolean): List<Row> = buildList {
        add(Row.ORDER)
        if (running) {
            add(Row.PAUSE)
            add(Row.STOP)
        }
        add(Row.SCREEN)
        add(Row.CALL)
    }

    /**
     * The menu frame's height for [rowCount] rows: the one-row frame plus a row for each one after it. The placement
     * needs the real height, or the box would run off the bottom of the screen on the rows a run adds.
     */
    fun frameHeight(baseDp: Int, rowCount: Int): Int = baseDp + (rowCount - 1).coerceAtLeast(0) * ROW_DP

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
