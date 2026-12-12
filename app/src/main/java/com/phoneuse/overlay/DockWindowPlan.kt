package com.phoneuse.overlay

/**
 * What the overlay's windows must be doing at a given moment, and — the part that matters for speed and for a still
 * input bar — what of it actually changed since it was last pushed to the window manager.
 *
 * `WindowManager.updateViewLayout` is not free: it is a call into the window manager, a new layout pass of the whole
 * window (a full-screen one for the blocker and the glow) and a surface transaction. The manager used to call it for
 * every window on every state change, and a state change happens around every gesture (`passThrough`) and around
 * every capture, so a run was re-laying out three windows twice per tap even though nothing had changed. The dock's
 * window is as tall as its content and pinned to the bottom edge, so those needless relayouts are also exactly what
 * made the field shake while the agent worked.
 *
 * Kept apart from the manager, without any Android type, so the rule can be read and checked without a device.
 */
object DockWindowPlan {

    /** What each window should do now. */
    data class Desired(
        val blockerTouchable: Boolean,
        val dockFocusable: Boolean,
        val dockTouchable: Boolean,
        val dockOpaque: Boolean,
        val borderOpaque: Boolean,
    )

    /** [Desired] as it was last applied; null before the windows were first laid out. */
    data class Applied(
        val blockerTouchable: Boolean,
        val dockFocusable: Boolean,
        val dockTouchable: Boolean,
        val dockOpaque: Boolean,
        val borderOpaque: Boolean,
    ) {
        fun toDesired() = Desired(blockerTouchable, dockFocusable, dockTouchable, dockOpaque, borderOpaque)
    }

    /** Which windows have to be touched this time. */
    data class Changes(val blocker: Boolean, val dock: Boolean, val border: Boolean) {
        val any: Boolean get() = blocker || dock || border
    }

    /**
     * The state the counters ask for. [inputFocusable] and [cardOpen] decide the dock's keys (a card or a typed-in
     * field needs Back), [dockHideDepth] whether a gesture passing under the dock has to be let through to the app,
     * [captureDepth] whether the screen is being photographed.
     */
    fun desired(
        blocking: Boolean,
        passDepth: Int,
        inputFocusable: Boolean,
        cardOpen: Boolean,
        dockHideDepth: Int,
        captureDepth: Int,
    ): Desired = Desired(
        blockerTouchable = DockLayers.blockerTouchable(blocking, passDepth),
        dockFocusable = inputFocusable || cardOpen,
        dockTouchable = DockLayers.dockTouchable(dockHideDepth),
        dockOpaque = DockLayers.dockOpaque(dockHideDepth, captureDepth),
        borderOpaque = captureDepth == 0,
    )

    /** The windows whose flags or alpha differ from [applied]; nothing to do when all three are false. */
    fun changes(applied: Applied?, now: Desired): Changes {
        if (applied == null) return Changes(blocker = true, dock = true, border = true)
        return Changes(
            blocker = applied.blockerTouchable != now.blockerTouchable,
            dock = applied.dockFocusable != now.dockFocusable ||
                applied.dockTouchable != now.dockTouchable ||
                applied.dockOpaque != now.dockOpaque,
            border = applied.borderOpaque != now.borderOpaque,
        )
    }
}
