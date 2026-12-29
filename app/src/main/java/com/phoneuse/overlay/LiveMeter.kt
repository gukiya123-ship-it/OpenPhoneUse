package com.phoneuse.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import com.phoneuse.voice.VoiceBars

internal class LiveMeter(context: Context) : View(context) {
    companion object {
        @Volatile private var current: LiveMeter? = null
        fun submit(bands: FloatArray) {
            val meter = current ?: return
            meter.post {
                if (current === meter && meter.bars.level(bands, SystemClock.uptimeMillis()))
                    meter.postInvalidateOnAnimation()
            }
        }
    }

    private val bars = VoiceBars()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        current = this
    }

    override fun onDetachedFromWindow() {
        if (current === this) current = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val moving = bars.advance(SystemClock.uptimeMillis())
        val step = width / 5f
        val r = step / 4
        bars.heights.forEachIndexed { i, h ->
            val x = (i + .5f) * step
            val y = r + h * (height / 2f - r)
            canvas.drawRoundRect(x-r, height/2f-y, x+r, height/2f+y, r, r, paint)
        }
        if (moving) postInvalidateOnAnimation()
    }
}
