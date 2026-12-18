package com.phoneuse.agent

import com.phoneuse.screen.CompressedScreen

/**
 * Whether the next decision is plainly simple, so the worker can think at [StepEffort.MINIMAL] instead of its own
 * level — the fast lane ([StepEffort.of]).
 *
 * The signal is the step that just ran and the screen it left: a mechanical step (a tap, typing, a key, a scroll, an
 * app opened) that came back OK on a screen that is not still loading and not a long list. On such a screen the next
 * move is nearly always one of the things already listed, so the fuller effort mostly buys latency — which is exactly
 * what a user watching the phone notices. v0.0.57 lifted the control count from 12 to [MAX_ACTIONS]: a real app
 * screen (KakaoTalk, Settings, Coupang, a browser) lists 20 to 80 buttons, so the old bound sent almost every step to
 * the slow model.
 *
 * It is only ever a lower bound: a step that has to recover, a first step worth a plan, a long request or a risky
 * one still goes up (see [StepEffort.of]), and a user who chose a higher effort keeps it. A screen the app could not
 * read, a list that continues past the screen and any step that did not come back OK are never simple: there the
 * choice between similar controls is what the effort is for.
 */
object SimpleStep {
    /**
     * At most this many actionable controls make a screen's next move obvious. v0.0.57: 12 was below an ordinary app
     * screen (20-80 controls), so the fast lane almost never ran; 60 covers a busy chat or shop screen while a long,
     * paging list still keeps the normal effort.
     */
    const val MAX_ACTIONS = 120

    /** Steps that only move the screen along; anything else (a batch, a card, a question) keeps the normal effort. */
    private val MECHANICAL = setOf(
        "tap", "long_press", "type_text", "scroll", "scroll_until", "press_key", "wait", "open_app", "open_uri", "swipe",
        "drag", "pinch", "pinch_in", "pinch_out",
    )

    /**
     * A simple step that needs no thinking at all ([StepEffort.NONE]): moving the screen (a scroll, a scroll_until), a
     * wait, or a key press. v0.0.77: a scroll_until and a key press joined the scroll — the next move is the same
     * mechanical one whichever of them just ran.
     */
    private val TRIVIAL = setOf("scroll", "scroll_until", "wait", "press_key")

    fun trivial(lastTool: String?): Boolean = lastTool in TRIVIAL

    /**
     * [lastTool] is the tool of the last step that ran, [lastOutput] its result and [screen] the screen it left
     * (null when the run has not seen one).
     */
    fun of(lastTool: String?, lastOutput: String?, screen: CompressedScreen?): Boolean {
        if (lastTool !in MECHANICAL) return false
        val output = lastOutput?.trimStart() ?: return false
        if (!output.startsWith("OK")) return false
        // A step that left a warning in its result (a STOPPED or an unchanged screen) is not a clean, simple step.
        if (output.startsWith("ERROR") || output.contains("STOPPED")) return false
        val s = screen ?: return false
        if (s.captureBlocked) return false
        // v0.0.77: a list that goes on past the screen (a shop, a chat) is still an ordinary screen: the next move is
        // nearly always the scroll or one of its listed controls, so it keeps the fast lane too.
        val actions = s.elements.values.count { it.isActionable }
        return actions in 1..MAX_ACTIONS
    }
}
