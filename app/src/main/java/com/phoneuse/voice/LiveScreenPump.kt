package com.phoneuse.voice

import android.os.SystemClock
import com.phoneuse.app.AppGraph
import com.phoneuse.app.LiveDeviceController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The live screen loop both real-time protocols share (v0.0.80): every [LiveFrame.TICK_MS] it checks whether the
 * screen should go up, and when it does it sends one light JPEG over the call's socket.
 *
 * The v0.0.68 loop polled the whole accessibility tree twice a second (a full snapshot plus a screenshot in
 * parallel). v0.0.80 listens to the phone instead: the accessibility service already delivers an event when an app's
 * screen changes ([LiveDeviceController.lastScreenEventAt]), so a changed screen is noticed within one tick, a still
 * screen refreshes on the timer, and a gesture or tool call can ask for the next frame at once. The own-app guard is
 * a cheap window-package read. With the flicker-free window capture (Android 14+) available a running task no longer
 * has to slow the pictures down — nothing is hidden, so nothing blinks.
 */
internal class LiveScreenPump(
    private val scope: CoroutineScope,
    /** The socket is up and the call still wants pictures. */
    private val active: () -> Boolean,
    /** A phone task is running and its dock is on the screen. */
    private val busy: () -> Boolean,
    /** Android 14+ window capture available: the ink and dock stay out of a picture without hiding. */
    private val flickerFree: () -> Boolean,
    /** Consumes a pending "next frame now" request; true when one was set. */
    private val consumeSoon: () -> Boolean,
    /** True when the screen in front may be sent (our own app's settings screen is never photographed). */
    private val maySend: suspend () -> Boolean,
    private val onSize: (width: Int, height: Int) -> Unit,
    private val capture: suspend () -> ByteArray?,
    private val send: (jpeg: ByteArray) -> Unit,
) {
    private var job: Job? = null

    fun start() {
        if (job != null) return
        job = scope.launch {
            val sends = runCatching { AppGraph.settings.screenshotMode.first() }.getOrNull()?.sendsScreenshots ?: true
            if (!sends) return@launch
            var lastAt = 0L
            var lastCaptureStarted = 0L
            while (isActive) {
                delay(LiveFrame.TICK_MS)
                if (!active()) continue
                val now = SystemClock.elapsedRealtime()
                val soon = consumeSoon()
                val eventAt = LiveDeviceController.lastScreenEventAt()
                val changed = eventAt > lastCaptureStarted
                val gap = if (busy() && !flickerFree()) LiveFrame.BUSY_GAP_MS else LiveFrame.MIN_GAP_MS
                if (!soon && !LiveFrame.due(now, lastAt, changed, gap)) continue
                if (!maySend()) continue
                lastCaptureStarted = now
                val jpeg = capture() ?: continue
                LiveDeviceController.displaySize()?.let { size -> onSize(size.first, size.second) }
                send(jpeg)
                lastAt = now
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }
}
