package com.phoneuse.virtual

import android.content.Context
import com.phoneuse.service.WorkFrameStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The live feed of the overlay-display route (v0.0.84): while [BackgroundDisplay.route] is OVERLAY_DISPLAY, takes a
 * shell screenshot of that display every [POLL_MS] (`screencap -d <id>`), scales it to the viewer's size and
 * publishes it to [WorkFrameStore.background]. The Shizuku VirtualDisplay route does not use this: its frames arrive
 * in the app's own ImageReader.
 *
 * Two empty or failed captures in a row mark the background capture as failed, so the viewer shows the fallback
 * notice and the main-screen mirror instead of a frozen picture.
 */
object BackgroundFrameFeed {
    const val POLL_MS = 900L
    private const val FAIL_LIMIT = 2

    @Volatile
    private var appContext: Context? = null
    private var job: Job? = null

    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    fun isRunning(): Boolean = job?.isActive == true

    fun start(scope: CoroutineScope) {
        if (isRunning()) return
        job = scope.launch(Dispatchers.IO) { loop() }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun loop() {
        var failures = 0
        while (currentCoroutineContext().isActive) {
            val ctx = appContext
            val id = BackgroundDisplay.displayId
            if (ctx != null && id != null && BackgroundDisplay.route == BackgroundDisplay.Route.OVERLAY_DISPLAY) {
                val shot = capture(ctx, id)
                if (shot != null) {
                    failures = 0
                    WorkFrameStore.publishBackground(shot.first, shot.second.first, shot.second.second)
                    BackgroundDisplay.noteCaptureResult(true)
                } else {
                    failures++
                    if (failures >= FAIL_LIMIT) BackgroundDisplay.noteCaptureResult(false)
                }
            }
            delay(POLL_MS)
        }
    }

    private suspend fun capture(context: Context, id: Int): Pair<ByteArray, Pair<Int, Int>>? {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        if (!dir.isDirectory) dir.mkdirs()
        val file = File(dir, "background-feed.png")
        runCatching { if (file.exists()) file.delete() }
        val result = ShellAccess.exec("screencap -d $id -p '${file.absolutePath}'", 8_000)
        if (!result.ok) return null
        val decoded = BackgroundDisplay.decodeScreenshot(context, file)
        runCatching { file.delete() }
        return decoded
    }
}
