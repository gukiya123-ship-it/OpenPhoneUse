package com.phoneuse.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.phoneuse.voice.CallSession
import com.phoneuse.voice.CallState

/** Independent of the agent pill so stopping a call leaves a running task's controls intact. */
internal class LivePill(private val context: Context) {
    private val manager = context.getSystemService(WindowManager::class.java)!!
    private fun dp(n: Int) = (n * context.resources.displayMetrics.density).toInt()
    private val params = WindowManager.LayoutParams(
        -2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        y = dp(80)
    }
    private val row = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = GradientDrawable().apply {
            cornerRadius = dp(32).toFloat()
            setColor(Color.rgb(23, 32, 47))
        }
        elevation = dp(6).toFloat()
    }
    private fun item(label: String, color: Int, click: (() -> Unit)? = null) = TextView(context).apply {
        text = label
        setTextColor(color)
        textSize = 16f
        gravity = Gravity.CENTER
        minWidth = dp(48)
        minHeight = dp(48)
        setPadding(dp(6), 0, dp(6), 0)
        if (click != null) setOnClickListener { click() }
        row.addView(this)
    }
    private val status = item("", Color.WHITE)
    private val mic = item("", 0xff81f2da.toInt(), CallSession::toggleMute)

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun show() {
        row.addView(LiveMeter(context), dp(30), dp(24))
        item("종료", 0xffff939c.toInt(), CallSession::stop)
        var dx = 0f
        var dy = 0f
        status.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = params.x - event.rawX
                    dy = params.y - event.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    val bounds = manager.currentWindowMetrics.bounds
                    params.x = (event.rawX + dx).toInt().coerceIn(0, (bounds.width() - row.width).coerceAtLeast(0))
                    params.y = (event.rawY + dy).toInt().coerceIn(0, (bounds.height() - row.height - dp(48)).coerceAtLeast(0))
                    manager.updateViewLayout(row, params)
                }
            }
            true
        }
        manager.addView(row, params)
    }

    fun update(state: CallState, label: String, clock: String) {
        if (state.muted) LiveMeter.submit(FloatArray(5))
        status.text = (if (state.muted) "음소거" else label) + "\n" + clock
        mic.text = if (state.muted) "마이크 켜기" else "음소거"
    }

    fun alpha(value: Float) { row.alpha = value }

    fun close() { runCatching { manager.removeViewImmediate(row) } }
}
