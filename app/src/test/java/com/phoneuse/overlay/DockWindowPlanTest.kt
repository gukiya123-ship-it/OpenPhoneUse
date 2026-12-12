package com.phoneuse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which windows the manager has to push to the window manager. Every needless push is a full-screen relayout of an
 * accessibility overlay and a surface transaction, around every gesture of every step.
 */
class DockWindowPlanTest {

    private fun desired(
        inputFocusable: Boolean = false,
        cardOpen: Boolean = false,
        passDepth: Int = 0,
        dockHideDepth: Int = 0,
        captureDepth: Int = 0,
        blocking: Boolean = true,
    ) = DockWindowPlan.desired(blocking, passDepth, inputFocusable, cardOpen, dockHideDepth, captureDepth)

    @Test fun theFirstApplyPushesEveryWindow() {
        val first = DockWindowPlan.changes(null, desired())
        assertTrue(first.blocker)
        assertTrue(first.dock)
        assertTrue(first.border)
    }

    @Test fun aGestureThatChangesNothingPushesNothing() {
        // This is what every tap and scroll of a run used to do: three window relayouts on entering the gesture and
        // three more on leaving it, though no flag and no alpha had changed.
        val applied = DockWindowPlan.Applied(
            blockerTouchable = false, dockFocusable = false, dockTouchable = true, dockOpaque = true, borderOpaque = true,
        )
        val insideGesture = DockWindowPlan.changes(applied, desired(passDepth = 1))
        assertFalse(insideGesture.any)
    }

    @Test fun aGestureUnderTheDockLetsTheTouchThrough() {
        val applied = DockWindowPlan.Applied(
            blockerTouchable = false, dockFocusable = false, dockTouchable = true, dockOpaque = true, borderOpaque = true,
        )
        val underDock = DockWindowPlan.changes(applied, desired(passDepth = 1, dockHideDepth = 1))
        assertTrue(underDock.dock)
        assertFalse(underDock.blocker)
        // The dock is not faded for it: it keeps drawing where it is (no second relayout when it comes back).
        assertFalse(underDock.border)
    }

    @Test fun aCaptureHidesTheDockAndTheGlowAndAHandsOverCardNeedsTheKeys() {
        val applied = DockWindowPlan.Applied(
            blockerTouchable = false, dockFocusable = false, dockTouchable = true, dockOpaque = true, borderOpaque = true,
        )
        val capture = DockWindowPlan.changes(applied, desired(captureDepth = 1))
        assertTrue(capture.dock)
        assertTrue(capture.border)
        val card = DockWindowPlan.changes(applied, desired(cardOpen = true))
        assertTrue(card.dock)
        assertFalse(card.border)
    }

    @Test fun theBlockerNeverTakesATouchSoItIsPushedOnlyOnce() {
        val state = desired(blocking = true, passDepth = 0)
        val applied = DockWindowPlan.Applied(
            state.blockerTouchable, state.dockFocusable, state.dockTouchable, state.dockOpaque, state.borderOpaque,
        )
        assertFalse(DockWindowPlan.changes(applied, desired(blocking = false)).blocker)
        assertFalse(DockWindowPlan.changes(applied, desired(passDepth = 2)).blocker)
    }

    @Test fun theStatePromisedByTheCountersMatchesTheDockRules() {
        val open = desired(cardOpen = true)
        assertTrue(open.dockFocusable)
        assertEquals(DockLayers.dockTouchable(0), open.dockTouchable)
        assertEquals(DockLayers.dockOpaque(0, 0), open.dockOpaque)
        assertEquals(DockLayers.blockerTouchable(true, 0), open.blockerTouchable)
    }
}
