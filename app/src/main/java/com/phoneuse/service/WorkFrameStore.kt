package com.phoneuse.service

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Which screen a live work frame came from. */
enum class WorkFrameSource { MAIN, BACKGROUND, PC }

/**
 * One live picture of the screen Daisy is working on (v0.0.84), as JPEG bytes, with the size of the display it was
 * taken from in display pixels (the coordinate space of the agent's taps and element outlines).
 */
data class WorkFrame(
    val jpeg: ByteArray,
    val displayWidth: Int,
    val displayHeight: Int,
    val at: Long,
    val source: WorkFrameSource,
)

/** The agent's last touch or acted-on element, in the display pixels of the frame it belongs to. */
data class WorkMarker(
    val id: Long,
    val x: Float,
    val y: Float,
    val x2: Float? = null,
    val y2: Float? = null,
    /** left, top, right, bottom of the acted-on element (an ActionSpot), when it is an element rather than a point. */
    val rect: List<Float>? = null,
    val label: String? = null,
    val verb: String? = null,
    val at: Long = 0L,
)

/**
 * The frames the task workspace (v0.0.84: the tablet split view's right pane and the phone's mini card) draws from.
 *
 * [main] is the newest frame of [TaskScreenStream] (the phone's own screen while a task works on it);
 * [background] is the newest frame of the second screen ([com.phoneuse.virtual.BackgroundDisplay]) — either the
 * app-side ImageReader of the Shizuku VirtualDisplay or the overlay display's shell screenshot. [lastCompleted]
 * keeps the last main frame after a task ends, so the idle viewer can preview what the last task showed.
 */
object WorkFrameStore {
    private val _main = MutableStateFlow<WorkFrame?>(null)
    private val _background = MutableStateFlow<WorkFrame?>(null)
    private val _pc = MutableStateFlow<WorkFrame?>(null)
    private val _lastCompleted = MutableStateFlow<WorkFrame?>(null)
    private val _marker = MutableStateFlow<WorkMarker?>(null)

    val main: StateFlow<WorkFrame?> = _main.asStateFlow()
    val background: StateFlow<WorkFrame?> = _background.asStateFlow()

    /** v0.0.84: the newest PC screenshot (pc_screenshot / pc_screen) for the task viewer. */
    val pc: StateFlow<WorkFrame?> = _pc.asStateFlow()
    val lastCompleted: StateFlow<WorkFrame?> = _lastCompleted.asStateFlow()
    val marker: StateFlow<WorkMarker?> = _marker.asStateFlow()

    /** The uptime clock (elapsedRealtime can be injected by a unit test). */
    internal var clock: () -> Long = { SystemClock.uptimeMillis() }

    fun publishMain(jpeg: ByteArray, displayWidth: Int, displayHeight: Int) {
        if (jpeg.isEmpty()) return
        _main.value = WorkFrame(jpeg, displayWidth, displayHeight, clock(), WorkFrameSource.MAIN)
    }

    fun publishBackground(jpeg: ByteArray, displayWidth: Int, displayHeight: Int) {
        if (jpeg.isEmpty()) return
        _background.value = WorkFrame(jpeg, displayWidth, displayHeight, clock(), WorkFrameSource.BACKGROUND)
    }

    fun clearMain() {
        _main.value = null
    }

    fun clearBackground() {
        _background.value = null
        _marker.value = null
    }

    fun publishPc(jpeg: ByteArray, displayWidth: Int, displayHeight: Int) {
        if (jpeg.isEmpty()) return
        _pc.value = WorkFrame(jpeg, displayWidth, displayHeight, clock(), WorkFrameSource.PC)
    }

    fun clearPc() {
        _pc.value = null
    }

    /** The main task ended: its last frame stays as the completed preview, the live slot is emptied. */
    fun markCompleted() {
        _main.value?.let { _lastCompleted.value = it }
        _main.value = null
    }

    fun publishTouch(x: Int, y: Int, x2: Int?, y2: Int?, long: Boolean) {
        _marker.value = WorkMarker(
            id = clock(),
            x = x.toFloat(),
            y = y.toFloat(),
            x2 = x2?.toFloat(),
            y2 = y2?.toFloat(),
            at = clock(),
        )
    }

    fun publishAction(left: Int, top: Int, right: Int, bottom: Int, label: String?, verb: String?) {
        if (right <= left || bottom <= top) return
        _marker.value = WorkMarker(
            id = clock(),
            x = (left + right) / 2f,
            y = (top + bottom) / 2f,
            rect = listOf(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()),
            label = label,
            verb = verb,
            at = clock(),
        )
    }

    /** For tests: forget every frame and marker. */
    internal fun reset() {
        _main.value = null
        _background.value = null
        _pc.value = null
        _lastCompleted.value = null
        _marker.value = null
    }

    fun clearMarker() {
        _marker.value = null
    }

    /** The frame the viewer should draw for a mode, or null when that screen has none yet. */
    fun frameFor(background: Boolean): WorkFrame? = if (background) _background.value else _main.value

    /** A PC screenshot is still what the viewer shows within this time after it arrived. */
    const val PC_FRAME_FRESH_MS = 90_000L

    fun pcFresh(now: Long = clock()): Boolean {
        val f = _pc.value ?: return false
        return now - f.at in 0..PC_FRAME_FRESH_MS
    }
}
