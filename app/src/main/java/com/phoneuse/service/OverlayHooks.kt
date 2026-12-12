package com.phoneuse.service

import com.phoneuse.screen.Bounds

/** Implemented by the overlay manager so gestures and screenshots are not blocked or polluted by it. */
interface OverlayHooks {
    suspend fun <T> passThrough(starts: List<Pair<Int, Int>>, block: suspend () -> T): T
    suspend fun <T> hiddenForCapture(block: suspend () -> T): T

    /** Takes input focus away from the dock so keys and the IME go to the app underneath. */
    suspend fun releaseInputFocus()

    /** Shows where the agent touches: a ripple at ([x], [y]), a trail to ([x2], [y2]) for a swipe. Visual only. */
    fun showTouch(x: Int, y: Int, x2: Int? = null, y2: Int? = null, long: Boolean = false) = Unit

    /**
     * The agent itself acted in the app (typed, pressed a key, used an accessibility action). The accessibility events
     * just after it are not a user's touch, so they must not hold the run (see OverlayManager.onUserInteraction).
     */
    fun markAgentAction() = Unit

    /**
     * The agent itself scrolled: the list keeps reporting scroll events while it glides after the swipe, and those are
     * the agent's too (see OverlayManager.onUserInteraction, AGENT_SCROLL_TAIL_MS).
     */
    fun markAgentScroll() = Unit

    /**
     * Shows the element the agent is acting on — an outline around [bounds] with what it is about to do ([verb])
     * and the element's [label] — so the user can see the step on the app's own screen. Visual only; null bounds
     * clears it.
     */
    fun showAction(bounds: Bounds?, label: String?, verb: String? = null) = Unit
}
