package com.phoneuse.virtual

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.phoneuse.i18n.tr
import com.phoneuse.service.KeepAlive
import com.phoneuse.service.WorkFrameStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Pure rules of the background display, so they are unit-tested without a phone. */
object BackgroundDisplayPolicy {
    const val DEFAULT_WIDTH = 720
    const val DEFAULT_HEIGHT = 1600
    const val DEFAULT_DPI = 280

    /** Whether this Android version accepts the trusted-display flags on the shell user's VirtualDisplay. */
    fun usesTrustedFlags(sdk: Int): Boolean = sdk >= 33

    /** The size a frame is turned upright to, for the logical display size marker coordinates live in. */
    fun uprightSize(width: Int, height: Int, rotation: Int): Pair<Int, Int> =
        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) height to width else width to height

    /** The clockwise degrees a buffer needs to turn upright: rotation is the clockwise turn of the display. */
    fun uprightDegrees(rotation: Int): Int = when (rotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }

    /** "720x1600/280" -> (720, 1600, 280); null when it is not that shape. */
    fun parseSize(size: String?): Triple<Int, Int, Int>? {
        val m = Regex("""^(\d{2,4})x(\d{2,4})/(\d{2,4})$""").find(size?.trim().orEmpty()) ?: return null
        val w = m.groupValues[1].toInt()
        val h = m.groupValues[2].toInt()
        val dpi = m.groupValues[3].toInt()
        return if (w in 1..4096 && h in 1..4096 && dpi in 72..1000) Triple(w, h, dpi) else null
    }

    /** What the viewer says when the display is up but its frames cannot be read (fall back to the main screen). */
    fun fallbackNotice(): String = tr(
        "This app can't be shown in the background — showing the current screen instead",
        "백그라운드로 표시할 수 없는 앱이에요 → 현재 화면으로 전환",
    )

    /**
     * v0.0.88 (Mika's DisplayFrameGeometry / AgentDisplay): the preview is limited by its SHORT side so a landscape
     * screen is not squeezed to a thin low-resolution strip; the upright size swaps width and height on a quarter turn.
     */
    fun previewScale(logicalW: Int, logicalH: Int, shortSide: Int): Float {
        val short = minOf(logicalW, logicalH).coerceAtLeast(1)
        return minOf(1f, shortSide.toFloat() / short)
    }

    /** Logical (upright) size of a [bufferW] x [bufferH] buffer at [rotation] (ROTATION_90/270 swap the axes). */
    fun logicalSize(bufferW: Int, bufferH: Int, rotation: Int): Pair<Int, Int> =
        uprightSize(bufferW, bufferH, rotation)

    /**
     * v0.0.90 (Mika's DisplayFrameGeometry.resized): the buffer that is [width] x [height] in the current rotation —
     * a quarter turn swaps the physical buffer axes so the logical screen keeps its orientation while resizing.
     */
    fun resized(bufferW: Int, bufferH: Int, rotation: Int, width: Int, height: Int): Pair<Int, Int> =
        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) height to width else width to height

    /**
     * v0.0.90 (Mika's PhoneViewport, extended to landscape): the phone-shaped display that fits a preview of
     * [width] x [height] px — the same pixels as the preview (long side capped at 2048) and a density that gives the
     * app at least 320 dp on the SHORT side, so a small PIP card still lays the app out as a phone (a portrait card
     * gets 320 dp of width, a landscape one 320 dp of height) instead of a tiny tablet.
     */
    fun viewportFor(width: Int, height: Int, deviceDpi: Int): Triple<Int, Int, Int> {
        if (width <= 0 || height <= 0 || deviceDpi <= 0) {
            return Triple(DEFAULT_WIDTH, DEFAULT_HEIGHT, DEFAULT_DPI)
        }
        // v0.0.92: the inputs are bounded first — a wild window size (0, huge) must not turn into an ImageReader
        // size the platform rejects (IllegalArgumentException on the resize thread = the app process dies).
        val inW = width.coerceIn(1, 4096)
        val inH = height.coerceIn(1, 4096)
        val scale = minOf(1f, 2048f / maxOf(inW, inH))
        val w = (inW * scale).roundToInt().coerceIn(1, 2048)
        val h = (inH * scale).roundToInt().coerceIn(1, 2048)
        val shortSide = minOf(w, h)
        val dpi = minOf(deviceDpi.coerceIn(72, 1000) * scale, shortSide * 160f / 320f).roundToInt().coerceIn(72, 1000)
        return Triple(w, h, dpi)
    }
}

/**
 * A second screen the phone renders while the user keeps their own.
 *
 * v0.0.84: two routes, both through the shell user (Shizuku first, the app's own wireless-debugging connection next):
 *
 * 1. **Virtual display (Shizuku)**: [ShizukuLink] asks the shell service to create a public, trusted VirtualDisplay
 *    whose output surface is an [ImageReader] in this process. Apps started on that display with
 *    [ShizukuLink.startApp] render there; every frame arrives directly in the ImageReader (no screenshot command) and
 *    is published to [WorkFrameStore.background] for the split view's right pane and the phone's mini card.
 * 2. **Overlay display (shell setting)**: the system's own secondary display (`overlay_display_devices`), captured by
 *    [BackgroundFrameFeed] with `screencap -d <id>` and driven with `input -d <id>`. Used when Shizuku cannot make a
 *    virtual display (or the app's ADB pairing is the only shell user).
 *
 * Nothing here is drawn over the user's screen and nothing steals focus: the app on the background display runs on
 * its own displayId, so the phone in their hand keeps showing what they were doing.
 */
object BackgroundDisplay {
    private const val TAG = "PhoneUse"
    private const val PREFS = "background_display"

    /** The reason the background display holds the process keep-alive (see [KeepAlive]). */
    private const val KEEP_ALIVE = "background"
    private const val KEY_ON = "on"
    private const val KEY_ID = "display_id"
    private const val KEY_SIZE = "size"
    private const val KEY_PREFER = "prefer_background"
    private const val KEY_ROUTE = "route"

    /** How the background display is made. */
    enum class Route { VIRTUAL_DISPLAY, OVERLAY_DISPLAY }

    private const val VIRTUAL_FRAME_GAP_MS = 100L
    private const val INTERACTIVE_FRAME_GAP_MS = 33L
    private const val VIEWER_MAX_EDGE = 720
    private const val VIEWER_QUALITY = 70
    /** v0.0.88 (Mika AgentDisplay): a frame's short side — 360 px while only the small PIP is up, 720 while a viewer is open. */
    private const val PREVIEW_SHORT_SIDE = 360
    private const val INTERACTIVE_SHORT_SIDE = 720

    /** The display the background work runs on, or null when no display is up. */
    @Volatile
    var displayId: Int? = null
        private set

    @Volatile
    var route: Route? = null
        private set

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _route = MutableStateFlow<Route?>(null)
    val routeFlow: StateFlow<Route?> = _route.asStateFlow()

    private val _preferBackground = MutableStateFlow(false)
    val preferBackgroundFlow: StateFlow<Boolean> = _preferBackground.asStateFlow()

    private val _runningApp = MutableStateFlow<String?>(null)
    /** Last package launched on the background display, or null when none. */
    val runningApp: StateFlow<String?> = _runningApp.asStateFlow()

    private val _usedByRun = MutableStateFlow(false)
    /** True once this task has used the background display (its tools), so the viewer shows it instead of the main screen. */
    val usedByRun: StateFlow<Boolean> = _usedByRun.asStateFlow()

    private val _captureFailed = MutableStateFlow(false)
    /** The display is up but its frames cannot be read: the viewer falls back to the main-screen mirror. */
    val captureFailed: StateFlow<Boolean> = _captureFailed.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /**
     * v0.0.97: set when the automatic recovery (re-bind Shizuku / rebuild the display) failed and this run fell back to
     * the user's own screen. The agent's background-only guard reads it and lets the ordinary screen tools through
     * until the next run starts.
     */
    @Volatile
    var fallbackToMain: Boolean = false
        private set

    enum class Recovery { NONE, RECOVERED, FALLBACK_MAIN }

    @Volatile
    private var appContext: Context? = null

    private var reader: ImageReader? = null
    private var readerThread: HandlerThread? = null
    private var readerHandler: Handler? = null
    private var lastVirtualFrameAt = 0L

    // v0.0.88 frame engine (Mika's AgentDisplay): one whole-frame bitmap reused across frames (stride padding kept),
    // a scheduled process so a frame that arrives inside the interval is taken LATER instead of being dropped, and a
    // preview re-rendered at the interactive resolution when a viewer opens on a static screen.
    private val frameLock = Any()
    private var fullFrame: Bitmap? = null
    private var scratch: ByteBuffer? = null
    private var hasFrame = false
    private var lastProcessedAt = 0L
    private var framePending = false
    private var frameTimestampNanos = 0L
    @Volatile
    private var frameInteractive = false
    private val viewers = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * v0.0.88: a viewer (system PIP, in-app mini card, split pane) says it is showing the background screen. While any
     * does, frames come at ~30 fps and 720 px short side; when none does, the rest cadence (10 fps, 360 px) saves work.
     */
    fun setViewerVisible(viewer: String, visible: Boolean) {
        val before = viewers.isNotEmpty()
        if (visible) viewers.add(viewer) else viewers.remove(viewer)
        val after = viewers.isNotEmpty()
        frameInteractive = after
        if (after && !before) readerHandler?.post(refreshPreview)
    }

    /** For tests: the frame interval and preview short side for the current viewer state. */
    fun frameIntervalMs(): Long = if (frameInteractive) INTERACTIVE_FRAME_GAP_MS else VIRTUAL_FRAME_GAP_MS

    fun previewShortSide(): Int = if (frameInteractive) INTERACTIVE_SHORT_SIDE else PREVIEW_SHORT_SIDE

    /** Loads the persisted flags into the in-memory StateFlows. */
    fun initState(context: Context) {
        appContext = context.applicationContext
        val p = prefs(context)
        _preferBackground.value = preferBackground(context)
        _active.value = p.getBoolean(KEY_ON, false) && displayId != null
        _route.value = route
    }

    /** Whether background mode is on (a display is up and its id is known). */
    fun isOn(context: Context): Boolean = prefs(context).getBoolean(KEY_ON, false) && displayId != null

    /**
     * Whether tasks should use the background display. Until the user chooses, the default follows Shizuku: the
     * viewer turns it on by itself when Shizuku is running and Daisy is allowed there (v0.0.84).
     */
    fun preferBackground(context: Context): Boolean {
        val p = prefs(context)
        val v = if (p.contains(KEY_PREFER)) p.getBoolean(KEY_PREFER, false) else shizukuDefault()
        if (_preferBackground.value != v) _preferBackground.value = v
        return v
    }

    private fun shizukuDefault(): Boolean = runCatching { ShizukuLink.isReady() }.getOrDefault(false)

    /** Persists and publishes the user's preference for using the background display. */
    fun setPreferBackground(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PREFER, enabled).apply()
        _preferBackground.value = enabled
        if (enabled && isOn(context)) KeepAlive.acquire(context, KEEP_ALIVE) else KeepAlive.release(context, KEEP_ALIVE)
    }

    /** Marks that the running task used the background display (its tools were called). */
    fun noteRunUse() {
        _usedByRun.value = true
    }

    /** A new task starts: the previous task's background use no longer describes this one. */
    fun resetRunUse() {
        _usedByRun.value = false
    }

    /**
     * v0.0.84: the split viewer asks once at startup for the default the user wants — background display on, made by
     * itself, when Shizuku is running and allowed and the user has not switched it off. Does nothing otherwise.
     */
    suspend fun ensureViewerDefault(context: Context): Boolean {
        appContext = context.applicationContext
        if (displayId != null) return true
        val p = prefs(context)
        if (p.contains(KEY_PREFER) && !p.getBoolean(KEY_PREFER, false)) return false
        if (!shizukuDefault()) return false
        val result = enable(context)
        if (result.isSuccess) {
            if (!p.contains(KEY_PREFER)) setPreferBackground(context, true)
            return true
        }
        _lastError.value = result.exceptionOrNull()?.message
        return false
    }

    /** Re-discovers or re-creates the background display after an app restart if background mode was left on. */
    suspend fun syncIfNeeded(context: Context): Int? {
        appContext = context.applicationContext
        displayId?.let {
            _active.value = true
            return it
        }
        val p = prefs(context)
        if (!p.getBoolean(KEY_ON, false)) return null
        if (!ShellAccess.ensureShellUser()) return null
        val savedRoute = runCatching { Route.valueOf(p.getString(KEY_ROUTE, "") ?: "") }.getOrNull()
        if (savedRoute == Route.VIRTUAL_DISPLAY && ShizukuLink.isReady()) {
            val (w, h, d) = BackgroundDisplayPolicy.parseSize(p.getString(KEY_SIZE, null))
                ?: Triple(BackgroundDisplayPolicy.DEFAULT_WIDTH, BackgroundDisplayPolicy.DEFAULT_HEIGHT, BackgroundDisplayPolicy.DEFAULT_DPI)
            return enable(context, w, h, d).getOrNull()
        }
        val found = discover() ?: return null
        displayId = found
        route = Route.OVERLAY_DISPLAY
        _route.value = Route.OVERLAY_DISPLAY
        _active.value = true
        prefs(context).edit().putInt(KEY_ID, found).putString(KEY_ROUTE, Route.OVERLAY_DISPLAY.name).apply()
        if (_preferBackground.value || preferBackground(context)) KeepAlive.acquire(context, KEEP_ALIVE)
        return found
    }

    /** The display id remembered from the last run, for a status line before anything is created. */
    fun lastDisplayId(context: Context): Int? = prefs(context).getInt(KEY_ID, -1).takeIf { it >= 0 }

    /**
     * Brings a background display up (or reuses the one already up) and returns its id, or a message saying why it
     * could not. Shizuku's shell service makes a VirtualDisplay the app receives frames from; when that is not
     * available the system's overlay display is used with shell screenshots.
     */
    suspend fun enable(
        context: Context,
        width: Int = BackgroundDisplayPolicy.DEFAULT_WIDTH,
        height: Int = BackgroundDisplayPolicy.DEFAULT_HEIGHT,
        dpi: Int = BackgroundDisplayPolicy.DEFAULT_DPI,
    ): Result<Int> {
        appContext = context.applicationContext
        displayId?.let { id ->
            _active.value = true
            return Result.success(id)
        }
        if (!ShellAccess.ensureShellUser()) {
            return Result.failure(IllegalStateException(noShellMessage()))
        }
        if (runCatching { ShizukuLink.isReady() }.getOrDefault(false)) {
            val virtual = enableVirtualDisplay(context, width, height, dpi)
            if (virtual.isSuccess) return virtual
            Log.w(TAG, "virtual display route unavailable: ${virtual.exceptionOrNull()?.message}")
        }
        return enableOverlay(context, width, height, dpi)
    }

    private suspend fun enableVirtualDisplay(context: Context, width: Int, height: Int, dpi: Int): Result<Int> =
        withContext(Dispatchers.IO) {
            val thread = HandlerThread("daisy-bg-display").also { it.start() }
            val handler = Handler(thread.looper)
            val imageReader = try {
                ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            } catch (t: Throwable) {
                thread.quitSafely()
                return@withContext Result.failure(IllegalStateException(t.message ?: "ImageReader failed"))
            }
            imageReader.setOnImageAvailableListener({ scheduleFrame() }, handler)
            val created = ShizukuLink.createDisplay(imageReader.surface, width, height, dpi)
            if (created == null || created.id <= 0) {
                runCatching { imageReader.setOnImageAvailableListener(null, null) }
                runCatching { imageReader.close() }
                thread.quitSafely()
                val why = created?.message?.takeIf { it.isNotBlank() } ?: "Shizuku did not answer"
                return@withContext Result.failure(IllegalStateException(why))
            }
            reader = imageReader
            readerThread = thread
            readerHandler = handler
            handler.post { scheduleFrame() }
            lastVirtualFrameAt = 0L
            lastProcessedAt = 0L
            framePending = false
            synchronized(frameLock) {
                fullFrame?.recycle()
                fullFrame = null
                hasFrame = false
                frameTimestampNanos = 0L
            }
            displayId = created.id
            route = Route.VIRTUAL_DISPLAY
            _route.value = Route.VIRTUAL_DISPLAY
            _active.value = true
            _captureFailed.value = false
            _lastError.value = null
            prefs(context).edit()
                .putBoolean(KEY_ON, true)
                .putInt(KEY_ID, created.id)
                .putString(KEY_SIZE, "${width}x$height/$dpi")
                .putString(KEY_ROUTE, Route.VIRTUAL_DISPLAY.name)
                .apply()
            KeepAlive.acquire(context, KEEP_ALIVE)
            Result.success(created.id)
        }

    /** The ImageReader's callback: take the newest frame now, or a little later when the last one is too recent. */
    private fun scheduleFrame() {
        if (framePending) return
        val handler = readerHandler ?: return
        framePending = true
        val wait = lastProcessedAt + frameIntervalMs() - SystemClock.uptimeMillis()
        if (wait > 0) handler.postDelayed(processFrame, wait) else handler.post(processFrame)
    }

    private val processFrame = Runnable {
        framePending = false
        lastProcessedAt = SystemClock.uptimeMillis()
        processLatestFrame()
    }

    /** Re-renders the cached whole frame at the current preview size (viewer opened on a static screen). */
    private val refreshPreview = Runnable {
        val rotation = currentRotation()
        val shortSide = previewShortSide()
        var preview: Bitmap? = null
        var logicalW = 0
        var logicalH = 0
        synchronized(frameLock) {
            val bmp = fullFrame
            if (hasFrame && bmp != null) {
                val (lw, lh) = BackgroundDisplayPolicy.logicalSize(imageWidth, imageHeight, rotation)
                logicalW = lw
                logicalH = lh
                preview = renderUpright(bmp, imageWidth, imageHeight, rotation, shortSide)
            }
        }
        preview?.let { publishPreview(it, logicalW, logicalH) }
    }

    @Volatile
    private var imageWidth = 0
    @Volatile
    private var imageHeight = 0

    private fun currentRotation(): Int {
        val ctx = appContext ?: return Surface.ROTATION_0
        val id = displayId ?: 0
        return runCatching {
            ctx.getSystemService(DisplayManager::class.java)?.getDisplay(id)?.rotation ?: Surface.ROTATION_0
        }.getOrDefault(Surface.ROTATION_0)
    }

    /** Copies the plane (row padding skipped) into the reused stride-width bitmap, padding a short last row if needed. */
    private fun copyStridedFrame(dst: Bitmap, buffer: ByteBuffer, scratch: ByteBuffer?): ByteBuffer? {
        val needed = dst.byteCount
        val src = buffer.duplicate()
        src.rewind()
        if (src.remaining() >= needed) {
            dst.copyPixelsFromBuffer(src)
            return scratch
        }
        val pad = scratch?.takeIf { it.capacity() >= needed } ?: ByteBuffer.allocateDirect(needed)
        pad.clear()
        pad.put(src)
        pad.rewind()
        dst.copyPixelsFromBuffer(pad)
        return pad
    }

    private fun processLatestFrame() {
        val r = reader ?: return
        val image = runCatching { r.acquireLatestImage() }.getOrNull() ?: return
        try {
            val plane = image.planes.firstOrNull() ?: return
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            if (pixelStride <= 0 || image.width <= 0 || image.height <= 0) return
            val strideWidth = rowStride / pixelStride
            val rotation = currentRotation()
            val shortSide = previewShortSide()
            var preview: Bitmap? = null
            var logicalW = image.width
            var logicalH = image.height
            synchronized(frameLock) {
                if (reader !== r) return
                var bmp = fullFrame
                if (bmp == null || bmp.width != strideWidth || bmp.height != image.height) {
                    bmp?.recycle()
                    bmp = Bitmap.createBitmap(strideWidth, image.height, Bitmap.Config.ARGB_8888)
                    fullFrame = bmp
                }
                scratch = copyStridedFrame(bmp, plane.buffer, scratch)
                imageWidth = image.width
                imageHeight = image.height
                hasFrame = true
                frameTimestampNanos = image.timestamp
                val (lw, lh) = BackgroundDisplayPolicy.logicalSize(image.width, image.height, rotation)
                logicalW = lw
                logicalH = lh
                preview = renderUpright(bmp, image.width, image.height, rotation, shortSide)
            }
            preview?.let { publishPreview(it, logicalW, logicalH) }
            if (_captureFailed.value) _captureFailed.value = false
        } catch (t: Throwable) {
            Log.w(TAG, "background frame failed", t)
        } finally {
            runCatching { image.close() }
        }
    }

    /**
     * v0.0.88 (Mika's uprightDisplayFrame): rotates the buffer upright and scales in one draw — no full-size intermediate
     * bitmap. [width] x [height] is the content inside the stride-padded [buffer].
     */
    private fun renderUpright(buffer: Bitmap, width: Int, height: Int, rotation: Int, shortSide: Int): Bitmap {
        val (logicalW, logicalH) = BackgroundDisplayPolicy.logicalSize(width, height, rotation)
        val scale = BackgroundDisplayPolicy.previewScale(logicalW, logicalH, shortSide)
        val outW = (logicalW * scale).toInt().coerceAtLeast(1)
        val outH = (logicalH * scale).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            scale(outW.toFloat() / logicalW, outH.toFloat() / logicalH)
            when (rotation) {
                Surface.ROTATION_90 -> { translate(0f, width.toFloat()); rotate(-90f) }
                Surface.ROTATION_180 -> { translate(width.toFloat(), height.toFloat()); rotate(180f) }
                Surface.ROTATION_270 -> { translate(height.toFloat(), 0f); rotate(90f) }
            }
            val content = Rect(0, 0, width, height)
            drawBitmap(buffer, content, content, previewPaint)
        }
        return out
    }

    private val previewPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun publishPreview(upright: Bitmap, displayW: Int, displayH: Int) {
        val out = ByteArrayOutputStream()
        val ok = upright.compress(Bitmap.CompressFormat.JPEG, VIEWER_QUALITY, out)
        upright.recycle()
        if (!ok) return
        WorkFrameStore.publishBackground(out.toByteArray(), displayW, displayH)
    }

    private fun encodeFrame(bitmap: Bitmap, maxEdge: Int, quality: Int): ByteArray? {
        val longest = maxOf(bitmap.width, bitmap.height)
        val scaled = if (longest > maxEdge) {
            val f = maxEdge.toFloat() / longest
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * f).toInt().coerceAtLeast(1),
                (bitmap.height * f).toInt().coerceAtLeast(1),
                true,
            )
        } else bitmap
        val out = ByteArrayOutputStream()
        val ok = scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (scaled !== bitmap) scaled.recycle()
        return if (ok) out.toByteArray() else null
    }

    private suspend fun enableOverlay(context: Context, width: Int, height: Int, dpi: Int): Result<Int> {
        val size = "${width}x$height/$dpi"
        val created = ShellAccess.exec("settings put global overlay_display_devices '$size'", 20_000)
        if (!created.ok) return Result.failure(IllegalStateException(created.output.ifBlank { "display creation failed" }))
        // The system takes a moment to bring the new display up; poll quickly so the first picture is not late.
        var id: Int? = null
        repeat(13) {
            if (id == null) {
                delay(200)
                id = discover()
            }
        }
        val found = id ?: return Result.failure(
            IllegalStateException(
                tr(
                    "The display was set but the system did not report it. Try again, or check that the phone allows secondary displays.",
                    "디스플레이는 설정했지만 시스템이 알려주지 않았어요. 다시 시도하거나 보조 디스플레이 허용 여부를 확인하세요.",
                ),
            ),
        )
        displayId = found
        route = Route.OVERLAY_DISPLAY
        _route.value = Route.OVERLAY_DISPLAY
        _active.value = true
        _captureFailed.value = false
        prefs(context).edit()
            .putBoolean(KEY_ON, true).putInt(KEY_ID, found).putString(KEY_SIZE, size)
            .putString(KEY_ROUTE, Route.OVERLAY_DISPLAY.name).apply()
        // A fresh overlay display starts as freeform on some builds; fullscreen keeps app coordinates equal to pixels.
        ShellAccess.exec("wm set-display-windowing-mode -d $found 1", 8_000)
        KeepAlive.acquire(context, KEEP_ALIVE)
        return Result.success(found)
    }

    /** Takes the background display down and releases the ImageReader or the overlay display. */
    suspend fun disable(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        val currentRoute = route
        val id = displayId
        var message = ""
        if (currentRoute == Route.VIRTUAL_DISPLAY) {
            // v0.0.90: background mode off — any app still muted gets its sound back first.
            runCatching { restoreAllMuted() }
            if (id != null) runCatching { ShizukuLink.releaseDisplay(id) }
        }
        // Always clear the overlay setting too: an older run may have left one behind.
        val overlayCleared = if (currentRoute == Route.OVERLAY_DISPLAY || currentRoute == null) {
            val r = ShellAccess.exec("settings put global overlay_display_devices null", 15_000)
            if (!r.ok) message = r.output
            r.ok
        } else true
        releaseLocal()
        displayId = null
        route = null
        _route.value = null
        _active.value = false
        _runningApp.value = null
        _usedByRun.value = false
        _captureFailed.value = false
        _preferBackground.value = false
        prefs(context).edit()
            .putBoolean(KEY_ON, false).putBoolean(KEY_PREFER, false)
            .remove(KEY_ID).remove(KEY_ROUTE).apply()
        KeepAlive.release(context, KEEP_ALIVE)
        if (overlayCleared) Result.success(Unit) else Result.failure(IllegalStateException(message))
    }

    private fun releaseLocal() {
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { reader?.close() }
        reader = null
        readerHandler = null
        readerThread?.quitSafely()
        readerThread = null
        framePending = false
        synchronized(frameLock) {
            fullFrame?.recycle()
            fullFrame = null
            hasFrame = false
            frameTimestampNanos = 0L
        }
        WorkFrameStore.clearBackground()
        WorkFrameStore.clearMarker()
        _captureFailed.value = false
    }

    /** v0.0.90 (Mika's AppMuter): the apps muted while running on the virtual display in this task. */
    private val audioMuter = AppMuter { pkg -> pkg == appContext?.packageName || pkg == "com.android.shell" }

    /** Starts [packageName] on the background display, from its launcher activity. */
    suspend fun openApp(packageName: String): Result<String> {
        val id = displayId ?: return Result.failure(IllegalStateException(tr("Background mode is off.", "백그라운드 모드가 꺼져 있어요.")))
        noteRunUse()
        if (route == Route.VIRTUAL_DISPLAY) {
            // v0.0.90 (Mika's AppMuter): mute the app's sound before it starts, so its first seconds are silent too.
            if (audioMuter.shouldMute(packageName) && ShizukuLink.muteAudio(packageName) == true) {
                audioMuter.noteMuted(packageName, early = true)
            }
            val code = ShizukuLink.startApp(id, packageName)
            return when (code) {
                ShizukuShellProtocol.APP_STARTED -> {
                    audioMuter.opened(packageName)
                    _runningApp.value = packageName
                    Result.success(packageName)
                }
                ShizukuShellProtocol.APP_IN_USE_ON_MAIN -> {
                    undoEarlyMute(packageName)
                    Result.failure(
                        IllegalStateException(
                            tr(
                                "$packageName is open on your screen right now — moving it to the background would take it away. Close it there first, or work on the current screen.",
                                "$packageName 이(가) 지금 사용자 화면에 떠 있어서 백그라운드로 옮기면 화면을 가져가게 돼요. 메인 화면에서 닫거나 현재 화면에서 작업하세요.",
                            ),
                        ),
                    )
                }
                ShizukuShellProtocol.APP_NOT_FOUND -> {
                    undoEarlyMute(packageName)
                    Result.failure(IllegalStateException("no launcher activity for $packageName"))
                }
                null -> {
                    undoEarlyMute(packageName)
                    Result.failure(IllegalStateException(tr("The Shizuku connection was lost.", "시주쿠 연결이 끊겼어요.")))
                }
                else -> {
                    undoEarlyMute(packageName)
                    Result.failure(IllegalStateException(tr("Couldn't start $packageName on the background display", "백그라운드 화면에서 $packageName 을(를) 시작하지 못했어요")))
                }
            }
        }
        val resolved = ShellAccess.exec(
            "cmd package resolve-activity --brief $packageName | tail -n 1",
            10_000,
        )
        val component = resolved.output.lineSequence().map { it.trim() }.lastOrNull { it.contains('/') }
            ?: return Result.failure(IllegalStateException(resolved.output.ifBlank { "no launcher activity for $packageName" }))
        val start = ShellAccess.exec(
            "am start --display $id -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $component",
            20_000,
        )
        if (!start.ok || "Error" in start.output) return Result.failure(IllegalStateException(start.output.trim()))
        _runningApp.value = packageName
        return Result.success(component)
    }

    suspend fun tap(x: Int, y: Int): Result<Unit> =
        injectOrInput("tap $x $y") { id -> ShizukuLink.tap(id, x, y) }
            .onSuccess { WorkFrameStore.publishTouch(x, y, null, null, false) }

    // ------------------------------------------------------------------------------------------------
    // v0.0.90 (Mika: PipInput / ShellInputOps.sendTouchEvent / AgentDisplay.resize / finishDisplay)
    // ------------------------------------------------------------------------------------------------

    /**
     * v0.0.94: what one streamed touch injection did — the shell's answer, or why it never got there.
     */
    data class TouchOutcome(val ok: Boolean, val detail: String = "")

    /**
     * v0.0.90 (Mika's PipInput.injectTouch): one live touch event streamed from the PIP's direct-touch mode goes
     * straight into our own virtual display (InputManager.injectInputEvent). Only the virtual-display route can take
     * it; false otherwise.
     *
     * v0.0.94: the answer is a [TouchOutcome] with the reason (no display, wrong route, Shizuku link lost, or the
     * shell service's own refusal text) so the caller can show and log it instead of swallowing it.
     */
    suspend fun touchEvent(action: Int, downTime: Long, eventTime: Long, ids: IntArray, xs: FloatArray, ys: FloatArray): TouchOutcome {
        val id = displayId ?: return TouchOutcome(false, "no display")
        if (route != Route.VIRTUAL_DISPLAY) return TouchOutcome(false, "route ${route?.name ?: "null"}")
        val reply = ShizukuLink.touch(id, action, downTime, eventTime, ids, xs, ys)
            ?: return TouchOutcome(false, tr("Shizuku link lost", "시주쿠 링크 끊김"))
        return TouchOutcome(reply.ok, reply.reason.ifBlank { if (reply.ok) "ok" else "refused" })
    }

    private val resizeScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private var resizeJob: Job? = null
    @Volatile
    private var resizeTarget: Triple<Int, Int, Int>? = null

    /**
     * v0.0.90 (Mika's InteractiveOperationScreen debounce + PhoneViewport + AgentDisplay.resize): the preview card was
     * resized to [widthPx] x [heightPx] (the window's own pixels). After a short pause with no further change the
     * virtual display itself is resized to the phone viewport that fits that window, so the app lays out for the
     * card instead of the picture being only scaled. Virtual-display route only; any refusal keeps the current
     * display and picture (the card keeps scaling the frame — safe fallback).
     */
    fun scheduleResize(widthPx: Int, heightPx: Int) {
        runCatching {
            if (route != Route.VIRTUAL_DISPLAY || displayId == null) return
            if (widthPx < 80 || heightPx < 80) return
            val dpi = appContext?.resources?.displayMetrics?.densityDpi ?: return
            if (dpi <= 0) return
            resizeTarget = BackgroundDisplayPolicy.viewportFor(widthPx, heightPx, dpi)
            if (resizeJob?.isActive == true) return
            resizeJob = resizeScope.launch {
                // v0.0.92: the resize runs on its own IO scope; an uncaught exception there kills the whole app
                // process (no crash dialog to the user, just gone) — every failure is logged and swallowed.
                try {
                    var done: Triple<Int, Int, Int>? = null
                    while (done != resizeTarget) {
                        done = resizeTarget
                        delay(ShizukuShellProtocol.RESIZE_DEBOUNCE_MS)
                    }
                    val (w, h, d) = done ?: return@launch
                    resize(w, h, d)
                } catch (t: Throwable) {
                    Log.w(TAG, "resize: the virtual display resize failed", t)
                }
            }
        }.onFailure { Log.w(TAG, "resize: could not schedule", it) }
    }

    /**
     * v0.0.90 (Mika's AgentDisplay.resize): resize the virtual display so its LOGICAL screen is [width] x [height]
     * at [dpi] — a new ImageReader at the matching physical buffer (swapped on a quarter turn, Mika's
     * DisplayFrameGeometry.resized) takes over as the display's surface, the old one is closed; the app keeps its
     * task and continues at the new size. False (nothing changed) when the display is not ours, the shell refuses,
     * or the size is what the display already has.
     */
    suspend fun resize(width: Int, height: Int, dpi: Int): Boolean = withContext(Dispatchers.IO) {
        if (width <= 0 || height <= 0 || dpi <= 0) return@withContext false
        val id = displayId ?: return@withContext false
        if (route != Route.VIRTUAL_DISPLAY) return@withContext false
        val handler = readerHandler ?: return@withContext false
        val old = reader ?: return@withContext false
        val ctx = appContext ?: return@withContext false
        val current = BackgroundDisplayPolicy.parseSize(prefs(ctx).getString(KEY_SIZE, null))
        if (current != null && current.first == width && current.second == height && current.third == dpi) return@withContext true
        // A rotated display keeps its turn: the physical buffer swaps the logical axes.
        val rotation = currentRotation()
        val (rawW, rawH) = BackgroundDisplayPolicy.resized(
            current?.first ?: BackgroundDisplayPolicy.DEFAULT_WIDTH,
            current?.second ?: BackgroundDisplayPolicy.DEFAULT_HEIGHT,
            rotation, width, height,
        )
        val bw = rawW.coerceIn(1, 4096)
        val bh = rawH.coerceIn(1, 4096)
        val safeDpi = dpi.coerceIn(72, 1000)
        val next = try {
            ImageReader.newInstance(bw, bh, PixelFormat.RGBA_8888, 2)
        } catch (t: Throwable) {
            Log.w(TAG, "resize: new ImageReader failed", t)
            return@withContext false
        }
        next.setOnImageAvailableListener({ scheduleFrame() }, handler)
        val ok = ShizukuLink.resizeDisplay(id, next.surface, bw, bh, safeDpi) == true
        if (!ok) {
            runCatching { next.setOnImageAvailableListener(null, null) }
            runCatching { next.close() }
            Log.w(TAG, "resize: the shell refused ${width}x$height/$dpi (buffer ${bw}x$bh); keeping the old display")
            return@withContext false
        }
        runCatching { old.setOnImageAvailableListener(null, null) }
        runCatching { old.close() }
        synchronized(frameLock) {
            reader = next
            fullFrame?.recycle()
            fullFrame = null
            hasFrame = false
            frameTimestampNanos = 0L
        }
        imageWidth = bw
        imageHeight = bh
        lastProcessedAt = 0L
        prefs(ctx).edit().putString(KEY_SIZE, "${width}x$height/$safeDpi").apply()
        scheduleFrame()
        Log.i(TAG, "virtual display $id resized to logical ${width}x$height ${safeDpi}dpi (buffer ${bw}x$bh, rotation $rotation)")
        true
    }

    /**
     * v0.0.90 (Mika's AppsAfterTask / SettleBehind): a task that used the background display has ended. The shell
     * service decides what stays of the apps left on the display — kept ones move behind the main screen (Recents, at
     * the page the task reached; the next task resuming that app brings it back) and ones playing audio close. The
     * preview goes back to waiting; nothing is force-stopped here.
     */
    suspend fun settleAfterTask(): Result<Unit> {
        if (route != Route.VIRTUAL_DISPLAY) return Result.success(Unit)
        val id = displayId ?: return Result.success(Unit)
        return withContext(Dispatchers.IO) {
            runCatching {
                val (kept, closed, note) = ShizukuLink.settleAfterTask(id) ?: return@runCatching
                Log.i(TAG, "after task on $id: kept=$kept closed=$closed note=$note")
                _runningApp.value = null
                _usedByRun.value = false
            }.also {
                // v0.0.90 (Mika's AppMuter): the task ended (done, failed or stopped) — put every muted app's sound back.
                restoreAllMuted()
            }
        }
    }

    /** v0.0.90 (Mika's AppMuter): the task is over or the background mode goes off — every muted app's sound is back. */
    private suspend fun restoreAllMuted() {
        audioMuter.takeAll()
        runCatching { ShizukuLink.restoreAllAudio() }
    }

    /** v0.0.90: a launch that did not happen — the early mute of that app goes back right away. */
    private suspend fun undoEarlyMute(packageName: String) {
        if (audioMuter.takeEarly(packageName) && ShizukuLink.restoreAudio(packageName) == true) {
            audioMuter.noteRestored(packageName)
        }
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Result<Unit> =
        injectOrInput("swipe $x1 $y1 $x2 $y2 ${durationMs.coerceIn(50, 5000)}") { id ->
            ShizukuLink.stroke(id, x1, y1, x2, y2, durationMs.coerceIn(50, 5000))
        }.onSuccess { WorkFrameStore.publishTouch(x1, y1, x2, y2, false) }

    suspend fun longPress(x: Int, y: Int): Result<Unit> =
        injectOrInput("swipe $x $y $x $y 700") { id -> ShizukuLink.stroke(id, x, y, x, y, 700) }
            .onSuccess { WorkFrameStore.publishTouch(x, y, null, null, true) }

    /**
     * Types [text] into whatever has focus on the background display.
     *
     * v0.0.89 ("백그라운드 입력 오류로 이름을 입력하지 못해"): Korean, emoji and other non-ASCII text have no key events
     * (KeyCharacterMap — and `input text`, which uses the same map — only type ASCII), so it goes through the
     * clipboard and KEYCODE_PASTE (279) instead: the shell service puts the text on the clipboard and sends the paste
     * key in one call; when that is not available the app sets the clipboard itself and sends the key.
     */
    suspend fun text(value: String): Result<Unit> {
        val id = displayId ?: return Result.failure(
            IllegalStateException(tr("Background mode is off.", "백그라운드 모드가 꺼져 있어요.")),
        )
        if (ShizukuShellProtocol.needsClipboard(value)) {
            noteRunUse()
            if (route == Route.VIRTUAL_DISPLAY && ShizukuLink.text(id, value) == true) return Result.success(Unit)
            return pasteViaClipboard(id, value)
        }
        val escaped = value.replace("%", "%%").replace(" ", "%s").replace("'", "")
        return injectOrInput("text '$escaped'") { display -> ShizukuLink.text(display, value) }
    }

    /** v0.0.89: puts [value] on the clipboard from this app (when it may) and sends KEYCODE_PASTE into the display. */
    private suspend fun pasteViaClipboard(id: Int, value: String): Result<Unit> {
        val ctx = appContext
        val cm = ctx?.let { runCatching { it.getSystemService(android.content.ClipboardManager::class.java) }.getOrNull() }
        val saved = runCatching { cm?.primaryClip }.getOrNull()
        val put = runCatching {
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("daisy", value))
            cm != null
        }.getOrDefault(false)
        if (!put) return Result.failure(
            IllegalStateException(tr("Couldn't put the text on the clipboard", "글자를 클립보드에 올리지 못했어요")),
        )
        val direct = ShizukuLink.key(id, ShizukuShellProtocol.KEYCODE_PASTE)
        var ok = direct == true
        if (!ok) ok = ShellAccess.exec("input -d $id keyevent ${ShizukuShellProtocol.KEYCODE_PASTE}", 15_000).ok
        if (ok) delay(ShizukuShellProtocol.PASTE_SETTLE_MS)
        if (saved != null) runCatching { cm?.setPrimaryClip(saved!!) }
        return if (ok) Result.success(Unit) else Result.failure(
            IllegalStateException(tr("Couldn't type the text on the background display", "백그라운드 화면에 글자를 입력하지 못했어요")),
        )
    }

    suspend fun key(code: Int): Result<Unit> = injectOrInput("keyevent $code") { id -> ShizukuLink.key(id, code) }

    /**
     * v0.0.88 (Mika's ShellInputOps): on our own virtual display the event is injected straight into that display with
     * InputManager (a binder call, tens of ms) instead of spawning an `input -d` process (0.5-1 s). When the shell
     * service could not inject it (false) or the binder call failed (null), the shell command runs as before.
     */
    private suspend fun injectOrInput(command: String, direct: suspend (Int) -> Boolean?): Result<Unit> {
        val id = displayId ?: return Result.failure(
            IllegalStateException(tr("Background mode is off.", "백그라운드 모드가 꺼져 있어요.")),
        )
        noteRunUse()
        if (route == Route.VIRTUAL_DISPLAY) {
            if (direct(id) == true) return Result.success(Unit)
        }
        val result = ShellAccess.exec("input -d $id $command", 15_000)
        return if (result.ok) Result.success(Unit) else Result.failure(IllegalStateException(result.output.trim()))
    }
    /**
     * A picture of the background display: the newest live frame (JPEG) when there is one, else a shell screenshot
     * of the overlay display. The file goes through the app's own external files directory, which the shell user may
     * write to and the app may read.
     */
    suspend fun screenshot(context: Context, name: String = "background-display.png"): Result<ByteArray> = withContext(Dispatchers.IO) {
        val id = displayId ?: return@withContext Result.failure(
            IllegalStateException(tr("Background mode is off.", "백그라운드 모드가 꺼져 있어요.")),
        )
        WorkFrameStore.background.value?.let { frame ->
            // v0.0.84 fix: a Shizuku VirtualDisplay only delivers a frame when its screen changes, so a static
            // screen's last frame is still the current picture — keep serving it instead of saying "no picture".
            val fresh = SystemClock.uptimeMillis() - frame.at < (if (route == Route.VIRTUAL_DISPLAY) 120_000L else 5_000L)
            if (fresh) return@withContext Result.success(frame.jpeg)
        }
        if (route == Route.VIRTUAL_DISPLAY) {
            return@withContext Result.failure(IllegalStateException(tr("No picture yet", "아직 화면이 없어요")))
        }
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        if (!dir.isDirectory) dir.mkdirs()
        val file = File(dir, name)
        if (file.exists()) file.delete()
        val shot = ShellAccess.exec("screencap -d $id -p '${file.absolutePath}'", 20_000)
        if (!shot.ok) return@withContext Result.failure(IllegalStateException(shot.output.trim().ifBlank { "screencap failed" }))
        val bytes = if (file.isFile) file.readBytes() else ByteArray(0)
        if (bytes.isEmpty()) return@withContext Result.failure(IllegalStateException("the display gave no picture"))
        Result.success(bytes)
    }

    /** The displays the phone reports, one line each (for a status line). */
    suspend fun listDisplays(): String {
        val out = ShellAccess.exec("dumpsys display | grep -E 'Display [0-9]+:|mDisplayId=|overlay:' | head -n 40", 15_000)
        return out.output.trim().ifEmpty { "no display information" }
    }

    /**
     * Finds the overlay display the system created, from `dumpsys display`.
     *
     * Only the lines that carry a display's header, id and name are read, and the whole dump is searched: One UI
     * lists enough displays that the overlay can sit far below the first screenful.
     */
    private suspend fun discover(): Int? {
        val out = ShellAccess.exec(
            "dumpsys display | grep -E 'Display [0-9]+:|mDisplayId=|DisplayInfo' | cut -c1-600",
            20_000,
        ).output
        return DisplayDump.overlayDisplayId(out)
    }

    fun noShellMessage(): String = tr(
        "This needs the shell user: start Shizuku and allow Daisy there (Settings > Shizuku shell), or connect this " +
            "phone's wireless debugging once with its six-digit code (Settings > Connect wireless debugging), then " +
            "turn background mode on again.",
        "셸 권한이 필요해요. Shizuku 앱을 실행해 데이지를 허용하거나(설정 › 시주쿠(Shizuku) 셸), 설정 > 무선 디버깅 " +
            "연결에서 6자리 코드로 한 번만 연결한 뒤 백그라운드 모드를 다시 켜 주세요.",
    )

    /**
     * v0.0.97: one automatic recovery for a background display that is missing or failed (the owner: "자동복구도 같이").
     * Checks Shizuku again (the 300 ms cache is dropped), re-binds its user service and rebuilds the display once;
     * when no shell user is reachable it falls back to the user's own screen and records why. Never throws.
     */
    suspend fun autoRecover(context: Context): Recovery = withContext(Dispatchers.IO) {
        appContext = context.applicationContext
        runCatching { ShizukuLink.invalidate() }
        val shizuku = runCatching { ShizukuLink.isReady() }.getOrDefault(false)
        val up = displayId
        if (BackgroundRecovery.step(up != null, route == Route.VIRTUAL_DISPLAY, shizuku, false) == BackgroundRecovery.Step.NONE) {
            fallbackToMain = false
            return@withContext Recovery.NONE
        }
        val adb = runCatching { com.phoneuse.virtual.adb.AdbLink.isConnected() }.getOrDefault(false)
        val shell = shizuku || adb || runCatching { ShellAccess.ensureShellUser() }.getOrDefault(false)
        if (!shell) {
            fallbackToMain = true
            val why = recoveryFailureLine(context)
            _lastError.value = why
            return@withContext Recovery.FALLBACK_MAIN
        }
        // Tear the stale display down locally (the user's preferBackground setting stays as it is) and build anew.
        if (up != null && route == Route.VIRTUAL_DISPLAY) runCatching { ShizukuLink.releaseDisplay(up) }
        releaseLocal()
        displayId = null
        route = null
        _route.value = null
        _active.value = false
        val (w, h, d) = BackgroundDisplayPolicy.parseSize(prefs(context).getString(KEY_SIZE, null))
            ?: Triple(BackgroundDisplayPolicy.DEFAULT_WIDTH, BackgroundDisplayPolicy.DEFAULT_HEIGHT, BackgroundDisplayPolicy.DEFAULT_DPI)
        val rebuilt = enable(context, w, h, d)
        if (rebuilt.isSuccess) {
            fallbackToMain = false
            _lastError.value = null
            Log.i(TAG, "background display recovered (autoRecover): id=${rebuilt.getOrNull()}")
            Recovery.RECOVERED
        } else {
            fallbackToMain = true
            val why = recoveryFailureLine(context)
            _lastError.value = why
            Log.w(TAG, "background display auto recovery failed: ${rebuilt.exceptionOrNull()?.message}")
            Recovery.FALLBACK_MAIN
        }
    }

    /** The one-line reason + action after automatic recovery failed (v0.0.97). */
    fun recoveryFailureLine(context: Context): String {
        val state = runCatching { ShizukuLink.state(context) }.getOrDefault(ShizukuState.NOT_INSTALLED)
        val adb = runCatching { com.phoneuse.virtual.adb.AdbLink.isConnected() }.getOrDefault(false)
        return BackgroundRecovery.failureLine(state, withAdb = adb)
    }

    /** Shows the recovery-failure line once (toast) so the user knows why the work moved to their own screen. */
    fun notifyFallback(context: Context) {
        val line = _lastError.value ?: recoveryFailureLine(context)
        runCatching {
            Handler(android.os.Looper.getMainLooper()).post {
                runCatching { android.widget.Toast.makeText(context.applicationContext, line, android.widget.Toast.LENGTH_LONG).show() }
            }
        }
    }

    /** A new run starts: forget the previous run's fallback so the background route is tried again. */
    fun clearFallback() {
        fallbackToMain = false
    }

    /**
     * v0.0.88: a task starts on the background display without the model having to ask for it — the display is brought
     * up here when Shizuku is ready and the user prefers the background display, so the first tool call can be
     * background_open_app. Returns true when the display is up.
     */
    suspend fun ensureForTask(context: Context): Boolean {
        appContext = context.applicationContext
        if (displayId != null && route == Route.VIRTUAL_DISPLAY) return true
        val result = ensureViewerDefault(context)
        if (result) return true
        // A display made earlier by the overlay route or a stale id: try a fresh virtual display once.
        if (displayId == null && runCatching { ShizukuLink.isReady() }.getOrDefault(false)) {
            val created = enable(context)
            if (created.isSuccess) return true
            _lastError.value = created.exceptionOrNull()?.message
        }
        return displayId != null && route == Route.VIRTUAL_DISPLAY
    }

    /** Called by [BackgroundFrameFeed] when a shell screenshot failed or came back empty. */
    internal fun noteCaptureResult(ok: Boolean) {
        if (_captureFailed.value != ok) _captureFailed.value = !ok
    }

    internal fun decodeScreenshot(context: Context, file: File): Pair<ByteArray, Pair<Int, Int>>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        while (maxOf(w, h) / (sample * 2) >= VIEWER_MAX_EDGE) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull() ?: return null
        val jpeg = encodeFrame(bmp, VIEWER_MAX_EDGE, VIEWER_QUALITY)
        bmp.recycle()
        return if (jpeg != null) jpeg to (w to h) else null
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
