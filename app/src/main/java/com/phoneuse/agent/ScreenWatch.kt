package com.phoneuse.agent

/**
 * How a quick settle ended ([how], for the step timing log) and how many more ms the full settle could have
 * waited ([remainingMs]). Within that window a late change of the screen restarts the model call.
 */
data class QuickSettle(val how: String, val remainingMs: Long)

/**
 * The screen the model was just shown ([hash] of its text) and for how much longer ([windowMs]) the screen may
 * still change because of the last action. While it holds, the loop compares the live screen with [hash]: on a
 * confirmed change the model call is cancelled and sent again with the new screen. So the model starts thinking as
 * soon as the screen looks settled, and still never acts on a screen older than a full settle would have given it.
 *
 * [print] is the shown screen's [ScreenJournal.fingerprint] (digits left out): when the live text differs from
 * [hash] only in digits (a clock, a timer, "45%"), it is not a change. Null compares [hash] alone.
 */
data class ScreenWatch(val hash: Int, val windowMs: Long, val print: Int? = null)

/** Whether steps start the model before the screen has fully settled (a debug broadcast can switch it off to compare). */
object Speculation {
    @Volatile
    var enabled: Boolean = true

    /**
     * Live screen checks while the model thinks, at most this often. v0.0.77 shortened this to 45 ms (first 15 ms)
     * and that meant a full accessibility-tree walk every 15-45 ms in another app's process: the operated app itself
     * stuttered and looked frozen. v0.0.78 checks about 8 times a second instead (first check at 50 ms).
     */
    const val POLL_MS = 120L

    /**
     * The first checks of a step come sooner than [POLL_MS]: a button press that opens a page does so at once, and
     * waiting the full interval to notice it only delays the next model call. The wait then grows back to [POLL_MS],
     * so a screen that stays still costs no more reads than before.
     */
    const val FIRST_POLL_MS = 50L

    /**
     * How long to wait before check number [iteration] of this step: [FIRST_POLL_MS], twice that, and so on up to
     * [POLL_MS]. Unlike v0.0.77 the first check is not at 0 ms — one more tree read right after the read that just
     * settled the screen bought nothing.
     */
    fun pollDelay(iteration: Int): Long {
        if (iteration <= 0) return FIRST_POLL_MS
        var delay = FIRST_POLL_MS
        repeat(iteration - 1) { delay *= 2 }
        return delay.coerceAtMost(POLL_MS)
    }

    /**
     * How many consecutive checks must see the screen changed before the model call is cancelled (v0.0.78): one
     * differing read can be a transient frame (an ad loading, a sheet sliding in, a progress text) and cancelling
     * the request for it threw away the whole model call and started over.
     */
    const val CONFIRM_POLLS = 2

    /**
     * Restarts per step; after that the step waits like before. v0.0.78: 1. The call restarted after a cancel is
     * not watched again anyway (its screen is the new one), so the old 2 was never spent and the extra cancellation
     * only cost another full model round trip.
     */
    const val MAX_RESTARTS = 1
}
