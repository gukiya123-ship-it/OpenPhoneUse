package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The take's dead air: what the recogniser does not need is not uploaded. The margin is the part that must survive —
 * a clipped first consonant is a word the call never heard.
 */
class CallTrimTest {
    private val rate = 16_000

    /** 16-bit little-endian mono: [ms] of a sine at [amplitude], or silence at 0. */
    private fun pcm(ms: Int, amplitude: Int): ByteArray {
        val samples = rate / 1000 * ms
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val v = if (amplitude == 0) 0 else (sin(2 * PI * 440.0 * i / rate) * amplitude).roundToInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun ms(bytes: ByteArray): Int = bytes.size / 2 * 1000 / rate

    @Test
    fun `the silence on both sides goes and a margin stays`() {
        val take = pcm(600, 0) + pcm(500, 3_000) + pcm(600, 0)
        val trimmed = CallTrim.pcm(take, rate)
        // 500 ms of speech, 100 ms of the quiet on each side.
        assertTrue("trimmed ${ms(trimmed)} ms", ms(trimmed) in 690..710)
        assertTrue(trimmed.size < take.size)
    }

    @Test
    fun `a take that is nothing but room noise is sent whole`() {
        val quiet = pcm(700, 0)
        assertTrue(CallTrim.pcm(quiet, rate).size == quiet.size)
        // A breath is under the floor too: there is no word in it to keep.
        val breath = pcm(700, 30)
        assertTrue(CallTrim.pcm(breath, rate).size == breath.size)
    }

    @Test
    fun `a take with nothing to cut is not copied`() {
        val all = pcm(800, 3_000)
        assertEquals(all.size, CallTrim.pcm(all, rate).size)
    }

    @Test
    fun `a leading soft syllable is inside the margin, not cut`() {
        // 400 ms of speech, 200 ms of a much softer start, 500 ms of quiet after it.
        val take = pcm(200, 400) + pcm(400, 3_000) + pcm(500, 0)
        val trimmed = CallTrim.pcm(take, rate)
        assertTrue("trimmed ${ms(trimmed)} ms", ms(trimmed) >= 690)
    }
}
