package com.phoneuse.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The user takes the phone while the agent works. The run holds at its next step boundary instead of being
 * cancelled: the screen belongs to the user, and Resume sends the agent on from the screen the user left it on.
 *
 * The hold sits between steps, so nothing is ever left half done: a step is either finished or not started. The
 * caller re-reads the screen after [await] reports that it waited, because what the model was about to act on may
 * have been changed or replaced under its fingers.
 */
class PauseGate {
    private val hold = MutableStateFlow(false)

    /**
     * Set when the user takes the phone and cleared by the first [await] after it. A Resume that lands before the
     * loop reached its hold (while a model call is still in flight) must still make it re-read the screen, so the
     * step chosen on the user's screen is not run and nothing is decided on a screen they changed.
     */
    private val tookOver = AtomicBoolean(false)

    val paused: Boolean get() = hold.value

    /** Asks the run to hold at its next step. Safe from any thread (the overlay's button, a touch on the screen). */
    fun pause() {
        tookOver.set(true)
        hold.value = true
    }

    fun resume() {
        hold.value = false
    }

    /**
     * Suspends while paused; true once after a pause, i.e. the user had the phone and the screen may have changed,
     * so the caller re-reads it (also when the resume already came while the loop was busy elsewhere).
     */
    suspend fun await(): Boolean {
        if (hold.value) hold.first { !it }
        return tookOver.getAndSet(false)
    }
}
