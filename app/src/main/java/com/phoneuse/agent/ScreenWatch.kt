package com.phoneuse.agent

/**
 * How a quick settle ended ([how], for the step timing log) and how many more ms the full settle could have
 * waited ([remainingMs]). Within that window a late change of the screen restarts the model call.
 */
data class QuickSettle(val how: String, val remainingMs: Long)

/**
 * The screen the model was just shown ([hash] of its text) and for how much longer ([windowMs]) the screen may
 * still change because of the last action. While it holds, the loop compares the live screen with [hash]: on a
 * change the model call is cancelled and sent again with the new screen. So the model starts thinking as soon as
 * the screen looks settled, and still never acts on a screen older than a full settle would have given it.
 *
 * [print] is the shown screen's [ScreenJournal.fingerprint] (digits left out): when the live text differs from
 * [hash] only in digits (a clock, a timer, "45%"), it is not a change. Null compares [hash] alone.
 */
data class ScreenWatch(val hash: Int, val windowMs: Long, val print: Int? = null)

/** Whether steps start the model before the screen has fully settled (a debug broadcast can switch it off to compare). */
object Speculation {
    @Volatile
    var enabled: Boolean = true

    /** Live screen checks while the model thinks, at most this often (v0.0.69: 80 → 60; v0.0.77: 45). */
    const val POLL_MS = 45L

    /**
     * The first checks of a step come sooner than [POLL_MS]: a button press that opens a page does so at once, and
     * waiting the full interval to notice it only delays the next model call (the call is cancelled and sent again as
     * soon as the change is seen). The wait then grows back to [POLL_MS], so a screen that stays still costs no more
     * reads than before.
     */
    const val FIRST_POLL_MS = 15L

    /**
     * How long to wait before check number [iteration] of this step: 0 checks at once (the change of a tap is often
     * already there), then [FIRST_POLL_MS], twice that, and so on up to [POLL_MS].
     */
    fun pollDelay(iteration: Int): Long {
        if (iteration <= 0) return 0L
        var delay = FIRST_POLL_MS
        repeat(iteration - 1) { delay *= 2 }
        return delay.coerceAtMost(POLL_MS)
    }

    /** Restarts per step; after that the step waits like before. */
    const val MAX_RESTARTS = 2
}
