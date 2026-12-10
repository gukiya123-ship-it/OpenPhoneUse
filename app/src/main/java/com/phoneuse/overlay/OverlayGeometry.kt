package com.phoneuse.overlay

/**
 * The frame of the run's touch blocker, apart from the window code so it can be checked without a device.
 *
 * The blocker takes every touch that would reach the app while the agent works. The system navigation bar at the
 * bottom is not the app's: home, back and recents belong to the user even mid-run, so the blocker stops above them.
 */
object OverlayGeometry {

    /** The blocker's height on a screen of [screenHeight] with a navigation bar [navBarInset] tall at the bottom. */
    fun blockerHeight(screenHeight: Int, navBarInset: Int): Int =
        (screenHeight - navBarInset.coerceAtLeast(0)).coerceAtLeast(1)
}
