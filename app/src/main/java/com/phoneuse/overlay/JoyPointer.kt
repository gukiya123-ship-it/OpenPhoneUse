package com.phoneuse.overlay

import android.animation.*
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.*
import android.widget.*
import com.phoneuse.R
import kotlin.math.roundToInt

internal class JoyPointer(context: Context) : FrameLayout(context) {
    val d = resources.displayMetrics.density
    private fun dp(n: Int) = (n*d).roundToInt()
    val cursor = ImageView(context).apply {
        setImageResource(R.drawable.joyride_cursor)
        pivotX = 4*d
        pivotY = 4*d
        alpha = 0f
        setLayerType(LAYER_TYPE_SOFTWARE, Paint().apply { setShadowLayer(2.5f*d, 0f, d, 0xbd10142c.toInt()) })
    }
    private val pulse = object : View(context) {
        val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        override fun onDraw(canvas: Canvas) {
            brush.strokeWidth = 5*d
            brush.color = 0xff161522.toInt()
            canvas.drawCircle(width/2f, height/2f, 27*d, brush)
            brush.strokeWidth = 3*d
            brush.color = Color.WHITE
            canvas.drawCircle(width/2f, height/2f, 27*d, brush)
        }
    }
    private val idle = CursorIdle()
    private val rock = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 4800
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { cursor.rotation = idle.angle(it.currentPlayTime) }
    }
    private val glide = PathInterpolator(.2f, 0f, .15f, 1f)
    private var pressAnimation: ObjectAnimator? = null
    private var destination: Pair<Float, Float>? = null

    init {
        clipChildren = false
        layoutDirection = LAYOUT_DIRECTION_LTR
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        pulse.alpha = 0f
        addView(pulse, dp(62), dp(62))
        addView(cursor, dp(44), dp(44))
    }

    fun reset(available: Boolean) {
        pulse.animate().cancel()
        pulse.alpha = 0f
        pressAnimation?.cancel()
        cursor.animate().cancel()
        cursor.alpha = 0f
        destination = null
        if (!available) {
            rock.cancel()
            cursor.rotation = 0f
            idle.reset()
        } else if (width > 0 && height > 0) {
            move(width*.38f - cursor.measuredWidth/2f + cursor.pivotX, height/3f - 17*d + cursor.pivotY, false, 0)
            if (!rock.isStarted && ValueAnimator.areAnimatorsEnabled()) rock.start()
        }
    }

    fun move(x: Float, y: Float, press: Boolean, travelMs: Long = 100) {
        val moved = destination != (x to y)
        if (!moved && !press) return
        if (rock.isStarted) idle.move(rock.currentPlayTime, if (press) maxOf(travelMs, 190L) else travelMs)
        if (moved) {
            destination = x to y
            val left = x - cursor.pivotX
            val top = y - cursor.pivotY
            if (cursor.alpha == 0f || travelMs == 0L) {
                cursor.translationX = left
                cursor.translationY = top
                cursor.alpha = 1f
            } else cursor.animate().translationX(left).translationY(top).setInterpolator(glide).setDuration(travelMs).start()
        }
        val sx = if (x + 41*d > width) -1f else 1f
        val sy = if (y + 41*d > height) -1f else 1f
        pressAnimation?.cancel()
        cursor.scaleX = sx
        cursor.scaleY = sy
        if (!press) return
        pressAnimation = ObjectAnimator.ofPropertyValuesHolder(cursor,
            PropertyValuesHolder.ofFloat("scaleX", sx*.82f, sx),
            PropertyValuesHolder.ofFloat("scaleY", sy*.74f, sy)).apply {
            duration = 190
            interpolator = OvershootInterpolator(2f)
            start()
        }
        pulse.animate().cancel()
        pulse.translationX = x - 31*d
        pulse.translationY = y - 31*d
        pulse.alpha = 1f
        pulse.scaleX = .25f
        pulse.scaleY = .25f
        pulse.animate().scaleX(1f).scaleY(1f).alpha(0f).setDuration(310).start()
    }
}
