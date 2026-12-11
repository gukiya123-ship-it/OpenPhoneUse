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

    @Test fun theDockIsLiftedOutOfTheNavigationBar() {
        // A 2400px screen with a 132px three-button bar: a dock whose bottom is at 2400 is 132px too low.
        assertEquals(132, OverlayGeometry.dockLift(2400, 132, 2400))
        // A dock that already ends above the bar stays where it is.
        assertEquals(0, OverlayGeometry.dockLift(2400, 132, 2268))
        assertEquals(0, OverlayGeometry.dockLift(2400, 132, 2100))
        // A thin gesture bar counts too, and no bar at all leaves the dock alone.
        assertEquals(24, OverlayGeometry.dockLift(2400, 24, 2400))
        assertEquals(0, OverlayGeometry.dockLift(2400, 0, 2400))
        // A dock that somehow hangs past the screen is lifted by the overlap, never by more than it hangs.
        assertEquals(150, OverlayGeometry.dockLift(2400, 132, 2418))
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
