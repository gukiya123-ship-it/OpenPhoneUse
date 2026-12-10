package com.phoneuse.service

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
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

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
 * The projection itself lives as long as [ProjectionService]'s foreground notification; the consent comes from
 * [ProjectionPermissionActivity]. Nothing is captured until then.
 */
object VirtualDisplaySupport {
    /** The projection the user allowed, or null. Set by [ProjectionService]. */
    @Volatile
    var projection: MediaProjection? = null
        private set

    @Volatile
    private var mirror: Mirror? = null

    fun attach(mediaProjection: MediaProjection?) {
        release()
        projection = mediaProjection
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
     * A JPEG of the mirrored display, or null when the user has not allowed projection (yet) or the display refuses
     * capture. [maxEdge] scales the picture down the way the accessibility screenshots are scaled.
     */
    suspend fun captureJpeg(context: Context, maxEdge: Int = 1280, timeoutMs: Long = 3000): ByteArray? {
        if (projection == null) return null
        val bitmap = captureBitmap(context, timeoutMs) ?: return null
        val longest = maxOf(bitmap.width, bitmap.height)
        val scaled = if (longest > maxEdge) {
            val f = maxEdge.toFloat() / longest
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * f).toInt().coerceAtLeast(1), (bitmap.height * f).toInt().coerceAtLeast(1), true)
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
        if (scaled !== bitmap) scaled.recycle()
        bitmap.recycle()
        return out.toByteArray()
    }

    private suspend fun captureBitmap(context: Context, timeoutMs: Long): Bitmap? = withContext(Dispatchers.Default) {
        val m = mirror ?: startMirror(context) ?: return@withContext null
        try {
            m.latest(timeoutMs)
        } catch (e: Exception) {
            null
        }
    }

    private fun startMirror(context: Context): Mirror? {
        val p = projection ?: return null
        val metrics = context.resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi
        val thread = HandlerThread("opu-mirror").also { it.start() }
        val handler = Handler(thread.looper)
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        val display = try {
            p.createVirtualDisplay(
                "opu-mirror",
                width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface, null, handler,
            )
        } catch (e: Exception) {
            reader.close()
            thread.quitSafely()
            return null
        } ?: run {
            reader.close()
            thread.quitSafely()
            return null
        }
        return Mirror(display, reader, width, height).also { mirror = it }
    }

    /** Ends the mirror; the projection stays until [attach] replaces it or the service stops. */
    fun release() {
        mirror?.close()
        mirror = null
    }

    private class Mirror(
        private val display: VirtualDisplay,
        private val reader: ImageReader,
        private val width: Int,
        private val height: Int,
    ) {
        private var last: Image? = null

        suspend fun latest(timeoutMs: Long): Bitmap? {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val image = reader.acquireLatestImage() ?: run {
                    delay(120)
                    null
                } ?: continue
                try {
                    return toBitmap(image)
                } finally {
                    image.close()
                }
            }
            return null
        }

        /** RGBA_8888 with a row stride that may include padding; the copy skips the padding. */
        private fun toBitmap(image: Image): Bitmap? {
            val plane = image.planes.firstOrNull() ?: return null
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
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

        fun close() {
            try {
                display.release()
            } catch (_: Exception) {
            }
            try {
                reader.close()
            } catch (_: Exception) {
            }
            last?.close()
            last = null
        }
    }
}
