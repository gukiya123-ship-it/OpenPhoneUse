package com.phoneuse.service
import kotlinx.coroutines.flow.first

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One display the phone has, as DisplayManager reports it. */
data class DisplayInfo(
    val id: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val state: Int,
    val isDefault: Boolean,
)

/**
 * A screen the app can read without the accessibility service: a VirtualDisplay mirrored from the phone's own
 * display through a MediaProjection the user allowed once.
 *
 * This is the background half of the screenshot tools. It matters where the accessibility tree cannot help (a game,
 * a secure surface that still allows capture, a second display shown on a monitor over wireless debugging), and it
 * keeps working when another app is in front, because nothing is drawn by us — the projection mirrors the display.
 *
 * v0.0.80: the mirror is a **continuous stream**. The ImageReader keeps the newest frame and [latestJpeg] hands it
 * out at once (scale + JPEG on a background dispatcher), so a live call gets screen pictures without paying for a
 * new accessibility screenshot every second — the MediaProjection half of Skydive/DroidDive's live capture. The
 * projection's lifecycle callback is registered before the first `createVirtualDisplay` (required on Android 14+)
 * and an `onStop` from the system releases the mirror and tells the service ([onStopped]), so a revoked projection
 * can no longer throw through a screenshot or leave a dead mirror behind.
 *
 * The projection itself lives as long as [ProjectionService]'s foreground notification; the consent comes from
 * [ProjectionPermissionActivity]. Nothing is captured until then.
 */
object VirtualDisplaySupport {
    private const val TAG = "PhoneUse"
    const val DEFAULT_MAX_AGE_MS = 1_500L

    /** The projection the user allowed, or null. Set by [ProjectionService]. */
    @Volatile
    var projection: MediaProjection? = null
        private set

    /** Called when the system ends the projection (user revoked it, another app took the capture slot). */
    @Volatile
    var onStopped: (() -> Unit)? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var mirror: Mirror? = null

    private var projectionCallback: MediaProjection.Callback? = null

    private val frameLock = Any()
    private val frameVersion = kotlinx.coroutines.flow.MutableStateFlow(0L)
    private var cached: Triple<Int, Int, ByteArray>? = null

    @Volatile
    private var latestBitmap: Bitmap? = null

    @Volatile
    private var latestAt = 0L

    /** Whether a live projection is attached right now. */
    fun isActive(): Boolean = projection != null

    /** Attaches [mediaProjection] (from [ProjectionService]) and registers its lifecycle callback. */
    @Synchronized
    fun attach(mediaProjection: MediaProjection?, context: Context? = null) {
        release()
        unregisterCallback()
        if (context != null) appContext = context.applicationContext
        projection = mediaProjection
        if (mediaProjection == null) return
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                // The system ended the capture (revoked, replaced): drop everything so the next frame falls back.
                onProjectionStopped()
            }
        }
        try {
            // Android 14+ requires a callback registered before the first createVirtualDisplay call.
            mediaProjection.registerCallback(callback, Handler(Looper.getMainLooper()))
            projectionCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "media projection callback could not be registered", e)
            projection = null
        }
    }

    private fun unregisterCallback() {
        val p = projection
        val cb = projectionCallback
        if (p != null && cb != null) runCatching { p.unregisterCallback(cb) }
        projectionCallback = null
    }

    private fun onProjectionStopped() {
        release()
        projection = null
        projectionCallback = null
        val cb = onStopped
        runCatching { cb?.invoke() }
    }

    /** The displays this phone has: the built-in one, and any created for a monitor or a cast. */
    fun displays(context: Context): List<DisplayInfo> {
        val manager = context.getSystemService(DisplayManager::class.java) ?: return emptyList()
        val defaultId = context.getSystemService(WindowManager::class.java)?.defaultDisplay?.displayId ?: 0
        return manager.displays.map { d ->
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            d.getRealMetrics(metrics)
            DisplayInfo(
                id = d.displayId,
                name = d.name ?: "display ${d.displayId}",
                width = metrics.widthPixels,
                height = metrics.heightPixels,
                state = d.state,
                isDefault = d.displayId == defaultId,
            )
        }
    }

    /**
     * The newest frame of the continuous mirror as a scaled JPEG, or null when no projection is attached, no frame
     * has arrived yet, or the newest one is older than [maxAgeMs] (a frozen mirror is not shown as a live picture).
     * Non-blocking compared with a fresh capture: the VirtualDisplay captures in the background and this only reads
     * the frame it already has.
     */
    suspend fun latestJpeg(
        maxEdge: Int = 1280,
        quality: Int = 70,
        maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
        context: Context? = appContext,
    ): ByteArray? {
        if (projection == null) return null
        if (mirror == null && context != null) startMirror(context)
        val now = SystemClock.elapsedRealtime()
        return withContext(Dispatchers.Default) {
            synchronized(frameLock) {
                val bmp = latestBitmap ?: return@withContext null
                if (now - latestAt > maxAgeMs) return@withContext null
                cached?.takeIf { it.first == maxEdge && it.second == quality }?.third
                    ?: encode(bmp, maxEdge, quality).also { cached = Triple(maxEdge, quality, it) }
            }
        }
    }

    /**
     * A JPEG of the mirrored display, or null when the user has not allowed projection (yet) or the display refuses
     * capture. [maxEdge] scales the picture down the way the accessibility screenshots are scaled.
     */
    suspend fun captureJpeg(context: Context, maxEdge: Int = 1280, timeoutMs: Long = 3000): ByteArray? {
        if (projection == null) return null
        latestJpeg(maxEdge = maxEdge, quality = 70, maxAgeMs = maxOf(timeoutMs, 1_000L), context = context)?.let { return it }
        // The mirror may only have just been created: wait a little for its first frame.
        return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            frameVersion.first { latestBitmap != null }
            latestJpeg(maxEdge, 70, maxOf(timeoutMs, 1000L), context)
        }
    }

    private fun encode(bitmap: Bitmap, maxEdge: Int, quality: Int): ByteArray {
        val longest = maxOf(bitmap.width, bitmap.height)
        val edge = maxEdge.coerceIn(160, 2400)
        val scaled = if (longest > edge) {
            val f = edge.toFloat() / longest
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
        return out.toByteArray()
    }

    internal fun warmMirror(context: Context) { startMirror(context) }

    @Synchronized

    private fun startMirror(context: Context): Mirror? {
        val p = projection ?: return null
        val existing = mirror
        if (existing != null) return existing
        val metrics = context.resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        if (width <= 0 || height <= 0) return null
        val density = metrics.densityDpi
        val thread = HandlerThread("opu-mirror").also { it.start() }
        val handler = Handler(thread.looper)
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener({ r -> pump(r) }, handler)
        val display = try {
            p.createVirtualDisplay(
                "opu-mirror",
                width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface, null, handler,
            )
        } catch (e: Exception) {
            Log.w(TAG, "virtual display for the mirror could not be created", e)
            runCatching { reader.close() }
            thread.quitSafely()
            return null
        } ?: run {
            runCatching { reader.close() }
            thread.quitSafely()
            return null
        }
        return Mirror(display, reader, thread, width, height).also { mirror = it }
    }

    /** The ImageReader's callback: keeps only the newest frame, so the mirror never falls behind. */
    private fun pump(reader: ImageReader) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            val bmp = toBitmap(image) ?: return
            synchronized(frameLock) {
                if (projection == null || mirror?.reader !== reader) {
                    bmp.recycle()
                    return
                }
                if (latestBitmap?.sameAs(bmp) == true) {
                    latestAt = SystemClock.elapsedRealtime()
                    bmp.recycle()
                    return
                }
                cached = null
                latestBitmap?.recycle()
                latestBitmap = bmp
                latestAt = SystemClock.elapsedRealtime()
                frameVersion.value++
            }
        } catch (_: Throwable) {
            // A frame that cannot be copied is skipped; the next one comes in a moment.
        } finally {
            runCatching { image.close() }
        }
    }

    /** RGBA_8888 with a row stride that may include padding; the copy skips the padding. */
    private fun toBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride <= 0) return null
        val rowPadding = rowStride - pixelStride * image.width
        val bitmap = Bitmap.createBitmap(image.width + rowPadding / pixelStride, image.height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(buffer)
        if (bitmap.width != image.width) {
            val cropped = Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height)
            bitmap.recycle()
            return cropped
        }
        return bitmap
    }

    /** Ends the mirror and drops the cached frame; the projection stays until [attach] replaces it or the service stops. */
    @Synchronized
    fun release() {
        mirror?.close()
        mirror = null
        synchronized(frameLock) {
            latestBitmap?.recycle()
            latestBitmap = null
            cached = null
            latestAt = 0L
        }
    }

    private class Mirror(
        private val display: VirtualDisplay,
        val reader: ImageReader,
        private val thread: HandlerThread,
        val width: Int,
        val height: Int,
    ) {
        fun close() {
            runCatching { display.release() }
            runCatching { reader.close() }
            runCatching { thread.quitSafely() }
        }
    }
}
