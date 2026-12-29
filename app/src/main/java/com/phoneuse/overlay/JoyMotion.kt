package com.phoneuse.overlay

import kotlin.math.*

internal class CursorIdle {
    private var riseAt = 0L
    private var fallAt = 0L
    private var resumeAt = 0L

    fun reset() { resumeAt = 0L }

    fun move(now: Long, duration: Long) {
        if (now >= resumeAt) {
            riseAt = resumeAt
            fallAt = now
        }
        resumeAt = max(resumeAt, now + duration + 240)
    }

    private fun ease(value: Float): Float {
        val x = value.coerceIn(0f, 1f)
        return x * x * (3 - 2 * x)
    }

    fun angle(now: Long): Float {
        val strength = if (now >= resumeAt) ease((now - resumeAt) / 480f)
            else ease((now - riseAt) / 480f) * (1 - ease((now - fallAt) / 150f))
        val phase = now % 4800 * (2 * PI / 4800)
        return (strength * (-3.5 * sin(phase) - .75 * sin(2 * phase))).toFloat()
    }
}

internal class CaptionMetrics(density: Float, size: Float, fontHeight: Int) {
    val unit = max(density, size / 17)
    val side = (12 * unit).roundToInt()
    private val vertical = (8 * unit).roundToInt()
    val gap = (size * 19 / 17).roundToInt() - fontHeight
    val top = vertical + Math.floorDiv(gap, 2)
    val bottom = 2 * vertical + gap - top
    fun radius(lines: Int, height: Int) = if (lines == 1) height / 2f else min(24 * unit, height / 3f)
}

internal data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun intersects(b: Box) = left < b.right && b.left < right && top < b.bottom && b.top < bottom
}

internal class InkMarks<T> {
    class Mark<T>(val value: T, val box: Box?, var expiresAt: Long = Long.MAX_VALUE)
    val marks = mutableListOf<Mark<T>>()
    fun clear() = marks.clear()
    fun prune(now: Long) = marks.removeAll { it.expiresAt <= now }
    fun nextExpiry() = marks.minOfOrNull { it.expiresAt }?.takeUnless { it == Long.MAX_VALUE }
    fun addCaption(value: T, box: Box, now: Long) {
        prune(now)
        marks.removeAll { it.box?.intersects(box) == true }
        val captions = marks.filter { it.box != null }
        captions.forEach { it.expiresAt = min(it.expiresAt, now + 2500) }
        if (captions.size >= 2) marks.remove(captions.first())
        append(Mark(value, box))
    }
    fun addStroke(value: T) = append(Mark(value, null))
    private fun append(mark: Mark<T>) {
        if (marks.size >= 64) marks.removeAt(0)
        marks.add(mark)
    }
}
