package com.phoneuse.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** One touch of the agent, in screen pixels: a tap or long press at (x, y), or a swipe to (x2, y2). */
data class TouchMark(val id: Long, val x: Int, val y: Int, val x2: Int?, val y2: Int?, val long: Boolean)

private val TouchCore = Color(0xFFFFFFFF)
private val TouchRing = Color(0xFF00CEC8)
private val TouchGlow = Color(0xFF66E2DE)
private val TouchOutline = Color(0xCC062E2D)

/**
 * Where the agent touches, drawn on the border layer (which never takes touches): a mouse-like pointer, and nothing
 * else, for a tap or long press. A scroll or swipe draws nothing at all: while the list glides the screen belongs to
 * the app. The window covers the whole screen from (0, 0), so screen pixels are canvas pixels.
 */
@Composable
fun TouchMarks(marks: List<TouchMark>) {
    for (mark in marks) {
        key(mark.id) { Mark(mark) }
    }
}

@Composable
private fun Mark(mark: TouchMark) {
    val swipe = mark.x2 != null && mark.y2 != null
    // A scroll keeps its click pointer but hides every moving visual: nothing is drawn for it.
    if (swipe) return
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(if (mark.long) 950 else 650, easing = FastOutSlowInEasing))
    }
    Canvas(Modifier.fillMaxSize()) {
        val p = progress.value
        val start = Offset(mark.x.toFloat(), mark.y.toFloat())
        val fade = (1f - p).coerceIn(0f, 1f)
        // Click / long-press: the pointer alone, pressing down and settling back. No rings or ripples at all.
        val clickScale = if (p < 0.2f) 1f - 0.18f * (p / 0.2f) else 0.82f + 0.18f * ((p - 0.2f) / 0.8f)
        drawPointer(start, alpha = fade, scale = clickScale)
    }
}

private fun DrawScope.drawPointer(tip: Offset, alpha: Float, scale: Float) {
    if (alpha <= 0.01f) return
    val s = 22.dp.toPx() * scale
    val path = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(tip.x, tip.y + s)
        lineTo(tip.x + s * 0.28f, tip.y + s * 0.76f)
        lineTo(tip.x + s * 0.46f, tip.y + s * 1.12f)
        lineTo(tip.x + s * 0.60f, tip.y + s * 1.05f)
        lineTo(tip.x + s * 0.42f, tip.y + s * 0.69f)
        lineTo(tip.x + s * 0.74f, tip.y + s * 0.66f)
        close()
    }
    drawPath(path, TouchOutline.copy(alpha = 0.75f * alpha), style = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
    drawPath(path, TouchCore.copy(alpha = 0.96f * alpha))
    drawPath(path, TouchRing.copy(alpha = 0.95f * alpha), style = Stroke(1.4.dp.toPx(), join = StrokeJoin.Round))
}
