package com.phoneuse.overlay

/**
 * The user's hand on the phone while the agent works, apart from the window code so the timing can be checked
 * without a device.
 *
 * A finger on the blocker, or the caret in the dock's field, holds the run at its next step: the agent must never
 * start a tap or a read under the user's own finger. Letting go does not stop the run until Resume is pressed either
 * — after a short grace the run goes on by itself, so a stray tap costs a pause of a second rather than the rest of
 * the task. A new touch inside the grace cancels the resume, so two quick taps do not let the agent act between them.
 */
class TouchHold(private val graceMs: Long = GRACE_MS) {

    private var held = false
    private var resumeAt: Long? = null

    /** True while the hand is on: the run is held, but not "Paused" to the user. */
    val holding: Boolean get() = held

    /** When a pending resume is due, or null when held or idle. */
    val pendingAt: Long? get() = resumeAt

    /** A finger or caret went down at [now]. True when this started a new hold (so the run is asked to wait once). */
    fun down(now: Long): Boolean {
        val started = !held
        held = true
        resumeAt = null
        return started
    }

    /**
     * The hand is gone at [now]: the run may go on at `now + graceMs`. Returns that time, or null when nothing was
     * held (a release without a down, e.g. the caret leaving a field a tap already released).
     */
    fun up(now: Long): Long? {
        if (!held) return null
        held = false
        val at = now + graceMs
        resumeAt = at
        return at
    }

    /**
     * A touch the run only knows from the app's events (a tap, a scroll in the app's own controls) at [now]: the run
     * is held from now and the grace counts from this touch, so a hand that keeps scrolling keeps the run waiting.
     * Returns true when this started the hold, so the run is asked to wait once (see [OverlayManager.onUserInteraction]).
     */
    fun touch(now: Long): Boolean {
        // Only the events are seen, not the finger leaving: the hand counts as here at this moment, and the grace
        // counts from it, so a stream of them keeps the run waiting. A hold already counting from an earlier touch is
        // the same hold, not a new one.
        val started = resumeAt == null
        held = false
        resumeAt = now + graceMs
        return started
    }

    /** A fired timer: true when the grace has passed and no hand came back in the meantime. */
    fun due(now: Long): Boolean {
        val at = resumeAt ?: return false
        if (held || now < at) return false
        resumeAt = null
        return true
    }

    /** The run ended under the hold: forget it so nothing resumes a run that is no longer there. */
    fun cancel() {
        held = false
        resumeAt = null
    }

    companion object {
        /**
         * Long enough for a second tap or a scroll the user is still making, short enough that the task barely waits
         * after their hand leaves: a stray tap costs a pause of under two seconds, not the rest of the task.
         */
        const val GRACE_MS = 1_800L
    }
}
