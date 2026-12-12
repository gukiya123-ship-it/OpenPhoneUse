package com.phoneuse.overlay

/**
 * Tells the agent's own accessibility events apart from a person's hand on the phone.
 *
 * The dock used to hold the run whenever an app reported a tap or a scroll, because that is the only way it can notice
 * a finger while the touch blocker lets every touch through to the app. But the agent's own actions make the very same
 * events: an accessibility `ACTION_CLICK` makes the app report `TYPE_VIEW_CLICKED`, and a scroll gesture keeps reporting
 * `TYPE_VIEW_SCROLLED` while the list glides for up to a second after the finger (the agent's swipe) is lifted. Each one
 * counted as a hand on the phone and held the run for the whole touch grace — 1.8 s — at the next step boundary, and
 * then made the step re-read a screen nobody had touched.
 *
 * So an event that arrives inside the tail of the agent's own action is the agent's: [ACTION_TAIL_MS] after a click, a
 * typing or a system action, [SCROLL_TAIL_MS] after a scroll (its fling is longer). Kept here, without any Android
 * type, so the rule can be read and checked without a device.
 */
object TouchTail {
    /** How long after the agent's own click, typing or system action its events may still arrive. */
    const val ACTION_TAIL_MS = 400L

    /** How long after the agent's own scroll or swipe its scroll events may still arrive (a fling glides). */
    const val SCROLL_TAIL_MS = 1_200L

    /** The window that belongs to [type] of event, both measured from the agent's own last action. */
    fun tailMs(isScroll: Boolean): Long = if (isScroll) SCROLL_TAIL_MS else ACTION_TAIL_MS

    /**
     * Whether an event at [now] is the agent's own: inside a gesture it is making ([passDepth] > 0), or inside the tail
     * of the matching kind of action ([lastActionAt], [lastScrollAt]; a time of [NEVER] means it never acted that way).
     */
    fun isAgentEvent(
        now: Long,
        isScroll: Boolean,
        lastActionAt: Long,
        lastScrollAt: Long,
        passDepth: Int,
    ): Boolean {
        if (passDepth > 0) return true
        val since = if (isScroll) maxOf(lastActionAt, lastScrollAt) else lastActionAt
        if (since == NEVER) return false
        return now - since < tailMs(isScroll)
    }

    /** A time that never happened (the counters start at 0, so this is "not yet"). */
    const val NEVER = Long.MIN_VALUE
}
