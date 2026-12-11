package com.phoneuse.overlay

/**
 * The frames the run's windows keep clear of the system, apart from the window code so they can be checked without a
 * device.
 *
 * The system navigation bar at the bottom is not the app's: home, back and recents belong to the user even mid-run, so
 * the blocker stops above it and the dock is lifted out of it. `fitInsetsTypes` on the window is the first way of
 * keeping clear; on some devices (Samsung overlay windows in particular) an accessibility overlay is still laid out
 * inside the bar, so the dock is measured against the bar it actually lands on and lifted when it overlaps (see
 * [dockLift]).
 */
object OverlayGeometry {

    /** The blocker's height on a screen of [screenHeight] with a navigation bar [navBarInset] tall at the bottom. */
    fun blockerHeight(screenHeight: Int, navBarInset: Int): Int =
        (screenHeight - navBarInset.coerceAtLeast(0)).coerceAtLeast(1)

    /**
     * How far (px) the dock must move up so its bottom edge stays above the navigation bar: [dockBottom] is the dock's
     * bottom on screen, [screenHeight] the display height and [navBarInset] the navigation bar's height (0 when the
     * device has none, or a thin gesture bar). 0 when it already clears the bar.
     */
    fun dockLift(screenHeight: Int, navBarInset: Int, dockBottom: Int): Int {
        val navTop = screenHeight - navBarInset.coerceAtLeast(0)
        return (dockBottom - navTop).coerceAtLeast(0)
    }
}
