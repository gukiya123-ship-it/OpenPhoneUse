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
 * It is one flag for the process, and the end of a run clears it (v0.0.75): the switch is meant for the task at hand
 * ("가이드 모드로 알려 줘"), and a flag that outlived the run left the next, ordinary task pointing at the screen
 * instead of doing it — with no switch turned on by the user that would explain it.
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
     * The tools that become a pointing gesture while the mode is on. Everything else still runs: looking around is not
     * taking the decision away from him, pressing the button is.
     */
    val ACTING: Set<String> = setOf("tap", "long_press", "type_text")

    /**
     * The steps that move the screen rather than press something on it (v0.0.75): a scroll, opening another app, going
     * back. In guide mode these turned the phone by themselves while the press beside them only pointed, so a run that
     * was supposed to walk the user through scrolled his list and switched his app — the opposite of the promise. They
     * point (or say) now and the user moves the screen himself.
     */
    val MOVING: Set<String> = setOf("scroll", "scroll_until", "open_app")

    /** The keys of `press_key` that leave the screen: the user presses those himself too. Volume and camera do not. */
    val NAV_KEYS: Set<String> = setOf("back", "home", "recents")

    fun intercepts(tool: String): Boolean = _on.value && tool in ACTING

    /** Whether this step is a screen move the user should make himself while the mode is on. */
    fun redirects(tool: String, key: String? = null): Boolean =
        _on.value && if (tool == "press_key") key in NAV_KEYS else tool in MOVING

    /** The one line the model is given while the mode is on, so it knows why nothing was pressed. */
    fun notice(): String = "GUIDE MODE ON: taps, long presses and typing only point at the control on the screen, and " +
        "scrolls, going back and opening apps are left to the user too; the user moves and presses himself. Say in one " +
        "short Korean sentence what to do, and stop."
}
