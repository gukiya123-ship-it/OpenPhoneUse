package com.phoneuse.service

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.phoneuse.voice.LiveFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The real-time screen stream of a plain task (v0.0.81, the owner: "화면보고 실시간으로 움직이는 스카이다이브처럼").
 *
 * While a run works the phone — a typed request on any model (CheaperInference, OpenLux, GPT Plus / PlanAuth…), or
 * the on-device voice line — this keeps the newest picture of the screen in memory at Skydive's default (1280 px on
 * the long side, JPEG quality 70). Each step then takes the cached frame at once instead of telling the phone to
 * photograph itself, hiding the overlays, waiting for a frame and scaling it on every read.
 *
 * The picture comes from the same chain a live call uses: Android 14+ window capture (flicker-free, our ink never
 * in it) → the continuous MediaProjection mirror (when the background projection is attached) → the accessibility
 * whole-screen screenshot. The loop wakes every [TICK_MS]; a screen change (the accessibility event clock) brings a
 * new frame at most once a second, an agent action asks for one right away ([requestNow]), and an idle screen is
 * refreshed every [REFRESH_MS]. Never throws and does nothing when the accessibility service is off.
 */
object TaskScreenStream {
    const val MAX_EDGE = LiveFrame.MAX_EDGE
    const val QUALITY = LiveFrame.QUALITY

    const val TICK_MS = 120L
    /** Regular cadence while the screen changes: one frame a second, like the live call. */
    const val MIN_GAP_MS = 1000L
    /** An agent action just ran: the next frame comes as soon as the UI could have moved. */
    const val ACTION_GAP_MS = 150L
    /** Nothing moved: still a fresh picture within this time. */
    const val REFRESH_MS = 3000L
    /** How old a cached frame may be and still stand in for a fresh screenshot at a step. */
    const val FRESH_MS = 2500L

    private data class Frame(val jpeg: ByteArray, val at: Long, val displayWidth: Int, val displayHeight: Int)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var frame: Frame? = null

    @Volatile
    private var blocked = false

    @Volatile
    private var requestedAt = 0L

    @Volatile
    private var running = false

    private var job: Job? = null

    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    fun isRunning(): Boolean = running && job?.isActive == true

    /** The newest frame if it is no older than [maxAgeMs], else null. */
    fun latest(maxAgeMs: Long = FRESH_MS): ByteArray? {
        val f = frame ?: return null
        return if (SystemClock.uptimeMillis() - f.at <= maxAgeMs) f.jpeg else null
    }

    /** The display size (pixels) the cached frame was taken from, for mark scaling. */
    fun latestDisplaySize(): Pair<Int, Int>? = frame?.let { it.displayWidth to it.displayHeight }

    /** True/False once a frame or a refusal is known; null before the first capture attempt. */
    fun lastBlocked(): Boolean? = when {
        frame != null -> false
        blocked -> true
        else -> null
    }

    fun ageMs(): Long = frame?.let { SystemClock.uptimeMillis() - it.at } ?: Long.MAX_VALUE

    /** The agent just acted (or is about to read): grab the next frame right away. */
    fun requestNow() {
        requestedAt = SystemClock.uptimeMillis()
    }

    fun start(scope: CoroutineScope) {
        if (isRunning()) return
        requestedAt = 0L
        frame = null
        blocked = false
        running = true
        // v0.0.84: the tablet viewer's live mirror and the last-completed preview follow this stream, and a new run
        // forgets the previous run's background-display use and marker.
        WorkFrameStore.clearMain()
        WorkFrameStore.clearMarker()
        WorkFrameStore.clearPc()
        runCatching { com.phoneuse.virtual.BackgroundDisplay.resetRunUse() }
        // v0.0.82: a plain task is its own screen session too. When the mirror is off and Android 14+ window capture
        // cannot run, the system's screen-share consent goes up once so the 1 fps mirror attaches at once; with the
        // window capture ready or the mirror already attached nothing pops up, and a refusal falls back to the
        // accessibility screenshot that is already running. A call in progress has asked for itself already.
        val ctx = appContext
        val inCall = runCatching { com.phoneuse.voice.CallSession.state.value.active }.getOrDefault(false)
        if (ctx != null && !inCall) {
            CallProjection.reset()
            runCatching { CallProjection.maybeStart(ctx) }
        }
        job = scope.launch(Dispatchers.Default) { loop() }
    }

    fun stop() {
        job?.cancel()
        job = null
        running = false
        // The last picture stays in WorkFrameStore.lastCompleted for the viewer's idle preview.
        WorkFrameStore.markCompleted()
        frame = null
        blocked = false
        // The task session is over: the next task may ask once again (unless a call still owns the session).
        val inCall = runCatching { com.phoneuse.voice.CallSession.state.value.active }.getOrDefault(false)
        if (!inCall) CallProjection.reset()
    }

    /** Waits up to [timeoutMs] for a frame newer than [sinceMs] (a capture that started after the caller asked). */
    suspend fun awaitFresh(sinceMs: Long, timeoutMs: Long): ByteArray? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val f = frame
            if (f != null && f.at > sinceMs) return f.jpeg
            delay(20)
        }
        return null
    }

    private suspend fun loop(): Unit = coroutineScope {
        var lastEvent = Long.MIN_VALUE
        var lastAttempt = 0L
        while (currentCoroutineContext().isActive) {
            val now = SystemClock.uptimeMillis()
            val svc = PhoneUseAccessibilityService.instance?.takeIf { it.isConnectionLive() }
            val ev = runCatching { svc?.idleWaiter?.lastEventAt }.getOrNull() ?: 0L
            val urgent = requestedAt > lastAttempt
            val changed = ev != lastEvent
            val due = when {
                svc == null -> false
                frame == null -> lastAttempt == 0L || now - lastAttempt >= 300L
                urgent -> now - lastAttempt >= ACTION_GAP_MS
                changed && now - lastAttempt >= MIN_GAP_MS -> true
                now - lastAttempt >= REFRESH_MS -> true
                else -> false
            }
            if (due) {
                lastAttempt = now
                lastEvent = ev
                val jpeg = runCatching { svc!!.controller.rawFrame(MAX_EDGE, QUALITY) }.getOrNull()
                if (jpeg != null) {
                    val size = runCatching { svc!!.controller.displaySize() }.getOrNull() ?: (1080 to 2400)
                    frame = Frame(jpeg, SystemClock.uptimeMillis(), size.first, size.second)
                    blocked = false
                    WorkFrameStore.publishMain(jpeg, size.first, size.second)
                } else {
                    blocked = true
                }
            }
            delay(TICK_MS)
        }
    }

    /** For tests: whether the build routes a frame through window capture first (Android 14+). */
    fun prefersWindowCapture(sdk: Int = Build.VERSION.SDK_INT): Boolean =
        sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
}
