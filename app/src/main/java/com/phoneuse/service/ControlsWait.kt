package com.phoneuse.service

/**
 * v0.0.85 (Joyride's `ControlsWait`): the accessibility service can drop its connection for a moment and come right
 * back (the system reconnecting it after a settings change, a memory trim, a quick off/on). A step that asks for the
 * service in that moment used to fail at once — "접근성 서비스가 연결돼 있지 않아요".
 *
 * This guard waits up to [RECONNECT_MS] for the connection to come back before giving up: one step may wait once
 * (the deadline is cleared when it ends), and when the service is switched off in the system settings no time is
 * wasted (ENABLE, at once).
 */
class ControlsWait(var deadline: Long = 0L) {

    enum class Result { IDLE, ENABLE, WAIT, READY, TIMEOUT }

    /** Starts one wait at [now] (uptime millis). */
    fun begin(now: Long) {
        deadline = now + RECONNECT_MS
    }

    /**
     * One look at the connection: [connected] the service instance is up, [enabled] the service is switched on in the
     * system settings. WAIT leaves the deadline running; every other result ends this wait.
     */
    fun advance(now: Long, connected: Boolean, enabled: Boolean): Result {
        val result = when {
            deadline == 0L -> Result.IDLE
            !enabled -> Result.ENABLE
            connected -> Result.READY
            now >= deadline -> Result.TIMEOUT
            else -> Result.WAIT
        }
        if (result != Result.WAIT) deadline = 0L
        return result
    }

    companion object {
        /** How long a step waits for a reconnect (Joyride uses the same five seconds). */
        const val RECONNECT_MS = 5_000L

        /** How often the wait looks again. */
        const val POLL_MS = 50L
    }
}
