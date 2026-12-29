package com.phoneuse.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.phoneuse.app.AppGraph
import com.phoneuse.app.ThemeMode
import com.phoneuse.i18n.tr
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.PhoneUseTheme
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.isDark
import com.phoneuse.ui.theme.pu
import com.phoneuse.ui.voice.VoiceWave
import com.phoneuse.voice.CallPhase
import com.phoneuse.voice.CallService
import com.phoneuse.voice.CallSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * The draggable pill HUD over every app (v0.0.81, Skydive/DroidDive's floating pill): shown while a call is on or
 * while a plain task is working the phone (typed request on CheaperInference / OpenLux / GPT Plus included), it
 * carries the state line, the words or current action, and the one-tap buttons — microphone, interrupt/steer,
 * stop the task, end the call. Dragging the body moves the window anywhere inside the usable screen; the spot is
 * remembered for the next time.
 *
 * Hosted on the accessibility overlay when the service is connected (no extra permission), otherwise on the
 * system overlay layer with "draw over other apps"; with neither it stays away and the app's own screens remain.
 * It is never in a screenshot: window capture excludes our own windows, and the full-display fallbacks hide it
 * through [hiddenForCapture].
 */
object PillHud {
    private const val TAG = "PhoneUse"
    private const val PREFS = "pill_hud"
    private const val KEY_X = "x"
    private const val KEY_Y = "y"
    private const val MIN_DRAG_GAP_MS = 40L

    @Volatile
    private var appContext: Context? = null

    private val main = Handler(Looper.getMainLooper())
    private val owner = OverlayLifecycleOwner()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false
    private val model = MutableStateFlow<PillModel?>(null)
    private val captureLock = Mutex()

    private var view: ComposeView? = null
    private var params: WindowManager.LayoutParams? = null
    private var wm: WindowManager? = null
    private var hostType = 0
    private var lastDragAt = 0L
    private var placed = false

    @Volatile private var live: LivePill? = null

    internal fun showLive(context: Context) {
        JoyOverlay.open()
        remove()
        live = LivePill(context.applicationContext).also { it.show() }
    }

    internal fun updateLive(state: com.phoneuse.voice.CallState, label: String, clock: String) {
        if (state.phase != com.phoneuse.voice.CallPhase.STARTING) JoyOverlay.connected()
        live?.update(state, label, clock)
    }

    internal fun closeLive() {
        JoyOverlay.close()
        live?.close()
        live = null
        apply(model.value)
    }

    /** Called once at app start with the application context. */
    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
        if (started) return
        started = true
        val runner = AppGraph.runner
        scope.launch {
            combine(
                CallSession.state,
                runner.running,
                runner.liveSteps,
                runner.paused,
                runner.currentTask,
            ) { call, running, steps, paused, task ->
                val ordinary = if (com.phoneuse.voice.JoyrideSession.window == null) call else com.phoneuse.voice.CallState()
                pillModel(ordinary, running, steps.map { it.text }, paused, task)
            }.collect { m -> onMain { apply(m) } }
        }
        // A new accessibility connection (or its loss) is a new window token: re-host the pill if it is showing.
        scope.launch {
            PhoneUseAccessibilityService.connected.collect { onMain { rehostIfShowing() } }
        }
    }

    /** The model currently shown, for tests and debugging. */
    val current: PillModel? get() = model.value

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun apply(m: PillModel?) {
        model.value = m
        if (m == null || live != null) {
            remove()
            return
        }
        if (view == null) show()
    }

    private fun rehostIfShowing() {
        if (model.value == null || live != null) return
        remove()
        show()
    }

    private fun show() {
        val ctx = appContext ?: return
        val svc = PhoneUseAccessibilityService.instance?.takeIf { it.isConnectionLive() }
        val host: Context
        val type: Int
        if (svc != null) {
            host = svc
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            if (!runCatching { Settings.canDrawOverlays(ctx) }.getOrDefault(false)) return
            host = ctx
            type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
        }
        val manager = host.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "Daisy HUD"
        }
        val area = usableArea(manager)
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!placed) {
            // First time: top-centre, a little below the status bar (where Skydive keeps its pill), clamped later.
            p.x = ((area.left + area.right) / 2 - dp(host, 165)).coerceAtLeast(area.left)
            p.y = area.top + dp(host, 10)
            placed = true
        } else {
            p.x = prefs.getInt(KEY_X, (area.left + area.right) / 2)
            p.y = prefs.getInt(KEY_Y, area.top + dp(host, 10))
        }
        val v = ComposeView(host).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                val mode by AppGraph.themeMode.collectAsState()
                PhoneUseTheme(isDark(mode ?: ThemeMode.SYSTEM)) {
                    val m by model.collectAsState()
                    m?.let { state ->
                        PillHudBar(
                            model = state,
                            onDrag = { dx, dy -> drag(dx, dy) },
                            onDragEnd = { drop() },
                            onMic = { onMicClick() },
                            onInterrupt = { CallSession.stopSpeaking() },
                            onStopTask = { runCatching { AppGraph.runner.stop() } },
                            onSteer = { openSteer() },
                            onEnd = { CallSession.stop() },
                        )
                    }
                }
            }
        }
        try {
            manager.addView(v, p)
        } catch (e: RuntimeException) {
            Log.w(TAG, "the pill HUD could not be added", e)
            return
        }
        owner.resume()
        view = v
        params = p
        wm = manager
        hostType = type
        // After the first layout the real width is known: centre it and keep it on screen.
        v.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            if (r - l <= 0 || b - t <= 0) return@addOnLayoutChangeListener
            if (t == 0 && l == 0 && p.x == 0 && p.y == 0) return@addOnLayoutChangeListener
            val a = usableArea(manager)
            val (cx, cy) = clampPillPosition(p.x, p.y, r - l, b - t, a.left, a.top, a.right, a.bottom)
            if (cx != p.x || cy != p.y) {
                p.x = cx
                p.y = cy
                update(v, p)
            }
        }
    }

    private fun remove() {
        view?.let { v -> runCatching { wm?.removeView(v) } }
        view = null
        params = null
        wm = null
        hostType = 0
        owner.pause()
    }

    private fun drag(dx: Float, dy: Float) {
        val v = view ?: return
        val p = params ?: return
        val manager = wm ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastDragAt < MIN_DRAG_GAP_MS) return
        lastDragAt = now
        val a = usableArea(manager)
        val w = v.width.takeIf { it > 0 } ?: dp(v.context, 320)
        val h = v.height.takeIf { it > 0 } ?: dp(v.context, 52)
        val (nx, ny) = clampPillPosition(p.x + dx.roundToInt(), p.y + dy.roundToInt(), w, h, a.left, a.top, a.right, a.bottom)
        if (nx == p.x && ny == p.y) return
        p.x = nx
        p.y = ny
        update(v, p)
    }

    private fun drop() {
        val ctx = appContext ?: return
        val p = params ?: return
        runCatching {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_X, p.x).putInt(KEY_Y, p.y).apply()
        }
    }

    private fun update(v: android.view.View, p: WindowManager.LayoutParams) {
        runCatching { wm?.updateViewLayout(v, p) }.onFailure { Log.w(TAG, "pill HUD move failed", it) }
    }

    /** Hides the pill for a full-display capture (the accessibility screenshot or the projection mirror). */
    suspend fun <T> hiddenForCapture(block: suspend () -> T): T = captureLock.withLock<T> {
        val v = view
        val activePill = live
        if (v == null && activePill == null) return@withLock block()
        try {
            withContextMain { v?.alpha = 0f; activePill?.alpha(0f) }
            delay(40)
            block()
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) {
                v?.alpha = 1f
                activePill?.alpha(1f)
            }
        }
    }

    private suspend fun withContextMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else kotlinx.coroutines.withContext(Dispatchers.Main.immediate) { block() }
    }

    /** The usable screen area: inside the status bar, navigation bar and cutout. */
    private fun usableArea(manager: WindowManager): Area {
        val m = runCatching { manager.currentWindowMetrics }.getOrNull() ?: return Area(0, 0, 1080, 2400)
        val b = m.bounds
        val i = runCatching {
            m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        }.getOrDefault(android.graphics.Insets.NONE)
        return Area(b.left + i.left, b.top + i.top, b.right - i.right, b.bottom - i.bottom)
    }

    private fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    private data class Area(val left: Int, val top: Int, val right: Int, val bottom: Int)

    // ---- button actions ----

    /** Microphone: mute on a call. On a task (no call yet) it starts the voice line — the live session when a
     * real-time key exists, on-device speech recognition driving the current model otherwise. */
    private fun onMicClick() {
        val call = CallSession.state.value
        if (call.active) {
            CallSession.toggleMute()
            return
        }
        val ctx = appContext ?: return
        if (!CallService.launch(ctx)) openApp()
    }

    /** 끼어들기: the order sheet, where typed or spoken words steer the running task. */
    private fun openSteer() {
        val ctx = appContext ?: return
        val intent = Intent(ctx, BubbleAskActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        runCatching { ctx.startActivity(intent) }.onFailure { Log.w(TAG, "steer sheet refused", it) }
    }

    private fun openApp() {
        val ctx = appContext ?: return
        runCatching {
            ctx.startActivity(
                Intent(ctx, com.phoneuse.ui.MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        }
    }
}

private fun WindowManager.updateViewLayoutSafe(v: android.view.View, p: WindowManager.LayoutParams) =
    runCatching { updateViewLayout(v, p) }

/** The pill itself: status wave + two lines on the left (draggable), round buttons on the right. */
@Composable
private fun PillHudBar(
    model: PillModel,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onMic: () -> Unit,
    onInterrupt: () -> Unit,
    onStopTask: () -> Unit,
    onSteer: () -> Unit,
    onEnd: () -> Unit,
) {
    val c = pu
    val shape = RoundedCornerShape(28.dp)
    val edge = when {
        model.paused -> c.line
        model.mode == PillMode.CALL && model.speaking -> c.accent
        model.mode == PillMode.TASK -> c.accentBorder
        else -> c.accentBorder
    }
    Row(
        Modifier
            .widthIn(max = 380.dp)
            .shadow(
                14.dp,
                shape,
                ambientColor = c.text.copy(alpha = if (c.dark) 0.45f else 0.12f),
                spotColor = c.text.copy(alpha = if (c.dark) 0.45f else 0.16f),
            )
            .clip(shape)
            .background(c.surface.copy(alpha = 0.97f))
            .border(1.5.dp, edge, shape)
            .padding(horizontal = 7.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        // The drag handle: the status area (buttons keep their own taps).
        Row(
            Modifier
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDrag = { change, drag -> change.consume(); onDrag(drag.x, drag.y) },
                        onDragEnd = { onDragEnd() },
                        onDragCancel = { onDragEnd() },
                    )
                }
                .padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (model.mode == PillMode.CALL) {
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(if (model.muted) c.sunken else c.accentSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    VoiceWave(
                        level = if (model.speaking) 0.7f else if (model.listening) 0.45f else 0f,
                        color = if (model.muted) c.textSub else c.accentText,
                        modifier = Modifier.size(22.dp, 14.dp),
                        bars = 5,
                    )
                }
            } else {
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(c.accentSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    com.phoneuse.ui.theme.DaisyLogo(size = 21.dp, description = null, spinning = !model.paused)
                }
            }
            Column(Modifier.padding(start = 5.dp, end = 2.dp)) {
                Text(
                    model.status,
                    fontSize = 11.5.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.1).sp,
                    color = if (model.muted || model.paused) c.textSub else c.accentText,
                    maxLines = 1,
                )
                if (model.detail.isNotEmpty()) {
                    Text(
                        model.detail,
                        fontSize = 11.5.sp,
                        lineHeight = 14.sp,
                        color = c.text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 165.dp),
                    )
                }
            }
        }
        if (model.mode == PillMode.TASK) {
            HudButton(PuIcons.Send, tr("Cut in with words", "끼어들기"), onSteer, tint = c.accentText, fill = c.accentSoft)
        }
        HudButton(
            icon = PuIcons.Mic,
            label = when {
                model.mode == PillMode.CALL && model.muted -> tr("Unmute the call", "통화 마이크 켜기")
                model.mode == PillMode.CALL -> tr("Mute the call", "통화 음소거")
                else -> tr("Speak to Daisy", "데이지에게 말하기")
            },
            onClick = onMic,
            tint = when {
                model.mode == PillMode.CALL && model.muted -> c.textSub
                model.mode == PillMode.CALL -> c.accentText
                model.mode == PillMode.TASK -> c.accentText
                model.muted -> c.textSub
                else -> c.accentText
            },
            fill = if (model.muted) c.sunken else c.accentSoft,
        )
        if (model.showInterrupt) {
            HudButton(PuIcons.Pause, tr("Interrupt the reply", "답변 끊기"), onInterrupt, tint = c.accentText, fill = c.accentSoft)
        }
        if (model.showStopTask) {
            HudButton(PuIcons.Close, tr("Stop the task", "작업 중단"), onStopTask, tint = c.danger, fill = c.dangerSoft)
        }
        if (model.showEndCall) {
            HudButton(PuIcons.Phone, tr("End the call", "통화 끄기"), onEnd, tint = c.danger, fill = c.dangerSoft)
        }
    }
}

/** One round button of the pill: a pastel disc (aqua for steering and voice, pink for stop and end) with its icon. */
@Composable
private fun HudButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color,
    fill: Color,
) {
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(fill)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
    }
}
