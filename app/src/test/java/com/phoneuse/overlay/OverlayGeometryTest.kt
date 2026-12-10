package com.phoneuse.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayGeometryTest {

    @Test fun theBlockerStopsAboveTheNavigationBar() {
        assertEquals(2400 - 132, OverlayGeometry.blockerHeight(2400, 132))
    }

    @Test fun aScreenWithoutANavigationBarIsBlockedWhole() {
        assertEquals(2400, OverlayGeometry.blockerHeight(2400, 0))
        // A reported inset larger than the screen still leaves a window with height.
        assertEquals(1, OverlayGeometry.blockerHeight(100, 900))
        // Nonsense (a negative inset) never makes the blocker taller than the screen.
        assertEquals(100, OverlayGeometry.blockerHeight(100, -20))
    }

    @Test fun theThreeNavigationButtonsStayTheUsersForTheWholeRun() {
        // A three-button bar (about 48dp at 2.75x) is left free, and the blocker ends exactly where it starts.
        val screen = 2400
        val nav = 132
        assertEquals(screen - nav, OverlayGeometry.blockerHeight(screen, nav))
        // A gesture bar (a thin inset) is left free too, so its swipe never lands on the blocker.
        assertEquals(screen - 24, OverlayGeometry.blockerHeight(screen, 24))
        // Re-applied after a rotation or a fold: the same answer for the new screen.
        assertEquals(1600 - 132, OverlayGeometry.blockerHeight(1600, 132))
    }
}
