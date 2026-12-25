package com.phoneuse.virtual

import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import com.phoneuse.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.math.hypot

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

// ------------------------------------------------------------------------------------------------------------
// v0.0.94 (Mika's `VirtualScreenTouch` / `StreamTouchTracker`): the timings of the focus-safe direct-touch
// pipeline, ported in full (v0.0.90 had "simplified" them away — see [PipTouchTracker]).
// ------------------------------------------------------------------------------------------------------------

/** Pointer slots handed out per gesture (Mika: MAX_STREAM_POINTERS). */
internal const val DIRECT_MAX_POINTERS = 5

/**
 * A single finger held still this long without moving past touchSlop has its deferred `ACTION_DOWN` flushed
 * (Mika's HOLD_FLUSH_MS): a touch on the host window can trigger a cross-display focus change 24–44 ms later that
 * clears the target view's pressed state, so the DOWN is held back until that window is over.
 */
internal const val DIRECT_HOLD_FLUSH_MS = 95L

/** Shortest wait after a quick tap lifts before its clean DOWN → UP pair is injected (Mika's FOCUS_SETTLE_MIN_MS). */
internal const val DIRECT_FOCUS_SETTLE_MIN_MS = 65L

/** Longest that wait may be stretched (Mika's FOCUS_SETTLE_MAX_MS). */
internal const val DIRECT_FOCUS_SETTLE_MAX_MS = 110L

/** Extra slack after the host window regained focus (Mika's POST_FOCUS_GAIN_MARGIN_MS). */
internal const val DIRECT_POST_FOCUS_GAIN_MARGIN_MS = 25L

/** How long a quick tap's injected press is held before its UP (Mika's TAP_HOLD_MS). */
internal const val DIRECT_TAP_HOLD_MS = 45L

/** Smallest gap between one injected UP and the next injected DOWN (Mika's MIN_INTER_GESTURE_GAP_MS). */
internal const val DIRECT_MIN_INTER_GESTURE_GAP_MS = 42L

/** The shortest press a streamed tap is given before its UP is sent (Mika's MIN_TAP_DURATION_MS). */
internal const val DIRECT_MIN_TAP_DURATION_MS = 45L

/**
 * v0.0.90 (Mika's `StreamTouchTracker`); reworked in v0.0.94 into the focus-safe state machine Mika uses.
 *
 * Turns the Compose pointer changes of the PIP card into Android MotionEvent packets for the virtual display's own
 * `injectInputEvent`:
 *
 * - **Pending down**: the first finger's `ACTION_DOWN` is held back — a tap on the host window can steal the
 *   virtual display window's focus (and clear its pressed state) a few tens of ms after the finger lands. A finger
 *   that moves past [touchSlop] or a second finger landing flushes the DOWN at once (`ACTION_DOWN` + `ACTION_MOVE`
 *   / `ACTION_POINTER_DOWN`), so scrolling and pinch keep following the finger with no delay; a finger held still
 *   has its DOWN flushed after [DIRECT_HOLD_FLUSH_MS] (long press still works).
 * - **Deferred tap**: a finger that lifts before the DOWN was flushed (a quick tap, no slop) becomes ONE packet with
 *   [Packet.isDeferredTap] set: the injector waits for the focus to settle and then sends a clean DOWN → hold
 *   [DIRECT_TAP_HOLD_MS] → UP, so the tap lands whole.
 * - **Slop deadzone**: positions are only updated once the finger passed [touchSlop] (a lifting finger's contact
 *   patch drift is ignored), so a tap does not turn into a one-pixel drag.
 * - Pointer slots 0..4 are handed out in the order fingers land; POINTER_DOWN / POINTER_UP carry their index;
 *   `cancelRemaining` lifts the fingers still down on the display when the gesture is taken away.
 *
 * Coordinates come in as the card's own pixels and are normalised (0..1) here; the display's logical pixels are
 * taken from [displaySize] at packet time (a rotated display swaps its logical size).
 */
class PipTouchTracker(
    /** How far (card pixels) a finger must travel before the gesture is treated as a drag (Mika: touchSlop). */
    private val touchSlop: Float = 0f,
    private val displaySize: () -> Pair<Int, Int> = { PipTouch.displaySize() },
) {
    /** One finger's sample from a Compose pointer event (card pixels, before the origin offset is applied). */
    data class Sample(val id: Long, val x: Float, val y: Float, val pressed: Boolean, val canceled: Boolean = false)

    /** One Android touch event for the shell service (pixel coordinates of the virtual display). */
    data class Packet(
        val action: Int,
        val downTime: Long,
        val eventTime: Long,
        val pointerIds: IntArray,
        val xs: FloatArray,
        val ys: FloatArray,
        val movedBeyondSlop: Boolean = false,
        val isDeferredTap: Boolean = false,
    )

    private class Active(val slot: Int, var nx: Float, var ny: Float)

    private val active = LinkedHashMap<Long, Active>()
    private var downTime = 0L
    private var primaryId = 0L
    private var startX = 0f
    private var startY = 0f
    private var slopUnlocked = false
    private var downFlushed = false

    val hasActivePointers: Boolean get() = active.isNotEmpty()
    val isDownFlushed: Boolean get() = downFlushed

    /** The first finger landed at (x, y) in a card of [width] x [height] pixels, at [downTimeMs]. */
    fun onDown(id: Long, x: Float, y: Float, width: Int, height: Int, downTimeMs: Long) {
        active.clear()
        downTime = downTimeMs
        primaryId = id
        startX = x
        startY = y
        slopUnlocked = false
        downFlushed = false
        active[id] = Active(
            slot = 0,
            nx = PipTouchPolicy.normalize(x, width.toFloat()),
            ny = PipTouchPolicy.normalize(y, height.toFloat()),
        )
    }

    /**
     * The finger has been held still for [DIRECT_HOLD_FLUSH_MS]: sends the deferred DOWN now, with the gesture's
     * downTime moved to the flush time so the long-press clock starts when the display really sees the press.
     */
    fun flushPendingDown(flushTimeMs: Long): Packet? {
        if (active.isEmpty() || downFlushed) return null
        downFlushed = true
        downTime = maxOf(downTime, flushTimeMs)
        return packet(MotionEvent.ACTION_DOWN, downTime, downTime, movedBeyondSlop = slopUnlocked)
    }

    /**
     * Feeds one Compose pointer event (every change of it) and gets the packets to send, in order. Empty for a
     * stray event after the gesture already ended.
     */
    fun onPointerEvent(changes: List<Sample>, width: Int, height: Int, eventTimeMs: Long): List<Packet> {
        if (active.isEmpty()) return emptyList()
        if (changes.any { it.canceled }) return listOfNotNull(cancelRemaining(eventTimeMs))
        val out = ArrayList<Packet>(4)

        // 0) Unlock the deadzone: a new finger, or the primary finger moving past touchSlop while still pressed.
        if (!slopUnlocked) {
            if (changes.any { it.pressed && it.id !in active }) {
                slopUnlocked = true
            } else {
                val primary = changes.firstOrNull { it.id == primaryId }
                if (primary != null && primary.pressed && hypot(primary.x - startX, primary.y - startY) > touchSlop) {
                    slopUnlocked = true
                }
            }
        }

        // 0.5) The deadzone is unlocked before the DOWN went out: flush it at the press position, then the rest.
        if (!downFlushed && slopUnlocked) {
            downFlushed = true
            out += packet(MotionEvent.ACTION_DOWN, downTime, maxOf(downTime, eventTimeMs), movedBeyondSlop = true)
        }

        // 1) Positions follow the finger only once the deadzone is unlocked (on the press position before that).
        var anyPressedPositionChanged = false
        if (slopUnlocked) {
            for (c in changes) {
                val existing = active[c.id] ?: continue
                val nx = PipTouchPolicy.normalize(c.x, width.toFloat())
                val ny = PipTouchPolicy.normalize(c.y, height.toFloat())
                if (nx != existing.nx || ny != existing.ny) {
                    existing.nx = nx
                    existing.ny = ny
                    if (c.pressed) anyPressedPositionChanged = true
                }
            }
        }

        // 2) New fingers → POINTER_DOWN (with their index among the fingers down).
        var emittedPointerDown = false
        for (c in changes) {
            if (c.pressed && c.id !in active) {
                val slot = allocSlot() ?: continue
                active[c.id] = Active(
                    slot = slot,
                    nx = PipTouchPolicy.normalize(c.x, width.toFloat()),
                    ny = PipTouchPolicy.normalize(c.y, height.toFloat()),
                )
                val idx = indexOfSlot(slot)
                if (idx >= 0 && active.size > 1) {
                    val act = MotionEvent.ACTION_POINTER_DOWN or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    out += packet(act, downTime, maxOf(eventTimeMs, downTime), movedBeyondSlop = slopUnlocked)
                    emittedPointerDown = true
                }
            }
        }

        // 3) MOVE while fingers moved (not on the frame the last finger lifts: that UP already carries the spot).
        val presentPressedIds = changes.filter { it.pressed }.mapTo(HashSet()) { it.id }
        if (downFlushed && slopUnlocked && anyPressedPositionChanged && !emittedPointerDown &&
            presentPressedIds.isNotEmpty() && active.isNotEmpty()
        ) {
            out += packet(MotionEvent.ACTION_MOVE, downTime, maxOf(eventTimeMs, downTime), movedBeyondSlop = true)
        }

        // 4) Lifting fingers → POINTER_UP / UP, or a single deferred tap packet when the DOWN had not gone out yet.
        val releasedIds = active.keys.filter { it !in presentPressedIds }
        for (rid in releasedIds) {
            val slotObj = active[rid] ?: continue
            val snapshot = snapshot()
            if (active.size > 1) {
                val idx = indexOfSlot(slotObj.slot)
                active.remove(rid)
                if (idx >= 0 && downFlushed) {
                    val act = MotionEvent.ACTION_POINTER_UP or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    out += packetOf(act, downTime, maxOf(eventTimeMs, downTime), snapshot, movedBeyondSlop = slopUnlocked)
                }
            } else {
                active.remove(rid)
                val at = maxOf(eventTimeMs, downTime)
                if (!downFlushed) {
                    out += packetOf(MotionEvent.ACTION_UP, downTime, at, snapshot, movedBeyondSlop = false, isDeferredTap = true)
                } else {
                    out += packetOf(MotionEvent.ACTION_UP, downTime, at, snapshot, movedBeyondSlop = slopUnlocked)
                }
            }
        }
        return out
    }

    /** The gesture was taken away (toggle off, pointer input cancelled): CANCEL with the fingers still down. */
    fun cancelRemaining(cancelTimeMs: Long): Packet? {
        if (active.isEmpty()) return null
        val shouldSendCancel = downFlushed
        val snapshot = snapshot()
        active.clear()
        downFlushed = false
        if (!shouldSendCancel) return null
        return packetOf(MotionEvent.ACTION_CANCEL, downTime, maxOf(cancelTimeMs, downTime), snapshot, movedBeyondSlop = slopUnlocked)
    }

    private fun allocSlot(): Int? {
        val used = active.values.mapTo(HashSet()) { it.slot }
        return (0 until DIRECT_MAX_POINTERS).firstOrNull { it !in used }
    }

    private fun indexOfSlot(slot: Int): Int = active.values.sortedBy { it.slot }.indexOfFirst { it.slot == slot }

    private fun snapshot(): Triple<IntArray, FloatArray, FloatArray> {
        val ordered = active.values.sortedBy { it.slot }
        val n = ordered.size
        return Triple(
            IntArray(n) { ordered[it].slot },
            FloatArray(n) { ordered[it].nx },
            FloatArray(n) { ordered[it].ny },
        )
    }

    private fun packet(
        action: Int,
        downTimeMs: Long,
        eventTimeMs: Long,
        movedBeyondSlop: Boolean = false,
        isDeferredTap: Boolean = false,
    ): Packet = packetOf(action, downTimeMs, eventTimeMs, snapshot(), movedBeyondSlop, isDeferredTap)

    private fun packetOf(
        action: Int,
        downTimeMs: Long,
        eventTimeMs: Long,
        snapshot: Triple<IntArray, FloatArray, FloatArray>,
        movedBeyondSlop: Boolean = false,
        isDeferredTap: Boolean = false,
    ): Packet {
        val (dw, dh) = displaySize()
        val (ids, nxs, nys) = snapshot
        val n = ids.size
        val xs = FloatArray(n) { PipTouchPolicy.toDisplay(nxs[it], dw) }
        val ys = FloatArray(n) { PipTouchPolicy.toDisplay(nys[it], dh) }
        return Packet(action, downTimeMs, eventTimeMs, ids, xs, ys, movedBeyondSlop, isDeferredTap)
    }
}

/**
 * v0.0.90 (Mika's `PipInput`): the PIP direct-touch switch and its injector.
 *
 * The PIP card is in two modes: the default drag mode (one finger moves the window, pinch resizes, a tap toggles the
 * controls), and the direct-touch mode the `[직접 조작]` chip turns on — inside the card a tap, scroll, swipe or pinch
 * goes straight to the virtual display through `InputManager.injectInputEvent`, so the user can press a captcha, type
 * a password or log in inside the PIP without the agent controlling anything. The switch is shared by the in-app
 * mini card and the system-overlay PIP so both look and behave the same.
 *
 * v0.0.94: nothing is swallowed any more. Every injection goes through [injectStreaming], which records the shell's
 * answer (ok / why not) in [stats] — drawn on the card itself — and logs a failure; when the streaming injection is
 * refused the tap or swipe falls back to [BackgroundDisplay.tap] / [BackgroundDisplay.swipe] (which themselves fall
 * back to the shell's `input -d` command). A quick tap is sent the way Mika's verified pipeline does it: after the
 * host window's focus settles, as a clean DOWN → hold → UP pair. Packets are sent in order from one consumer, and
 * queued MOVEs are merged (only the newest position matters).
 */
object PipTouch {
    private const val TAG = "PhoneUse"

    private val _enabled = MutableStateFlow(false)
    /** True while the card is in direct-touch mode (touches inside the card go to the virtual display). */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /**
     * v0.0.94: what has happened to the direct-touch injections so far — the diagnostic the card shows while
     * direct-touch mode is on, so a refused or lost touch is visible on the phone instead of disappearing.
     */
    data class Stats(
        val attempts: Int = 0,
        val ok: Int = 0,
        val failed: Int = 0,
        val fallbacks: Int = 0,
        val last: String = "",
        val display: String = "",
    ) {
        /** One compact line for the card: counts, the display size the coordinates were scaled to, the last result. */
        fun line(): String = when {
            attempts == 0 && fallbacks == 0 -> tr("Direct touch · waiting", "직접 조작 · 대기")
            failed == 0 && fallbacks == 0 ->
                tr("Touch $attempts OK", "터치 ${attempts}회 OK") + listOf(display, last).filter { it.isNotBlank() }.joinToString(" · ", prefix = if (display.isNotBlank() || last.isNotBlank()) " · " else "")
            else ->
                tr("Touch failed $failed/$attempts", "터치 실패 $failed/$attempts") +
                    (if (fallbacks > 0) " · " + tr("fallback $fallbacks", "대체 $fallbacks") else "") +
                    (if (last.isNotBlank()) " · $last" else "")
        }
    }

    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats.asStateFlow()

    fun setEnabled(on: Boolean) {
        _enabled.value = on
    }

    fun toggle() {
        _enabled.value = !_enabled.value
    }

    /** The logical (upright) size of the background display the touch coordinates are scaled to. */
    fun displaySize(): Pair<Int, Int> {
        val f = com.phoneuse.service.WorkFrameStore.background.value
        return (f?.displayWidth ?: BackgroundDisplayPolicy.DEFAULT_WIDTH) to
            (f?.displayHeight ?: BackgroundDisplayPolicy.DEFAULT_HEIGHT)
    }

    /** For tests: empties the switch and the counters. */
    internal fun reset() {
        _enabled.value = false
        _stats.value = Stats()
    }

    internal fun noteForTest(ok: Boolean, last: String) = record(ok, last, fallback = false)

    private fun record(ok: Boolean, last: String, fallback: Boolean) {
        val cur = _stats.value
        val (dw, dh) = displaySize()
        val display = "${dw}×${dh}"
        _stats.value = if (fallback) {
            cur.copy(fallbacks = cur.fallbacks + 1, last = last, display = display)
        } else {
            cur.copy(
                attempts = cur.attempts + 1,
                ok = cur.ok + (if (ok) 1 else 0),
                failed = cur.failed + (if (ok) 0 else 1),
                last = last,
                display = display,
            )
        }
    }

    private fun actionName(action: Int): String = when (action and MotionEvent.ACTION_MASK) {
        MotionEvent.ACTION_DOWN -> "DOWN"
        MotionEvent.ACTION_UP -> "UP"
        MotionEvent.ACTION_MOVE -> "MOVE"
        MotionEvent.ACTION_CANCEL -> "CANCEL"
        MotionEvent.ACTION_POINTER_DOWN -> "P_DOWN"
        MotionEvent.ACTION_POINTER_UP -> "P_UP"
        else -> "?"
    }

    /**
     * One streamed event into the virtual display through the shell service. Records the outcome in [stats] and
     * logs a failure — never throws. False means the shell refused (the caller falls back to a full tap / swipe).
     */
    private suspend fun injectStreaming(
        action: Int,
        downTime: Long,
        eventTime: Long,
        ids: IntArray,
        xs: FloatArray,
        ys: FloatArray,
    ): Boolean {
        val outcome = try {
            withContext(NonCancellable) { BackgroundDisplay.touchEvent(action, downTime, eventTime, ids, xs, ys) }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "direct touch: injection failed", t)
            BackgroundDisplay.TouchOutcome(false, "exception ${t.javaClass.simpleName}")
        }
        val at = "${(xs.firstOrNull() ?: 0f).toInt()},${(ys.firstOrNull() ?: 0f).toInt()}"
        val last = "${actionName(action)} $at " + (if (outcome.ok) "OK" else outcome.detail.ifBlank { "refused" })
        if (!outcome.ok) Log.w(TAG, "direct touch refused: $last")
        record(outcome.ok, last, fallback = false)
        return outcome.ok
    }

    private suspend fun fallbackTap(packet: PipTouchTracker.Packet) {
        val x = (packet.xs.firstOrNull() ?: 0f).toInt()
        val y = (packet.ys.firstOrNull() ?: 0f).toInt()
        val ok = try {
            BackgroundDisplay.tap(x, y).isSuccess
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "direct touch: fallback tap failed", t)
            false
        }
        Log.i(TAG, "direct touch: fallback tap $x,$y ok=$ok")
        record(ok, tr("tap $x,$y", "탭 대체 $x,$y") + if (ok) " OK" else " FAIL", fallback = true)
    }

    private suspend fun fallbackSwipe(points: List<Pair<Int, Int>>, durationMs: Long) {
        val a = points.firstOrNull() ?: return
        val b = points.lastOrNull() ?: return
        val ok = try {
            BackgroundDisplay.swipe(a.first, a.second, b.first, b.second, durationMs.coerceIn(80L, 600L)).isSuccess
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "direct touch: fallback swipe failed", t)
            false
        }
        Log.i(TAG, "direct touch: fallback swipe ${a.first},${a.second} -> ${b.first},${b.second} ok=$ok")
        record(ok, tr("swipe ${a.first},${a.second}→${b.first},${b.second}", "스와이프 대체 ${a.first},${a.second}→${b.first},${b.second}") + if (ok) " OK" else " FAIL", fallback = true)
    }

    /**
     * v0.0.94 (Mika's `consumeTouchChannel`): the single consumer of the tracker's packets. Runs while the card is
     * in direct-touch mode; sends the packets in order through [injectStreaming] and keeps one gesture's state
     * ([activeDownTime], whether the streaming injection is alive) so a refused stream falls back to a full tap /
     * swipe instead of disappearing.
     *
     * @param lastHostFocusGainMs SystemClock.uptimeMillis of the host window's last focus gain (0 when never) —
     *   the deferred tap waits for that focus change to settle before injecting.
     */
    suspend fun consume(channel: ReceiveChannel<PipTouchTracker.Packet>, lastHostFocusGainMs: () -> Long) {
        var pending: PipTouchTracker.Packet? = null
        var streaming = false
        var gestureActive = false
        var activeDownTime = 0L
        var activePointers: PipTouchTracker.Packet? = null
        var lastInjectedUpTime = 0L
        var fallbackMoved = false
        val fallbackPoints = ArrayList<Pair<Int, Int>>(32)

        fun addFallbackPoint(p: PipTouchTracker.Packet) {
            fallbackPoints += (p.xs.firstOrNull() ?: 0f).toInt() to (p.ys.firstOrNull() ?: 0f).toInt()
            fallbackMoved = fallbackMoved || p.movedBeyondSlop
        }

        try {
            while (true) {
                var packet = pending ?: channel.receiveCatching().getOrNull() ?: break
                pending = null
                val action = packet.action and MotionEvent.ACTION_MASK
                // Only MOVEs of the same gesture are merged: press, lift and pointer changes keep their order.
                if (action == MotionEvent.ACTION_MOVE) {
                    while (true) {
                        val next = channel.tryReceive().getOrNull() ?: break
                        if (next.action != MotionEvent.ACTION_MOVE || next.downTime != packet.downTime) {
                            pending = next
                            break
                        }
                        packet = next
                    }
                }

                if (packet.isDeferredTap) {
                    // A quick tap: let the host-display focus change settle, then a clean DOWN → hold → UP (Mika).
                    repeat(2) {
                        val focusGain = lastHostFocusGainMs()
                        val focusTarget = if (focusGain >= packet.downTime) {
                            (focusGain + DIRECT_POST_FOCUS_GAIN_MARGIN_MS).coerceAtMost(packet.downTime + DIRECT_FOCUS_SETTLE_MAX_MS)
                        } else 0L
                        val gapTarget = if (lastInjectedUpTime > 0L) lastInjectedUpTime + DIRECT_MIN_INTER_GESTURE_GAP_MS else 0L
                        val target = maxOf(packet.downTime + DIRECT_FOCUS_SETTLE_MIN_MS, focusTarget, gapTarget)
                        val wait = (target - SystemClock.uptimeMillis()).coerceAtMost(DIRECT_FOCUS_SETTLE_MAX_MS)
                        if (wait > 0L) delay(wait)
                    }
                    activeDownTime = SystemClock.uptimeMillis()
                    activePointers = packet
                    gestureActive = true
                    if (injectStreaming(MotionEvent.ACTION_DOWN, activeDownTime, activeDownTime, packet.pointerIds, packet.xs, packet.ys)) {
                        streaming = true
                        delay(DIRECT_TAP_HOLD_MS)
                        val upTime = maxOf(SystemClock.uptimeMillis(), activeDownTime + DIRECT_TAP_HOLD_MS)
                        if (injectStreaming(MotionEvent.ACTION_UP, activeDownTime, upTime, packet.pointerIds, packet.xs, packet.ys)) {
                            lastInjectedUpTime = upTime
                        } else {
                            fallbackTap(packet)
                        }
                    } else {
                        fallbackTap(packet)
                    }
                    gestureActive = false
                    streaming = false
                    continue
                }

                if (action != MotionEvent.ACTION_DOWN && !gestureActive) continue
                when (action) {
                    MotionEvent.ACTION_DOWN -> {
                        activeDownTime = if (lastInjectedUpTime > 0L && packet.downTime <= lastInjectedUpTime) {
                            maxOf(SystemClock.uptimeMillis(), lastInjectedUpTime)
                        } else packet.downTime
                        activePointers = packet
                        gestureActive = true
                        streaming = injectStreaming(MotionEvent.ACTION_DOWN, activeDownTime, activeDownTime, packet.pointerIds, packet.xs, packet.ys)
                        fallbackPoints.clear()
                        fallbackMoved = false
                        if (!streaming) addFallbackPoint(packet)
                    }
                    MotionEvent.ACTION_UP -> {
                        if (streaming) {
                            var upTime = maxOf(packet.eventTime, activeDownTime)
                            if (!packet.movedBeyondSlop) {
                                upTime = maxOf(upTime, activeDownTime + DIRECT_MIN_TAP_DURATION_MS)
                                val wait = (upTime - SystemClock.uptimeMillis()).coerceAtMost(DIRECT_MIN_TAP_DURATION_MS)
                                if (wait > 0L) {
                                    delay(wait)
                                    upTime = maxOf(upTime, SystemClock.uptimeMillis())
                                }
                            }
                            if (injectStreaming(MotionEvent.ACTION_UP, activeDownTime, upTime, packet.pointerIds, packet.xs, packet.ys)) {
                                lastInjectedUpTime = upTime
                            } else {
                                addFallbackPoint(packet)
                                if (fallbackMoved) {
                                    fallbackSwipe(fallbackPoints, packet.eventTime - packet.downTime)
                                } else {
                                    fallbackTap(packet)
                                }
                            }
                        } else {
                            addFallbackPoint(packet)
                            if (fallbackMoved) {
                                fallbackSwipe(fallbackPoints, packet.eventTime - packet.downTime)
                            } else {
                                fallbackTap(packet)
                            }
                        }
                        gestureActive = false
                        streaming = false
                        activePointers = null
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (streaming) {
                            injectStreaming(
                                MotionEvent.ACTION_CANCEL, activeDownTime, maxOf(packet.eventTime, activeDownTime),
                                packet.pointerIds, packet.xs, packet.ys,
                            )
                        }
                        gestureActive = false
                        streaming = false
                        activePointers = null
                    }
                    else -> {
                        if (streaming) {
                            injectStreaming(packet.action, activeDownTime, maxOf(packet.eventTime, activeDownTime), packet.pointerIds, packet.xs, packet.ys)
                        } else if (action == MotionEvent.ACTION_MOVE) {
                            addFallbackPoint(packet)
                        }
                    }
                }
            }
        } finally {
            // The card went away or the toggle went off mid-gesture: release the finger on the display.
            if (gestureActive && streaming) {
                val p = activePointers
                if (p != null) {
                    withContext(NonCancellable) {
                        runCatching {
                            injectStreaming(
                                MotionEvent.ACTION_CANCEL, activeDownTime, maxOf(SystemClock.uptimeMillis(), activeDownTime),
                                p.pointerIds, p.xs, p.ys,
                            )
                        }
                    }
                }
            }
        }
    }
}
