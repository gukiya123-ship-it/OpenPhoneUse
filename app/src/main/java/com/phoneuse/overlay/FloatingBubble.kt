package com.phoneuse.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.phoneuse.app.AppGraph
import com.phoneuse.app.Source
import com.phoneuse.app.ThemeMode
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.theme.PhoneUseTheme
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.isDark
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The floating button (and its compact order panel) over every app, drawn by the accessibility service with the
 * same window type as the run overlay. It is the way to give an order without opening OpenPhoneUse: tap the
 * circle, type (or say) what to do, send, and the run starts in the app that is in front.
 *
 * The run's own dock still owns the screen while the agent works: this button is dimmed and takes no touches
 * while the run is operating the phone (or while a screen is captured, so it never lands in the agent's view),
 * and it is usable again the moment the run pauses.
 */
class FloatingBubble(private val service: PhoneUseAccessibilityService) {

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val owner = OverlayLifecycleOwner()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var dot: ComposeView? = null
    private var dotParams: WindowManager.LayoutParams? = null
    private var panel: ComposeView? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var busy = false
    private var capturing = false
    private var panelOpen = false

    @Volatile
    private var closed = false

    /** Adds the button at the spot it was left at (or the default edge spot). Throws when the system refuses it. */
    fun show() = onMain {
        if (dot != null || closed) return@onMain
        val size = dp(WINDOW_DP)
        val p = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "PhoneUse button"
        }
        val area = area()
        val start = BubbleLogic.fromFractions(DEFAULT_X, DEFAULT_Y, size, area.left, area.top, area.right, area.bottom)
        p.x = start.x
        p.y = start.y
        val view = composeView { BubbleDot(onTap = ::togglePanel, onDrag = ::drag, onDragEnd = ::drop) }
        owner.resume()
        wm.addView(view, p)
        dot = view
        dotParams = p
        applyTouchable()
        // The spot it was left at, once the stored setting has been read (a fresh install keeps the default).
        scope.launch {
            val spot = runCatching { AppGraph.settings.floatingButtonSpot.first() }.getOrNull() ?: return@launch
            val now = area()
            val at = BubbleLogic.fromFractions(spot.first, spot.second, size, now.left, now.top, now.right, now.bottom)
            val params = dotParams ?: return@launch
            val v = dot ?: return@launch
            if (params.x == at.x && params.y == at.y) return@launch
            params.x = at.x
            params.y = at.y
            update(v, params)
        }
    }

    /** Removes the button and its panel; safe to call twice. */
    fun hide() = onMain {
        if (closed) return@onMain
        closed = true
        dot?.let { v -> runCatching { wm.removeView(v) } }
        panel?.let { v -> runCatching { wm.removeView(v) } }
        dot = null
        dotParams = null
        panel = null
        panelParams = null
        panelOpen = false
        owner.pause()
        scope.cancel()
    }

    /**
     * The run is operating the phone (or a screen is being captured): the button fades, takes no touches and
     * closes its panel, so it can neither steal the agent's tap nor appear in a screenshot. Main thread.
     */
    fun setAgentState(busy: Boolean, capturing: Boolean) = onMain {
        if (this.busy == busy && this.capturing == capturing) return@onMain
        this.busy = busy
        this.capturing = capturing
        if (busy || capturing) closePanel()
        val v = dot ?: return@onMain
        v.alpha = when {
            capturing -> 0f
            busy -> DIM_ALPHA
            else -> 1f
        }
        applyTouchable()
    }

    private fun togglePanel() {
        if (busy || capturing) return
        if (panelOpen) closePanel() else openPanel()
    }

    private fun openPanel() = onMain {
        if (panelOpen || closed || busy || capturing) return@onMain
        if (dot == null) return@onMain
        panelOpen = true
        owner.resume()
        val area = area()
        val width = (area.right - area.left - dp(PANEL_SIDE_DP) * 2).coerceAtLeast(dp(MIN_PANEL_DP))
        val p = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = area.top + dp(PANEL_TOP_DP)
            // The keyboard shortens the window instead of covering the field; the panel sits at the top.
            @Suppress("DEPRECATION")
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "PhoneUse panel"
        }
        val view = composeView {
            BubblePanel(
                onSend = ::send,
                onPause = { AppGraph.runner.pause() },
                onResume = { AppGraph.runner.resume() },
                onStop = { AppGraph.runner.stop() },
                onClose = { closePanel() },
            )
        }.apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }
        try {
            wm.addView(view, p)
            view.post { view.requestFocus() }
        } catch (e: RuntimeException) {
            // The connection can go while the panel is being added; the button stays usable.
            Log.w(TAG, "panel refused", e)
            panelOpen = false
            return@onMain
        }
        panel = view
        panelParams = p
    }

    private fun closePanel() = onMain {
        if (!panelOpen) return@onMain
        panelOpen = false
        panel?.let { v -> runCatching { wm.removeView(v) } }
        panel = null
        panelParams = null
    }

    /**
     * Sends the panel's text: it starts a task when nothing runs, steers a running one, and carries on a paused
     * one. False when nothing took it (the panel keeps the text and says so).
     */
    private fun send(text: String): Boolean {
        val runner = AppGraph.runner
        val typed = text.trim()
        val taken = when (BubbleLogic.command(runner.running.value, runner.paused.value, typed)) {
            BubbleCommand.NONE -> false
            BubbleCommand.START -> runner.send(null, typed, Source.APP)
            BubbleCommand.STEER -> runner.steer(typed)
            BubbleCommand.STEER_AND_RESUME -> runner.steer(typed).also { if (it) runner.resume() }
        }
        if (taken) closePanel()
        return taken
    }

    /** Moves the button by a drag's delta, kept inside the usable area (raw screen pixels). */
    private fun drag(dx: Float, dy: Float) {
        val p = dotParams ?: return
        val v = dot ?: return
        val area = area()
        val size = dp(WINDOW_DP)
        val next = BubbleLogic.clamp(
            p.x + dx.roundToInt(), p.y + dy.roundToInt(), size,
            area.left, area.top, area.right, area.bottom,
        )
        if (next.x == p.x && next.y == p.y) return
        p.x = next.x
        p.y = next.y
        update(v, p)
    }

    /** Snaps the released button to the nearer edge and remembers the spot. */
    private fun drop() {
        val p = dotParams ?: return
        val v = dot ?: return
        val area = area()
        val size = dp(WINDOW_DP)
        val x = BubbleLogic.snapX(p.x, size, area.left, area.right, dp(EDGE_DP))
        if (x != p.x) {
            p.x = x
            update(v, p)
        }
        val spot = BubbleLogic.fractions(p.x, p.y, size, area.left, area.top, area.right, area.bottom)
        scope.launch { runCatching { AppGraph.settings.setFloatingButtonSpot(spot.first, spot.second) } }
    }

    /** False while the agent owns the screen: the button then lets every touch reach what is behind it. */
    private fun applyTouchable() {
        val v = dot ?: return
        val p = dotParams ?: return
        val hidden = busy || capturing
        p.flags = if (hidden) {
            p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        update(v, p)
    }

    private fun area(): Area {
        val metrics = wm.currentWindowMetrics
        val bounds = metrics.bounds
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        return Area(
            bounds.left + insets.left,
            bounds.top + insets.top,
            bounds.right - insets.right,
            bounds.bottom - insets.bottom,
        )
    }

    private fun update(v: android.view.View, p: WindowManager.LayoutParams) {
        // The \"windows changed\" event this causes is ours, not the app's (see IdleWaiter.ownWindowsChanged).
        service.idleWaiter.ownWindowsChanged()
        try {
            wm.updateViewLayout(v, p)
        } catch (e: RuntimeException) {
            Log.w(TAG, "updateViewLayout failed", e)
        }
    }

    private fun composeView(content: @androidx.compose.runtime.Composable () -> Unit): ComposeView =
        ComposeView(service).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                val mode by AppGraph.themeMode.collectAsState()
                PhoneUseTheme(isDark(mode ?: ThemeMode.SYSTEM)) { content() }
            }
        }

    private fun dp(v: Int): Int = (v * service.resources.displayMetrics.density).roundToInt()

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private data class Area(val left: Int, val top: Int, val right: Int, val bottom: Int)

    private companion object {
        const val TAG = "PhoneUse"

        /** The window is a little larger than the circle so the shadow has room. */
        const val WINDOW_DP = 64
        const val EDGE_DP = 4
        const val PANEL_SIDE_DP = 12
        const val MIN_PANEL_DP = 220
        const val PANEL_TOP_DP = 10
        const val DIM_ALPHA = 0.35f

        /** Right edge, a little below the middle: out of the way of what most apps keep at the bottom. */
        const val DEFAULT_X = 1f
        const val DEFAULT_Y = 0.55f
    }
}

/** The button itself: brand circle with the app's phone mark; a dot says a task is going. */
@Composable
private fun BubbleDot(onTap: () -> Unit, onDrag: (Float, Float) -> Unit, onDragEnd: () -> Unit) {
    val c = pu
    val running by AppGraph.runner.running.collectAsState()
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = onDragEnd,
                    onDragCancel = onDragEnd,
                ) { change, drag ->
                    change.consume()
                    onDrag(drag.x, drag.y)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .padding(4.dp)
                .fillMaxSize()
                .shadow(8.dp, CircleShape)
                .clip(CircleShape)
                .background(c.primary)
                .border(1.dp, c.onPrimary.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(PuIcons.Phone, contentDescription = null, tint = c.onPrimary, modifier = Modifier.size(24.dp))
            if (running) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 8.dp, end = 8.dp)
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(c.accent)
                        .border(1.5.dp, c.primary, CircleShape),
                )
            }
        }
    }
}
