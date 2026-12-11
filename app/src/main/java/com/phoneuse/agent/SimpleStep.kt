package com.phoneuse.agent

import com.phoneuse.screen.CompressedScreen

/**
 * Whether the next decision is plainly simple, so the worker can think at [StepEffort.LOW] instead of [StepEffort.MEDIUM].
 *
 * The signal is the step that just ran and the screen it left: a mechanical step (a tap, a key, a scroll, an app
 * opened) that came back OK and a screen with only a handful of actionable controls. On such a screen the next
 * move is nearly always one of the few things to tap, so the fuller effort mostly buys latency — which is exactly
 * what a user watching the phone notices.
 *
 * It is only ever a lower bound: a step that has to recover, a first step worth a plan, a long request or a risky
 * one goes up to [StepEffort.HIGH]/[StepEffort.MAX] whatever this says (see [StepEffort.of]), and a user who chose a
 * higher effort keeps it. A screen with many controls, a screen the app could not read, and any step that did not
 * come back OK are never simple: there the choice between similar controls is what the effort is for.
 */
object SimpleStep {
    /** At most this many actionable controls make a screen's next move obvious. */
    const val MAX_ACTIONS = 12

    /** Steps that only move the screen along; anything else (a batch, a card, a question) keeps the normal effort. */
    private val MECHANICAL = setOf("tap", "long_press", "scroll", "press_key", "wait", "open_app", "open_uri", "swipe")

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
        if (s.captureBlocked || s.listContinues) return false
        val actions = s.elements.values.count { it.isActionable }
        return actions in 1..MAX_ACTIONS
    }
}
