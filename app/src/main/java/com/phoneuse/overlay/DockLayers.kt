package com.phoneuse.overlay

/**
 * Which of the overlay's windows are on screen and take touches at a given moment, from the counters
 * [OverlayManager] keeps. Kept apart from the manager so the rules can be read, and checked, without a device.
 */
object DockLayers {

    /**
     * The dock's card stays drawn unless a gesture has to pass under it or a capture must not see it. Its own
     * 🎤 never hides it: the listening panel is drawn in the same card stack, above the keyboard with the
     * working card on top of it.
     */
    fun dockOpaque(dockHideDepth: Int, captureDepth: Int): Boolean = dockHideDepth == 0 && captureDepth == 0

    /** A gesture aimed under the dock (a bottom bar's button) must reach the app, not the dock's card. */
    fun dockTouchable(dockHideDepth: Int): Boolean = dockHideDepth == 0

    /**
     * The blocker takes every touch while the run holds the screen, and keeps doing so while the user dictates:
     * a tap meant for the app behind must not land in it mid-sentence. A pass-through gesture and a paused run
     * leave the screen to the app.
     */
    fun blockerTouchable(blocking: Boolean, passDepth: Int): Boolean = blocking && passDepth == 0
}
