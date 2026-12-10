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
 * Where the agent touches, drawn on the border layer (which never takes touches): a mouse-like pointer with
 * expanding aqua ripples for a tap/long press, and a gliding pointer with a glowing trail for a swipe.
 * The window covers the whole screen from (0, 0), so screen pixels are canvas pixels.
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
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(if (mark.long) 950 else if (swipe) 680 else 650, easing = FastOutSlowInEasing))
    }
    Canvas(Modifier.fillMaxSize()) {
        val p = progress.value
        val start = Offset(mark.x.toFloat(), mark.y.toFloat())
        val fade = (1f - p).coerceIn(0f, 1f)
        if (swipe) {
            val end = Offset(mark.x2!!.toFloat(), mark.y2!!.toFloat())
            val t = (p * 1.25f).coerceIn(0f, 1f)
            val eased = 1f - (1f - t) * (1f - t)
            val head = start + (end - start) * eased
            // Soft outer glow trail + crisp aqua core trail.
            drawLine(TouchGlow.copy(alpha = 0.28f * fade), start, head, strokeWidth = 18.dp.toPx(), cap = StrokeCap.Round)
            drawLine(TouchRing.copy(alpha = 0.72f * fade), start, head, strokeWidth = 7.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(TouchGlow.copy(alpha = 0.35f * fade), 18.dp.toPx(), head)
            drawCircle(TouchRing.copy(alpha = 0.9f * fade), 10.dp.toPx(), head, style = Stroke(2.5.dp.toPx()))
            drawPointer(head, alpha = fade, scale = 1f)
            return@Canvas
        }
        // Click / long-press: double expanding aqua ripples + subtle click-press pointer bounce.
        val clickScale = if (p < 0.2f) 1f - 0.18f * (p / 0.2f) else 0.82f + 0.18f * ((p - 0.2f) / 0.8f)
        val innerRadius = (8 + 22 * p).dp.toPx()
        val outerRadius = (12 + 34 * p).dp.toPx()
        drawCircle(TouchGlow.copy(alpha = 0.3f * fade), innerRadius, start)
        drawCircle(TouchRing.copy(alpha = 0.95f * fade), innerRadius, start, style = Stroke(3.dp.toPx()))
        drawCircle(TouchRing.copy(alpha = 0.45f * fade), outerRadius, start, style = Stroke(2.dp.toPx()))
        if (mark.long) {
            drawCircle(TouchRing.copy(alpha = 0.28f * fade), outerRadius, start)
        }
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
