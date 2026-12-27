package com.phoneuse.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import com.phoneuse.agent.QuickSettle
import com.phoneuse.agent.AppInfo
import com.phoneuse.agent.DeviceController
import com.phoneuse.agent.GestureChain
import com.phoneuse.agent.GlobalAction
import com.phoneuse.agent.ScreenMark
import com.phoneuse.agent.SmoothScroll
import com.phoneuse.agent.ScrollUntil
import com.phoneuse.agent.TwoFingerGesture
import com.phoneuse.agent.ServiceUnavailableException
import com.phoneuse.app.AppGraph
import com.phoneuse.overlay.HandoffControls
import com.phoneuse.overlay.HandoffWindows
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.ScreenBusy
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.agent.SettleKind
import com.phoneuse.app.ControlSpeed
import com.phoneuse.i18n.tr
import android.os.SystemClock
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.asExecutor
import com.phoneuse.screen.Bounds
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.net.URISyntaxException

import kotlin.coroutines.resume

/**
 * @param service accepted for API symmetry only; the live instance is read from
 * [PhoneUseAccessibilityService.instance] on every call so a killed service surfaces as
 * [ServiceUnavailableException].
 */
class AccessibilityDeviceController(
    @Suppress("unused") service: PhoneUseAccessibilityService? = null,
) : DeviceController {

    @Volatile
    var overlay: OverlayHooks? = null

    /** The taps, smooth scrolls and field focus of this run, with the numbers they used (see [GestureChain]). */
    private val chain = GestureChain()

    override fun lastScroll(): SmoothScroll.Move? = chain.lastScroll()

    override fun gestureChain(): GestureChain = chain

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun service(): PhoneUseAccessibilityService =
        PhoneUseAccessibilityService.instance ?: throw ServiceUnavailableException()

    /**
     * v0.0.85 (Joyride ControlsWait): the service for a step. When the accessibility service is switched on but its
     * connection is momentarily down (the system reconnecting it), waits up to [ControlsWait.RECONNECT_MS] for it to
     * come back instead of failing the step; switched off means no wait at all.
     */
    private suspend fun awaitService(): PhoneUseAccessibilityService {
        PhoneUseAccessibilityService.instance?.takeIf { PhoneUseAccessibilityService.connected.value }?.let { return it }
        val enabled = runCatching {
            val ctx = AppGraph.appContext
            com.phoneuse.ui.settings.Permissions.accessibilityOn(ctx)
        }.getOrDefault(true)
        val wait = ControlsWait()
        wait.begin(android.os.SystemClock.uptimeMillis())
        while (true) {
            val s = PhoneUseAccessibilityService.instance
            val connected = s != null && PhoneUseAccessibilityService.connected.value
            when (wait.advance(android.os.SystemClock.uptimeMillis(), connected, enabled)) {
                ControlsWait.Result.READY -> if (s != null) return s
                ControlsWait.Result.WAIT -> kotlinx.coroutines.delay(ControlsWait.POLL_MS)
                ControlsWait.Result.ENABLE, ControlsWait.Result.TIMEOUT, ControlsWait.Result.IDLE ->
                    throw ServiceUnavailableException()
            }
        }
    }

    /** Whether the accessibility service is connected right now (v0.0.78, see DeviceController.deviceReady). */
    override fun deviceReady(): Boolean = PhoneUseAccessibilityService.connected.value

    private suspend fun <T> passThrough(x: Int, y: Int, block: suspend () -> T): T =
        passThrough(listOf(x to y), block)

    private suspend fun <T> passThrough(starts: List<Pair<Int, Int>>, block: suspend () -> T): T =
        overlay.let { o -> if (o != null) o.passThrough(starts, block) else block() }

    private fun displayBox(s: PhoneUseAccessibilityService): Bounds =
        displayBounds(s).let { Bounds(it.left, it.top, it.right, it.bottom) }

    private fun displayBounds(s: PhoneUseAccessibilityService): Rect =
        (s.getSystemService(Context.WINDOW_SERVICE) as WindowManager).currentWindowMetrics.bounds

    /**
     * A screen read: when it started and finished (uptime ms) and what it saw ([snap] may be truncated); its
     * hashes are computed when first needed.
     */
    private class Read(val startedAt: Long, val doneAt: Long, val snap: ScreenSnapshot) {
        /** The hash of the text the model is shown for it (what ToolExecutor and ScreenWatch compare). */
        val textHash: Int by lazy { TreeCompressor.compress(snap).text.hashCode() }
        val stability: Int by lazy { TreeCompressor.stabilityHash(snap) }
    }

    /** A tree read running in the background; callers wait for it only as long as they can. */
    private class InFlight(val startedAt: Long, val budget: ReadBudget, val result: Deferred<Read>)

    private val readScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val readLock = Any()
    private var inFlight: InFlight? = null

    /**
     * The newest complete read that started after [minStart], kept for the read the model gets next (see
     * [reusable]). Set when any read completes, also one nobody waits for any more. Taken by [snapshot].
     */
    @Volatile
    private var settledSample: Read? = null

    /** Reads that started before this (the start of the current settle) show the screen before the action. */
    @Volatile
    private var minStart = Long.MIN_VALUE

    /** How the last settle ended; null once the read after it was taken. */
    @Volatile
    private var lastSettled: Settled? = null

    /** The last few reads handed out by [snapshot], newest first: the screens the model was shown. */
    private val shown = ArrayDeque<Read>()

    /** Place the handoff using the last screen we already showed, without reading the app during private input. */
    internal fun lastShownControls(windows: HandoffWindows, width: Int, height: Int): HandoffControls {
        val screen = synchronized(shown) { shown.firstOrNull()?.snap } ?: return HandoffControls()
        return windows.controlsFrom(screen, width, height)
    }

    override suspend fun snapshot(): ScreenSnapshot {
        val s = awaitService()
        val kept = settledSample
        settledSample = null
        val lastEvent = s.idleWaiter.lastEventAt
        // Right after a settle that gave up or saw no change, a read the settle started is as good as a new one.
        val notBefore = if (gaveUp()) minStart else lastEvent
        val read = if (kept != null && reusable(kept, lastEvent)) kept else read(s, notBefore = notBefore, whole = true)
        // The settle's verdict covers only the read right after it.
        lastSettled = null
        synchronized(shown) {
            shown.addFirst(read)
            while (shown.size > SHOWN_KEPT) shown.removeLast()
        }
        return read.snap
    }

    /**
     * Whether [kept] can stand in for a fresh read: complete, just finished, and nothing counted changed since it
     * started. Right after a settle that gave up (CAP, ANIMATED) or saw no change, events during the read do not
     * matter: a newer read would be no more settled, and costs as much again on a busy app.
     */
    private fun reusable(kept: Read, lastEventAt: Long): Boolean {
        if (kept.snap.truncated) return false
        if (SystemClock.uptimeMillis() - kept.doneAt > SAMPLE_REUSE_MS) return false
        if (lastEventAt < kept.startedAt) return true
        return kept.startedAt >= minStart && gaveUp()
    }

    /** The last settle ended without the screen holding still (CAP, ANIMATED) or saw nothing change. */
    private fun gaveUp(): Boolean = lastSettled.let { it == Settled.CAP || it == Settled.ANIMATED || it == Settled.NO_CHANGE }

    /** The structural hash of a screen the model was shown with text hash [textHash], if it is still known. */
    private fun shownStability(textHash: Int): Int? =
        synchronized(shown) { shown.firstOrNull { it.textHash == textHash } }?.stability

    /**
     * A tree read, waited for until [deadline] (uptime ms); a truncated empty read when it did not finish by
     * then. Reads run one at a time in the background: one already running that started at or after
     * [notBefore] is joined (its own deadline extended), an older one is stopped. A read nobody waits for any
     * more still finishes and is kept (see [settledSample]): each binder call into a busy app (a video starting)
     * can take a second, so a read is never thrown away half done to start over. With [whole] the caller waits
     * for the read to end however late (it stops descending at the deadline, so it ends after at most one more
     * binder call) and gets what it saw, truncated or not.
     */
    private suspend fun read(
        s: PhoneUseAccessibilityService,
        deadline: Long = SystemClock.uptimeMillis() + READ_BUDGET_MS,
        notBefore: Long = Long.MIN_VALUE,
        whole: Boolean = false,
    ): Read {
        val f = synchronized(readLock) {
            val cur = inFlight
            if (cur != null && cur.result.isActive && cur.startedAt >= notBefore) {
                cur
            } else {
                if (cur != null && cur.result.isActive) cur.budget.stop()
                startRead(s).also { inFlight = it }
            }
        }
        f.budget.extendTo(deadline)
        if (whole) return f.result.await()
        val wait = deadline - SystemClock.uptimeMillis()
        val done = if (wait > 0) withTimeoutOrNull(wait) { f.result.await() } else null
        if (done != null) return done
        val now = SystemClock.uptimeMillis()
        return Read(now, now, ScreenSnapshot(null, 0, 0, emptyList(), truncated = true))
    }

    private fun startRead(s: PhoneUseAccessibilityService): InFlight {
        val start = SystemClock.uptimeMillis()
        val budget = ReadBudget(start + READ_BUDGET_MS)
        val result = readScope.async {
            val bounds = displayBounds(s)
            val snap = AccessibilityTreeReader(s).snapshot(
                bounds.width(), bounds.height(), s.resources.displayMetrics.density, budget,
            )
            val r = Read(start, SystemClock.uptimeMillis(), snap)
            if (!snap.truncated && start >= minStart) {
                val prev = settledSample
                if (prev == null || prev.startedAt <= start) settledSample = r
            }
            r
        }
        return InFlight(start, budget, result)
    }

    override suspend fun screenshot(): ByteArray? {
        // v0.0.81: the task's real-time screen stream already has the newest picture: send it unchanged.
        TaskScreenStream.latest()?.let { return it }
        return markedScreenshot(emptyList())
    }

    /**
     * A live call's frame (v0.0.68): the same capture as a screenshot, scaled to [maxWidth] and compressed at
     * [quality] — light enough to go up the call's socket once a second. The overlay is hidden for it exactly as it
     * is for a step's picture, so the dock never appears inside what the model is looking at.
     */
    override suspend fun liveFrame(maxWidth: Int, quality: Int): ByteArray? = rawFrame(maxWidth, quality)

    /**
     * One picture straight from the phone, without the task stream's cache (v0.0.81): Android 14+ window capture
     * first, then the continuous MediaProjection mirror, then the accessibility whole-screen screenshot. Also the
     * capture [TaskScreenStream] runs in the background for a plain task.
     */
    internal suspend fun rawFrame(maxWidth: Int, quality: Int): ByteArray? {
        val s = awaitService()
        val maxEdge = maxWidth.coerceIn(160, 2400)
        // v0.0.80, Skydive's flicker-free route: on Android 14+ the app's own window is photographed, so our
        // click-through ink and the dock are not in the picture and nothing has to be hidden for it.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            WindowCapture.captureJpeg(s, maxEdge, quality)?.let { return it }
        }
        // v0.0.80: the continuous MediaProjection mirror, when the background screen projection is attached. The
        // newest mirrored frame is already in memory, so a live picture costs an encode instead of a full screenshot.
        if (VirtualDisplaySupport.isActive()) {
            val jpeg = VirtualDisplaySupport.latestJpeg(
                maxEdge = maxEdge,
                quality = quality,
                context = s,
            )
            if (jpeg != null) {
                val o = overlay
                // The projection photographs the whole display: the ink layer is hidden only when something is drawn
                // (an idle layer has no window and nothing blinks).
                return s.withoutGuideMarks {
                    com.phoneuse.overlay.OverlayInk.hiddenForCapture {
                        com.phoneuse.overlay.PillHud.hiddenForCapture {
                            if (o != null) o.hiddenForCapture { jpeg } else jpeg
                        }
                    }
                }
            }
        }
        val bitmap = (capture(copyPixels = true) as? ShotResult.Ok)?.bitmap ?: return null
        // v0.0.81: longest side at most maxEdge (Skydive's 1280 px default), keeping the aspect ratio.
        return withContext(Dispatchers.Default) {
            val longest = maxOf(bitmap.width, bitmap.height)
            val scaled = if (longest > maxEdge) {
                val f = maxEdge.toFloat() / longest
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * f).toInt().coerceAtLeast(1),
                    (bitmap.height * f).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                bitmap
            }
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(20, 90), out)
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
            out.toByteArray()
        }
    }

    override fun windowCaptureReady(): Boolean = runCatching {
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE && service().isConnectionLive()
    }.getOrDefault(false)

    override fun lastScreenEventAt(): Long = runCatching { service().idleWaiter.lastEventAt }.getOrDefault(0L)

    override fun activePackageName(): String? = runCatching {
        service().rootInActiveWindow?.packageName?.toString()
    }.getOrNull()

    override fun displaySize(): Pair<Int, Int>? = runCatching {
        val r = displayBounds(service())
        r.width() to r.height()
    }.getOrNull()

    override suspend fun griddedScreenshot(): ByteArray? = shot(grid = true)

    override suspend fun canCaptureScreen(): Boolean {
        // v0.0.81: while the stream runs, its last capture already says whether the screen can be photographed —
        // no binder probe on every step.
        if (TaskScreenStream.isRunning()) {
            TaskScreenStream.lastBlocked()?.let { return !it }
        }
        return capture(copyPixels = false) == ShotResult.Allowed
    }

    override suspend fun markedScreenshot(marks: List<ScreenMark>): ByteArray? {
        // v0.0.81, the owner: "화면보고 실시간으로 움직이는 스카이다이브처럼". The background stream keeps the
        // newest frame (1280 px / quality 70); a step marks that cached frame and sends it at once instead of
        // photographing the whole screen again with the overlays hidden.
        if (marks.isEmpty()) TaskScreenStream.latest()?.let { return it }
        TaskScreenStream.latest()?.let { cached -> markCached(cached, marks)?.let { return it } }
        if (TaskScreenStream.isRunning()) {
            val asked = android.os.SystemClock.uptimeMillis()
            TaskScreenStream.requestNow()
            val fresh = TaskScreenStream.awaitFresh(asked, STREAM_WAIT_MS)
            if (fresh != null) {
                if (marks.isEmpty()) return fresh
                markCached(fresh, marks)?.let { return it }
            }
        }
        val bitmap = (capture(copyPixels = true) as? ShotResult.Ok)?.bitmap ?: return null
        // v0.0.77: the scale, the marking and the JPEG encode are CPU work — off the caller's thread (Dispatchers.Default)
        // so a step's tree read and the next action never wait behind them, and a smaller encode (1152 px, quality 62)
        // that still keeps Korean labels readable while sending fewer kilobytes up the wire on every step.
        return withContext(Dispatchers.Default) {
            val longest = maxOf(bitmap.width, bitmap.height)
            val scaled = if (longest > MAX_EDGE) {
                val f = MAX_EDGE.toFloat() / longest
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * f).toInt().coerceAtLeast(1),
                    (bitmap.height * f).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                bitmap
            }
            if (marks.isNotEmpty()) MarkPainter.paint(scaled, marks, scaled.width.toFloat() / bitmap.width)
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
            out.toByteArray()
        }
    }

    /** Marks a cached stream frame (already at most 1280 px on its long side) and encodes it as the step's picture. */
    private suspend fun markCached(jpeg: ByteArray, marks: List<ScreenMark>): ByteArray? = withContext(Dispatchers.Default) {
        val bitmap = runCatching { android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }.getOrNull()
            ?: return@withContext null
        try {
            if (marks.isNotEmpty()) {
                val displayWidth = TaskScreenStream.latestDisplaySize()?.first?.takeIf { it > 0 } ?: bitmap.width
                MarkPainter.paint(bitmap, marks, bitmap.width.toFloat() / displayWidth)
            }
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    /** The same shot with the pixel grid drawn on it (see [GridPainter]). */
    private suspend fun shot(grid: Boolean): ByteArray? {
        if (grid) {
            TaskScreenStream.latest()?.let { cached -> gridCached(cached)?.let { return it } }
            if (TaskScreenStream.isRunning()) {
                val asked = android.os.SystemClock.uptimeMillis()
                TaskScreenStream.requestNow()
                TaskScreenStream.awaitFresh(asked, STREAM_WAIT_MS)?.let { fresh -> gridCached(fresh)?.let { return it } }
            }
        }
        val bitmap = (capture(copyPixels = true) as? ShotResult.Ok)?.bitmap ?: return null
        return withContext(Dispatchers.Default) {
            val longest = maxOf(bitmap.width, bitmap.height)
            val scaled = if (longest > MAX_EDGE) {
                val f = MAX_EDGE.toFloat() / longest
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * f).toInt().coerceAtLeast(1),
                    (bitmap.height * f).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                bitmap
            }
            if (grid) GridPainter.paint(scaled, scaled.width.toFloat() / bitmap.width)
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
            out.toByteArray()
        }
    }

    private suspend fun gridCached(jpeg: ByteArray): ByteArray? = withContext(Dispatchers.Default) {
        val bitmap = runCatching { android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }.getOrNull()
            ?: return@withContext null
        try {
            val displayWidth = TaskScreenStream.latestDisplaySize()?.first?.takeIf { it > 0 } ?: bitmap.width
            GridPainter.paint(bitmap, bitmap.width.toFloat() / displayWidth)
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    /** Click-through target marks for a plain task's action: where it is about to press or just pressed (v0.0.81). */
    private fun announceTarget(items: List<com.phoneuse.overlay.GuideItem>) {
        val svc = PhoneUseAccessibilityService.instance ?: return
        runCatching { svc.showGuide(items, replace = false) }
    }

    private sealed interface ShotResult {
        class Ok(val bitmap: Bitmap) : ShotResult
        data object Allowed : ShotResult
        class Error(val code: Int) : ShotResult
    }

    private suspend fun capture(copyPixels: Boolean): ShotResult {
        val s = awaitService()
        val run: suspend () -> ShotResult = {
            val first = takeScreenshotOnce(s, copyPixels)
            if (first is ShotResult.Error && first.code == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                delay(350)
                takeScreenshotOnce(s, copyPixels)
            } else first
        }
        // A capture that keeps no pixels ("may this screen be photographed at all", checked once per read) cannot be
        // polluted by the overlay and has nothing to hide from: hiding the dock and the glow for it meant two window
        // relayouts, two frame waits and a 32 ms delay on every single step, and the dock blinking while it worked.
        if (!copyPixels) return run()
        val o = overlay
        // The guide marks are this same app's own drawing over the screen (v0.0.75): a box or a label from the step
        // before must not come back inside the picture the model reads, or it looks like part of the app.
        return s.withoutGuideMarks {
            com.phoneuse.overlay.OverlayInk.hiddenForCapture {
                com.phoneuse.overlay.PillHud.hiddenForCapture {
                    if (o != null) o.hiddenForCapture(run) else run()
                }
            }
        }
    }

    /** The GPU readback and copy run off the main thread, so the overlay and event delivery do not stall. */
    private suspend fun takeScreenshotOnce(s: PhoneUseAccessibilityService, copyPixels: Boolean): ShotResult =
        withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) { takeScreenshotUnbounded(s, copyPixels) } ?: ShotResult.Error(-2)

    private suspend fun takeScreenshotUnbounded(s: PhoneUseAccessibilityService, copyPixels: Boolean): ShotResult =
        suspendCancellableCoroutine { cont ->
            s.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                SHOT_EXECUTOR,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        val buffer = screenshot.hardwareBuffer
                        if (!copyPixels) {
                            buffer.close()
                            if (cont.isActive) cont.resume(ShotResult.Allowed)
                            return
                        }
                        val r: ShotResult = try {
                            val hw = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                            val copy = hw?.copy(Bitmap.Config.ARGB_8888, true)
                            hw?.recycle()
                            if (copy != null) ShotResult.Ok(copy) else ShotResult.Error(-1)
                        } catch (_: Throwable) {
                            ShotResult.Error(-1)
                        } finally {
                            buffer.close()
                        }
                        if (cont.isActive) cont.resume(r) else (r as? ShotResult.Ok)?.bitmap?.recycle()
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(ShotResult.Error(errorCode))
                    }
                },
            )
        }

    override suspend fun tap(x: Int, y: Int): Boolean {
        // v0.0.81: the target on the click-through layer just before the press, and the ring after it.
        announceTarget(
            listOf(
                com.phoneuse.overlay.GuideItem.circle(
                    Bounds(x - 36, y - 36, x + 36, y + 36), tr("tap", "탭"), ttlMs = TARGET_TTL_MS,
                ),
                com.phoneuse.overlay.GuideItem.ripple(x, y),
            ),
        )
        overlay?.showTouch(x, y)
        chain.tap(x, y)
        val ok = passThrough(x, y) { dispatch(point(x, y, TAP_MS), TAP_MS) }
        TaskScreenStream.requestNow()
        return ok
    }

    override suspend fun longPress(x: Int, y: Int): Boolean {
        announceTarget(
            listOf(
                com.phoneuse.overlay.GuideItem.circle(
                    Bounds(x - 36, y - 36, x + 36, y + 36), tr("long press", "길게 누름"), ttlMs = TARGET_TTL_MS,
                ),
                com.phoneuse.overlay.GuideItem.ripple(x, y),
            ),
        )
        overlay?.showTouch(x, y, long = true)
        chain.tap(x, y, long = true)
        val ok = passThrough(x, y) { dispatch(point(x, y, LONG_PRESS_MS), LONG_PRESS_MS) }
        TaskScreenStream.requestNow()
        return ok
    }

    /**
     * Brings [node] into the middle of the screen with smooth swipes (50%-60% of the screen, 260-360 ms each) and
     * says whether it is there now. Nothing jumps: the model sees the list move, and a form's earlier choice stays
     * where it was.
     */
    override suspend fun reveal(node: UiNode): Boolean {
        val s = awaitService()
        val display = displayBox(s)
        repeat(SmoothScroll.MAX_REVEAL_SWIPES) {
            val live = AccessibilityTreeReader(s).resolve(node) ?: return false
            val stroke = SmoothScroll.revealStroke(boundsOf(live), display) ?: return true
            if (!swipe(stroke.x1, stroke.y1, stroke.x2, stroke.y2, stroke.ms)) return false
            chain.scroll(SmoothScroll.Move(stroke.direction, stroke.fraction, stroke.ms))
        }
        val live = AccessibilityTreeReader(s).resolve(node) ?: return false
        return SmoothScroll.isInside(SmoothScroll.safeArea(display), boundsOf(live))
    }

    /** A live node's bounds on the display. */
    private fun boundsOf(n: AccessibilityNodeInfo): Bounds {
        val r = Rect()
        n.getBoundsInScreen(r)
        return Bounds(r.left, r.top, r.right, r.bottom)
    }

    override suspend fun click(node: UiNode, long: Boolean): Boolean {
        val s = awaitService()
        // The click this sends makes the app report TYPE_VIEW_CLICKED: that event is the agent's own, and without this
        // mark it looked like a hand on the phone, which held the run at its next step for the whole touch grace
        // (1.8 s) after every tap the agent made.
        overlay?.markAgentAction()
        // An element below the fold is scrolled to smoothly before it is clicked, never tapped at a guessed point.
        if (!SmoothScroll.isInside(SmoothScroll.safeArea(displayBox(s)), node.bounds) && !reveal(node)) return false
        val live = AccessibilityTreeReader(s).resolve(node) ?: return false
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var cur: AccessibilityNodeInfo? = live
        for (depth in 0..CLICK_PARENT_DEPTH) {
            val n = cur ?: return false
            if (n.isEnabled && (if (long) n.isLongClickable else n.isClickable)) {
                if (!n.isVisibleToUser) return false
                val label = node.text ?: node.contentDescription
                val verb = tr(if (long) "long press" else "tap", if (long) "길게 누름" else "탭")
                overlay?.showAction(node.bounds, label, verb)
                overlay?.showTouch(node.bounds.centerX, node.bounds.centerY, long = long)
                val tb = node.uncovered ?: node.bounds
                announceTarget(
                    listOf(
                        com.phoneuse.overlay.GuideItem.box(
                            tb, listOfNotNull(verb, label?.take(24)).joinToString(" "), ttlMs = TARGET_TTL_MS,
                        ),
                        com.phoneuse.overlay.GuideItem.ripple(tb.centerX, tb.centerY),
                    ),
                )
                chain.tap(node.bounds.centerX, node.bounds.centerY, long)
                val ok = n.performAction(action)
                TaskScreenStream.requestNow()
                return ok
            }
            cur = n.parent
        }
        return false
    }

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean {
        val g = keepOffEdges(awaitService(), EdgeGuard.Stroke(x1, y1, x2, y2))
        announceTarget(
            listOf(
                com.phoneuse.overlay.GuideItem.arrow(g.x1, g.y1, g.x2, g.y2, tr("swipe", "밀기"), ttlMs = TARGET_TTL_MS),
            ),
        )
        overlay?.showTouch(g.x1, g.y1, g.x2, g.y2)
        // Its fling keeps reporting scroll events after the gesture returns: they are the agent's, not the user's.
        overlay?.markAgentScroll()
        val ok = passThrough(g.x1, g.y1) { dispatch(line(g.x1, g.y1, g.x2, g.y2, durationMs), durationMs) }
        TaskScreenStream.requestNow()
        return ok
    }

    /**
     * A press held in place, then the same finger carried to the end point: what a list reorder, a slider handle or a
     * dragged icon waits for. Built as two strokes, because a single stroke moves from the first millisecond and an
     * app that needs a long press never starts the drag.
     */
    override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean {
        val moveMs = durationMs.coerceIn(MIN_GESTURE_MS, MAX_GESTURE_MS)
        val press = Path().apply { moveTo(x1.toFloat(), y1.toFloat()) }
        val move = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val held = try {
            GestureDescription.StrokeDescription(press, 0, DRAG_HOLD_MS)
                .continueStroke(move, 0, moveMs, false)
        } catch (e: Exception) {
            return false
        }
        val gesture = GestureDescription.Builder().addStroke(held).build()
        announceTarget(
            listOf(
                com.phoneuse.overlay.GuideItem.arrow(x1, y1, x2, y2, tr("drag", "끌기"), ttlMs = TARGET_TTL_MS),
            ),
        )
        overlay?.showTouch(x1, y1, x2, y2)
        val ok = passThrough(x1, y1) { dispatch(gesture, DRAG_HOLD_MS + moveMs) }
        TaskScreenStream.requestNow()
        return ok
    }

    override suspend fun pinch(x: Int, y: Int, zoomIn: Boolean, durationMs: Long): Boolean {
        val e = edges(awaitService())
        val (a, b) = EdgeGuard.pinch(x, y, zoomIn, e.width, e.height, e.side, e.top, e.bottom)
        overlay?.showTouch(a.x1, a.y1, a.x2, a.y2)
        overlay?.showTouch(b.x1, b.y1, b.x2, b.y2)
        return dispatchPair(path(a), path(b), listOf(a.x1 to a.y1, b.x1 to b.y1), durationMs)
    }

    /**
     * Guide marks on the screen without a touch (v0.0.73). The window belongs to the accessibility service, not to a
     * run, so it can be used from a call or a chat answer too; the marks take themselves down.
     */
    override suspend fun guide(items: List<com.phoneuse.overlay.GuideItem>, replace: Boolean): Boolean {
        // v0.0.80: the accessibility layer first (no extra grant); while the service is off or its window is refused,
        // the SYSTEM_ALERT_WINDOW layer of OverlayInk draws the same marks, still taking no touch.
        val s = PhoneUseAccessibilityService.instance
        if (s != null) {
            val ok = runCatching { withContext(Dispatchers.Main.immediate) { s.showGuide(items, replace) } }.getOrDefault(false)
            if (ok) return true
        }
        return com.phoneuse.overlay.OverlayInk.show(items, replace)
    }

    override fun clearGuide() {
        runCatching { PhoneUseAccessibilityService.instance?.clearGuide() }
        com.phoneuse.overlay.OverlayInk.clear()
    }

    override fun planRotate(x: Int, y: Int, degrees: Int, spreadPx: Int?) = edges(service()).rotate(x, y, degrees, spreadPx)

    override fun planTwoFingerSwipe(x1: Int, y1: Int, x2: Int, y2: Int) = edges(service()).twoFingerSwipe(x1, y1, x2, y2)

    override suspend fun executeTwoFinger(plan: TwoFingerGesture, durationMs: Long): Boolean {
        // Refuse a plan if the display changed during confirmation and would now move either contact.
        val paths = when (plan) {
            is TwoFingerGesture.Rotation -> {
                if (planRotate(plan.cx, plan.cy, plan.degrees, 2 * plan.radius) != plan) return false
                fun arc(startAngle: Float) = Path().apply {
                    addArc(
                        (plan.cx - plan.radius).toFloat(), (plan.cy - plan.radius).toFloat(),
                        (plan.cx + plan.radius).toFloat(), (plan.cy + plan.radius).toFloat(),
                        startAngle, plan.degrees.toFloat(),
                    )
                }
                arc(180f) to arc(0f)
            }
            is TwoFingerGesture.Swipe -> {
                if (planTwoFingerSwipe(plan.x1, plan.y1, plan.x2, plan.y2) != plan) return false
                fun track(offset: Int) = path(EdgeGuard.Stroke(plan.x1 + offset, plan.y1, plan.x2 + offset, plan.y2))
                track(-plan.halfSpacing) to track(plan.halfSpacing)
            }
        }
        for ((x, y) in plan.starts) overlay?.showTouch(x, y)
        return dispatchPair(paths.first, paths.second, plan.starts, durationMs)
    }

    private suspend fun dispatchPair(first: Path, second: Path, starts: List<Pair<Int, Int>>, durationMs: Long): Boolean {
        val ms = durationMs.coerceIn(MIN_GESTURE_MS, MAX_GESTURE_MS)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(first, 0, ms))
            .addStroke(GestureDescription.StrokeDescription(second, 0, ms))
            .build()
        return passThrough(starts) { dispatch(gesture, ms) }
    }

    /** The screen and its system gesture strips, at least [EDGE_SIDE_DP] / [EDGE_TOP_DP] / [EDGE_BOTTOM_DP] wide. */
    private fun edges(s: PhoneUseAccessibilityService): EdgeGuard.Edges {
        val metrics = (s.getSystemService(Context.WINDOW_SERVICE) as WindowManager).currentWindowMetrics
        val gestures = metrics.windowInsets.getInsets(WindowInsets.Type.systemGestures())
        val density = s.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        return EdgeGuard.Edges(
            metrics.bounds.width(),
            metrics.bounds.height(),
            side = maxOf(gestures.left, gestures.right, dp(EDGE_SIDE_DP)),
            top = maxOf(gestures.top, dp(EDGE_TOP_DP)),
            bottom = maxOf(gestures.bottom, dp(EDGE_BOTTOM_DP)),
        )
    }

    private fun keepOffEdges(s: PhoneUseAccessibilityService, stroke: EdgeGuard.Stroke): EdgeGuard.Stroke {
        val e = edges(s)
        return EdgeGuard.keepOff(stroke, e.width, e.height, e.side, e.top, e.bottom)
    }

    private fun path(s: EdgeGuard.Stroke) = Path().apply {
        moveTo(s.x1.toFloat(), s.y1.toFloat())
        lineTo(s.x2.toFloat(), s.y2.toFloat())
    }

    private fun point(x: Int, y: Int, ms: Long): GestureDescription {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms.coerceIn(MIN_GESTURE_MS, MAX_GESTURE_MS)))
            .build()
    }

    /**
     * A moving swipe is always drawn as an ease-out curve and a short settle hold, never as one straight stroke: the
     * old under-180 ms branch made every flick (110-150 ms at v0.0.70) a single linear move, which a list reads as a
     * jump. Only a stroke with no travel at all (a tap's point) or one shorter than [EASE_MIN_MS] stays straight.
     */
    private fun line(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long): GestureDescription {
        val totalMs = ms.coerceIn(MIN_GESTURE_MS, MAX_GESTURE_MS)
        if ((x1 == x2 && y1 == y2) || totalMs < EASE_MIN_MS) {
            val path = Path().apply {
                moveTo(x1.toFloat(), y1.toFloat())
                lineTo(x2.toFloat(), y2.toFloat())
            }
            return GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, totalMs))
                .build()
        }
        // Smooth ease-out: the finger covers half the distance in the first two fifths of the time and then settles,
        // so the list glides to a stop instead of jumping, and VelocityTracker never reads a hard stop as a fling.
        val settleMs = (totalMs * 0.12).toLong().coerceIn(40L, 110L)
        val moveMs = totalMs - settleMs
        val firstMs = (moveMs * 0.42).toLong().coerceAtLeast(1L)
        val secondMs = (moveMs * 0.33).toLong().coerceAtLeast(1L)
        val thirdMs = (moveMs - firstMs - secondMs).coerceAtLeast(1L)
        fun at(share: Float) = (x1 + (x2 - x1) * share).toFloat() to (y1 + (y2 - y1) * share).toFloat()
        val (q1x, q1y) = at(0.55f)
        val (q2x, q2y) = at(0.82f)

        val p1 = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(q1x, q1y)
        }
        val p2 = Path().apply {
            moveTo(q1x, q1y)
            lineTo(q2x, q2y)
        }
        val p3 = Path().apply {
            moveTo(q2x, q2y)
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val p4 = Path().apply {
            moveTo(x2.toFloat(), y2.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val s1 = GestureDescription.StrokeDescription(p1, 0, firstMs, true)
        val s2 = s1.continueStroke(p2, firstMs, secondMs, true)
        val s3 = s2.continueStroke(p3, firstMs + secondMs, thirdMs, true)
        val s4 = s3.continueStroke(p4, firstMs + secondMs + thirdMs, settleMs, false)
        return GestureDescription.Builder().addStroke(s4).build()
    }

    /**
     * Dispatches [gesture] ([ms] long) and waits for its result, at most [ms] + [GESTURE_SLACK_MS]: a callback
     * that never comes (service disconnected, screen turned off) counts as failure instead of hanging the run
     * with the blocker letting touches through.
     */
    private suspend fun dispatch(gesture: GestureDescription, ms: Long): Boolean {
        val s = awaitService()
        val limit = ms.coerceIn(MIN_GESTURE_MS, MAX_GESTURE_MS) + GESTURE_SLACK_MS
        return withTimeoutOrNull(limit) { dispatchUnbounded(s, gesture) } ?: false
    }

    private suspend fun dispatchUnbounded(s: PhoneUseAccessibilityService, gesture: GestureDescription): Boolean {
        return suspendCancellableCoroutine { cont ->
            val accepted = s.dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                mainHandler,
            )
            if (!accepted && cont.isActive) cont.resume(false)
        }
    }

    override suspend fun setText(node: UiNode, text: String): Boolean {
        val s = awaitService()
        // Its text-changed event is the agent's own, not a finger on the screen (see OverlayManager.onUserInteraction).
        overlay?.markAgentAction()
        // A field below the fold is brought up smoothly first; typing into an off-screen field lands nowhere.
        if (!SmoothScroll.isInside(SmoothScroll.safeArea(displayBox(s)), node.bounds) && !reveal(node)) return false
        val reader = AccessibilityTreeReader(s)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val fieldLabel = (node.text ?: node.hint ?: node.contentDescription).orEmpty().take(20)
        overlay?.showAction(node.bounds, node.text ?: node.hint ?: node.contentDescription, tr("type", "입력"))
        announceTarget(
            listOf(
                com.phoneuse.overlay.GuideItem.box(
                    node.uncovered ?: node.bounds,
                    tr("Type", "입력") + (if (fieldLabel.isNotEmpty()) ": $fieldLabel" else ""),
                    ttlMs = TARGET_TTL_MS,
                ),
            ),
        )
        chain.focus(node.bounds.centerX, node.bounds.centerY)
        val live = reader.resolve(node)
        if (live != null && live.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            TaskScreenStream.requestNow()
            return true
        }
        // Fallback: tap the field and type into whatever took input focus, if it is safe to.
        val d = displayBounds(s)
        val b = node.bounds.clippedTo(d.width(), d.height())
        if (!tap(b.centerX, b.centerY)) return false
        // Focus lands with the tap on a warmed-up IME; the long fallback wait only slowed every keystroke.
        delay(120)
        val focused = s.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val ownWindow = focused.packageName?.toString() == AccessibilityTreeReader.OWN_PACKAGE
        // v0.0.69: a password, PIN or card field takes a typed value like any other field (see ToolExecutor's
        // type_text); only our own window and a field that takes no text are refused.
        if (!focused.isEditable || ownWindow) return false
        // Only the field that was tapped: a missed tap leaves focus where it was, and that field's text must not
        // be replaced.
        val fr = Rect()
        focused.getBoundsInScreen(fr)
        if (!Bounds(fr.left, fr.top, fr.right, fr.bottom).intersects(node.bounds)) return false
        val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        TaskScreenStream.requestNow()
        return ok
    }

    override suspend fun imeEnter(node: UiNode): Boolean {
        overlay?.markAgentAction()
        val live = AccessibilityTreeReader(awaitService()).resolve(node) ?: return false
        val ok = live.performAction(AccessibilityAction.ACTION_IME_ENTER.id)
        TaskScreenStream.requestNow()
        return ok
    }

    override suspend fun scroll(node: UiNode?, direction: String): Boolean {
        val s = awaitService()
        if (direction !in DIRECTIONS) return false
        // A scroll it does itself (a gesture or the accessibility action below) is not the user scrolling.
        overlay?.markAgentAction()
        val display = displayBounds(s)
        run {
            val cx = display.centerX()
            val cy = display.centerY()
            val fwd = when (direction) {
                "down" -> listOf(cx, cy + 220, cx, cy - 220)
                "up" -> listOf(cx, cy - 220, cx, cy + 220)
                "right" -> listOf(cx + 220, cy, cx - 220, cy)
                else -> listOf(cx - 220, cy, cx + 220, cy)
            }
            announceTarget(
                listOf(
                    com.phoneuse.overlay.GuideItem.arrow(
                        fwd[0], fwd[1], fwd[2], fwd[3], tr("scroll $direction", "스크롤"), ttlMs = TARGET_TTL_MS,
                    ),
                ),
            )
        }
        // Settings "빠른 스크롤" (v0.0.55): a list that can move itself crosses a screen in one step, which is the
        // fastest a scroll can be. The swipe stays for views that refuse the action (they swallow touches or draw
        // their own scrolling), and for the setting turned off.
        if (com.phoneuse.app.FastScroll.on && scrollByAction(node, direction, s)) {
            chain.scroll(SmoothScroll.Move(direction, 1f, 0L))
            TaskScreenStream.requestNow()
            return true
        }
        // Like a finger: 50%-60% of the box per swipe, ease-out over 260-360 ms, so the list moves a long way in
        // one breath and a form's earlier choice stays put. (The controller draws it as three stroke segments and a
        // settle hold; see line().)
        val stroke = SmoothScroll.stroke(scrollBox(node, display, s), direction)
        if (swipe(stroke.x1, stroke.y1, stroke.x2, stroke.y2, stroke.ms)) {
            chain.scroll(SmoothScroll.Move(stroke.direction, stroke.fraction, stroke.ms))
            return true
        }
        // A view that will not take a gesture (it swallows touches): the accessibility action, as before.
        if (scrollByAction(node, direction, s)) {
            TaskScreenStream.requestNow()
            return true
        }
        val m = display
        return swipeInside(0, 0, m.width(), m.height(), direction)
    }

    /**
     * The screen-at-a-time scroll, through the accessibility action when the view offers it: the named element's
     * closest scrollable ancestor, else (v0.0.70) the largest visible scrollable view in the active window's tree.
     * False when nothing took it.
     *
     * The tree search replaces the old `rootInActiveWindow` hand-off: with no node the root was passed to
     * [closestScrollable], which only climbs to parents, so on a FrameLayout root it always came back null and every
     * unnamed scroll fell through to the slow finger swipe.
     */
    private fun scrollByAction(node: UiNode?, direction: String, s: PhoneUseAccessibilityService): Boolean {
        val live = node?.let { AccessibilityTreeReader(s).resolve(it) }
        val scrollable = live?.let { closestScrollable(it) } ?: largestScrollable(s, direction) ?: return false
        return performScrollAction(scrollable, direction)
    }

    /** One accessibility scroll step: its own directional action when offered, else the generic forward/backward. */
    private fun performScrollAction(scrollable: AccessibilityNodeInfo, direction: String): Boolean {
        val directional = when (direction) {
            "up" -> AccessibilityAction.ACTION_SCROLL_UP
            "down" -> AccessibilityAction.ACTION_SCROLL_DOWN
            "left" -> AccessibilityAction.ACTION_SCROLL_LEFT
            else -> AccessibilityAction.ACTION_SCROLL_RIGHT
        }
        if (scrollable.actionList.contains(directional) && scrollable.performAction(directional.id)) return true
        val generic = if (direction == "down" || direction == "right") {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        return scrollable.performAction(generic)
    }

    /** The element itself when it scrolls, else the nearest ancestor that does (an image inside a list, a row). */
    private fun closestScrollable(start: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = start
        repeat(6) {
            val n = cur ?: return null
            if (n.isScrollable) return n
            cur = n.parent
        }
        return null
    }

    /**
     * The largest visible scrollable node in the active window's tree (v0.0.70): a depth-first walk capped at
     * [MAX_SCROLL_NODES] nodes and [MAX_SCROLL_DEPTH] levels, with the choice left to [ScrollPick]. When there is no
     * active root, every app window's root is walked instead (the keyboard and our overlay are skipped).
     */
    private fun largestScrollable(s: PhoneUseAccessibilityService, direction: String): AccessibilityNodeInfo? {
        val roots = ArrayList<AccessibilityNodeInfo>()
        s.rootInActiveWindow?.let { roots += it }
        if (roots.isEmpty()) {
            try {
                for (w in s.windows) {
                    if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD ||
                        w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                    ) continue
                    w.root?.let { roots += it }
                }
            } catch (_: Exception) {
                // The window list can go stale between calls; treat it as no window to scroll.
            }
        }
        if (roots.isEmpty()) return null
        val candidates = ArrayList<ScrollPick.Candidate>()
        val nodes = ArrayList<AccessibilityNodeInfo>()
        var visited = 0
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (visited >= MAX_SCROLL_NODES || depth > MAX_SCROLL_DEPTH) return
            visited++
            val r = Rect()
            node.getBoundsInScreen(r)
            nodes += node
            candidates += ScrollPick.Candidate(
                bounds = Bounds(r.left, r.top, r.right, r.bottom),
                depth = depth,
                order = nodes.size - 1,
                scrollable = node.isScrollable,
                visible = node.isVisibleToUser,
            )
            val count = node.childCount
            for (i in 0 until count) {
                if (visited >= MAX_SCROLL_NODES) return
                val child = try {
                    node.getChild(i)
                } catch (_: Exception) {
                    null
                } ?: continue
                walk(child, depth + 1)
            }
        }
        for (root in roots) walk(root, 0)
        val best = ScrollPick.choose(candidates, direction) ?: return null
        return nodes[best]
    }

    /**
     * A long list searched on the phone (see [ScrollUntil]): with 빠른 스크롤 on, one accessibility-action screen per
     * step, a 70 ms pause and a local tree read — no finger, no fling and no model call in between. When the screen
     * refuses the action (or the setting is off) it falls back to a 260-360 ms scan swipe. The moment the item is on
     * screen the steps stop and its element is returned, so the next step is a plain tap.
     */
    override suspend fun scrollUntil(
        query: ScrollUntil.Query,
        direction: String,
        maxSwipes: Int,
    ): ScrollUntil.Result {
        val s = awaitService()
        val display = displayBounds(s)
        val box = Bounds(0, 0, display.width(), display.height())
        if (direction !in DIRECTIONS) {
            return ScrollUntil.Result(ScrollUntil.End.CannotScroll, 0, emptyList(), TreeCompressor.compress(snapshot()))
        }
        val fast = com.phoneuse.app.FastScroll.on
        return ScrollUntil.run(
            query = query,
            direction = direction,
            maxSwipes = maxSwipes,
            read = { TreeCompressor.compress(snapshot()) },
            swipe = {
                val stroke = SmoothScroll.scanStroke(box, direction)
                val went = swipe(stroke.x1, stroke.y1, stroke.x2, stroke.y2, stroke.ms)
                if (went) chain.scroll(SmoothScroll.Move(stroke.direction, stroke.fraction, stroke.ms))
                went
            },
            action = if (fast) {
                {
                    overlay?.markAgentAction()
                    val ok = scrollByAction(null, direction, s)
                    if (ok) chain.scroll(SmoothScroll.Move(direction, 1f, 0L))
                    ok
                }
            } else null,
        )
    }

    /** The box a smooth scroll runs in: the element the model named, or the whole display when it has none. */
    private fun scrollBox(node: UiNode?, display: Rect, s: PhoneUseAccessibilityService): Bounds {
        val whole = Bounds(0, 0, display.width(), display.height())
        if (node == null) return whole
        val live = AccessibilityTreeReader(s).resolve(node)
        val b = if (live != null) boundsOf(live) else node.bounds
        val clipped = Bounds(maxOf(b.left, 0), maxOf(b.top, 0), minOf(b.right, display.width()), minOf(b.bottom, display.height()))
        return if (clipped.right - clipped.left > 40 && clipped.bottom - clipped.top > 40) clipped else whole
    }

    /**
     * "down" reveals content further down, so the finger moves up. The same reach as [SmoothScroll]: half the box
     * and a little more, over a swipe short enough to read as one flick.
     */
    private suspend fun swipeInside(l: Int, t: Int, r: Int, b: Int, direction: String): Boolean {
        val cx = (l + r) / 2
        val cy = (t + b) / 2
        val dx = ((r - l) * SmoothScroll.STEP).toInt()
        val dy = ((b - t) * SmoothScroll.STEP).toInt()
        val scrollMs = SmoothScroll.SWIPE_MS
        return when (direction) {
            "down" -> swipe(cx, cy + dy, cx, cy - dy, scrollMs)
            "up" -> swipe(cx, cy - dy, cx, cy + dy, scrollMs)
            "right" -> swipe(cx + dx, cy, cx - dx, cy, scrollMs)
            "left" -> swipe(cx - dx, cy, cx + dx, cy, scrollMs)
            else -> false
        }
    }

    override suspend fun globalAction(action: GlobalAction): Boolean {
        overlay?.markAgentAction()
        val code = when (action) {
            GlobalAction.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
            GlobalAction.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
            GlobalAction.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS
            GlobalAction.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            GlobalAction.QUICK_SETTINGS -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
        }
        val s = awaitService()
        // BACK and friends must reach the app, not a focused dock text field.
        overlay?.releaseInputFocus()
        val ok = s.performGlobalAction(code)
        TaskScreenStream.requestNow()
        return ok
    }

    override fun playingOrInCall(): Boolean {
        val audio = PhoneUseAccessibilityService.instance?.getSystemService(AudioManager::class.java) ?: return false
        // The app's own keep-alive silence is not media the user is watching; only another app's playback counts.
        return KeepAlive.otherAudioPlaying(audio) || audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION
    }

    override suspend fun launchApp(packageName: String, fresh: Boolean): Boolean {
        val s = awaitService()
        val intent = s.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Clears the app's back stack, so a finished booking or an old search from last time is not the first screen.
        if (fresh) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val ok = start(s, intent)
        TaskScreenStream.requestNow()
        return ok
    }

    /**
     * Supports intent: URIs, bare Settings actions (android.settings.X) and anything ACTION_VIEW opens. Never our
     * own screens or files ([OpenUriPolicy]); an intent: URI loses its selector, clip data and launch flags (no
     * FLAG_GRANT_* that would hand our files to another app).
     */
    override suspend fun openUri(uri: String): Boolean {
        val s = awaitService()
        if (OpenUriPolicy.refusal(uri, s.packageName) != null) return false
        // v0.0.80: a local file (file:///…/zafiro-release.apk) goes through the app's FileProvider — the installer
        // for an APK, a content URI with a one-file read grant for anything else. Never as a file:// URI.
        OpenUriPolicy.filePathOf(uri)?.let { path ->
            return withContext(Dispatchers.IO) {
                runCatching { FileOpen.open(s, java.io.File(path)) }.getOrDefault(false)
            }
        }
        val intent = try {
            when {
                uri.startsWith("intent:") -> Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).apply {
                    selector = null
                    clipData = null
                }
                SETTINGS_ACTION.matches(uri) -> Intent(uri)
                else -> Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            }
        } catch (_: URISyntaxException) {
            return false
        }
        // Checked again on the parsed intent, whatever spelling the URI used.
        if (intent.component?.packageName == s.packageName || intent.`package` == s.packageName) return false
        if (intent.data?.authority?.startsWith(s.packageName) == true) return false
        intent.flags = OpenUriPolicy.launchFlags(intent.action)
        return start(s, intent)
    }

    private fun start(s: PhoneUseAccessibilityService, intent: Intent): Boolean =
        try {
            s.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        } catch (e: RuntimeException) {
            // v0.0.80: FileUriExposedException and any other launch-time runtime failure is a step that could not
            // open, never an exception that stops the accessibility service mid-task. Only the class name is logged.
            android.util.Log.w("PhoneUse", "open refused (${e.javaClass.simpleName})")
            false
        }

    override suspend fun installedApps(): List<AppInfo> {
        val pm = awaitService().packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return withContext(Dispatchers.Default) {
            pm.queryIntentActivities(intent, 0)
                .distinctBy { it.activityInfo.packageName }
                .map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
        }
    }

    /** A plain screen read: a short quiet (or a stable tree, not while loading), capped by [timeoutMs]. */
    override suspend fun waitForIdle(timeoutMs: Long) {
        val scaled = SETTLE.scaled(SettleSpeed.scale)
        val policy = scaled.copy(capMs = minOf(scaled.capMs, timeoutMs))
        settledSample = null
        minStart = SystemClock.uptimeMillis()
        lastSettled = awaitService().idleWaiter.settle(policy, waitForChange = false, sample = ::sample)
    }

    override suspend fun settleAfterAction(baseline: String?, kind: SettleKind): String {
        val (policy, _) = policies(kind, quick = false)
        return settle(policy.scaled(settleScale(kind)), baseline) + awaitAppWindow()
    }

    override suspend fun settleQuick(baseline: String?, kind: SettleKind): QuickSettle {
        val start = SystemClock.uptimeMillis()
        val (quick, full) = policies(kind, quick = true)
        val scale = settleScale(kind)
        val how = settle(quick.scaled(scale), baseline) + awaitAppWindow()
        val watchScale = maxOf(scale, ControlSpeed.FAST.waitScale)
        val remaining = full.scaled(watchScale).capMs - (SystemClock.uptimeMillis() - start)
        return QuickSettle(how, remaining.coerceAtLeast(0))
    }

    // App and link launches can show a quiet splash screen before the real controls appear.
    private fun settleScale(kind: SettleKind): Double = when (kind) {
        SettleKind.ACTION, SettleKind.SCROLL -> SettleSpeed.scale
        SettleKind.APP, SettleKind.LINK -> maxOf(SettleSpeed.scale, ControlSpeed.FAST.waitScale)
    }

    /** The policy for [kind] (quick or full) and the full one. */
    private fun policies(kind: SettleKind, quick: Boolean): Pair<SettlePolicy, SettlePolicy> {
        val full = when (kind) {
            SettleKind.ACTION -> SETTLE
            SettleKind.APP -> APP_SETTLE
            SettleKind.LINK -> LINK_SETTLE
            SettleKind.SCROLL -> SCROLL_SETTLE
        }
        if (!quick) return full to full
        return when (kind) {
            SettleKind.ACTION -> QUICK_SETTLE
            SettleKind.APP -> QUICK_APP_SETTLE
            SettleKind.LINK -> QUICK_LINK_SETTLE
            SettleKind.SCROLL -> QUICK_SCROLL_SETTLE
        } to full
    }

    /** One settle after an action; [baseline] is the model text of the screen it acted on. */
    private suspend fun settle(policy: SettlePolicy, baseline: String?): String {
        val waiter = service().idleWaiter
        settledSample = null
        minStart = SystemClock.uptimeMillis()
        // The samples hash structure, not text: find the baseline's structural hash among the screens shown.
        val base = baseline?.let { shownStability(it.hashCode()) }
        val how = waiter.settle(policy, waitForChange = true, baseline = base, sample = ::sample)
        lastSettled = how
        return how.name.lowercase()
    }

    /**
     * Waits (up to [APP_WINDOW_WAIT_MS]) while no app window is up: one activity handing over to the next, or an
     * app still starting after the settle gave up on events. Reading then would show only the status bar. Returns
     * "" when there was an app window right away, else "+window" with the wait, for the step timings. A window
     * with nothing in it yet (a new page not laid out) counts as none. The read is the one the settle left
     * running, if any, and is kept for the model's read right after (see [snapshot]).
     */
    private suspend fun awaitAppWindow(): String {
        val kept = settledSample
        if (kept != null && !kept.snap.truncated && hasWindow(kept.snap)) return ""
        val s = awaitService()
        val start = SystemClock.uptimeMillis()
        var polls = 0
        while (true) {
            val snap = read(s, notBefore = minStart, whole = true).snap
            val waited = SystemClock.uptimeMillis() - start
            if (hasWindow(snap)) return if (polls == 0) "" else "+window${waited}ms"
            if (waited >= APP_WINDOW_WAIT_MS) return "+nowindow"
            // A window that stays empty may be a game or camera view: wait for it only briefly.
            if (snap.packageName != null && waited >= BLANK_WAIT_MS) return "+blank"
            polls++
            delay(APP_WINDOW_POLL_MS)
            // The next poll must read the screen anew.
            minStart = SystemClock.uptimeMillis()
        }
    }

    private fun hasWindow(snap: ScreenSnapshot) = snap.ownAppInFront || (snap.packageName != null && !ScreenBusy.isBlank(snap))

    /**
     * The hash of the screen text the model would see now, for the speculation watch (see ScreenWatch): while
     * the screen is structurally the one last handed out (only animations, coordinates or clock digits moved),
     * that read's text hash, so an animating map or player does not count as a change. Null when the read could
     * not finish in time (the watch then stops).
     */
    override suspend fun screenHash(): Int? {
        val s = awaitService()
        val live = read(s, SystemClock.uptimeMillis() + SCREEN_HASH_BUDGET_MS)
        if (live.snap.truncated) return null
        val last = synchronized(shown) { shown.firstOrNull() }
        return if (last != null && last.stability == live.stability) last.textHash else live.textHash
    }

    /**
     * The live screen's digits-stripped fingerprint for the speculative watch (v0.0.78): the same budgeted read as
     * [screenHash] on the live snapshot, compressed on the IO thread it already runs on, without the `snapshot()`
     * bookkeeping (no push into the shown screens, no taking of the settled sample). Null when the read did not
     * finish in time.
     */
    override suspend fun liveFingerprint(): Int? {
        val s = awaitService()
        val live = read(s, SystemClock.uptimeMillis() + SCREEN_HASH_BUDGET_MS)
        if (live.snap.truncated) return null
        return com.phoneuse.agent.ScreenJournal.fingerprint(TreeCompressor.compress(live.snap))
    }

    /** A settle sample, read by [deadline]: the structural hash of the app windows and whether it is loading. */
    private suspend fun sample(deadline: Long): ScreenSample {
        val s = awaitService()
        val r = read(s, deadline, notBefore = minStart)
        val snap = r.snap
        return ScreenSample(if (snap.truncated) 0 else r.stability, ScreenBusy.isBusy(snap), snap.truncated)
    }

    private companion object {
        /** How far up from the named element a clickable parent is looked for (a label inside a list row). */
        const val CLICK_PARENT_DEPTH = 3
        const val TAP_MS = 50L
        const val APP_WINDOW_WAIT_MS = 1400L
        /** Polled often: this wait runs only while no app window is up, and it comes before every read. */
        const val APP_WINDOW_POLL_MS = 22L

        /** How long a window with nothing in it is waited for (a page not laid out yet). */
        const val BLANK_WAIT_MS = 700L
        const val LONG_PRESS_MS = 600L
        /** v0.0.77: 1152 px and quality 62 — a Korean label is still readable, the upload is smaller. */
        const val MAX_EDGE = 1280
        const val JPEG_QUALITY = 70
        /** How long a step waits for the stream's fresh frame before photographing the phone itself. */
        const val STREAM_WAIT_MS = 450L
        /** How long a task action's target mark (box, circle, arrow, label) stays on the click-through layer. */
        const val TARGET_TTL_MS = 2_200L
        const val MIN_GESTURE_MS = 1L
        const val MAX_GESTURE_MS = 10_000L

        /** Under this a swipe is a tap's point or a 60-180 ms flick: too short to split into the ease-out and settle. */
        const val EASE_MIN_MS = 180L

        /** The press held in place before a drag starts moving, so an app that wants a long press follows. */
        const val DRAG_HOLD_MS = 500L
        /** A swipe starting this close to an edge reads as 뒤로가기 / 알림창 / 홈 (Samsung's back strip can be wide). */
        const val EDGE_SIDE_DP = 40
        const val EDGE_TOP_DP = 48
        const val EDGE_BOTTOM_DP = 56
        val DIRECTIONS = setOf("up", "down", "left", "right")
        val SETTINGS_ACTION = Regex("""^android\.settings\.[A-Z_]+$""")
        /** v0.0.77: the tap settle tightened (was 430/150/1300/85/580): every step answered one beat sooner. */
        val SETTLE = SettlePolicy(firstEventMs = 300, quietMs = 110, capMs = 950, stableGapMs = 60, animatedCapMs = 420)

        /**
         * Opening an app: a cold start can sit on a quiet splash screen, so a stable screen counts only after
         * [SettlePolicy.firstEventMs]; before that only quiet ends the wait.
         */
        val APP_SETTLE = SettlePolicy(firstEventMs = 1050, quietMs = 200, capMs = 2100, stableGapMs = 70, animatedCapMs = 1400, sampleFromMs = 1050)

        /** Opening a link or intent: like an app, but a link that changes nothing gives up after 550 ms. */
        val LINK_SETTLE = SettlePolicy(firstEventMs = 550, quietMs = 200, capMs = 2100, stableGapMs = 70, animatedCapMs = 1000, sampleFromMs = 550)

        /**
         * Quick settles for speculative steps (see [Speculation]): they end at the first quiet point or a short
         * cap, and the agent loop watches the screen for the rest of the full settle while the model thinks.
         */
        val QUICK_SETTLE = SettlePolicy(firstEventMs = 150, quietMs = 110, capMs = 360, stableGapMs = 60, animatedCapMs = 250)
        val QUICK_APP_SETTLE = SettlePolicy(firstEventMs = 350, quietMs = 200, capMs = 700, stableGapMs = 70, animatedCapMs = 550, sampleFromMs = 350)
        val QUICK_LINK_SETTLE = SettlePolicy(firstEventMs = 250, quietMs = 200, capMs = 700, stableGapMs = 70, animatedCapMs = 480, sampleFromMs = 250)

        /** After a scroll (v0.0.70): the action moved a whole screen at once, so only its own shorter wait applies. */
        val SCROLL_SETTLE = ScrollSettle.FULL
        val QUICK_SCROLL_SETTLE = ScrollSettle.QUICK

        /** Nodes and levels one tree walk for the largest scrollable looks at (a screen has a few hundred at most). */
        const val MAX_SCROLL_NODES = 600
        const val MAX_SCROLL_DEPTH = 40

        /** How old a settle sample may be and still stand in for the read after the settle. */
        const val SAMPLE_REUSE_MS = 400L

        /** After a settle that gave up (CAP / ANIMATED), a sample this fresh stands in even though events came. */
        const val CAP_REUSE_MS = 250L

        /** The longest a model read may take; it is cut short (marked truncated) after that. */
        const val READ_BUDGET_MS = 7000L

        /** The speculation watch's reads give up sooner: an unfinished one just stops the watch. */
        const val SCREEN_HASH_BUDGET_MS = 300L

        /** The screens handed out recently, to find a settle baseline's structural hash. */
        const val SHOWN_KEPT = 4

        const val GESTURE_SLACK_MS = 2000L
        const val SCREENSHOT_TIMEOUT_MS = 3000L
        val SHOT_EXECUTOR: java.util.concurrent.Executor = Dispatchers.Default.asExecutor()
    }
}
