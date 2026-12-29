package com.phoneuse.overlay

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.text.*
import android.view.View
import kotlin.math.*

internal val mediumFace get() = Typeface.create("sans-serif-medium", Typeface.NORMAL)

internal fun Canvas.bubble(rect: RectF, radius: Float, d: Float, light: Boolean = false) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (light) 0xf5ffffff.toInt() else 0xf5111111.toInt()
        setShadowLayer(8*d, 0f, 4*d, 0x40000000)
    }
    drawRoundRect(rect, radius, radius, paint)
    paint.clearShadowLayer()
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 1f
    paint.color = 0x26ffffff
    drawRoundRect(RectF(rect).apply { inset(-.5f, -.5f) }, radius+.5f, radius+.5f, paint)
}

internal class JoyInk(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val marks = InkMarks<(Canvas) -> Unit>()
    private val expiry = Runnable {
        marks.prune(SystemClock.uptimeMillis())
        schedule()
    }

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }
    fun stroke(item: GuideItem, tint: Int = 0xff0088ff.toInt(), thickness: Float = 4*d) {
        val b = item.bounds
        val rect = RectF(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        val path = Path().apply {
            when (item.kind) {
                GuideKind.CIRCLE -> addOval(rect, Path.Direction.CW)
                GuideKind.BOX -> addRect(rect, Path.Direction.CW)
                GuideKind.UNDERLINE -> {
                    moveTo(rect.left, rect.bottom)
                    lineTo(rect.right, rect.bottom)
                }
                GuideKind.LINE -> item.pairs.forEachIndexed { i, (x,y) ->
                    if (i == 0) moveTo(x.toFloat(),y.toFloat()) else lineTo(x.toFloat(),y.toFloat())
                }
                GuideKind.ARROW -> {
                    moveTo(rect.left, rect.top)
                    lineTo(rect.right, rect.bottom)
                    val angle = atan2(rect.height(), rect.width())
                    for (a in listOf(angle-.5f, angle+.5f)) {
                        moveTo(rect.right, rect.bottom)
                        lineTo(rect.right-4*thickness*cos(a), rect.bottom-4*thickness*sin(a))
                    }
                }
                else -> return
            }
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        marks.addStroke { canvas ->
            p.strokeWidth = thickness + 1.5f*d
            p.color = if (Color.luminance(tint) > .55f) 0x99000000.toInt() else 0xcaffffff.toInt()
            canvas.drawPath(path,p)
            p.strokeWidth = thickness
            p.color = tint
            canvas.drawPath(path,p)
        }
        schedule()
    }


    private fun schedule() {
        removeCallbacks(expiry)
        marks.nextExpiry()?.let { postDelayed(expiry, max(1L, it - SystemClock.uptimeMillis())) }
        invalidate()
    }

    fun clear() {
        marks.clear()
        schedule()
    }

    fun caption(text: CharSequence, x: Float, y: Float, tint: Int = Color.WHITE,
                size: Float = 17 * resources.displayMetrics.scaledDensity) {
        if (text.isBlank()) return
        val light = Color.luminance(tint) < .18f
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size.coerceIn(15*d, 32*d)
            typeface = mediumFace
            color = if (light) Color.BLACK else tint
        }
        val m = CaptionMetrics(d, paint.textSize, paint.getFontMetricsInt(null))
        val margin = (8*d).roundToInt()
        val limit = max(1, width - 2*(m.side + margin))
        val wrap = ceil(Layout.getDesiredWidth(text, paint)).toInt().coerceIn(1, limit)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, wrap)
            .setIncludePad(false).setLineSpacing(m.gap.toFloat(), 1f)
            .setMaxLines(8).setEllipsize(TextUtils.TruncateAt.END).build()
        val w = wrap + 2*m.side
        val h = layout.height + m.top + m.bottom
        val l = (x.roundToInt() - m.side).coerceAtMost(width-w-margin).coerceAtLeast(margin)
        val t = (y.roundToInt() - m.top).coerceAtMost(height-h-margin).coerceAtLeast(ceil(44*d).toInt())
        marks.addCaption({ canvas ->
            canvas.save()
            canvas.translate(l.toFloat(), t.toFloat())
            canvas.bubble(RectF(0f, 0f, w.toFloat(), h.toFloat()), m.radius(layout.lineCount, h), d, light)
            canvas.translate(m.side.toFloat(), m.top.toFloat())
            layout.draw(canvas)
            canvas.restore()
        }, Box(l,t,l+w,t+h), SystemClock.uptimeMillis())
        schedule()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.clipRect(0f, 44*d, width.toFloat(), height.toFloat())
        marks.marks.forEach { it.value(canvas) }
    }
}
