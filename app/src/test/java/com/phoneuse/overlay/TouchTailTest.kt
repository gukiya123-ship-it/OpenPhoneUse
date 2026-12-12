package com.phoneuse.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The agent's own events must never hold the run. This is the rule that made a run of 0.0.37 to 0.0.50 wait 1.8 s at
 * the next step after almost every tap the agent made itself.
 */
class TouchTailTest {

    private val click = 10_000L
    private val scroll = 20_000L

    @Test fun theAgentsOwnTapIsNotAHandOnThePhone() {
        assertTrue(TouchTail.isAgentEvent(click + 80, isScroll = false, lastActionAt = click, lastScrollAt = 0, passDepth = 0))
        assertTrue(TouchTail.isAgentEvent(click + 380, isScroll = false, lastActionAt = click, lastScrollAt = 0, passDepth = 0))
        assertFalse(TouchTail.isAgentEvent(click + 500, isScroll = false, lastActionAt = click, lastScrollAt = 0, passDepth = 0))
    }

    @Test fun aFlingKeepsSendingScrollEventsLongAfterTheSwipe() {
        // The swipe ended, the list still glides: its scroll events are the agent's for longer than a tap's.
        assertTrue(TouchTail.isAgentEvent(scroll + 900, isScroll = true, lastActionAt = 0, lastScrollAt = scroll, passDepth = 0))
        assertTrue(TouchTail.isAgentEvent(scroll + 400, isScroll = true, lastActionAt = scroll - 100, lastScrollAt = 0, passDepth = 0))
        assertFalse(TouchTail.isAgentEvent(scroll + 1_500, isScroll = true, lastActionAt = 0, lastScrollAt = scroll, passDepth = 0))
        // And a click right after a scroll is still just a click.
        assertFalse(TouchTail.isAgentEvent(scroll + 600, isScroll = false, lastActionAt = 0, lastScrollAt = scroll, passDepth = 0))
    }

    @Test fun aHandInsideAGestureIsNeverTheUsers() {
        assertTrue(TouchTail.isAgentEvent(click + 5_000, isScroll = false, lastActionAt = 0, lastScrollAt = 0, passDepth = 1))
    }

    @Test fun aHandWithNoAgentActionBeforeItIsTheUsers() {
        assertFalse(TouchTail.isAgentEvent(30_000, isScroll = false, lastActionAt = 0, lastScrollAt = 0, passDepth = 0))
        assertFalse(TouchTail.isAgentEvent(30_000, isScroll = true, lastActionAt = 0, lastScrollAt = 0, passDepth = 0))
    }
}
