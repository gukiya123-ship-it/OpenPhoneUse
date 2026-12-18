package com.phoneuse.model

/**
 * How long a streaming model call may stay silent (v0.0.78).
 *
 * The owner reported the phone "keeps freezing on the screen" right after v0.0.77. A step whose server accepted the
 * connection and then sent nothing sat on the shared OkHttp client's **120 s read timeout / 180 s call timeout** —
 * two to three minutes with the overlay showing "thinking" and no way out. A time-to-first-token (TTFT) watchdog now
 * cancels a call that has not started answering within the limit below, and the loop sends it once more: the measured
 * answers on CheaperInference `muse-ember-1.1` were 2.46 s (no reasoning), 5.42 s (`low`) and 8.38 s (`minimal`), so
 * the limits leave 4-5x headroom for a heavy prompt while cutting the dead wait from minutes to seconds.
 *
 * Once the first event arrived, a stream is only limited by [READ_SECONDS] of silence between two events.
 */
object ModelTimeouts {
    /** Reasoning off (the default): measured 2.46 s a call on muse-ember-1.1. */
    const val NONE_MS = 12_000L

    /** Effort low/minimal: measured 5.42 s and 8.38 s (minimal is never sent since v0.0.78, still covered). */
    const val LOW_MS = 18_000L

    /** Medium and above: the model is asked to think longer before its first token. */
    const val DEEP_MS = 30_000L

    /** OkHttp read timeout of the streaming clients: idle time allowed between two chunks once streaming. */
    const val READ_SECONDS = 45L

    /** The TTFT limit for a call at [effort] (`none`, `low`, `medium`, ...); 30 s for an unknown/higher level. */
    fun ttftMs(effort: String?): Long = when (effort?.trim()?.lowercase()) {
        null, "", "none" -> NONE_MS
        "minimal", "low" -> LOW_MS
        else -> DEEP_MS
    }
}
