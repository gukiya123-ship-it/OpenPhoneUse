package com.phoneuse.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.phoneuse.i18n.tr
import com.phoneuse.service.PhoneUseAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The click-through layer that points at things on the app's screen (v0.0.73).
 *
 * Freefall and Tappy both do this: the assistant draws a box, an arrow, an underline or a tap ring over the app the
 * user is in, and the drawing window takes **no** touch — it is added with `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`
 * (and `FLAG_LAYOUT_IN_SCREEN`, so it is laid out in screen coordinates like the touch marks), so the user's own
 * finger still reaches the app underneath. Nothing about the user's screen is intercepted, delayed or blocked: the
 * window is only paint.
 *
 * It lives apart from [OverlayManager] because it is needed without a run: a call, a chat answer, or a guide-mode step
 * can point at the screen while no task window is up. The window is added the first time a mark is shown and removed
 * as soon as the last one expires, so an idle phone carries no extra window.
 *
 * [GuideSheet] keeps the marks and their clock; this class only puts them in a window and takes them down again.
 */
class GuideOverlay(private val service: PhoneUseAccessibilityService) {

    private val main = Handler(Looper.getMainLooper())
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val owner = OverlayLifecycleOwner()
    private val sheet = GuideSheet { SystemClock.elapsedRealtime() }

    private val _marks = MutableStateFlow<List<GuideItem>>(emptyList())

    /** What the window draws, for the service and for a screenshot of the layer. */
    val marks: StateFlow<List<GuideItem>> = _marks.asStateFlow()

    private var view: ComposeView? = null
    private var params: WindowManager.LayoutParams? = null

    /** Whether the system refused the window (no overlay permission): nothing is drawn, nothing crashes. */
    private val refused = AtomicBoolean(false)

    private val expire = Runnable { publish() }

    /** Puts [items] up for their own [GuideItem.ttlMs]. Main thread. False when the window could not be added. */
    fun show(items: List<GuideItem>, replace: Boolean = true): Boolean {
        if (items.isEmpty()) return true
        val up = sheet.show(items, replace = replace)
        publish()
        return view != null || refused.get().not()
    }

    /** A tap ring at a point: the same ring the agent's own taps draw, without pressing anything. */
    fun ripple(x: Int, y: Int) {
        sheet.show(listOf(GuideItem.ripple(x, y)), replace = false)
        publish()
    }

    /** Takes everything down now (the window goes with the last mark). */
    fun clear() {
        sheet.clear()
        _marks.value = emptyList()
        main.removeCallbacks(expire)
        removeWindow()
    }

    fun destroy() {
        sheet.clear()
        _marks.value = emptyList()
        main.removeCallbacks(expire)
        removeWindow()
        owner.destroy()
    }

    private fun publish() {
        val live = sheet.live()
        _marks.value = live
        if (live.isEmpty()) {
            removeWindow()
            return
        }
        addWindow()
        main.removeCallbacks(expire)
        val wait = sheet.nextExpiry()
        if (wait > 0) main.postDelayed(expire, wait + 40)
    }

    private fun addWindow() {
        if (view != null) return
        if (!Settings.canDrawOverlays(service)) {
            if (refused.compareAndSet(false, true)) Log.w(TAG, "no overlay permission; guide marks are not drawn")
            return
        }
        owner.resume()
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Paint only: the touch and the focus stay with the app in front, which is the point of the layer.
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // A mark that reaches the cutout or the status bar is still drawn there: the coordinates are the screen's.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            fitInsetsTypes = 0
            title = "PhoneUse guide"
        }
        val v = ComposeView(service).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                val list by _marks.collectAsState()
                ScreenGuide(list)
            }
        }
        try {
            wm.addView(v, p)
            view = v
            params = p
        } catch (e: RuntimeException) {
            // A connection that is changing refuses the window; the next mark tries again.
            Log.w(TAG, "the guide layer could not be added", e)
            runCatching { owner.pause() }
            view = null
            params = null
        }
    }

    private fun removeWindow() {
        val v = view ?: return
        view = null
        params = null
        runCatching { wm.removeViewImmediate(v) }
        runCatching { owner.pause() }
    }

    companion object {
        private const val TAG = "PhoneUse"

        /** The line a guide-mode step answers with, so the model knows it pointed instead of pressing. */
        fun guideLine(count: Int, text: String?): String = tr(
            "GUIDE: pointed at $count place(s) on the screen instead of pressing. Say what to press and stop" +
                if (text.isNullOrBlank()) "." else " — \"$text\".",
            "GUIDE: 누르지 않고 화면에 ${count}곳을 짚어 줬어요. 무엇을 누르면 되는지 말하고 멈추세요" +
                if (text.isNullOrBlank()) "." else " — \"$text\".",
        )
    }
}

// ---- what the window draws -------------------------------------------------------------------------------------

private val GuideAccent = Color(0xFF00CEC8)
private val GuideAccentSoft = Color(0x3300CEC8)
private val GuideInk = Color(0xFF062E2D)
private val GuideText = Color(0xFFFFFFFF)
private val GuideWarn = Color(0xFFFFB020)

/**
 * Draws every live mark. A mark's own age gives its fade and, for a ripple, its size: the layer repaints itself about
 * sixteen times a second while something is up and stops as soon as the last one expires (the window is removed), so
 * nothing ticks behind an idle screen.
 */
@Composable
fun ScreenGuide(items: List<GuideItem>) {
    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(60)
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        for (item in items) {
            val age = item.age(now)
            if (item.at > 0L && item.expired(now)) continue
            drawMark(item, age)
        }
    }
}

private fun DrawScope.drawMark(item: GuideItem, age: Float) {
    // The last fifth of a mark's life fades it out, so a box never disappears between two frames.
    val alpha = (1f - ((age - 0.8f) / 0.2f).coerceIn(0f, 1f)).coerceIn(0f, 1f)
    if (alpha <= 0.02f) return
    when (item.kind) {
        GuideKind.BOX -> drawBox(item, alpha)
        GuideKind.POINT -> drawPointMark(item, alpha, age)
        GuideKind.UNDERLINE -> drawUnderline(item, alpha)
        GuideKind.RIPPLE -> drawRipple(item, age)
    }
}

private fun DrawScope.drawBox(item: GuideItem, alpha: Float) {
    val b = item.bounds
    val w = (b.right - b.left).toFloat()
    val h = (b.bottom - b.top).toFloat()
    if (w <= 0f || h <= 0f) return
    val stroke = 2.5.dp.toPx()
    val pad = 2.dp.toPx()
    drawRoundRect(
        color = GuideAccentSoft.copy(alpha = 0.35f * alpha),
        topLeft = Offset(b.left - pad, b.top - pad),
        size = Size(w + pad * 2, h + pad * 2),
        cornerRadius = CornerRadius(10.dp.toPx()),
    )
    drawRoundRect(
        color = GuideAccent.copy(alpha = 0.95f * alpha),
        topLeft = Offset(b.left - pad, b.top - pad),
        size = Size(w + pad * 2, h + pad * 2),
        cornerRadius = CornerRadius(10.dp.toPx()),
        style = Stroke(stroke),
    )
    val label = item.text
    if (item.number != null || label != null) {
        val badge = if (item.number != null) item.number.toString() else ""
        drawLabel(
            text = if (badge.isEmpty()) label!! else if (label == null) badge else "$badge $label",
            atX = b.left - pad,
            atY = b.top - pad - labelHeightPx(),
            alpha = alpha,
            strong = true,
        )
    }
}

private fun DrawScope.drawPointMark(item: GuideItem, alpha: Float, age: Float) {
    val tip = Offset(item.x.toFloat(), item.y.toFloat())
    // A ring pulses out of the point for the first half of the mark's life: the eye finds it before the label.
    if (age < 0.5f) {
        val p = age / 0.5f
        drawCircle(
            color = GuideAccent.copy(alpha = 0.55f * (1f - p) * alpha),
            radius = (10.dp + 26.dp * p).toPx(),
            center = tip,
            style = Stroke(2.dp.toPx()),
        )
    }
    drawPointer(tip, alpha)
    item.text?.let { drawLabel(it, tip.x + 26.dp.toPx(), tip.y + 6.dp.toPx(), alpha, strong = false) }
}

private fun DrawScope.drawUnderline(item: GuideItem, alpha: Float) {
    val b = item.bounds
    val y = b.bottom.toFloat()
    drawLine(
        color = GuideInk.copy(alpha = 0.55f * alpha),
        start = Offset(b.left.toFloat(), y),
        end = Offset(b.right.toFloat(), y),
        strokeWidth = 6.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawLine(
        color = GuideWarn.copy(alpha = 0.95f * alpha),
        start = Offset(b.left.toFloat(), y),
        end = Offset(b.right.toFloat(), y),
        strokeWidth = 3.5.dp.toPx(),
        cap = StrokeCap.Round,
    )
    item.text?.let { drawLabel(it, b.left.toFloat(), y + 4.dp.toPx(), alpha, strong = false) }
}

private fun DrawScope.drawRipple(item: GuideItem, age: Float) {
    val c = Offset(item.x.toFloat(), item.y.toFloat())
    val p = age.coerceIn(0f, 1f)
    drawCircle(
        color = GuideAccent.copy(alpha = 0.55f * (1f - p)),
        radius = (8.dp + 40.dp * p).toPx(),
        center = c,
        style = Stroke(3.dp.toPx()),
    )
    drawCircle(color = GuideText.copy(alpha = 0.8f * (1f - p)), radius = 5.dp.toPx(), center = c)
}

/** The arrow that says "here": the same shape the agent's own touch marks use, in the guide's colours. */
private fun DrawScope.drawPointer(tip: Offset, alpha: Float) {
    val s = 24.dp.toPx()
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
    drawPath(path, GuideInk.copy(alpha = 0.75f * alpha), style = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
    drawPath(path, GuideAccent.copy(alpha = 0.98f * alpha))
    drawPath(path, GuideText.copy(alpha = 0.85f * alpha), style = Stroke(1.2.dp.toPx(), join = StrokeJoin.Round))
}

private fun DrawScope.labelHeightPx(): Float = 26.dp.toPx()

/**
 * A label chip with the mark's words, drawn as native text on the same canvas (Compose's text inside a Canvas needs a
 * measurer, and this layer draws a handful of short strings).
 */
private fun DrawScope.drawLabel(text: String, atX: Float, atY: Float, alpha: Float, strong: Boolean) {
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, if (strong) Typeface.BOLD else Typeface.NORMAL)
        textSize = 14.dp.toPx()
        color = android.graphics.Color.argb((255 * alpha).toInt(), 255, 255, 255)
    }
    val padH = 8.dp.toPx()
    val padV = 5.dp.toPx()
    val textW = paint.measureText(text)
    val h = labelHeightPx()
    val w = textW + padH * 2
    val x = atX.coerceIn(0f, (size.width - w).coerceAtLeast(0f))
    val y = atY.coerceIn(0f, (size.height - h).coerceAtLeast(0f))
    drawRoundRect(
        color = GuideInk.copy(alpha = 0.88f * alpha),
        topLeft = Offset(x, y),
        size = Size(w, h),
        cornerRadius = CornerRadius(7.dp.toPx()),
    )
    drawRoundRect(
        color = GuideAccent.copy(alpha = 0.9f * alpha),
        topLeft = Offset(x, y),
        size = Size(w, h),
        cornerRadius = CornerRadius(7.dp.toPx()),
        style = Stroke(1.dp.toPx()),
    )
    drawContext.canvas.nativeCanvas.drawText(text, x + padH, y + h - padV - paint.descent(), paint)
}
