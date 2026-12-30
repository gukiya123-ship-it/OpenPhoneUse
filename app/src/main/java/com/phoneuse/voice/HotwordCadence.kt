package com.phoneuse.voice

/**
 * How often the wake-word loop opens a new listening session, kept as data so the rhythm can be read (and checked)
 * without a microphone.
 *
 * Every `SpeechRecognizer` session ends — silence times it out and a busy engine rejects it — and each replacement
 * reopens the microphone, re-arms the engine and wakes the CPU. A phone in a pocket hears nothing for hours, so an
 * even rhythm of sessions is where the battery goes. These gaps start at [FIRST_MS] and grow by [STEP_MS] for each
 * quiet session in a row, then stop at a cap short enough that the phrase is never missed for long: a long silence
 * costs fewer restarts instead of a restart every few hundred milliseconds, and one word brings the rhythm back to
 * the start. Screen off listens in a pocket, where the phrase may come at any moment but nothing else is happening,
 * so it may stretch a little further; screen on is a phone in hand.
 */
internal object HotwordCadence {
    /** The gap after the first quiet session: as quick as the loop has always been. */
    const val FIRST_MS = 400L

    /** Each further quiet session in a row adds this much to the gap. */
    const val STEP_MS = 300L

    /**
     * The longest gap while the screen is on: a phone in hand is where the phrase is said looking at the screen, and
     * the notification says "듣고 있어요" the whole time, so the deaf window between sessions stays under a second
     * (v0.0.52; it was 1.5 s, long enough to say the name into a closed microphone).
     */
    const val MAX_MS = 900L

    /** The longest gap with the screen off: a pocket, where nothing else is happening. */
    const val MAX_SCREEN_OFF_MS = 1_500L

    /** The wait before the next session after [quietSessions] in a row heard nothing. */
    fun quietGap(quietSessions: Int, screenOn: Boolean): Long {
        val cap = if (screenOn) MAX_MS else MAX_SCREEN_OFF_MS
        return (FIRST_MS + STEP_MS * quietSessions.coerceAtLeast(0)).coerceAtMost(cap)
    }

    /** While another app holds the microphone: how often to look again, before it was ever lost. */
    const val HOLD_POLL_MS = 2_000L

    /** The longest the look-again interval grows to while a call or a recorder holds the microphone. */
    const val HOLD_POLL_MAX_MS = 8_000L

    /**
     * The wait before looking at a held microphone again: a call can last ten minutes, and polling every two
     * seconds through it wakes the CPU for nothing the whole time.
     */
    fun micHoldPoll(streak: Int): Long = (HOLD_POLL_MS * streak.coerceAtLeast(1)).coerceAtMost(HOLD_POLL_MAX_MS)
}

/** RMS callbacks can continue forever after ready. Only recognition progress renews the lease. */
internal class HotwordProgress {
    private var progressAt = 0L
    private var misses = 0
    private var lastPartial = ""
    var beganAt: Long? = null
        private set

    fun start(now: Long) {
        lastPartial = ""
        beganAt = null
        progressAt = now
    }

    fun speech(now: Long) {
        if (beganAt == null) beganAt = now
        progressAt = now
    }

    fun partial(words: String, now: Long): Boolean {
        if (lastPartial == words) return false
        lastPartial = words
        speech(now)
        return true
    }

    fun stalled(now: Long, timeout: Long) = now - progressAt >= timeout

    fun finalWords() { misses = 0 }

    // Quiet rooms are normal. Switch providers only after repeated speech without results.
    fun missed(heardVoice: Boolean): Boolean {
        if (beganAt == null && !heardVoice) return false
        return ++misses >= 3
    }
}
