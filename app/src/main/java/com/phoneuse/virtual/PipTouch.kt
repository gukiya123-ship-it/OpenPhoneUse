package com.phoneuse.virtual

import android.view.MotionEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.TreeMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * v0.0.90 (Mika's `TouchScale` + `PreviewCoordinates`): the pure mapping between the preview card and the virtual
 * display for the PIP direct-touch mode.
 */
object PipTouchPolicy {
    /** A view pixel position inside the preview as 0..1 of the card's width or height (clamped; NaN -> 0). */
    fun normalize(px: Float, extent: Float): Float =
        if (extent <= 0f || !px.isFinite()) 0f else (px / extent).coerceIn(0f, 1f)

    /** 0..1 to the virtual display's logical pixel interval [0, extent - 1]. */
    fun toDisplay(norm: Float, extent: Int): Float {
        if (extent <= 1 || !norm.isFinite()) return 0f
        val max = (extent - 1).toFloat()
        return (norm.coerceIn(0f, 1f) * max).coerceIn(0f, max)
    }
}

/**
 * v0.0.90 (Mika's `VirtualScreenTouch` / `StreamTouchTracker`, simplified): turns the Compose pointer changes of the
 * PIP card into Android MotionEvent packets for the virtual display's own `injectInputEvent`.
 *
 * - Pointer slots 0..4 are handed out in the order the fingers land and stay with a finger for the gesture.
 * - DOWN for the first finger, POINTER_DOWN with the pointer index of the new finger for the next ones, MOVE with
 *   every finger down, POINTER_UP / UP as fingers lift, CANCEL when the gesture is taken away — the same downTime for
 *   the whole gesture and the Compose event's own uptime for each eventTime.
 * - Coordinates come in already normalised (0..1 of the card); they are turned into the display's logical pixels
 *   with the display size [displaySize] gives at the time of the packet (a rotated display swaps its logical size).
 */
class PipTouchTracker(
    private val displaySize: () -> Pair<Int, Int> = {
        val f = com.phoneuse.service.WorkFrameStore.background.value
        (f?.displayWidth ?: BackgroundDisplayPolicy.DEFAULT_WIDTH) to
            (f?.displayHeight ?: BackgroundDisplayPolicy.DEFAULT_HEIGHT)
    },
) {
    /** One pointer's state from a Compose pointer event. */
    data class Change(val id: Long, val nx: Float, val ny: Float, val pressed: Boolean, val wasPressed: Boolean, val uptimeMs: Long)

    /** One Android touch event for the shell service (pixel coordinates of the virtual display). */
    data class Packet(val action: Int, val downTime: Long, val eventTime: Long, val ids: IntArray, val xs: FloatArray, val ys: FloatArray)

    private val points = TreeMap<Int, FloatArray>() // slot -> [nx, ny]
    private val slots = HashMap<Long, Int>() // pointer id -> slot
    private var downTime = 0L

    val active: Boolean get() = points.isNotEmpty()

    private fun allocSlot(): Int? {
        for (s in 0 until MAX_POINTERS) if (s !in points.keys) return s
        return null
    }

    private fun indexOfSlot(slot: Int): Int = points.keys.takeWhile { it < slot }.size

    /**
     * Feeds one Compose pointer event (every change of it) and gets the packets to send, in order. An event whose
     * pointers are all already gone (a stray move or up after our gesture ended) produces nothing.
     */
    fun process(changes: List<Change>): List<Packet> {
        val out = ArrayList<Packet>(2)
        if (changes.isEmpty()) return out
        val downs = changes.filter { it.pressed && !it.wasPressed && it.id !in slots }
        if (points.isEmpty()) {
            val first = downs.firstOrNull() ?: return out // not our gesture: no down seen
            downTime = first.uptimeMs
        }
        // 1. Fingers that went down in this event.
        for (c in downs) {
            val slot = allocSlot() ?: continue
            slots[c.id] = slot
            points[slot] = floatArrayOf(c.nx, c.ny)
            val action = if (points.size == 1) MotionEvent.ACTION_DOWN
            else MotionEvent.ACTION_POINTER_DOWN or (indexOfSlot(slot) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            out += packet(action, c.uptimeMs)
        }
        // 2. Movement of the fingers still down (and the release position of fingers lifting in this event).
        var moved = false
        var movedAt = 0L
        val released = ArrayList<Change>()
        for (c in changes) {
            val slot = slots[c.id] ?: continue
            val p = points[slot] ?: continue
            if (c.pressed) {
                if (p[0] != c.nx || p[1] != c.ny) {
                    p[0] = c.nx
                    p[1] = c.ny
                    moved = true
                    movedAt = maxOf(movedAt, c.uptimeMs)
                }
            } else if (c.wasPressed) {
                p[0] = c.nx
                p[1] = c.ny
                released += c
            }
        }
        if (moved && released.isEmpty()) out += packet(MotionEvent.ACTION_MOVE, movedAt)
        // 3. Fingers that lifted.
        for (c in released) {
            val slot = slots[c.id] ?: continue
            val idx = indexOfSlot(slot)
            if (points.size == 1) {
                out += packet(MotionEvent.ACTION_UP, c.uptimeMs)
                points.clear()
                slots.clear()
                downTime = 0L
            } else {
                out += packet(MotionEvent.ACTION_POINTER_UP or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), c.uptimeMs)
                points.remove(slot)
                slots.remove(c.id)
            }
        }
        return out
    }

    /** The gesture was taken away (toggle turned off, pointer input cancelled): CANCEL with the fingers still down. */
    fun cancel(nowMs: Long): Packet? {
        if (points.isEmpty()) return null
        val p = packet(MotionEvent.ACTION_CANCEL, nowMs)
        points.clear()
        slots.clear()
        downTime = 0L
        return p
    }

    private fun packet(action: Int, eventTime: Long): Packet {
        val (dw, dh) = displaySize()
        val n = points.size
        val ids = IntArray(n)
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        var i = 0
        for ((slot, p) in points) {
            ids[i] = slot
            xs[i] = PipTouchPolicy.toDisplay(p[0], dw)
            ys[i] = PipTouchPolicy.toDisplay(p[1], dh)
            i++
        }
        return Packet(action, downTime.coerceAtMost(eventTime), eventTime, ids, xs, ys)
    }

    private companion object {
        const val MAX_POINTERS = 5
    }
}

/**
 * v0.0.90 (Mika's `PipInput`): the PIP direct-touch switch and its send queue.
 *
 * The PIP card is in two modes: the default drag mode (one finger moves the window, pinch resizes, a tap toggles the
 * controls), and the direct-touch mode the `[직접 조작]` chip turns on — inside the card a tap, scroll, swipe or pinch
 * goes straight to the virtual display through `InputManager.injectInputEvent`, so the user can press a captcha, type
 * a password or log in inside the PIP without the agent controlling anything. The switch is shared by the in-app
 * mini card and the system-overlay PIP so both look and behave the same.
 *
 * Packets are sent in order from one consumer; the binder call goes through [BackgroundDisplay.touchEvent].
 */
object PipTouch {
    private val _enabled = MutableStateFlow(false)
    /** True while the card is in direct-touch mode (touches inside the card go to the virtual display). */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(on: Boolean) {
        _enabled.value = on
    }

    fun toggle() {
        _enabled.value = !_enabled.value
    }

    private val queue = Channel<PipTouchTracker.Packet>(Channel.UNLIMITED)
    private val started = AtomicBoolean(false)

    /** Queues one touch packet; the single consumer sends them in order. */
    fun send(p: PipTouchTracker.Packet) {
        if (started.compareAndSet(false, true)) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                for (packet in queue) {
                    runCatching {
                        BackgroundDisplay.touchEvent(
                            packet.action, packet.downTime, packet.eventTime, packet.ids, packet.xs, packet.ys,
                        )
                    }
                }
            }
        }
        queue.trySend(p)
    }

    /** For tests: empties the switch. */
    internal fun reset() {
        _enabled.value = false
    }
}
