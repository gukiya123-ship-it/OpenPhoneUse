package com.phoneuse.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.phoneuse.app.AppGraph
import com.phoneuse.app.FontSize
import com.phoneuse.app.ThemeMode
import com.phoneuse.i18n.tr
import com.phoneuse.service.WorkFrame
import com.phoneuse.service.WorkFrameStore
import com.phoneuse.ui.split.WorkspacePrefs
import com.phoneuse.ui.split.rememberFrameBitmap
import com.phoneuse.ui.theme.DaisyLogo
import com.phoneuse.ui.theme.PhoneUseTheme
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.isDark
import com.phoneuse.ui.theme.pu
import com.phoneuse.virtual.BackgroundDisplay
import com.phoneuse.virtual.PipTouch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Pure visibility rule of the system-overlay mini PIP (v0.0.85: "다른 앱 위에서도 계속 보여"). */
object SystemPipPolicy {
    /**
     * The overlay window shows while Daisy is NOT in front and either the user switched the screen preview on ([wanted])
     * or a background screen / fresh PC screenshot is already there. Inside Daisy the in-app mini card / tablet split
     * pane draws the same picture, so the window steps aside (no double card).
     *
     * v0.0.85 fix ("데이지 앱에서는 백그라운드 화면 못끄는데?"): a manual close sets [dismissed] — then nothing shows it
     * (neither inside Daisy nor over other apps) even while a background screen or a PC screenshot exists. Turning the
     * [화면] toggle on again, or a new task starting, clears it.
     *
     * v0.0.87 steering ("폰조작 필요한 작업들은 전부 백그라운드 화면에서 볼 수 있게"): [taskShows] is a phone-operation run
     * on the ordinary screen (accessibility fallback) whose live frames are in WorkFrameStore.main — the viewer opens
     * by itself for it too, unless the user closed it.
     *
     * v0.0.89 steering ("백그라운드 화면 꺼도 최소화 상태로 작업은 진행되게"): a close is a MINIMISE — it only hides
     * this preview window (and drops the frame quality back to the low-power cadence). It never stops the run and never
     * releases the background display: [backgroundShows] is an input taken as is, so dismissing changes nothing about
     * the task, and [화면] on shows the very same live screen again.
     */
    fun shouldShow(
        appInFront: Boolean,
        wanted: Boolean,
        backgroundShows: Boolean,
        pcFresh: Boolean,
        dismissed: Boolean = false,
        taskShows: Boolean = false,
    ): Boolean = !dismissed && !appInFront && (wanted || backgroundShows || pcFresh || taskShows)

    /** Whether the in-app mini card / split viewer has something to draw: the user's toggle or a live picture. */
    fun inAppVisible(
        wanted: Boolean,
        backgroundShows: Boolean,
        pcFresh: Boolean,
        dismissed: Boolean = false,
        taskShows: Boolean = false,
    ): Boolean = !dismissed && (wanted || backgroundShows || pcFresh || taskShows)

    /** The line shown when nothing has been drawn on the background screen yet. */
    fun waitingText(): String = tr("Waiting for the background screen", "백그라운드 화면 대기 중")

    /** The overlay window's size in pixels from the chosen card width in dp and the frame's aspect. */
    fun windowSize(widthDp: Float, density: Float, aspect: Float): Pair<Int, Int> {
        // v0.0.92: a NaN width (stored NaN dp) or a NaN aspect must never reach WindowManager.LayoutParams — the
        // window size falls back to the default card (216 dp, 720:1600) and stays inside sane pixel limits.
        val dp = if (widthDp.isFinite() && widthDp > 0f) widthDp.coerceIn(24f, 2000f) else 216f
        val d = if (density.isFinite() && density > 0f) density else 1f
        val w = (dp * d).toInt().coerceIn(1, 4096)
        val a = if (aspect.isFinite() && aspect in 0.2f..3f) aspect else 720f / 1600f
        val h = (w / a).toInt().coerceIn(1, 4096)
        return w to h
    }

    /** v0.0.89 (Mika's full-bleed PIP): the card's corner rounding — no padding, no header; the screen fills it. */
    const val CORNER_DP = 16f

    /** v0.0.89: how long the floating controls stay after a tap before they fade away by themselves. */
    const val CONTROLS_SHOW_MS = 3_500L

    /** v0.0.89: whether the raw finger moved past the touch slop since it went down (then the gesture is a drag). */
    fun pastSlop(startX: Float, startY: Float, x: Float, y: Float, slop: Float): Boolean {
        if (startX.isNaN() || startY.isNaN() || x.isNaN() || y.isNaN()) return false
        val dx = x - startX
        val dy = y - startY
        return dx * dx + dy * dy > slop * slop
    }

    /** v0.0.89: where a window of [w] x [h] may sit on a [roomW] x [roomH] screen — never past an edge. */
    fun clampWindow(x: Int, y: Int, w: Int, h: Int, roomW: Int, roomH: Int): Pair<Int, Int> =
        x.coerceIn(0, (roomW - w).coerceAtLeast(0)) to y.coerceIn(0, (roomH - h).coerceAtLeast(0))
}

/** Whole pixels to move a dragged window by now. */
data class PipDelta(val x: Int, val y: Int)

/**
 * v0.0.89: turns the raw finger deltas of a moving window into whole-pixel moves. The old `dx.toInt()` threw the
 * fraction below a pixel away on every event, so a slow drag moved nothing; here the remainder is kept for the next
 * event and slow drags move the window one pixel at a time.
 */
class PipDragAccumulator {
    private var restX = 0f
    private var restY = 0f

    fun reset() {
        restX = 0f
        restY = 0f
    }

    fun step(dx: Float, dy: Float): PipDelta {
        if (!dx.isFinite() || !dy.isFinite()) return PipDelta(0, 0)
        restX += dx
        restY += dy
        if (!restX.isFinite() || !restY.isFinite()) {
            reset()
            return PipDelta(0, 0)
        }
        val ix = restX.toInt()
        val iy = restY.toInt()
        if (ix == 0 && iy == 0) return PipDelta(0, 0)
        restX -= ix
        restY -= iy
        return PipDelta(ix, iy)
    }
}

/**
 * v0.0.89: the window's root view, which notes each touch's raw (screen) positions before Compose sees them.
 * Compose's own pointer positions are relative to the moving window, so following the finger with local coordinates
 * stalls and jitters; the raw positions from [MotionEvent] stay the finger's own screen travel. (ComposeView is
 * final, so the Compose view sits inside this frame whose dispatchTouchEvent runs first.)
 */
private class PipTouchRoot(context: Context) : android.widget.FrameLayout(context) {
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        SystemPip.observeTouch(ev)
        return super.dispatchTouchEvent(ev)
    }
}

/**
 * v0.0.85: the background screen mini PIP, lifted out of the Daisy window into a system overlay
 * (`WindowManager` + `TYPE_APPLICATION_OVERLAY`) so it stays on top of KakaoTalk, YouTube, the home screen — any app —
 * and can still be dragged, resized and closed there. Inside Daisy the same picture is the in-app mini card (phone) or
 * the right pane of the tablet split view (v0.0.84), so the window only shows while another app is in front.
 *
 * v0.0.89 ("백그라운드 화면 꽉차게 만들어줘 미카처럼", "이동이 안된다", "드래그가 안되"):
 * - The card is the screen, edge to edge (no padding, no header bar, no size presets): the window's aspect is the
 *   frame's own, the picture fills it with `ContentScale.Crop`, corners rounded 16 dp.
 * - The controls (status dot + title, pause/stop) are small translucent pills floating over the picture. A tap
 *   anywhere toggles them; they hide by themselves after 3.5 s. The corner chip (⌄ / ×) always stays, tiny.
 * - A one-finger drag moves it from anywhere on the picture, with the raw finger travel and a sub-pixel remainder.
 *   Two fingers pinch the size, the bottom-right handle resizes diagonally. The position and size are saved.
 * - × (or [화면] off) only MINIMISES the preview: the run and the background display keep going, and [화면] / the
 *   floating button's [화면] row brings the same live screen back.
 */
object SystemPip {
    private const val TAG = "PhoneUse"
    private const val MATCH = android.view.ViewGroup.LayoutParams.MATCH_PARENT
    private const val PREFS = "daisy_pip"
    private const val KEY_WANTED = "wanted"
    private const val KEY_DISMISSED = "dismissed"

    private val main = android.os.Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var view: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var wm: WindowManager? = null
    private val owner = OverlayLifecycleOwner()
    private var scope: CoroutineScope? = null
    private var started = false

    private val _wanted = MutableStateFlow(false)
    /** The user switched the preview on (the top-bar [화면] button): keep the PIP up even with no app yet. */
    val wanted: StateFlow<Boolean> = _wanted.asStateFlow()

    private val _dismissed = MutableStateFlow(false)
    /** v0.0.85 fix: the user closed the preview — nothing shows it until the toggle is turned on or a new task runs. */
    val dismissed: StateFlow<Boolean> = _dismissed.asStateFlow()
    private var loaded = false
    private var prevRunning = false
    /** v0.0.87: the window is showing the main-screen task the agent is tapping — let touches pass through. */
    private var passiveShowing = false

    private val _showing = MutableStateFlow(false)
    /** True while the system overlay window is on screen. */
    val showing: StateFlow<Boolean> = _showing.asStateFlow()

    /** The live picture inputs, refreshed by [recompute]. */
    @Volatile private var inputs = Inputs()

    /** v0.0.89: the sub-pixel remainder of the current drag. */
    private val dragAcc = PipDragAccumulator()

    /** v0.0.90 (orientation watch): the frame shape the window was last sized to. */
    private var lastFrameAspect = 0f

    /** v0.0.89: raw (screen) positions of the pointers in the last touch event (see [observeTouch]). */
    private val rawIds = LongArray(10)
    private val rawXs = FloatArray(10)
    private val rawYs = FloatArray(10)
    private var rawCount = 0

    private data class Inputs(
        val appInFront: Boolean = false,
        val bgActive: Boolean = false,
        val bgRunning: Boolean = false,
        val bgUsed: Boolean = false,
        val bgCaptureFailed: Boolean = false,
        val bgApp: String? = null,
        val pcFresh: Boolean = false,
        /** v0.0.87: the running task has begun driving the phone (any tap/get_screen/background_* tool). */
        val deviceActive: Boolean = false,
        /** v0.0.87: WorkFrameStore.main currently holds a live frame of the task screen. */
        val mainFrame: Boolean = false,
    )

    fun canDraw(context: Context): Boolean = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    /** Reads the persisted toggle once; safe to call many times. */
    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (loaded) return
        loaded = true
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _wanted.value = p.getBoolean(KEY_WANTED, false)
        _dismissed.value = p.getBoolean(KEY_DISMISSED, false)
    }

    /**
     * The one toggle behind the top-bar [화면] button, the floating button's [화면] row and the window's close button.
     * On: wanted, not dismissed. Off: wanted cleared AND dismissed, so a background screen or a fresh PC frame cannot
     * bring it back right away (the v0.0.85 "못 끄는" bug).
     *
     * v0.0.89 steering: this is the MINIMISE switch only — it hides or shows the preview. It never stops the run and
     * never releases the background display (see [SystemPipPolicy.shouldShow]).
     */
    fun setWanted(context: Context, on: Boolean) {
        val app = context.applicationContext
        init(app)
        val dismissed = !on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_WANTED, on)
            .putBoolean(KEY_DISMISSED, dismissed)
            .apply()
        _wanted.value = on
        _dismissed.value = dismissed
        recompute()
    }

    fun turnOn(context: Context) = setWanted(context, true)

    fun turnOff(context: Context) = setWanted(context, false)

    /** What the [화면] toggles show as their ON state right now (same rule as the visibility itself). */
    fun isVisibleNow(): Boolean = !_dismissed.value && (_wanted.value || backgroundShows(inputs) || inputs.pcFresh || taskShows(inputs))

    /** Starts observing the screen sources (idempotent). */
    fun start(context: Context) {
        val app = context.applicationContext
        init(app)
        if (started) return
        started = true
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope = it }
        s.launch {
            AppGraph.appInFront.collect { inFront -> update { it.copy(appInFront = inFront) } }
        }
        s.launch { BackgroundDisplay.active.collect { v -> update { it.copy(bgActive = v) } } }
        s.launch { BackgroundDisplay.runningApp.collect { v -> update { it.copy(bgApp = v) } } }
        s.launch { BackgroundDisplay.usedByRun.collect { v -> update { it.copy(bgUsed = v) } } }
        s.launch { BackgroundDisplay.captureFailed.collect { v -> update { it.copy(bgCaptureFailed = v) } } }
        s.launch {
            AppGraph.runner.running.collect { v ->
                // A new task starting clears a manual close (v0.0.85: "다음 새 작업 시작 시 리셋").
                if (v && !prevRunning && _dismissed.value) {
                    appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putBoolean(KEY_DISMISSED, false)?.apply()
                    _dismissed.value = false
                }
                prevRunning = v
                update { it.copy(bgRunning = v) }
            }
        }
        s.launch {
            WorkFrameStore.pc.collect { frame ->
                update { it.copy(pcFresh = frame != null && WorkFrameStore.pcFresh()) }
                if (frame != null) {
                    // A PC screenshot goes stale after 90 s.
                    kotlinx.coroutines.delay(WorkFrameStore.PC_FRAME_FRESH_MS + 500)
                    update { it.copy(pcFresh = WorkFrameStore.pcFresh()) }
                }
            }
        }
        s.launch {
            WorkFrameStore.background.collect { frame ->
                update { it }
                // v0.0.90 (DisplayOrientationWatch): a landscape app turns the frame sideways — refit the window to it.
                val aspect = frame?.let {
                    if (it.displayWidth > 0 && it.displayHeight > 0) it.displayWidth.toFloat() / it.displayHeight else 0f
                } ?: 0f
                if (aspect > 0f && kotlin.math.abs(aspect - lastFrameAspect) > 0.01f) {
                    lastFrameAspect = aspect
                    if (view != null) applySize()
                }
            }
        }
        // v0.0.87: the fallback work screen (ordinary accessibility tools) is the phone's own screen stream in
        // WorkFrameStore.main; a phone-operation run opens the PIP by itself while that frame is live.
        s.launch {
            WorkFrameStore.main.collect { frame -> update { it.copy(mainFrame = frame != null) } }
        }
        s.launch {
            AppGraph.runner.deviceActive.collect { on -> update { it.copy(deviceActive = on) } }
        }
    }

    private fun update(change: (Inputs) -> Inputs) {
        // v0.0.92: a failure while working out or showing the preview is logged, never thrown on the main thread
        // (the v0.0.91 start crash had no stack; this keeps a preview fault from taking the app down with it).
        runCatching {
            inputs = change(inputs)
            recompute()
        }.onFailure {
            Log.w(TAG, "system PIP update failed", it)
            runCatching { hideWindow() }
        }
    }

    /** The background screen has something to show (a running app or the task using it). */
    private fun backgroundShows(i: Inputs): Boolean =
        i.bgActive && !i.bgCaptureFailed && ((i.bgRunning && i.bgUsed) || i.bgApp != null)

    /**
     * v0.0.87: the phone-operation task on the ordinary screen (no background app): its live frame from
     * TaskScreenStream is in WorkFrameStore.main. Shown by itself so every phone task can be watched in the PIP.
     */
    private fun taskShows(i: Inputs): Boolean = i.bgRunning && i.deviceActive && i.mainFrame

    /** The frame the window should draw for the current inputs. */
    private fun currentFrame(i: Inputs = inputs): WorkFrame? = when {
        i.pcFresh -> WorkFrameStore.pc.value
        backgroundShows(i) -> WorkFrameStore.background.value
        taskShows(i) -> WorkFrameStore.main.value
        else -> null
    }

    private fun recompute() {
        runCatching { recomputeNow() }.onFailure {
            Log.w(TAG, "system PIP recompute failed", it)
            runCatching { hideWindow() }
        }
    }

    private fun recomputeNow() {
        val i = inputs
        val show = SystemPipPolicy.shouldShow(i.appInFront, _wanted.value, backgroundShows(i), i.pcFresh, _dismissed.value, taskShows(i))
        // v0.0.88: while the overlay draws the background display, its frames come at ~30 fps / 720 px (Mika's
        // interactive quality); the rest cadence stays at 10 fps / 360 px.
        // v0.0.89: a minimised preview only drops back to that low-power cadence — the display and the run go on.
        BackgroundDisplay.setViewerVisible(VIEWER_KEY, show && backgroundShows(i))
        if (show) {
            showWindow()
            applyPassive()
        } else hideWindow()
    }

    private const val VIEWER_KEY = "system_pip"

    /**
     * v0.0.87: while the agent works on the phone's own screen (the accessibility fallback), its taps land where this
     * PIP floats. The window goes touch-through then (FLAG_NOT_TOUCHABLE) so it never eats a tap meant for the app;
     * the user still sees the live task screen, and a background-display task or the idle [화면] toggle keeps it fully
     * interactive.
     */
    private fun applyPassive() {
        val v = view ?: return
        val p = params ?: return
        val manager = wm ?: return
        val passive = taskShows(inputs) && !backgroundShows(inputs) && !inputs.pcFresh
        if (passive == passiveShowing) return
        passiveShowing = passive
        p.flags = if (passive) {
            p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        runCatching { manager.updateViewLayout(v, p) }
    }

    private fun showWindow() {
        // v0.0.92: any failure in creating the overlay (Compose, WindowManager, lifecycle) is caught and the window
        // state is cleared — the overlay must never crash the app it floats over.
        runCatching { showWindowNow() }.onFailure {
            Log.w(TAG, "the system PIP could not be shown", it)
            runCatching { hideWindow() }
        }
    }

    private fun showWindowNow() {
        val ctx = appContext ?: return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { showWindow() }
            return
        }
        if (!canDraw(ctx)) {
            // The permission was revoked: nothing to draw over other apps.
            if (_showing.value) hideWindow()
            return
        }
        if (view != null) return
        val manager = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val density = ctx.resources.displayMetrics.density
        val widthDp = WorkspacePrefs.miniWidthDp(ctx)
        val aspect = aspectOf(backgroundShows(inputs), inputs.pcFresh)
        val (w, h) = SystemPipPolicy.windowSize(widthDp, density, aspect)
        val bounds = screenBounds(manager) ?: Rect(0, 0, 1080, 2400)
        val saved = WorkspacePrefs.miniPosition(ctx)
        val p = WindowManager.LayoutParams(
            w,
            h,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                // v0.0.87: a main-screen task opens this by itself, and its taps must pass through the window.
                (if (taskShows(inputs) && !backgroundShows(inputs) && !inputs.pcFresh) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = WorkspacePrefs.placeIn(saved.first, bounds.width().toFloat(), w.toFloat()).toInt()
            y = WorkspacePrefs.placeIn(saved.second, bounds.height().toFloat(), h.toFloat()).toInt()
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "Daisy PIP"
        }
        val compose = ComposeView(ctx).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                val mode by AppGraph.themeMode.collectAsState()
                val font by AppGraph.fontSize.collectAsState()
                PhoneUseTheme(isDark(mode ?: ThemeMode.SYSTEM), (font ?: FontSize.DEFAULT).scale) {
                    SystemPipContent(
                        onDragStart = { dragAcc.reset() },
                        onDragBy = { dx, dy -> dragBy(dx, dy) },
                        onDragEnd = { persistPosition() },
                        onResize = { deltaDp -> resizeBy(deltaDp) },
                        onResizeEnd = { persistWidth() },
                        onPinch = { scale -> pinchBy(scale) },
                        onPinchEnd = { persistWidth() },
                        onClose = {
                            // v0.0.89: MINIMISE only — the task and the background display keep running.
                            appContext?.let { setWanted(it, false) }
                        },
                    )
                }
            }
        }
        // v0.0.93 (root cause of the v0.0.91 start crash): the window's ROOT view is this PipTouchRoot frame, not the
        // ComposeView inside it — and Compose's window recomposer looks the ViewTree owners up from the root view.
        // Setting them on the ComposeView alone threw on Android 17 while the overlay composed:
        //   IllegalStateException: ViewTreeLifecycleOwner not found from com.phoneuse.overlay.PipTouchRoot{...}
        // The owners are therefore set on the root BEFORE the ComposeView is attached (kept on the ComposeView too).
        val v = PipTouchRoot(ctx).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            addView(compose, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        }
        try {
            manager.addView(v, p)
        } catch (e: RuntimeException) {
            Log.w(TAG, "the system PIP could not be added", e)
            return
        }
        owner.resume()
        view = v
        params = p
        wm = manager
        passiveShowing = taskShows(inputs) && !backgroundShows(inputs) && !inputs.pcFresh
        _showing.value = true
        v.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            if (r - l <= 0 || b - t <= 0) return@addOnLayoutChangeListener
            val bb = screenBounds(manager) ?: return@addOnLayoutChangeListener
            val (nx, ny) = SystemPipPolicy.clampWindow(p.x, p.y, r - l, b - t, bb.width(), bb.height())
            if (nx != p.x || ny != p.y) {
                p.x = nx
                p.y = ny
                runCatching { manager.updateViewLayout(v, p) }
            }
        }
    }

    private fun hideWindow() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { hideWindow() }
            return
        }
        val v = view ?: return
        runCatching { wm?.removeView(v) }
        view = null
        params = null
        wm = null
        _showing.value = false
        passiveShowing = false
        dragAcc.reset()
        owner.pause()
    }

    private fun screenBounds(manager: WindowManager): Rect? =
        runCatching { manager.currentWindowMetrics.bounds }.getOrNull()

    private fun aspectOf(background: Boolean, pcFresh: Boolean): Float {
        val frame = when {
            pcFresh -> WorkFrameStore.pc.value
            background -> WorkFrameStore.background.value
            else -> currentFrame()
        }
        return if (frame != null && frame.displayWidth > 0 && frame.displayHeight > 0) {
            val a = frame.displayWidth.toFloat() / frame.displayHeight.toFloat()
            if (a.isFinite() && a > 0f) a else 720f / 1600f
        } else {
            720f / 1600f
        }
    }

    /**
     * v0.0.89: the raw (screen) pointer positions noted from the window's own touch stream (see [PipComposeView]).
     * Compose's local pointer positions are relative to the window, which moves with the finger, so the raw ones are
     * what the drag follows.
     */
    fun observeTouch(event: MotionEvent) {
        val n = minOf(event.pointerCount, rawIds.size)
        synchronized(rawIds) {
            rawCount = n
            for (i in 0 until n) {
                rawIds[i] = event.getPointerId(i).toLong()
                rawXs[i] = event.getRawX(i)
                rawYs[i] = event.getRawY(i)
            }
        }
    }

    /** The raw X on screen of pointer [id] (NaN when unknown). */
    fun rawXOf(id: Long): Float = synchronized(rawIds) {
        for (i in 0 until rawCount) if (rawIds[i] == id) return rawXs[i]
        Float.NaN
    }

    /** The raw Y on screen of pointer [id] (NaN when unknown). */
    fun rawYOf(id: Long): Float = synchronized(rawIds) {
        for (i in 0 until rawCount) if (rawIds[i] == id) return rawYs[i]
        Float.NaN
    }

    /** v0.0.89: moves the window by the raw finger travel — the sub-pixel rest is kept, the window stays on screen. */
    private fun dragBy(dx: Float, dy: Float) {
        if (!dx.isFinite() || !dy.isFinite()) return
        val v = view ?: return
        val p = params ?: return
        val manager = wm ?: return
        val d = dragAcc.step(dx, dy)
        if (d.x == 0 && d.y == 0) return
        val bb = screenBounds(manager) ?: return
        val (nx, ny) = SystemPipPolicy.clampWindow(p.x + d.x, p.y + d.y, p.width, p.height, bb.width(), bb.height())
        if (nx == p.x && ny == p.y) return
        p.x = nx
        p.y = ny
        runCatching { manager.updateViewLayout(v, p) }
    }

    private fun persistPosition() {
        runCatching {
            val p = params ?: return
            val manager = wm ?: return
            val ctx = appContext ?: return
            val bb = screenBounds(manager) ?: return
            WorkspacePrefs.setMiniPosition(
                ctx,
                WorkspacePrefs.fractionOf(p.x.toFloat(), bb.width().toFloat(), p.width.toFloat()),
                WorkspacePrefs.fractionOf(p.y.toFloat(), bb.height().toFloat(), p.height.toFloat()),
            )
        }
    }

    private fun resizeBy(deltaDp: Float) {
        if (!deltaDp.isFinite()) return
        val ctx = appContext ?: return
        val widthDp = WorkspacePrefs.miniWidthDp(ctx)
        setWidth(widthDp + deltaDp)
    }

    /** v0.0.85: two-finger pinch on the window scales it the same way the corner handle does. */
    private fun pinchBy(scale: Float) {
        val ctx = appContext ?: return
        if (!scale.isFinite() || scale <= 0f || scale == 1f) return
        setWidth(WorkspacePrefs.miniWidthDp(ctx) * scale)
    }

    /** The room the overlay may take: screen width - 8 dp, and no taller than 85% of the screen (height = width / aspect). */
    private fun maxWidthDp(): Float {
        val ctx = appContext ?: return WorkspacePrefs.MINI_MAX_W_DP
        val (sw, sh) = screenSizeDp(ctx)
        val aspect = aspectOf(backgroundShows(inputs), inputs.pcFresh)
        val byHeight = (sh * 0.85f) * aspect
        val cap = if (byHeight.isFinite()) byHeight.coerceAtLeast(WorkspacePrefs.MINI_MIN_W_DP) else WorkspacePrefs.MINI_MIN_W_DP
        return minOf(sw - 8f, cap)
    }

    private fun screenSizeDp(ctx: Context): Pair<Float, Float> {
        val dm = ctx.resources.displayMetrics
        val d = if (dm.density.isFinite() && dm.density > 0f) dm.density else 1f
        val m = runCatching { wm?.currentWindowMetrics }.getOrNull()
        val w = (m?.bounds?.width() ?: dm.widthPixels) / d
        val h = (m?.bounds?.height() ?: dm.heightPixels) / d
        return (if (w.isFinite() && w > 0f) w else 360f) to (if (h.isFinite() && h > 0f) h else 640f)
    }

    /** v0.0.85 ("크기를 그냥 내맘대로 조절하게"): the old 440 dp hard cap is gone — the limit is the screen itself. */
    private fun setWidth(widthDp: Float) {
        if (!widthDp.isFinite()) return
        val ctx = appContext ?: return
        val clamped = WorkspacePrefs.clampMiniWidth(widthDp, maxWidthDp())
        WorkspacePrefs.setMiniWidthDp(ctx, clamped)
        applySize()
    }

    private fun persistWidth() = applySize()

    private fun applySize() {
        runCatching { applySizeNow() }.onFailure { Log.w(TAG, "system PIP resize failed", it) }
    }

    private fun applySizeNow() {
        val ctx = appContext ?: return
        val v = view ?: return
        val p = params ?: return
        val manager = wm ?: return
        val density = ctx.resources.displayMetrics.density
        val aspect = aspectOf(backgroundShows(inputs), inputs.pcFresh)
        val (w0, h0) = SystemPipPolicy.windowSize(WorkspacePrefs.miniWidthDp(ctx), density, aspect)
        val (_, sh) = screenSizeDp(ctx)
        val maxH = (sh * 0.85f * density).toInt().coerceIn(1, 4096)
        val (w, h) = if (h0 > maxH) ((maxH * aspect).toInt().coerceIn(1, 4096) to maxH) else (w0 to h0)
        if (p.width == w && p.height == h) return
        p.width = w
        p.height = h
        // v0.0.90: a landscape frame can push the window past an edge — keep it on screen.
        screenBounds(manager)?.let { bb ->
            val (nx, ny) = SystemPipPolicy.clampWindow(p.x, p.y, w, h, bb.width(), bb.height())
            if (nx != p.x || ny != p.y) {
                p.x = nx
                p.y = ny
            }
        }
        runCatching { manager.updateViewLayout(v, p) }
        // v0.0.90 (resizeDisplay): the virtual display itself follows the card's new size after a short debounce.
        if (backgroundShows(inputs)) BackgroundDisplay.scheduleResize(w, h)
    }
}

/**
 * v0.0.89: the window's content — the picture edge to edge, with small translucent controls floating over it.
 *
 * - One finger dragging anywhere on the picture moves the window (the raw finger travel comes from [SystemPip]).
 * - Two fingers pinch the size; the bottom-right handle resizes diagonally; both keep the frame's aspect.
 * - A tap toggles the floating controls (status dot + title at the top, pause/stop at the bottom); they hide by
 *   themselves after [SystemPipPolicy.CONTROLS_SHOW_MS]. The corner chip (⌄ / ×) always stays tiny.
 */
@Composable
private fun SystemPipContent(
    onDragStart: () -> Unit,
    onDragBy: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onResize: (Float) -> Unit,
    onResizeEnd: () -> Unit,
    onPinch: (Float) -> Unit,
    onPinchEnd: () -> Unit,
    onClose: () -> Unit,
) {
    val c = pu
    val context = androidx.compose.ui.platform.LocalContext.current
    val active by BackgroundDisplay.active.collectAsState()
    val app by BackgroundDisplay.runningApp.collectAsState()
    val used by BackgroundDisplay.usedByRun.collectAsState()
    val captureFailed by BackgroundDisplay.captureFailed.collectAsState()
    val bgFrame by WorkFrameStore.background.collectAsState()
    val mainFrame by WorkFrameStore.main.collectAsState()
    val deviceActive by AppGraph.runner.deviceActive.collectAsState()
    val pcFrame by WorkFrameStore.pc.collectAsState()
    val runningForFeed by AppGraph.runner.running.collectAsState()
    val pcActive = pcFrame != null && remember(pcFrame) { WorkFrameStore.pcFresh() }
    // v0.0.85: without an app on the background screen (a display left on from an earlier run, showing black) the frame
    // is not a picture — the card says "백그라운드 화면 대기 중" instead of showing an empty black screen.
    val bgLive = active && !captureFailed && (app != null || (runningForFeed && used))
    // v0.0.87 steering: every phone-operation task is watchable — when no background app is drawn (the ordinary
    // accessibility fallback), the live task frame from TaskScreenStream (WorkFrameStore.main) is shown instead.
    val taskLive = runningForFeed && deviceActive && mainFrame != null
    val frame = when {
        pcActive -> pcFrame
        bgLive -> bgFrame
        taskLive -> mainFrame
        else -> null
    }
    // The picture's shape — a diagonal handle drag turns vertical movement into width through it.
    val aspectRaw = if (frame != null && frame.displayWidth > 0 && frame.displayHeight > 0) {
        frame.displayWidth.toFloat() / frame.displayHeight.toFloat()
    } else 0f
    val aspect = if (aspectRaw.isFinite() && aspectRaw > 0f) aspectRaw else 720f / 1600f
    val title = when {
        pcActive -> tr("PC screen", "PC 화면")
        bgLive -> {
            val pkg = app
            val label = if (pkg != null) runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg) else null
            label ?: tr("Background screen", "백그라운드 화면")
        }
        taskLive -> tr("Task screen", "작업 화면")
        else -> tr("Background screen", "백그라운드 화면")
    }
    val running by AppGraph.runner.running.collectAsState()
    val paused by AppGraph.runner.paused.collectAsState()
    // v0.0.90 (Mika's PipInput): direct-touch mode — touches inside the card go to the virtual display.
    val directTouch by PipTouch.enabled.collectAsState()
    val directAvailable = bgLive
    val touchMod = rememberDirectTouchModifier(directTouch && directAvailable)
    var controls by remember { mutableStateOf(true) }
    LaunchedEffect(controls) {
        if (controls) {
            delay(SystemPipPolicy.CONTROLS_SHOW_MS)
            controls = false
        }
    }
    val gestureMod = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val startX = SystemPip.rawXOf(down.id.value)
            val startY = SystemPip.rawYOf(down.id.value)
            var prevX = startX
            var prevY = startY
            var dragging = false
            var multi = false
            var childTap = down.isConsumed
            while (true) {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (!dragging && !multi && pressed.any { it.isConsumed }) childTap = true
                if (pressed.size >= 2) {
                    multi = true
                    if (!dragging) {
                        val zoom = event.calculateZoom()
                        if (zoom.isFinite() && zoom != 1f) onPinch(zoom)
                    }
                    pressed.forEach { it.consume() }
                    continue
                }
                if (multi) continue
                val ch = pressed.first()
                val rx = SystemPip.rawXOf(ch.id.value)
                val ry = SystemPip.rawYOf(ch.id.value)
                if (rx.isNaN() || ry.isNaN()) continue
                if (!dragging) {
                    if (!ch.isConsumed && SystemPipPolicy.pastSlop(startX, startY, rx, ry, viewConfiguration.touchSlop)) {
                        dragging = true
                        onDragStart()
                        prevX = rx
                        prevY = ry
                    }
                }
                if (dragging) {
                    ch.consume()
                    onDragBy(rx - prevX, ry - prevY)
                    prevX = rx
                    prevY = ry
                }
            }
            if (dragging) onDragEnd()
            if (multi) onPinchEnd()
            if (!dragging && !multi && !childTap) controls = !controls
        }
    }
    // v0.0.89: the same full-bleed card the in-app mini card draws (PipFullCard) — same picture, controls, corner chip
    // and resize handle on both sides of the app switch.
    PipFullCard(
        frame = frame,
        title = title,
        running = running,
        paused = paused,
        controls = controls,
        aspect = aspect,
        gestureModifier = gestureMod,
        foldLabel = tr("Show or hide the controls", "조작 버튼 보기/숨기기"),
        onFold = { controls = !controls },
        onClose = onClose,
        onResize = onResize,
        onResizeEnd = onResizeEnd,
        onPauseToggle = { if (paused) AppGraph.runner.resume() else AppGraph.runner.pause() },
        onStop = { AppGraph.runner.stop() },
        directTouchAvailable = directAvailable,
        directTouch = directTouch && directAvailable,
        onToggleDirectTouch = { PipTouch.toggle() },
        touchModifier = touchMod,
    )
}
