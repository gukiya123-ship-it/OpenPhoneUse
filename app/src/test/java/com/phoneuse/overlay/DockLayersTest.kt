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

    @Test fun aGestureUnderTheDockLetsTheTouchThroughWithoutHidingIt() {
        // No blink: the dock stays drawn where it is (no alpha change, no re-layout); only the window stops taking
        // touches for the length of that one gesture, so the app under it gets the tap.
        assertTrue(DockLayers.dockOpaque(dockHideDepth = 1, captureDepth = 0))
        assertFalse(DockLayers.dockTouchable(dockHideDepth = 1))
    }

    @Test fun aCaptureHidesTheDockButKeepsItTouchableForItsOwnFrame() {
        assertFalse(DockLayers.dockOpaque(dockHideDepth = 0, captureDepth = 1))
        // Only alpha changes: a hidden-by-capture dock still commits its next frame promptly.
        assertTrue(DockLayers.dockTouchable(dockHideDepth = 0))
    }

    @Test fun theBlockerNeverTakesATouchSoTheScreenStaysTheUsers() {
        // The user may scroll and tap the app while a task works; their touch is noticed from the app's own
        // accessibility events instead (see OverlayManager.onUserInteraction).
        assertFalse(DockLayers.blockerTouchable(blocking = true, passDepth = 0))
        assertFalse(DockLayers.blockerTouchable(blocking = false, passDepth = 0))
        assertFalse(DockLayers.blockerTouchable(blocking = true, passDepth = 1))
    }
}
