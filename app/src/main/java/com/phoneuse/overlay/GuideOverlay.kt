package com.phoneuse.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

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
class GuideOverlay(
    private val context: Context,
    /** `TYPE_ACCESSIBILITY_OVERLAY` when the accessibility service hosts this layer, or
     *  `TYPE_APPLICATION_OVERLAY` (SYSTEM_ALERT_WINDOW) for the fallback layer of [OverlayInk] (v0.0.80). */
    private val windowType: Int = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
) {

    private val main = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val owner = OverlayLifecycleOwner()
    private val sheet = GuideSheet { SystemClock.elapsedRealtime() }

    private val _marks = MutableStateFlow<List<GuideItem>>(emptyList())

    /** What the window draws, for the service and for a screenshot of the layer. */
    val marks: StateFlow<List<GuideItem>> = _marks.asStateFlow()

    /**
     * The window, touched on the main thread only (see [onMain]); volatile so a caller on another thread can tell
     * whether there is anything to hide before a screenshot without reading a half-written field.
     */
    @Volatile
    private var view: ComposeView? = null
    private var params: WindowManager.LayoutParams? = null

    /** How many captures are hiding the layer right now: the second one in a row restores it only after the first ends. */
    private var captures = 0

    private val expire = Runnable { publish() }

    /**
     * Puts [items] up for their own [GuideItem.ttlMs]. A call from any thread is moved to the main one first: adding,
     * hiding or removing a window from elsewhere throws (and used to leave marks half-shown). False when the window
     * could not be added; a call made off the main thread cannot know yet and answers true (the marks go up).
     */
    fun show(items: List<GuideItem>, replace: Boolean = true): Boolean {
        if (items.isEmpty()) return true
        if (!isMain()) {
            main.post { doShow(items, replace) }
            return true
        }
        return doShow(items, replace)
    }

    /** A tap ring at a point: the same ring the agent's own taps draw, without pressing anything. */
    fun ripple(x: Int, y: Int) = onMain {
        sheet.show(listOf(GuideItem.ripple(x, y)), replace = false)
        publish()
    }

    /** Takes everything down now (the window goes with the last mark). */
    fun clear() = onMain {
        sheet.clear()
        _marks.value = emptyList()
        main.removeCallbacks(expire)
        removeWindow()
    }

    fun destroy() = onMain {
        sheet.clear()
        _marks.value = emptyList()
        main.removeCallbacks(expire)
        removeWindow()
        owner.destroy()
    }

    private fun doShow(items: List<GuideItem>, replace: Boolean): Boolean {
        sheet.show(items, replace = replace)
        publish()
        return view != null
    }

    /**
     * Keeps the layer out of a screenshot of the screen (v0.0.75): the accessibility capture photographs the whole
     * display, and the marks drawn here are not part of the app the model is looking at — a box or a label from the
     * last step would come back in the next one as if the app showed it. The view is made transparent (alpha 0, not
     * removed: removing and re-adding a window costs a relayout and blinks), its next frame is waited for, and the
     * block runs; the layer comes back in a finally, however the capture ends. Nested captures (the call's screen
     * reader inside a step) only count.
     */
    suspend fun <T> hiddenForCapture(block: suspend () -> T): T {
        if (view == null) return block()
        var entered = false
        try {
            withContext(NonCancellableMain) {
                captures++
                entered = true
                view?.alpha = 0f
            }
            awaitDrawn()
            return block()
        } finally {
            if (entered) {
                withContext(NonCancellableMain) {
                    captures = (captures - 1).coerceAtLeast(0)
                    if (captures == 0) view?.alpha = 1f
                }
            }
        }
    }

    /** Waits for the layer's next committed frame, so a transparent layer is really off the screen before a capture. */
    private suspend fun awaitDrawn() {
        val v = view ?: return
        withTimeoutOrNull(FRAME_WAIT_MS) {
            suspendCancellableCoroutine { cont ->
                main.post {
                    runCatching {
                        v.viewTreeObserver.registerFrameCommitCallback { if (cont.isActive) cont.resume(Unit) }
                        v.invalidate()
                    }.onFailure { if (cont.isActive) cont.resume(Unit) }
                }
            }
        }
    }

    /** Runs [block] on the main thread if it is not there already, and answers whether it was already there. */
    private fun onMain(block: () -> Unit): Boolean {
        if (isMain()) {
            block()
            return true
        }
        main.post(block)
        return false
    }

    private fun isMain(): Boolean = Looper.myLooper() == Looper.getMainLooper()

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

    /**
     * The window itself. A `TYPE_ACCESSIBILITY_OVERLAY` window is drawn by the accessibility service that is running
     * this class, so it needs no separate "다른 앱 위에 표시" grant (that is for `TYPE_APPLICATION_OVERLAY`); the
     * system still refuses it while the connection is being replaced, which is the one failure caught here.
     */
    private fun addWindow() {
        if (view != null) return
        owner.resume()
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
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
        val v = ComposeView(context).apply {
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

    private companion object {
        const val TAG = "PhoneUse"

        /** The longest a capture waits for the layer's next frame (a window that is not drawing needs none). */
        const val FRAME_WAIT_MS = 120L

        val NonCancellableMain = Dispatchers.Main + kotlinx.coroutines.NonCancellable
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
        GuideKind.CIRCLE -> drawCircleMark(item, alpha)
        GuideKind.ARROW -> drawArrowMark(item, alpha)
        GuideKind.TEXT -> drawTextBox(item, alpha)
        GuideKind.LINE -> drawLineMark(item, alpha)
    }
}

/** A highlighted oval/circle around [item.bounds] (v0.0.80, Skydive's ink circle). */
private fun DrawScope.drawCircleMark(item: GuideItem, alpha: Float) {
    val b = item.bounds
    val w = (b.right - b.left).toFloat()
    val h = (b.bottom - b.top).toFloat()
    if (w <= 0f || h <= 0f) return
    val pad = 2.dp.toPx()
    val tl = Offset(b.left - pad, b.top - pad)
    val size = Size(w + pad * 2, h + pad * 2)
    drawOval(color = GuideAccentSoft.copy(alpha = 0.45f * alpha), topLeft = tl, size = size)
    drawOval(color = GuideAccent.copy(alpha = 0.96f * alpha), topLeft = tl, size = size, style = Stroke(3.dp.toPx()))
    item.text?.let { drawLabel(it, b.left - pad, b.top - pad - labelHeightPx(), alpha, strong = true) }
}

/** A long arrow from the tail (left, top) to the tip (right, bottom), with its head at the tip (v0.0.80). */
private fun DrawScope.drawArrowMark(item: GuideItem, alpha: Float) {
    val b = item.bounds
    val sx = b.left.toFloat()
    val sy = b.top.toFloat()
    val tx = b.right.toFloat()
    val ty = b.bottom.toFloat()
    val dx = tx - sx
    val dy = ty - sy
    val len = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
    if (len < 1f) return
    val ux = dx / len
    val uy = dy / len
    val head = (28.dp.toPx()).coerceAtMost(len * 0.6f)
    val half = head * 0.55f
    val baseX = tx - ux * head
    val baseY = ty - uy * head
    val px = -uy
    val py = ux
    val headPath = Path().apply {
        moveTo(tx, ty)
        lineTo(baseX + px * half, baseY + py * half)
        lineTo(baseX - px * half, baseY - py * half)
        close()
    }
    // A dark casing keeps the arrow readable on a bright screen; the accent shaft and head are on top.
    drawLine(GuideInk.copy(alpha = 0.7f * alpha), Offset(sx, sy), Offset(baseX, baseY), strokeWidth = 8.dp.toPx(), cap = StrokeCap.Round)
    drawPath(headPath, GuideInk.copy(alpha = 0.7f * alpha), style = Stroke(5.dp.toPx(), join = StrokeJoin.Round))
    drawLine(GuideAccent.copy(alpha = 0.98f * alpha), Offset(sx, sy), Offset(baseX, baseY), strokeWidth = 4.5.dp.toPx(), cap = StrokeCap.Round)
    drawPath(headPath, GuideAccent.copy(alpha = 0.98f * alpha))
    item.text?.let { drawLabel(it, (sx + tx) / 2f + 8.dp.toPx(), (sy + ty) / 2f - labelHeightPx(), alpha, strong = true) }
}

/** A floating text bubble at a point, with no pointer (v0.0.80): a note the model wants the user to read. */
private fun DrawScope.drawTextBox(item: GuideItem, alpha: Float) {
    val text = item.text ?: return
    drawLabel(text, item.bounds.left.toFloat(), item.bounds.top.toFloat(), alpha, strong = true)
}

/** A simple freehand drawing: the polyline through [GuideItem.points] (v0.0.80). */
private fun DrawScope.drawLineMark(item: GuideItem, alpha: Float) {
    val pts = item.pairs
    if (pts.size < 2) return
    val path = Path().apply {
        moveTo(pts[0].first.toFloat(), pts[0].second.toFloat())
        for (i in 1 until pts.size) lineTo(pts[i].first.toFloat(), pts[i].second.toFloat())
    }
    drawPath(path, GuideInk.copy(alpha = 0.65f * alpha), style = Stroke(7.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, GuideAccent.copy(alpha = 0.98f * alpha), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    item.text?.let { drawLabel(it, pts.last().first.toFloat() + 8.dp.toPx(), pts.last().second.toFloat() + 6.dp.toPx(), alpha, strong = false) }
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
