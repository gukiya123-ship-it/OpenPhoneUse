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
}
