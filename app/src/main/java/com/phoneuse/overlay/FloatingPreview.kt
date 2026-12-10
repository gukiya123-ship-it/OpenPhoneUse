package com.phoneuse.overlay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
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
import com.phoneuse.app.ThemeMode
import com.phoneuse.i18n.tr
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.theme.PhoneUseTheme
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.isDark
import com.phoneuse.ui.theme.pu
import com.phoneuse.virtual.BackgroundDisplay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The floating window that shows what the background display is doing while the user keeps their own screen
 * ("작업 중인 화면 보기" in the floating button's menu).
 *
 * It is a small window of the accessibility service's own (the same window type as the floating button), showing a
 * fresh picture of the background display every [FRAME_MS] taken with `screencap -d`. It can be dragged anywhere by
 * its title bar, resized with the corner handle or the − / + buttons, folded to a chip with — (tap the chip to get
 * it back) and closed with ×. With no background display up it says so and offers to turn it on, rather than
 * showing an empty frame.
 *
 * While the agent reads the screen the window steps out (no pixel, no touch) so it never lands in the agent's view,
 * and it is put above the run's touch blocker so it can still be used while a task works.
 */
class FloatingPreview(private val service: PhoneUseAccessibilityService) {

    private val wm = service.getSystemService(android.content.Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val owner = OverlayLifecycleOwner()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var window: ComposeView? = null
    private var params: WindowManager.LayoutParams? = null

    /** The window's frame; the content reads it, so a fold or a resize redraws it. */
    private var frame by mutableStateOf(PreviewWindowState(0, 0, 0, 0))

    /** The latest picture of the background display. */
    private var shot by mutableStateOf<Bitmap?>(null)

    /** Why there is no picture, shown in place of it. */
    private var notice by mutableStateOf<String?>(null)

    /** The second screen is not up: the empty state offers to turn it on. */
    private var off by mutableStateOf(false)

    /**
     * Why the second screen could not be turned on (the shell, wireless debugging), kept on screen until a try
     * works. The capture loop must not replace it with the plain "off" notice.
     */
    private var failure by mutableStateOf<String?>(null)

    /** The empty state's button is working: the screen is being turned on right now. */
    private var enabling = false

    /**
     * With no second screen up but a task running, the agent's own last picture of the screen stands in, and
     * [agentLine] says what step it is on. The user still sees the work moving instead of only "it is off".
     */
    private var agentShot by mutableStateOf<ImageBitmap?>(null)
    private var agentLine by mutableStateOf<String?>(null)

    private var busy = false
    private var capturing = false
    private var closed = false
    private var captureJob: Job? = null

    /** Whether the preview is on screen (folded counts: the chip is the preview too). */
    val isShowing: Boolean get() = window != null

    /** Shows the preview, or puts it away when it is already up. Main thread. */
    fun toggle() = onMain {
        if (window != null) hide() else show()
    }

    fun show() = onMain {
        if (window != null || closed) return@onMain
        if (capturing) return@onMain
        val area = area()
        val bounds = bounds(area)
        val width = minOf(dp(OPEN_W_DP), area.width() / 2).coerceAtLeast(dp(120))
        val placed = PreviewLogic.open(
            area.right - width - dp(MARGIN_DP),
            area.top + dp(TOP_DP),
            width,
            ASPECT,
            bounds,
            area.left,
            area.top,
            area.right,
            area.bottom,
        )
        frame = placed
        val p = WindowManager.LayoutParams(
            placed.width,
            placed.height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            x = placed.x
            y = placed.y
            title = "PhoneUse preview"
        }
        val view = composeView {
            PreviewContent(
                frame = frame,
                shot = shot,
                notice = notice,
                off = off,
                busy = busy,
                agentShot = agentShot,
                status = agentLine,
                onDrag = ::drag,
                onResize = ::resize,
                onZoom = ::zoom,
                onFold = ::fold,
                onUnfold = ::unfold,
                onClose = { hide() },
                onEnableBackground = ::enableBackground,
            )
        }
        owner.resume()
        try {
            wm.addView(view, p)
        } catch (e: RuntimeException) {
            Log.w(TAG, "preview window refused", e)
            return@onMain
        }
        window = view
        params = p
        if (busy) raise(view, p)
        startCapture()
    }

    /** Puts the preview away; safe to call twice. */
    fun hide() = onMain {
        captureJob?.cancel()
        captureJob = null
        window?.let { v -> runCatching { wm.removeView(v) } }
        window = null
        params = null
        shot = null
        notice = null
        agentShot = null
        agentLine = null
        owner.pause()
    }

    /**
     * The run started or stopped operating the phone. While the screen is being read the window takes no pixel and
     * no touch (the agent must not see it, nor press it); a running task's touch blocker goes below it, so the
     * preview still answers.
     */
    fun setAgentState(busy: Boolean, capturing: Boolean) = onMain {
        val wasBusy = this.busy
        this.busy = busy
        this.capturing = capturing
        val v = window ?: return@onMain
        v.alpha = if (capturing) 0f else 1f
        touchable(!capturing)
        if (busy && !wasBusy) raise(v, params)
    }

    /** Removes the window for good; the button that owns it is going away. */
    fun release() = onMain {
        closed = true
        hide()
        owner.destroy()
        scope.cancel()
    }

    private fun drag(dx: Float, dy: Float) {
        val p = params ?: return
        val area = area()
        val next = PreviewLogic.moved(frame, dx.roundToInt(), dy.roundToInt(), area.left, area.top, area.right, area.bottom)
        if (next.x == frame.x && next.y == frame.y) return
        frame = next
        p.x = next.x
        p.y = next.y
        update(p)
    }

    private fun resize(dx: Float, dy: Float) {
        val area = area()
        val size = PreviewLogic.dragResize(PreviewLogic.workingSize(frame), dx.roundToInt(), dy.roundToInt(), ASPECT, bounds(area))
        applySize(size, area)
    }

    private fun zoom(direction: Int) {
        val area = area()
        val step = (PreviewLogic.workingSize(frame).width * ZOOM_STEP).roundToInt().coerceAtLeast(dp(8))
        val size = PreviewLogic.zoom(PreviewLogic.workingSize(frame), step * direction, ASPECT, bounds(area))
        applySize(size, area)
    }

    private fun applySize(size: PreviewSize, area: Area) {
        val p = params ?: return
        if (size.width == frame.width && size.height == frame.height) return
        val next = PreviewLogic.resized(frame, size)
        val (x, y) = PreviewLogic.place(next.x, next.y, size.width, size.height, area.left, area.top, area.right, area.bottom)
        frame = next.copy(x = x, y = y)
        p.width = size.width
        p.height = size.height
        p.x = x
        p.y = y
        update(p)
    }

    private fun fold() {
        val p = params ?: return
        val area = area()
        if (frame.folded) return
        val next = PreviewLogic.fold(frame, dp(CHIP_W_DP), dp(CHIP_H_DP), area.left, area.top, area.right, area.bottom)
        frame = next
        p.width = next.width
        p.height = next.height
        p.x = next.x
        p.y = next.y
        update(p)
    }

    private fun unfold() {
        val p = params ?: return
        if (!frame.folded) return
        val area = area()
        val next = PreviewLogic.unfold(frame, ASPECT, bounds(area), area.left, area.top, area.right, area.bottom)
        frame = next
        p.width = next.width
        p.height = next.height
        p.x = next.x
        p.y = next.y
        update(p)
    }

    /** The empty state's button: brings the second screen up, where the work can run unseen. */
    private fun enableBackground() {
        if (enabling) return
        if (failure == null && notice == null && BackgroundDisplay.active.value) return
        enabling = true
        failure = null
        off = true
        notice = tr("Turning the second screen on…", "보조 화면을 켜는 중…")
        scope.launch {
            val result = BackgroundDisplay.enable(service)
            enabling = false
            if (result.isSuccess) {
                BackgroundDisplay.setPreferBackground(service, true)
                notice = null
                failure = null
                off = false
            } else {
                // The reason stays until the next try succeeds: the capture loop leaves a failure alone.
                val reason = result.exceptionOrNull()?.message ?: tr("Could not turn it on.", "켜지 못했어요.")
                failure = reason
                notice = reason
            }
        }
    }

    /** A picture of the background display, kept fresh while the window is up. */
    private fun startCapture() {
        captureJob?.cancel()
        captureJob = scope.launch {
            while (isActive) {
                if (window == null) break
                if (capturing || frame.folded) {
                    // Nothing to show (or the agent is reading the screen): no screencap while it happens.
                    delay(SLOW_MS)
                    continue
                }
                if (!BackgroundDisplay.active.value) {
                    off = true
                    shot = null
                    agentShot = null
                    agentLine = null
                    if (enabling) {
                        // A message of its own ("turning it on…") is being shown; leave it be.
                        delay(SLOW_MS)
                        continue
                    }
                    // A task still runs: the agent's own latest picture and step stand in, so the window shows
                    // the work moving instead of only saying the second screen is off. A failure keeps the screen
                    // for its reason, which is what the user needs to read.
                    if (busy && failure == null) {
                        val live = liveFrame()
                        agentShot = live.first
                        agentLine = live.second
                    }
                    // A failure keeps its reason (wireless debugging, shell access) until a try works.
                    notice = failure ?: tr(
                        "Background mode is off. Turn it on to watch the app running behind your screen.",
                        "백그라운드 화면이 꺼져 있어요. 켜면 뒤에서 돌아가는 앱 화면이 여기에 보여요.",
                    )
                    delay(if (busy) FRAME_MS else SLOW_MS)
                    continue
                }
                off = false
                failure = null
                agentShot = null
                agentLine = null
                val bytes = BackgroundDisplay.screenshot(service, PREVIEW_FILE).getOrNull()
                val decoded = bytes?.let {
                    withContext(Dispatchers.Default) {
                        runCatching {
                            BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inSampleSize = 2 })
                        }.getOrNull()
                    }
                }
                if (window == null) break
                if (decoded != null) {
                    shot = decoded
                    notice = null
                } else {
                    notice = tr("Waiting for a picture of the screen…", "화면 사진을 기다리는 중…")
                }
                delay(FRAME_MS)
            }
        }
    }

    /** The running agent's newest picture of the screen and the step it is on, for the no-second-screen case. */
    private fun liveFrame(): Pair<ImageBitmap?, String?> {
        val runner = AppGraph.runner
        val shots = runCatching { runner.liveShots.value }.getOrNull()
        val steps = runCatching { runner.liveSteps.value }.getOrNull()
        val newest = shots?.let { map -> map[map.keys.maxOrNull() ?: -1] }
        return newest to steps?.lastOrNull()?.text
    }

    private fun raise(v: View, p: WindowManager.LayoutParams?) {
        if (p == null) return
        // Added last among the service's windows, so it sits above the run's full-screen touch blocker.
        runCatching { wm.removeView(v) }
        runCatching { wm.addView(v, p) }.onFailure { Log.w(TAG, "preview raise failed", it) }
    }

    private fun touchable(yes: Boolean) {
        val p = params ?: return
        p.flags = if (yes) {
            p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        update(p)
    }

    private fun update(p: WindowManager.LayoutParams) {
        val v = window ?: return
        // The "windows changed" event this causes is ours, not the app's (see IdleWaiter.ownWindowsChanged).
        service.idleWaiter.ownWindowsChanged()
        runCatching { wm.updateViewLayout(v, p) }.onFailure { Log.w(TAG, "preview layout failed", it) }
    }

    private fun bounds(area: Area): PreviewBounds {
        val maxWidth = (area.width() - dp(MARGIN_DP)).coerceAtLeast(dp(96))
        val minWidth = minOf(dp(MIN_W_DP), maxWidth)
        return PreviewBounds(
            minWidth,
            PreviewLogic.heightFor(minWidth, ASPECT),
            maxWidth,
            PreviewLogic.heightFor(maxWidth, ASPECT),
        )
    }

    private fun composeView(content: @Composable () -> Unit): ComposeView = ComposeView(service).apply {
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        setViewTreeViewModelStoreOwner(owner)
        setContent {
            val mode by AppGraph.themeMode.collectAsState()
            PhoneUseTheme(isDark(mode ?: ThemeMode.SYSTEM)) { content() }
        }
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

    private fun dp(v: Int): Int = (v * service.resources.displayMetrics.density).roundToInt()

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private data class Area(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun width(): Int = (right - left).coerceAtLeast(1)
    }

    private companion object {
        const val TAG = "PhoneUse"

        /** The background display's shape (height / width): a portrait phone screen. */
        const val ASPECT = 2400f / 1080f

        const val OPEN_W_DP = 190
        const val MIN_W_DP = 104
        const val MARGIN_DP = 12
        const val TOP_DP = 96
        const val CHIP_W_DP = 128
        const val CHIP_H_DP = 36

        /** One press of − or + changes the width by this share of it. */
        const val ZOOM_STEP = 0.12f

        /** How often the picture is taken again (a screencap of the second screen is not free). */
        const val FRAME_MS = 700L

        /** The slower beat while folded or with no second screen. */
        const val SLOW_MS = 1_200L

        /** Its own file, so a picture taken for the agent is never read half written. */
        const val PREVIEW_FILE = "preview-display.png"
    }
}

/**
 * The window's content: the title bar that drags it and its − + — × buttons, the picture (or why there is none),
 * and the corner handle that resizes it. Folded, it is a small chip that brings the preview back.
 */
@Composable
private fun PreviewContent(
    frame: PreviewWindowState,
    shot: Bitmap?,
    notice: String?,
    off: Boolean,
    busy: Boolean,
    agentShot: ImageBitmap?,
    status: String?,
    onDrag: (Float, Float) -> Unit,
    onResize: (Float, Float) -> Unit,
    onZoom: (Int) -> Unit,
    onFold: () -> Unit,
    onUnfold: () -> Unit,
    onClose: () -> Unit,
    onEnableBackground: () -> Unit,
) {
    val c = pu
    val shape = RoundedCornerShape(if (frame.folded) 18.dp else 14.dp)
    if (frame.folded) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(2.dp)
                .shadow(6.dp, shape)
                .clip(shape)
                .background(c.surface)
                .border(1.dp, c.line, shape)
                .clickable(role = Role.Button, onClick = onUnfold)
                .padding(start = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PuIcons.Screen, contentDescription = null, tint = c.accent, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                tr("Screen", "작업 화면"),
                color = c.text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            if (busy) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(c.agentDot))
                Spacer(Modifier.width(6.dp))
            }
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = tr("Close", "닫기") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(PuIcons.Close, contentDescription = null, tint = c.textSub, modifier = Modifier.size(12.dp))
            }
        }
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(2.dp)
            .shadow(8.dp, shape)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        onDrag(drag.x, drag.y)
                    }
                }
                .padding(start = 8.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PuIcons.Screen, contentDescription = null, tint = c.accent, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(5.dp))
            Text(
                if (off) tr("Background screen", "백그라운드 화면") else tr("Working screen", "작업 화면"),
                color = c.text, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = tr("Drag to move", "끌어서 옮기기") },
            )
            HeadButton(tr("Smaller", "축소"), "−") { onZoom(-1) }
            HeadButton(tr("Bigger", "확대"), "+") { onZoom(1) }
            HeadButton(tr("Fold", "접기"), "—", onClick = onFold)
            HeadButton(tr("Close", "닫기"), icon = true, onClick = onClose)
        }
        Box(Modifier.fillMaxSize().background(c.sunken)) {
            // The picture itself is a grip too: the window can be pulled anywhere by its body, not only its bar.
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            onDrag(drag.x, drag.y)
                        }
                    },
            ) {
                // The second screen's own picture, or, with it off while a task runs, the agent's last one.
                val picture = shot?.asImageBitmap() ?: agentShot
                if (picture != null) {
                    Image(
                        picture,
                        contentDescription = tr("The working screen", "작업 중인 화면"),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    PreviewPlaceholder(notice, off, onEnableBackground)
                }
            }
            // What the running task is doing now, under the picture it is standing in for.
            if (status != null) {
                Text(
                    if (off) tr("Working · $status", "작업 중 · $status") else status,
                    color = c.text, fontSize = 9.5.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(c.surface.copy(alpha = 0.9f))
                        .padding(start = 6.dp, end = 24.dp, top = 2.dp, bottom = 2.dp),
                )
            }
            // The resize handle: the bottom-right corner, where a window is pulled to change its size.
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(22.dp)
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            onResize(drag.x, drag.y)
                        }
                    }
                    .semantics { contentDescription = tr("Resize", "크기 조절") },
                contentAlignment = Alignment.Center,
            ) {
                Text("◢", color = c.textSub.copy(alpha = 0.75f), fontSize = 11.sp)
            }
        }
    }
}

/** What stands in for the picture: why there is none, and, with no second screen up, the way to turn it on. */
@Composable
private fun PreviewPlaceholder(notice: String?, off: Boolean, onEnableBackground: () -> Unit) {
    val c = pu
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            notice ?: tr("Waiting for a picture of the screen…", "화면 사진을 기다리는 중…"),
            color = c.textSub, fontSize = 10.5.sp, textAlign = TextAlign.Center, maxLines = 5,
            overflow = TextOverflow.Ellipsis,
        )
        if (off) {
            Spacer(Modifier.size(8.dp))
            Text(
                tr("Turn background mode on", "백그라운드 켜기"),
                color = c.accentText, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.accentSoft)
                    .border(1.dp, c.accentBorder, RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onEnableBackground)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

/** One small round button of the preview's title bar: −, +, —, or × (as an icon). */
@Composable
private fun HeadButton(desc: String, label: String? = null, icon: Boolean = false, onClick: () -> Unit) {
    val c = pu
    Box(
        Modifier
            .size(22.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        if (icon) {
            Icon(PuIcons.Close, contentDescription = null, tint = c.textSub, modifier = Modifier.size(12.dp))
        } else {
            Text(label ?: "", color = c.textSub, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
