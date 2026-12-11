package com.phoneuse.overlay

/**
 * Which of the overlay's windows are on screen and take touches at a given moment, from the counters
 * [OverlayManager] keeps. Kept apart from the manager so the rules can be read, and checked, without a device.
 */
object DockLayers {

    /**
     * The dock's card stays drawn through a gesture that passes under it and through its own 🎤: only a capture must
     * not see it. A tap aimed at the app under the dock is let through by making the window untouchable for that
     * gesture ([dockTouchable]), never by fading the dock out and back — that blink, with its re-layout, was the
     * input bar shaking while Daisy worked.
     */
    fun dockOpaque(dockHideDepth: Int, captureDepth: Int): Boolean = captureDepth == 0

    /**
     * A gesture aimed under the dock (a bottom bar's button) must reach the app, not the dock's card: the window only
     * stops taking touches for that one gesture, and keeps its place and its drawing.
     */
    fun dockTouchable(dockHideDepth: Int): Boolean = dockHideDepth == 0

    /**
     * The blocker never takes a touch, even while the run holds the screen: the user can still scroll and tap the app
     * they are looking at during a task. Their touch is not lost to the run either - it is noticed from the
     * accessibility events it makes (see [OverlayManager.onUserInteraction]), which hold the run for a moment and then
     * let it go on by itself from the screen the user left. A pass-through gesture and a paused run send their touches
     * to the app for the same reason. The rule stays a function so it is written down in one place, and tested.
     */
    fun blockerTouchable(blocking: Boolean, passDepth: Int): Boolean = false
}
