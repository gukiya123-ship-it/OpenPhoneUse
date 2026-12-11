package com.phoneuse.voice

import kotlin.math.sqrt

/**
 * Cuts the dead air off a take before it goes to recognition.
 *
 * A call's take begins when [CallVad] opens the microphone (with [CallEar]'s 200 ms pre-roll in front of it) and ends
 * only a moment after the last word: with [CallVad.endSilenceMs] at 350 ms, every sentence carries whatever quiet
 * follows it, and a pause inside the sentence leaves more. None of it helps the recogniser, and all of it is uploaded
 * and decoded: a 3 s take that was 2 s of speech is a third larger and a third slower to come back, on a phone that
 * has already waited for the sentence to end.
 *
 * Only the outside is cut, and [MARGIN_MS] of quiet stays on each side: the recogniser wants to see the silence a word
 * starts from, and a first or last consonant that is softer than the rest of the sentence must not be clipped. A take
 * with nothing loud enough in it comes back unchanged — that is the recogniser's to judge, not this.
 *
 * Pure arithmetic on 16-bit little-endian PCM, so the tests run on the JVM.
 */
object CallTrim {
    /** Quiet kept before the first and after the last loud window. */
    const val MARGIN_MS = 100

    /** The window a loudness is measured over; shorter windows follow a syllable too closely to be a gate. */
    const val WINDOW_MS = 10

    /** Below this peak a take holds no speech at all (the gate never opened on anything worth keeping). */
    const val FLOOR_RMS = 60.0

    /** A window counts as speech at this share of the take's loudest window. */
    const val RELATIVE = 0.12

    /** A take shorter than this is sent whole: there is nothing to save and the margin would eat it. */
    const val MIN_KEEP_MS = 240

    /**
     * [pcm] (mono, 16-bit little-endian) with the silence before its first and after its last loud window removed,
     * keeping [MARGIN_MS] on each side. The same array is returned when there is nothing to cut.
     */
    fun pcm(pcm: ByteArray, sampleRate: Int = SttAudio.SAMPLE_RATE): ByteArray {
        val samples = pcm.size / 2
        if (samples <= 0 || sampleRate <= 0) return pcm
        val window = (sampleRate / 1000 * WINDOW_MS).coerceAtLeast(1)
        val windows = samples / window
        if (windows < 3) return pcm
        // The loudness of each window, and the loudest of them.
        val levels = DoubleArray(windows)
        var peak = 0.0
        for (w in 0 until windows) {
            var sum = 0.0
            val from = w * window
            for (i in from until from + window) {
                val v = sampleAt(pcm, i).toDouble()
                sum += v * v
            }
            val rms = sqrt(sum / window)
            levels[w] = rms
            if (rms > peak) peak = rms
        }
        if (peak < FLOOR_RMS) return pcm
        val bar = maxOf(FLOOR_RMS, peak * RELATIVE)
        val first = levels.indexOfFirst { it >= bar }
        val last = levels.indexOfLast { it >= bar }
        if (first < 0 || last < first) return pcm
        val margin = window * (MARGIN_MS / WINDOW_MS)
        val start = (first * window - margin).coerceAtLeast(0)
        val end = ((last + 1) * window + margin).coerceAtMost(samples)
        if (end - start < (sampleRate / 1000 * MIN_KEEP_MS) || (start == 0 && end == samples)) return pcm
        return pcm.copyOfRange(start * 2, end * 2)
    }

    private fun sampleAt(pcm: ByteArray, index: Int): Short {
        val lo = pcm[index * 2].toInt() and 0xFF
        val hi = pcm[index * 2 + 1].toInt()
        return ((hi shl 8) or lo).toShort()
    }
}
