package com.phoneuse.virtual

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.PixelFormat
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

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

    private const val VIRTUAL_FRAME_GAP_MS = 120L
    private const val VIEWER_MAX_EDGE = 720
    private const val VIEWER_QUALITY = 70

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

    @Volatile
    private var appContext: Context? = null

    private var reader: ImageReader? = null
    private var readerThread: HandlerThread? = null
    private var lastVirtualFrameAt = 0L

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
            imageReader.setOnImageAvailableListener({ r -> pumpVirtual(r) }, handler)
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
            lastVirtualFrameAt = 0L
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

    /** The ImageReader's callback: copies the latest frame (padding rows skipped), turns it upright, and publishes it. */
    private fun pumpVirtual(imageReader: ImageReader) {
        val image = runCatching { imageReader.acquireLatestImage() }.getOrNull() ?: return
        try {
            val now = SystemClock.uptimeMillis()
            if (now - lastVirtualFrameAt < VIRTUAL_FRAME_GAP_MS) return
            lastVirtualFrameAt = now
            val bmp = imageToBitmap(image) ?: return
            val ctx = appContext
            val id = displayId ?: 0
            val rotation: Int = runCatching {
                ctx?.getSystemService(DisplayManager::class.java)?.getDisplay(id)?.rotation ?: Surface.ROTATION_0
            }.getOrDefault(Surface.ROTATION_0)
            val upright = uprightBitmap(bmp, BackgroundDisplayPolicy.uprightDegrees(rotation))
            if (upright !== bmp) bmp.recycle()
            val (displayW, displayH) = BackgroundDisplayPolicy.uprightSize(upright.width, upright.height, 0)
            val jpeg = encodeFrame(upright, VIEWER_MAX_EDGE, VIEWER_QUALITY)
            upright.recycle()
            if (jpeg != null) {
                WorkFrameStore.publishBackground(jpeg, displayW, displayH)
                if (_captureFailed.value) _captureFailed.value = false
            }
        } catch (t: Throwable) {
            Log.w(TAG, "background frame failed", t)
        } finally {
            runCatching { image.close() }
        }
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride <= 0) return null
        val rowPadding = rowStride - pixelStride * image.width
        val padded = Bitmap.createBitmap(image.width + rowPadding / pixelStride, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        if (padded.width != image.width) {
            val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
            padded.recycle()
            return cropped
        }
        return padded
    }

    private fun uprightBitmap(bmp: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return bmp
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        return rotated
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
        readerThread?.quitSafely()
        readerThread = null
        WorkFrameStore.clearBackground()
        WorkFrameStore.clearMarker()
        _captureFailed.value = false
    }

    /** Starts [packageName] on the background display, from its launcher activity. */
    suspend fun openApp(packageName: String): Result<String> {
        val id = displayId ?: return Result.failure(IllegalStateException(tr("Background mode is off.", "백그라운드 모드가 꺼져 있어요.")))
        noteRunUse()
        if (route == Route.VIRTUAL_DISPLAY) {
            val code = ShizukuLink.startApp(id, packageName)
            return when (code) {
                ShizukuShellProtocol.APP_STARTED -> {
                    _runningApp.value = packageName
                    Result.success(packageName)
                }
                ShizukuShellProtocol.APP_IN_USE_ON_MAIN -> Result.failure(
                    IllegalStateException(
                        tr(
                            "$packageName is open on your screen right now — moving it to the background would take it away. Close it there first, or work on the current screen.",
                            "$packageName 이(가) 지금 사용자 화면에 떠 있어서 백그라운드로 옮기면 화면을 가져가게 돼요. 메인 화면에서 닫거나 현재 화면에서 작업하세요.",
                        ),
                    ),
                )
                ShizukuShellProtocol.APP_NOT_FOUND -> Result.failure(IllegalStateException("no launcher activity for $packageName"))
                null -> Result.failure(IllegalStateException(tr("The Shizuku connection was lost.", "시주쿠 연결이 끊겼어요.")))
                else -> Result.failure(IllegalStateException(tr("Couldn't start $packageName on the background display", "백그라운드 화면에서 $packageName 을(를) 시작하지 못했어요")))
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
        input("tap $x $y").onSuccess { WorkFrameStore.publishTouch(x, y, null, null, false) }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Result<Unit> =
        input("swipe $x1 $y1 $x2 $y2 ${durationMs.coerceIn(50, 5000)}")
            .onSuccess { WorkFrameStore.publishTouch(x1, y1, x2, y2, false) }

    suspend fun longPress(x: Int, y: Int): Result<Unit> =
        input("swipe $x $y $x $y 700").onSuccess { WorkFrameStore.publishTouch(x, y, null, null, true) }

    /** Types [text] into whatever has focus on the background display. */
    suspend fun text(value: String): Result<Unit> {
        val escaped = value.replace("%", "%%").replace(" ", "%s").replace("'", "")
        return input("text '$escaped'")
    }

    suspend fun key(code: Int): Result<Unit> = input("keyevent $code")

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

    private suspend fun input(command: String): Result<Unit> {
        val id = displayId ?: return Result.failure(
            IllegalStateException(tr("Background mode is off.", "백그라운드 모드가 꺼져 있어요.")),
        )
        noteRunUse()
        val result = ShellAccess.exec("input -d $id $command", 15_000)
        return if (result.ok) Result.success(Unit) else Result.failure(IllegalStateException(result.output.trim()))
    }

    fun noShellMessage(): String = tr(
        "This needs the shell user: start Shizuku and allow Daisy there (Settings > Shizuku shell), or connect this " +
            "phone's wireless debugging once with its six-digit code (Settings > Connect wireless debugging), then " +
            "turn background mode on again.",
        "셸 권한이 필요해요. Shizuku 앱을 실행해 데이지를 허용하거나(설정 › 시주쿠(Shizuku) 셸), 설정 > 무선 디버깅 " +
            "연결에서 6자리 코드로 한 번만 연결한 뒤 백그라운드 모드를 다시 켜 주세요.",
    )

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
