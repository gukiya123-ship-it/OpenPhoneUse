package com.phoneuse.voice

import kotlin.math.*

internal class VoiceBars {
    val heights = FloatArray(5)
    private val targets = FloatArray(5)
    private val velocities = FloatArray(5)
    private var lastUpdate = -1L

    fun level(bands: FloatArray, nowMs: Long): Boolean {
        advance(nowMs)
        var changed = false
        for (i in targets.indices) {
            val next = bands[i]
            if (abs(next - targets[i]) >= .04f || (next == 0f && targets[i] != 0f)) {
                targets[i] = next
                changed = true
            }
        }
        if (!changed || lastUpdate >= 0) return false
        lastUpdate = nowMs
        return true
    }

    fun advance(nowMs: Long): Boolean {
        if (lastUpdate < 0) return false
        if (nowMs <= lastUpdate) return true
        val dt = (nowMs - lastUpdate) / 52f
        val decay = exp(-dt)
        var moving = false
        for (i in targets.indices) {
            val offset = heights[i] - targets[i]
            val step = (velocities[i] + offset) * dt
            val next = (offset + step) * decay
            val velocity = (velocities[i] - step) * decay
            if (abs(next) < .005f && abs(velocity) < .005f) {
                heights[i] = targets[i]
                velocities[i] = 0f
            } else {
                heights[i] = targets[i] + next
                velocities[i] = velocity
                moving = true
            }
        }
        lastUpdate = if (moving) nowMs else -1
        return moving
    }
}

internal class VoiceSpectrum(private val rate: Int) {
    companion object { const val BANDS = 5 }
    private val size = Integer.highestOneBit(rate / 24)
    private val samples = DoubleArray(size)
    private val real = DoubleArray(size)
    private val imag = DoubleArray(size)
    private val hann = DoubleArray(size) { .5 - .5 * cos(2 * PI * it / (size - 1)) }
    private val cosine = DoubleArray(size / 2) { cos(-2 * PI * it / size) }
    private val sine = DoubleArray(size / 2) { sin(-2 * PI * it / size) }
    private val edges = DoubleArray(6) { 200 * 25.0.pow(it / 5.0) }
    private var head = 0
    private var sinceBands = 0

    fun feed(bytes: ByteArray, count: Int): FloatArray? {
        for (i in 0 until count - 1 step 2) {
            samples[head] = ((bytes[i].toInt() and 255) or (bytes[i+1].toInt() shl 8)) / 32768.0
            head = (head + 1) % size
        }
        sinceBands += count / 2
        if (sinceBands < rate / 25) return null
        sinceBands = 0
        var peak = 0.0
        for (i in samples.indices) {
            val value = samples[(head + i) % size]
            peak = max(peak, abs(value))
            val reversed = Integer.reverse(i) ushr Integer.numberOfLeadingZeros(size - 1)
            real[reversed] = value * hann[i]
        }
        val gain = min(1.0, (peak * 32768 - 150) / 600)
        if (gain <= 0) return FloatArray(BANDS)
        imag.fill(0.0)
        var half = 1
        while (half < size) {
            for (base in 0 until size step half * 2) {
                for (j in 0 until half) {
                    val i = base + j
                    val k = i + half
                    val w = j * size / (2 * half)
                    val r = real[k] * cosine[w] - imag[k] * sine[w]
                    val im = real[k] * sine[w] + imag[k] * cosine[w]
                    real[k] = real[i] - r
                    imag[k] = imag[i] - im
                    real[i] += r
                    imag[i] += im
                }
            }
            half *= 2
        }
        return FloatArray(BANDS) { b ->
            fun bin(index: Int) = ceil(edges[index] * size / rate).toInt().coerceAtMost(size / 2)
            var power = 0.0
            for (i in bin(b) until bin(b+1)) power = max(power, real[i]*real[i] + imag[i]*imag[i])
            val tilt = 3 * log2(sqrt(edges[b]*edges[b+1]) / 200)
            val db = 10 * log10(power / (size * size / 16.0) + 1e-12) + tilt
            (gain * ((db + 62) / 38).coerceIn(0.0, 1.0)).toFloat()
        }
    }
}
