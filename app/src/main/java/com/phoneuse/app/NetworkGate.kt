package com.phoneuse.app

import kotlinx.coroutines.delay

/**
 * Whether the phone can reach the network right now, and the wait for it to come back.
 *
 * A run that loses its connection for a few seconds (a tunnel, an elevator, a Wi-Fi handover) should not die: it
 * holds the step it was on and goes on from there the moment the connection is there. The check is set once from
 * [AppGraph], so this object itself stays free of Android types and a unit test can drive it.
 */
object NetworkGate {
    @Volatile
    private var source: () -> Boolean = { true }

    /** How often the connection is checked while waiting. */
    const val POLL_MS = 700L

    fun setSource(check: () -> Boolean) {
        source = check
    }

    fun online(): Boolean = runCatching { source() }.getOrDefault(true)

    /**
     * Waits, at most [timeoutMs], until the phone has a connection again; true when it does. A phone that is online
     * already returns at once, so this costs nothing on the normal path.
     */
    suspend fun awaitOnline(timeoutMs: Long): Boolean {
        if (online()) return true
        val until = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < until) {
            delay(POLL_MS)
            if (online()) return true
        }
        return online()
    }

    /** For a test: forget the check, so the object behaves as an always-online phone. */
    internal fun reset() {
        source = { true }
    }
}
