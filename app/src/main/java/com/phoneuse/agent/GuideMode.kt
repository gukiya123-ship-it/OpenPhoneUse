package com.phoneuse.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Guide mode (v0.0.73, from Freefall and Tappy): the assistant stops pressing things and points at them instead.
 *
 * The owner already asked for the app to be able to do a whole task by itself, and it does. This is the other half of
 * that trust — a switch for when he would rather press the button himself: with the mode on, a tap, a long press or a
 * typed word becomes a mark on the screen ([com.phoneuse.overlay.GuideOverlay]) — the control boxed and numbered, an
 * arrow at the exact spot, a ring where the finger would land — and the step answers with the line the model reads to
 * tell him what to press. Nothing is pressed for him.
 *
 * It is one flag for the process, not a setting per run: it stays on until it is turned off (or the app is killed),
 * because somebody walking another person through a phone wants every following step to keep pointing.
 */
object GuideMode {
    private val _on = MutableStateFlow(false)

    /** Whether the run in progress points instead of pressing. */
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun set(value: Boolean) {
        _on.value = value
    }

    /** Turns the mode off, e.g. when the user's own turn in the chat starts over. */
    fun off() = set(false)

    /**
     * The tools that become a pointing gesture while the mode is on. Everything else (scroll, back, open an app)
     * still runs: looking around is not taking the decision away from him, pressing the button is.
     */
    val ACTING: Set<String> = setOf("tap", "long_press", "type_text")

    fun intercepts(tool: String): Boolean = _on.value && tool in ACTING

    /** The one line the model is given while the mode is on, so it knows why nothing was pressed. */
    fun notice(): String = "GUIDE MODE ON: taps, long presses and typing only point at the control on the screen; " +
        "the user presses it himself. Say in one short Korean sentence what to press, and stop."
}
