package com.phoneuse.ui.split

import com.phoneuse.ui.fold.Posture

/** What the split view's work pane shows. */
enum class WorkViewerMode {
    /** The Shizuku VirtualDisplay / overlay display: the second screen Daisy is working on. */
    BACKGROUND,

    /** The phone's own screen, as the task operates it (the live task stream). */
    MIRROR,

    /** v0.0.84: the user's PC, as the last pc_screenshot / pc_screen showed it. */
    PC,

    /** No task running and no background app: the empty state and the last completed snapshot. */
    IDLE,
}

/** Where a displayW×displayH picture lands inside a view with ContentScale.Fit. */
data class FitBox(val left: Float, val top: Float, val scale: Float) {
    fun x(px: Float): Float = left + px * scale
    fun y(py: Float): Float = top + py * scale
}

/**
 * v0.0.84: the large-screen two-pane task workspace. Pure rules, so they are unit-tested without a device.
 *
 * From Material 3's Expanded width (840dp: a tablet in landscape, a DeX window, a large split window) the chat and
 * the task screen sit side by side: chat on the left (~45%), the live task viewer on the right (~55%). Phones and
 * narrow windows (< 840dp) keep the v0.0.83 single-screen Daisy Bloom layout unchanged.
 */
object SplitLayoutPolicy {
    /** Material 3 window size class Expanded. */
    const val EXPANDED_WIDTH_DP = 840

    /** Width share of the left (chat) pane by default and the range the divider can be dragged to. */
    const val LEFT_FRACTION = 0.45f
    const val MIN_FRACTION = 0.30f
    const val MAX_FRACTION = 0.70f

    /**
     * [collapsed]: the user folded the work pane away with its collapse button.
     * A tabletop posture (half-opened with a horizontal hinge) keeps the flex layout instead: the hinge splits the
     * screen top and bottom, which is not where a left/right split belongs.
     */
    fun shouldUseSplitLayout(
        screenWidthDp: Int,
        posture: Posture,
        collapsed: Boolean = false,
        isChatScreen: Boolean = true,
    ): Boolean = isChatScreen && !collapsed && screenWidthDp >= EXPANDED_WIDTH_DP && posture != Posture.TABLETOP

    /** Whether the width alone is in the Expanded class (the viewer's background toggle default follows this). */
    fun isExpandedWidth(screenWidthDp: Int): Boolean = screenWidthDp >= EXPANDED_WIDTH_DP

    fun clampFraction(fraction: Float): Float = fraction.coerceIn(MIN_FRACTION, MAX_FRACTION)

    /**
     * Which screen the work pane shows:
     * - while a task runs: the background screen when this run used it (and its frames are readable), else the main
     *   screen mirror;
     * - when idle: the background screen if an app is still sitting on it, else the empty state with the last
     *   completed snapshot.
     * A background display whose frames cannot be read (captureFailed) falls back to the main mirror / idle state.
     */
    fun viewerMode(
        running: Boolean,
        backgroundActive: Boolean,
        backgroundUsedByRun: Boolean,
        backgroundRunningApp: Boolean,
        backgroundCaptureFailed: Boolean,
        pcActive: Boolean = false,
    ): WorkViewerMode = when {
        // A fresh PC screenshot (pc_screenshot / pc_screen, within 90 s) is what the viewer shows: the PC is the
        // screen being worked on then.
        pcActive -> WorkViewerMode.PC
        running && backgroundActive && backgroundUsedByRun && !backgroundCaptureFailed -> WorkViewerMode.BACKGROUND
        running -> WorkViewerMode.MIRROR
        backgroundActive && backgroundRunningApp && !backgroundCaptureFailed -> WorkViewerMode.BACKGROUND
        else -> WorkViewerMode.IDLE
    }

    /** ContentScale.Fit placement of a display picture inside the view. */
    fun fitTransform(displayW: Int, displayH: Int, viewW: Float, viewH: Float): FitBox {
        if (displayW <= 0 || displayH <= 0 || viewW <= 0f || viewH <= 0f) return FitBox(0f, 0f, 0f)
        val scale = minOf(viewW / displayW, viewH / displayH)
        return FitBox((viewW - displayW * scale) / 2f, (viewH - displayH * scale) / 2f, scale)
    }

    /** Elapsed run time as m:ss. */
    fun elapsedText(elapsedMs: Long): String {
        val total = elapsedMs.coerceAtLeast(0L) / 1000L
        return "%d:%02d".format(total / 60L, total % 60L)
    }

    /** A short "how long ago" label for the last completed snapshot. */
    fun agoText(ageMs: Long): String {
        val s = ageMs.coerceAtLeast(0L) / 1000L
        return when {
            s < 10 -> "방금 전"
            s < 60 -> "${s}초 전"
            s < 3600 -> "${s / 60}분 전"
            s < 86400 -> "${s / 3600}시간 전"
            else -> "${s / 86400}일 전"
        }
    }
}
