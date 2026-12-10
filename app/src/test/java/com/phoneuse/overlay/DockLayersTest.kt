package com.phoneuse.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DockLayersTest {

    @Test fun aDictationNeverHidesTheDock() {
        // The 🎤 used to hide the working card; its panel is drawn in the dock's own window instead.
        assertTrue(DockLayers.dockOpaque(dockHideDepth = 0, captureDepth = 0))
        assertTrue(DockLayers.dockTouchable(dockHideDepth = 0))
    }

    @Test fun aGestureUnderTheDockHidesItAndLetsTheTouchThrough() {
        assertFalse(DockLayers.dockOpaque(dockHideDepth = 1, captureDepth = 0))
        assertFalse(DockLayers.dockTouchable(dockHideDepth = 1))
    }

    @Test fun aCaptureHidesTheDockButKeepsItTouchableForItsOwnFrame() {
        assertFalse(DockLayers.dockOpaque(dockHideDepth = 0, captureDepth = 1))
        // Only alpha changes: a hidden-by-capture dock still commits its next frame promptly.
        assertTrue(DockLayers.dockTouchable(dockHideDepth = 0))
    }

    @Test fun theBlockerTakesTouchesWhileTheUserDictates() {
        // A tap meant for the app must not land in it mid-sentence.
        assertTrue(DockLayers.blockerTouchable(blocking = true, passDepth = 0))
    }

    @Test fun aPausedRunLeavesTheScreenToTheApp() {
        assertFalse(DockLayers.blockerTouchable(blocking = false, passDepth = 0))
    }

    @Test fun aGesturePassesThroughTheBlocker() {
        assertFalse(DockLayers.blockerTouchable(blocking = true, passDepth = 1))
    }
}
