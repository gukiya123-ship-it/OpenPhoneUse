package com.phoneuse.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.phoneuse.app.AppGraph
import com.phoneuse.app.ThemeMode
import com.phoneuse.i18n.tr
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.theme.DaisyLogo
import com.phoneuse.ui.theme.PhoneUseTheme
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
 * The floating daisy over every app, drawn by the accessibility service with the same window type as the run
 * overlay. It is the way to give an order without opening the app: a tap opens the daisy's one button — an order in
 * the chat (an activity of the app's own, [BubbleAskActivity] — typing in it behaves like the chat; holding the row
 * opens it listening and sends what is said by itself). A second tap, or a tap outside it, folds it away again.
 *
 * The run's own dock still owns the screen while the agent works, but the button does not go dead with it: it is
 * dimmed yet still opens its sheet while the run operates the phone, so an instruction or a correction typed
 * mid-task goes straight into that run (a run that is paused takes it and carries on). The run's blocker takes no
 * touch (see [DockLayers.blockerTouchable]), so this button's own window is what answers a tap on it. Only while a
 * screen is captured does it step out — no touch and no pixel — so it never lands in the agent's view.
 */
class FloatingBubble(private val service: PhoneUseAccessibilityService) {

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val owner = OverlayLifecycleOwner()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var dot: ComposeView? = null
    private var dotParams: WindowManager.LayoutParams? = null

    /** The button a tap unfolds. */
    private var menu: ComposeView? = null
    private var menuParams: WindowManager.LayoutParams? = null
    private val menuOwner = OverlayLifecycleOwner()

    private var busy = false
    private var capturing = false

    /** The run owns the screen: the button's body dims while its aqua edge keeps turning. Read by its composition. */
    private val dimmed = mutableStateOf(false)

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
            title = "Daisy button"
        }
        val area = area()
        val start = BubbleLogic.fromFractions(DEFAULT_X, DEFAULT_Y, size, area.left, area.top, area.right, area.bottom)
        p.x = start.x
        p.y = start.y
        val view = composeView {
            BubbleDot(dim = dimmed.value, onTap = ::togglePanel, onVoice = ::openVoice, onDrag = ::drag, onDragEnd = ::drop)
        }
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

    /** Removes the button; safe to call twice. */
    fun hide() = onMain {
        if (closed) return@onMain
        closed = true
        removeMenu()
        dot?.let { v -> runCatching { wm.removeView(v) } }
        dot = null
        dotParams = null
        owner.pause()
        scope.cancel()
    }

    /**
     * The run is operating the phone (or a screen is being captured): the button fades so it stays out of the
     * agent's way. Only a capture makes it take no touches and closes its sheet (it must not appear in a
     * screenshot, nor take the agent's tap); while the run merely works it stays tappable, so the user can type an
     * instruction into the run from anywhere. Main thread.
     */
    fun setAgentState(busy: Boolean, capturing: Boolean) = onMain {
        if (this.busy == busy && this.capturing == capturing) return@onMain
        val wasBusy = this.busy
        this.busy = busy
        this.capturing = capturing
        if (capturing) {
            BubbleAskActivity.closeIfOpen()
            removeMenu()
        }
        // The run's touch blocker is added after these windows: put the menu back on top so its buttons still answer.
        if (busy && !wasBusy) {
            menu?.let { v -> menuParams?.let { p -> raise(v, p) } }
        }
        val v = dot ?: return@onMain
        // Only a capture takes the button away; while the run works, its body dims inside the composition and the
        // aqua edge light stays at full strength, so a task in progress reads at a glance.
        v.alpha = if (capturing) 0f else 1f
        dimmed.value = busy
        applyTouchable()
    }

    /**
     * An outside tap during a run: the two buttons fold away (the tap itself is the app's — it is noticed from the
     * accessibility events the app's controls send, see OverlayManager.onUserInteraction).
     */
    fun onOutsideTap() {
        if (menu != null) removeMenu()
    }

    /** Tapped: the two buttons unfold beside it; tapped again (or outside) they fold away. */
    private fun togglePanel() {
        if (capturing) return
        if (menu != null) removeMenu() else showMenu()
    }

    /**
     * Held rather than tapped: the sheet opens with the microphone already listening and sends what is said by
     * itself when the words end, so an order is spoken in one gesture. With the sheet up already, it starts
     * listening where it is.
     */
    private fun openVoice() {
        if (capturing) return
        if (BubbleAskActivity.isOpen()) BubbleAskActivity.startVoice() else openPanel(voice = true, autoSend = true)
    }

    /** The menu rows, in a window of their own beside the button (a tap outside folds them). Main thread. */
    private fun showMenu() = onMain {
        if (closed || capturing || dot == null || menu != null) return@onMain
        val p = dotParams ?: return@onMain
        val area = area()
        val size = dp(WINDOW_DP)
        // v0.0.72: a run in progress puts its own controls here — pause (or resume) and stop — and a call is always
        // one row away, since the dock at the bottom of the screen is gone while Daisy works.
        val running = AppGraph.runner.running.value
        val paused = AppGraph.runner.paused.value
        val callActive = com.phoneuse.voice.CallSession.state.value.active
        val screenOn = SystemPip.isVisibleNow()
        val rows = BubbleMenuLogic.rows(running)
        val box = BubbleMenuLogic.place(
            p.x, p.y, size,
            dp(MENU_W_DP), dp(BubbleMenuLogic.frameHeight(MENU_H_DP, rows.size)), dp(MENU_GAP_DP),
            area.left, area.top, area.right, area.bottom,
        )
        // As big as the usable screen: a tap anywhere else, on the button itself included, folds the two buttons
        // away. It stays above the system navigation bar, which is the user's even while a run works.
        val params = WindowManager.LayoutParams(
            (area.right - area.left).coerceAtLeast(1),
            (area.bottom - area.top).coerceAtLeast(1),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            x = area.left
            y = area.top
            title = "Daisy menu"
        }
        val at = OverlayBox(box.x - area.left, box.y - area.top, box.width, box.height)
        val view = composeView {
            BubbleMenu(
                at = at,
                rows = rows,
                paused = paused,
                callActive = callActive,
                screenOn = screenOn,
                onDismiss = { removeMenu() },
                onChat = {
                    removeMenu()
                    openPanel()
                },
                onSpeak = {
                    removeMenu()
                    openPanel(voice = true, autoSend = true)
                },
                onPause = {
                    removeMenu()
                    AppGraph.runner.pause()
                },
                onResume = {
                    removeMenu()
                    AppGraph.runner.resume()
                },
                onStop = {
                    removeMenu()
                    AppGraph.runner.stop()
                },
                onCall = {
                    removeMenu()
                    startOrShowCall()
                },
                onScreen = {
                    removeMenu()
                    toggleScreen()
                },
            )
        }
        menuOwner.resume()
        val wasBusy = busy
        try {
            wm.addView(view, params)
        } catch (e: RuntimeException) {
            Log.w(TAG, "menu refused", e)
            return@onMain
        }
        menu = view
        menuParams = params
        if (wasBusy) raise(view, params)
    }

    private fun removeMenu() = onMain {
        menu?.let { v -> runCatching { wm.removeView(v) } }
        menu = null
        menuParams = null
        menuOwner.pause()
    }

    /**
     * Puts a window back above the run's touch blocker (the windows added last are on top): without this the
     * blocker would swallow every touch meant for the menu while a task works.
     */
    private fun raise(v: android.view.View, p: WindowManager.LayoutParams) {
        runCatching { wm.removeView(v) }
        runCatching { wm.addView(v, p) }.onFailure { Log.w(TAG, "raise failed", it) }
    }

    /**
     * v0.0.85: the [화면] row — the background screen preview (system-overlay PIP) opened or closed from above any
     * app: a tap turns it on ("백그라운드 화면 대기 중" until an app sits on the background screen) and the next tap
     * turns it off. Without "display over other apps" the system screen for it opens once.
     */
    private fun toggleScreen() {
        val ctx = service.applicationContext
        // v0.0.85 fix: the same toggle as the top-bar [화면] button — one state (wanted / dismissed) behind both, so
        // ON → OFF closes at once (even with a background screen or PC frame) and OFF → ON opens at once.
        if (SystemPip.isVisibleNow()) {
            SystemPip.turnOff(ctx)
            return
        }
        if (!SystemPip.canDraw(ctx)) {
            runCatching {
                service.startActivity(
                    Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        SystemPip.turnOn(ctx)
        if (!com.phoneuse.virtual.BackgroundDisplay.active.value) {
            val ready = runCatching { com.phoneuse.virtual.ShizukuLink.isReady() }.getOrDefault(false)
            if (ready) scope.launch { runCatching { com.phoneuse.virtual.BackgroundDisplay.ensureViewerDefault(ctx) } }
        }
    }

    /**
     * The call row: a live call brings its own screen back, and without one a call starts where the user is — the
     * same path the dock's call chip took before the dock stopped covering the screen (v0.0.72).
     */
    private fun startOrShowCall() {
        if (com.phoneuse.voice.CallSession.state.value.active) {
            openApp()
            return
        }
        if (!com.phoneuse.voice.CallService.launch(service)) openApp()
    }

    /** The app's own screen, in front (a tap of the user's, so the system allows it). */
    private fun openApp() {
        runCatching {
            service.startActivity(
                Intent(service, com.phoneuse.ui.MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        }
    }

    /**
     * The order sheet, as the app's own activity. An overlay window can show a keyboard but not let it behave like
     * the chat's, so the field that has to feel like typing anywhere else lives in an activity.
     */
    private fun openPanel(voice: Boolean = false, autoSend: Boolean = false) = onMain {
        if (closed || capturing || dot == null) return@onMain
        val intent = Intent(service, BubbleAskActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(BubbleAskActivity.EXTRA_VOICE, voice)
            .putExtra(BubbleAskActivity.EXTRA_AUTO_SEND, autoSend)
        try {
            // An accessibility service is one of the few places that may open an activity from the background.
            service.startActivity(intent)
        } catch (e: RuntimeException) {
            // The connection can go while the sheet is opening; the button stays usable.
            Log.w(TAG, "order sheet refused", e)
        }
    }

    /**
     * The screen turned or the fold changed: the button keeps its place on the screen rather than its pixel offset,
     * so a spot at the right edge stays at the right edge in landscape. The sheet is folded away (its frame belonged
     * to the old screen) and the button is clamped back inside the usable area. Main thread.
     */
    fun onDisplayChanged() = onMain {
        if (closed) return@onMain
        removeMenu()
        val p = dotParams ?: return@onMain
        val v = dot ?: return@onMain
        val size = dp(WINDOW_DP)
        val before = areaBefore()
        val now = area()
        if (before == null) return@onMain
        val spot = BubbleLogic.fractions(p.x, p.y, size, before.left, before.top, before.right, before.bottom)
        val at = BubbleLogic.fromFractions(spot.first, spot.second, size, now.left, now.top, now.right, now.bottom)
        lastArea = now
        if (p.x == at.x && p.y == at.y) return@onMain
        p.x = at.x
        p.y = at.y
        update(v, p)
    }

    /** The usable area as it was when the button was last placed (null until the first placement). */
    private var lastArea: Area? = null

    private fun areaBefore(): Area? = lastArea

    /** Moves the button by a drag's delta, kept inside the usable area (raw screen pixels). */
    private fun drag(dx: Float, dy: Float) {
        val p = dotParams ?: return
        val v = dot ?: return
        // The menu is pinned beside the button's old spot: a drag starts over, and folds it away.
        if (menu != null) removeMenu()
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

    /**
     * False while a screen is captured (it must not land in the agent's view or take its tap). While the run merely
     * works the button stays tappable: the run's blocker takes no touch at all now (see
     * [DockLayers.blockerTouchable]), so a tap on the button is the button's own — it opens its sheet, and an
     * instruction or a correction typed there goes straight into the run that is working.
     */
    private fun applyTouchable() {
        val v = dot ?: return
        val p = dotParams ?: return
        val hidden = capturing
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
        val area = Area(
            bounds.left + insets.left,
            bounds.top + insets.top,
            bounds.right - insets.right,
            bounds.bottom - insets.bottom,
        )
        lastArea = area
        return area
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
        /** The bubble's window: a small capsule-sized button, not a big disc (it must not cover the app). */
        const val WINDOW_DP = 40
        const val EDGE_DP = 4

        /** The two-button menu's frame and the gap from the button. */
        const val MENU_W_DP = 178
        const val MENU_H_DP = 74
        const val MENU_GAP_DP = 6

        /** Right edge, a little below the middle: out of the way of what most apps keep at the bottom. */
        const val DEFAULT_X = 1f
        const val DEFAULT_Y = 0.55f
    }
}

/** How far the button's body steps back while the run operates the phone (its edge light stays at full strength). */
private const val BUBBLE_DIM_ALPHA = 0.35f

/** One full turn of the working button: slow enough to read as breathing, fast enough to notice. */
private const val SPIN_MS = 3200

/**
 * The button itself: the daisy on its brand circle; a dot says a task is going. While a run works, the daisy's
 * seven petals turn (each its own moment, see [DaisyLogo]) and an aqua sweep turns around the edge (see
 * [BubbleEdgeGlow]) — a paused run holds a dim, still ring and still petals instead.
 */
@Composable
private fun BubbleDot(
    dim: Boolean,
    onTap: () -> Unit,
    onVoice: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val c = pu
    val running by AppGraph.runner.running.collectAsState()
    val paused by AppGraph.runner.paused.collectAsState()
    val glow = BubbleGlow.mode(running, paused)
    // While a task runs the whole button turns, slowly and steadily: the one thing on screen that says work is going
    // even when the dock is folded away. Idle, and paused with the user in charge, it is a still flower.
    val turn = rememberInfiniteTransition(label = "turn")
    val angle by turn.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(SPIN_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "angle",
    )
    Box(
        Modifier
            .fillMaxSize()
            .combinedClickable(
                role = Role.Button,
                onClickLabel = tr("Toggle instruction panel", "지시 패널 열기 또는 닫기"),
                onLongClickLabel = tr("Voice input", "음성 입력"),
                onClick = onTap,
                onLongClick = onVoice,
            )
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
                .padding(2.dp)
                .fillMaxSize()
                // The body (not the edge light) is what steps back while the run operates the phone.
                .then(if (dim) Modifier.graphicsLayer { alpha = BUBBLE_DIM_ALPHA } else Modifier)
                .graphicsLayer { rotationZ = if (running) angle else 0f }
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(c.surface)
                .border(1.dp, c.accentBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            // The button's face: the daisy, drawn as vectors so its petals and smile stay clean in this small
            // window. [BubbleLogic.mark] is the one answer to what the button shows.
            when (BubbleLogic.mark()) {
                // While a task runs the petals turn (a slow wave, each petal its own moment); idle, the flower is still.
                BubbleMark.DAISY -> DaisyLogo(size = 27.dp, description = null, spinning = running)
            }
            if (running) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 5.dp, end = 5.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(c.accent)
                        .border(1.5.dp, c.surface, CircleShape),
                )
            }
        }
    }
}
