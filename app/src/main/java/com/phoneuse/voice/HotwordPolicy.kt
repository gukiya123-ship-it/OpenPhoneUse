package com.phoneuse.voice

import android.speech.SpeechRecognizer

/**
 * What the listening loop does after a recognizer error, kept as data so the rule can be read (and checked)
 * without a microphone.
 *
 * The engine is the only one who knows why a session ended, and each error deserves a different answer: silence
 * earns another session at once, a busy engine needs a breath and a fresh connection, a microphone someone else
 * holds needs a cool-down, and an on-device recognizer that fails at all is simply the wrong engine for this
 * phone — its failures used to be retried twice before the installed one took over, which on a Galaxy meant a
 * wake word that never answered.
 */
internal data class HotwordRetry(
    val delayMs: Long,
    /** Throw the recognizer away and build it again (a stale connection or another engine). */
    val recreate: Boolean = false,
    /** Give this engine up for the rest of the run (the on-device one, in favour of the installed one). */
    val fallback: Boolean = false,
    /** The microphone itself is taken: leave it alone for [delayMs] and try again. */
    val micBusy: Boolean = false,
    /** Nothing to retry: no microphone permission at all. */
    val stop: Boolean = false,
)

internal object HotwordPolicy {

    /** The gap after speech that ended with nothing in it: long enough not to trip the engine's rate limit. */
    const val SILENCE_MS = HotwordCadence.FIRST_MS

    /** A busy engine or a session the engine itself rejected. */
    const val BUSY_MS = 2_000L

    /** After repeated failures on the installed engine: do not run the microphone in a tight loop. */
    const val SLOW_MS = 4_000L

    /** While another app records — the engine answers ERROR_AUDIO and the mic is looked at again after this. */
    const val AUDIO_MS = 2_500L

    /**
     * Whether a heard wake phrase may open anything (v0.0.72).
     *
     * The phrase is matched anywhere in a whole transcript, and Daisy's own voice carries the name: a reply read
     * aloud or a call's speaker says "데이지", and the listener woke itself in the middle of a task. While a run is
     * going, a call is up, or a reply is being read aloud, the phrase is heard but nothing opens — the task keeps the
     * screen it is working on.
     */
    fun wakeAllowed(running: Boolean, callActive: Boolean, speaking: Boolean): Boolean =
        !running && !callActive && !speaking

    fun afterError(
        error: Int,
        engine: VoiceEngine?,
        failures: Int,
        engineFailures: Int,
        /** The screen's state decides how far a run of silence may stretch the gap (see [HotwordCadence]). */
        screenOn: Boolean = true,
    ): HotwordRetry = when (error) {
        // Nothing was said: not a fault, and the same engine goes straight back to listening — after a gap that
        // grows with each silent session in a row, so a quiet pocket is not restarted every half second.
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
            HotwordRetry(HotwordCadence.quietGap(failures, screenOn))

        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> HotwordRetry(SLOW_MS, stop = true)

        // No Korean on this engine: the other one takes over at once.
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
            HotwordRetry(
                if (engine == VoiceEngine.OnDevice) SILENCE_MS else SLOW_MS,
                recreate = true,
                fallback = engine == VoiceEngine.OnDevice,
            )

        // The microphone is someone else's for now (a call, a recording). Not the engine's fault, so the engine stays.
        SpeechRecognizer.ERROR_AUDIO -> HotwordRetry(AUDIO_MS, micBusy = true)

        SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
            HotwordRetry(BUSY_MS, recreate = true)

        // Anything else is the engine itself (network, server, client). The on-device one gets no second chance:
        // a phone whose on-device Korean cannot listen is served better by the installed recognizer at once.
        else ->
            if (engine == VoiceEngine.OnDevice) HotwordRetry(SILENCE_MS, recreate = true, fallback = true)
            else HotwordRetry(if (engineFailures >= 1) SLOW_MS else BUSY_MS, recreate = true)
    }
}
