package com.phoneuse.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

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

    val paused: Boolean get() = hold.value

    /** Asks the run to hold at its next step. Safe from any thread (the overlay's button, a touch on the screen). */
    fun pause() {
        hold.value = true
    }

    fun resume() {
        hold.value = false
    }

    /** Suspends while paused; true when it actually held, i.e. the screen may have been changed meanwhile. */
    suspend fun await(): Boolean {
        if (!hold.value) return false
        hold.first { !it }
        return true
    }
}
