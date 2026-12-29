package com.phoneuse.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pure decisions of the flicker-free live-screen capture (v0.0.80): which windows to photograph, at what size, and
 * where each window lands on the full-display frame. Kept without Android types so the rules can be checked on the
 * JVM.
 *
 * Android 14 (API 34) lets an accessibility service take a screenshot of one window at a time
 * (`AccessibilityService.takeScreenshotOfWindow`). Photographing the app's own window instead of the whole display
 * means the click-through ink layer and the dock are **not** in the picture — nothing has to be hidden, so the live
 * call's screen never blinks, which is the same capture route Skydive/DroidDive uses on Android 14+.
 */
object WindowCapturePolicy {
    const val TYPE_APPLICATION = 1
    const val TYPE_INPUT_METHOD = 2
    const val TYPE_SYSTEM = 3

    /** One visible window as the accessibility service lists it. [bounds] is left, top, right, bottom. */
    data class Window(
        val id: Int,
        val type: Int,
        val packageName: String?,
        val layer: Int,
        val bounds: IntArray,
        val visible: Boolean = true,
        val title: String? = null,
    ) {
        override fun equals(other: Any?): Boolean =
            other is Window && id == other.id && type == other.type && packageName == other.packageName &&
                layer == other.layer && bounds.contentEquals(other.bounds) && visible == other.visible && title == other.title

        override fun hashCode(): Int = listOf(id, type, packageName, layer, visible, title).hashCode() * 31 + bounds.contentHashCode()
    }

    /**
     * The windows that go into one composited frame, in drawing order: the app and system windows (bottom to top by
     * layer), then the keyboard/dialog over them. Our own windows (package match — including the SYSTEM_ALERT_WINDOW
     * ink layer, which Android reports as a system window) and accessibility/magnification overlays and dividers are
     * left out. An empty list when no app window is visible (nothing to photograph).
     */
    fun select(windows: List<Window>, ownPackage: String): List<Window> {
        val usable = windows.filter {
            it.visible && it.bounds[2] - it.bounds[0] > 1 && it.bounds[3] - it.bounds[1] > 1 &&
                (it.type == TYPE_APPLICATION || it.type == TYPE_INPUT_METHOD || it.type == TYPE_SYSTEM) &&
                !(it.packageName != null && ownPackage.isNotBlank() && it.packageName == ownPackage) &&
                it.title != OWN_INK_TITLE
        }
        if (usable.none { it.type == TYPE_APPLICATION }) return emptyList()
        return usable.sortedWith(compareBy({ if (it.type == TYPE_INPUT_METHOD) 1 else 0 }, { it.layer }, { it.id }))
    }

    /** The title of [com.phoneuse.overlay.OverlayInk]'s window (the same title [com.phoneuse.overlay.GuideOverlay] uses). */
    const val OWN_INK_TITLE = "PhoneUse guide"

    /**
     * The output frame size for a display of [width]×[height]: at most [maxLongSide] on its longest side (v0.0.81,
     * Skydive's 1280 px), keeping the aspect ratio. A 1080×2400 portrait phone becomes 576×1280.
     */
    fun scaledSize(width: Int, height: Int, maxLongSide: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1 to 1
        val long = maxOf(width, height)
        if (maxLongSide <= 0 || long <= maxLongSide) return width to height
        val outW = (width.toLong() * maxLongSide / long).toInt().coerceAtLeast(1)
        val outH = (height.toLong() * maxLongSide / long).toInt().coerceAtLeast(1)
        return outW to outH
    }

    /** A window's bounds on the scaled output frame: left, top, right, bottom. */
    fun destRect(bounds: IntArray, fullW: Int, fullH: Int, outW: Int, outH: Int): IntArray {
        if (fullW <= 0 || fullH <= 0) return intArrayOf(0, 0, outW, outH)
        val l = (bounds[0].toLong() * outW / fullW).toInt().coerceIn(0, outW)
        val t = (bounds[1].toLong() * outH / fullH).toInt().coerceIn(0, outH)
        val r = (bounds[2].toLong() * outW / fullW).toInt().coerceIn(0, outW)
        val b = (bounds[3].toLong() * outH / fullH).toInt().coerceIn(0, outH)
        return intArrayOf(l, t, maxOf(l, r), maxOf(t, b))
    }
}

/**
 * The Android side of the window capture (API 34+). Returns null on any failure or on an older phone, so the caller
 * falls back to the MediaProjection mirror and then to the whole-display accessibility screenshot.
 */
object WindowCapture {
    private const val TAG = "PhoneUseWindowCapture"
    private const val SHOT_TIMEOUT_MS = 700L

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "opu-wincap").apply { isDaemon = true } }

    fun available(service: AccessibilityService): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    suspend fun captureJpeg(service: AccessibilityService, maxLongSide: Int, quality: Int): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return try {
            captureLocked(service, maxLongSide, quality)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.d(TAG, "window capture failed (${t.javaClass.simpleName})")
            null
        }
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun captureLocked(service: AccessibilityService, maxLongSide: Int, quality: Int): ByteArray? {
        val raw = runCatching { service.windows }.getOrNull() ?: return null
        val own = service.packageName
        val listed = ArrayList<WindowCapturePolicy.Window>(raw.size)
        val rect = Rect()
        for (w in raw) {
            val root = runCatching { w.root }.getOrNull()
            val pkg = runCatching { root?.packageName?.toString() }.getOrNull()
            runCatching { root?.recycle() }
            w.getBoundsInScreen(rect)
            listed += WindowCapturePolicy.Window(
                id = w.id,
                type = w.type,
                packageName = pkg,
                layer = runCatching { w.layer }.getOrDefault(0),
                bounds = intArrayOf(rect.left, rect.top, rect.right, rect.bottom),
                title = runCatching { w.title?.toString() }.getOrNull(),
            )
        }
        val selected = WindowCapturePolicy.select(listed, own)
        if (selected.isEmpty()) return null
        val (fullW, fullH) = fullDisplay(service)
        val (outW, outH) = WindowCapturePolicy.scaledSize(fullW, fullH, maxLongSide)
        return withContext(Dispatchers.Default) {
            val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(out)
                canvas.drawColor(Color.BLACK)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                var appCaptured = false
                for (win in selected) {
                    val shot = shot(service, win.id) ?: continue
                    try {
                        val d = WindowCapturePolicy.destRect(win.bounds, fullW, fullH, outW, outH)
                        if (d[2] > d[0] && d[3] > d[1]) {
                            canvas.drawBitmap(shot, null, Rect(d[0], d[1], d[2], d[3]), paint)
                        }
                        if (win.type == WindowCapturePolicy.TYPE_APPLICATION) appCaptured = true
                    } finally {
                        runCatching { shot.recycle() }
                    }
                }
                if (!appCaptured) return@withContext null
                val bytes = ByteArrayOutputStream()
                out.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(20, 90), bytes)
                bytes.toByteArray()
            } finally {
                runCatching { out.recycle() }
            }
        }
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun shot(service: AccessibilityService, windowId: Int): Bitmap? =
        withTimeoutOrNull(SHOT_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                try {
                    service.takeScreenshotOfWindow(
                        windowId,
                        executor,
                        object : AccessibilityService.TakeScreenshotCallback {
                            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                                val buffer = screenshot.hardwareBuffer
                                val out: Bitmap? = try {
                                    val hw = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                    hw?.copy(Bitmap.Config.ARGB_8888, false)
                                } catch (_: Throwable) {
                                    null
                                } finally {
                                    runCatching { buffer.close() }
                                }
                                if (cont.isActive) cont.resume(out) else runCatching { out?.recycle() }
                            }

                            override fun onFailure(errorCode: Int) {
                                if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW)
                                    com.phoneuse.overlay.JoyOverlay.protectedWindow(windowId)
                                if (cont.isActive) cont.resume(null)
                            }
                        },
                    )
                } catch (_: Throwable) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }

    private fun fullDisplay(service: AccessibilityService): Pair<Int, Int> {
        val wm = service.getSystemService(WindowManager::class.java)
        val bounds = runCatching { wm?.currentWindowMetrics?.bounds }.getOrNull()
        if (bounds != null && bounds.width() > 0 && bounds.height() > 0) return bounds.width() to bounds.height()
        val m = service.resources.displayMetrics
        return m.widthPixels to m.heightPixels
    }
}
