package com.phoneuse.app

import com.phoneuse.agent.StepEffort
import com.phoneuse.ui.chat.recommendedEffortFor
import com.phoneuse.virtual.BackgroundDisplayPolicy
import com.phoneuse.virtual.DIRECT_FOCUS_SETTLE_MAX_MS
import com.phoneuse.virtual.DIRECT_FOCUS_SETTLE_MIN_MS
import com.phoneuse.virtual.DIRECT_HOLD_FLUSH_MS
import com.phoneuse.virtual.DIRECT_MIN_INTER_GESTURE_GAP_MS
import com.phoneuse.virtual.DIRECT_MIN_TAP_DURATION_MS
import com.phoneuse.virtual.DIRECT_POST_FOCUS_GAIN_MARGIN_MS
import com.phoneuse.virtual.DIRECT_TAP_HOLD_MS
import com.phoneuse.virtual.PipTouch
import com.phoneuse.virtual.PipTouchTracker
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.94 — the `[직접 조작]` touch-injection bug and the gpt-6-luna reasoning level:
 *
 * 1. v0.0.90 had ported Mika's `VirtualScreenTouch`/`StreamTouchTracker` "simplified": an immediate DOWN at the
 *    finger, an immediate UP at the lift, no slop deadzone, no focus-aware deferred tap — and the v0.0.93 device
 *    check showed taps inside the PIP card reaching nothing. v0.0.94 ports the full focus-safe pipeline: the DOWN is
 *    held back for a quick tap (flushed at 95 ms for a hold, at once past touchSlop), a quick tap becomes one
 *    deferred-tap packet the injector turns into a clean DOWN → 45 ms → UP after the focus change settles.
 * 2. A refusal is never swallowed: the shell service answers with the reason (`injectError`), `ShizukuLink.touch`
 *    returns `TouchReply`, `BackgroundDisplay.touchEvent` a `TouchOutcome`, `PipTouch.stats` counts attempts / ok /
 *    failed and the card draws its line; a refused stream falls back to `BackgroundDisplay.tap` / `swipe`.
 * 3. gpt-6-luna's recommended reasoning is LOW (low) — picking it while the effort is still 끄기 raises it to 낮음,
 *    and StepEffort keeps a chosen LOW on simple steps (끄기 / MEDIUM+ stay NONE there as before).
 */
class V094IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    // ---------------------------------------------------------------- 1. focus-safe direct touch

    @Test fun theMikaTimingsArePinned() {
        assertEquals(95L, DIRECT_HOLD_FLUSH_MS)
        assertEquals(65L, DIRECT_FOCUS_SETTLE_MIN_MS)
        assertEquals(110L, DIRECT_FOCUS_SETTLE_MAX_MS)
        assertEquals(25L, DIRECT_POST_FOCUS_GAIN_MARGIN_MS)
        assertEquals(45L, DIRECT_TAP_HOLD_MS)
        assertEquals(42L, DIRECT_MIN_INTER_GESTURE_GAP_MS)
        assertEquals(45L, DIRECT_MIN_TAP_DURATION_MS)
    }

    @Test fun thePipelineIsWiredFromTheCardToTheShell() {
        val touch = main("virtual/PipTouch.kt")
        assertTrue(touch.contains("class PipTouchTracker("))
        assertTrue(touch.contains("fun onDown(id: Long, x: Float, y: Float, width: Int, height: Int, downTimeMs: Long)"))
        assertTrue(touch.contains("fun flushPendingDown(flushTimeMs: Long): Packet?"))
        assertTrue(touch.contains("fun onPointerEvent(changes: List<Sample>, width: Int, height: Int, eventTimeMs: Long): List<Packet>"))
        assertTrue(touch.contains("fun cancelRemaining(cancelTimeMs: Long): Packet?"))
        assertTrue(touch.contains("val isDeferredTap: Boolean = false"))
        // The single consumer: deferred tap → settle wait → DOWN → hold → UP; MOVE merging; fallback.
        assertTrue(touch.contains("suspend fun consume(channel: ReceiveChannel<PipTouchTracker.Packet>, lastHostFocusGainMs: () -> Long)"))
        assertTrue(touch.contains("if (packet.isDeferredTap) {"))
        assertTrue(touch.contains("delay(DIRECT_TAP_HOLD_MS)"))
        assertTrue(touch.contains("if (next.action != MotionEvent.ACTION_MOVE || next.downTime != packet.downTime)"))
        assertTrue(touch.contains("fallbackTap(packet)"))
        assertTrue(touch.contains("fallbackSwipe("))
        // Nothing swallowed: the outcome is recorded (stats) and failures are logged.
        assertTrue(touch.contains("data class Stats("))
        assertTrue(touch.contains("data class TouchOutcome("))
        assertTrue(touch.contains("record(outcome.ok, last, fallback = false)"))
        assertTrue(touch.contains("Log.w(TAG, \"direct touch refused: \$last\")"))

        val card = main("overlay/PipCard.kt")
        assertTrue(card.contains("ViewTreeObserver.OnWindowFocusChangeListener"))
        assertTrue(card.contains("if (hasFocus) lastHostFocusGain.set(SystemClock.uptimeMillis())"))
        assertTrue(card.contains("val channel = Channel<PipTouchTracker.Packet>(Channel.UNLIMITED)"))
        assertTrue(card.contains("PipTouch.consume(channel, lastHostFocusGain::get)"))
        assertTrue(card.contains("withTimeoutOrNull(remainMs) { awaitPointerEvent(PointerEventPass.Main) }"))
        assertTrue(card.contains("tracker.flushPendingDown(SystemClock.uptimeMillis())?.let { channel.trySend(it) }"))
        assertTrue(card.contains("val touchStats by PipTouch.stats.collectAsState()"))
        assertTrue(card.contains("touchStats.line()"))

        val display = main("virtual/BackgroundDisplay.kt")
        assertTrue(display.contains("data class TouchOutcome(val ok: Boolean, val detail: String = \"\")"))
        assertTrue(display.contains("return TouchOutcome(reply.ok, reply.reason.ifBlank { if (reply.ok) \"ok\" else \"refused\" })"))

        val link = main("virtual/ShizukuLink.kt")
        assertTrue(link.contains("data class TouchReply(val ok: Boolean, val reason: String = \"\")"))
        assertTrue(link.contains("val ok = reply.readInt() == ShizukuShellProtocol.INJECT_OK"))
        assertTrue(link.contains("val reason = reply.readString().orEmpty()"))
        assertTrue(link.contains("TouchReply(false, \"Shizuku not ready\")"))

        val service = main("virtual/ShizukuShellService.kt")
        assertTrue(service.contains("reply?.writeString(reason)"))
        assertTrue(service.contains("private fun injectError(event: android.view.InputEvent, displayId: Int, waitForFinish: Boolean = false): String?"))
        assertTrue(service.contains("if (ok) null else \"injectInputEvent=false mode=\$mode\""))
        assertTrue(service.contains("true to \"\" else false to error"))
    }

    @Test fun aQuickTapIsDeferredUntilTheFocusSettles() {
        // A quick tap: nothing goes out on the finger-down; on lift it is one deferred packet into the same pixel.
        val tracker = PipTouchTracker(touchSlop = 8f) { 720 to 1600 }
        tracker.onDown(id = 11, x = 360f, y = 480f, width = 720, height = 1600, downTimeMs = 10_000)
        assertTrue(tracker.hasActivePointers)
        assertFalse(tracker.isDownFlushed)
        assertTrue(tracker.onPointerEvent(listOf(PipTouchTracker.Sample(11, 360f, 480f, pressed = true)), 720, 1600, 10_010).isEmpty())

        val tap = tracker.onPointerEvent(listOf(PipTouchTracker.Sample(11, 360f, 480f, pressed = false)), 720, 1600, 10_040)
        assertEquals(1, tap.size)
        assertEquals(1, tap[0].action) // ACTION_UP
        assertTrue(tap[0].isDeferredTap)
        assertEquals(10_000L, tap[0].downTime)
        assertEquals(10_040L, tap[0].eventTime)
        assertEquals(listOf(0), tap[0].pointerIds.toList())
        assertEquals(359.5f, tap[0].xs[0], 0.0001f)
        // 480 / 1600 = 0.3 → 0.3 * 1599 = 479.7
        assertEquals(479.7f, tap[0].ys[0], 0.001f)
        assertFalse(tracker.hasActivePointers)
    }

    @Test fun aHoldFlushesTheDownAtTheHoldTimeAndADragUnlocksPastTheSlop() {
        // Hold still 95 ms: the DOWN is flushed then, its downTime moved to the flush time.
        val hold = PipTouchTracker(touchSlop = 8f) { 720 to 1600 }
        hold.onDown(1, 360f, 800f, 720, 1600, 20_000)
        val down = hold.flushPendingDown(20_095)
        assertNotNull(down)
        assertEquals(0, down!!.action) // ACTION_DOWN
        assertEquals(20_095L, down.downTime)
        assertEquals(20_095L, down.eventTime)
        assertFalse(down.isDeferredTap)
        // A second flush is a no-op; the lift is a plain UP, not a deferred tap.
        assertNull(hold.flushPendingDown(20_100))
        val up = hold.onPointerEvent(listOf(PipTouchTracker.Sample(1, 360f, 800f, pressed = false)), 720, 1600, 20_200)
        assertEquals(1, up.size)
        assertEquals(1, up[0].action)
        assertFalse(up[0].isDeferredTap)

        // A drag: inside the slop nothing goes out; past it the DOWN flushes at the press point and a MOVE follows.
        val drag = PipTouchTracker(touchSlop = 12f) { 720 to 1600 }
        drag.onDown(2, 100f, 100f, 720, 1600, 30_000)
        assertTrue(drag.onPointerEvent(listOf(PipTouchTracker.Sample(2, 100f, 106f, pressed = true)), 720, 1600, 30_016).isEmpty())
        val moved = drag.onPointerEvent(listOf(PipTouchTracker.Sample(2, 100f, 130f, pressed = true)), 720, 1600, 30_020)
        assertEquals(listOf(0, 2), moved.map { it.action })
        assertEquals(30_000L, moved[0].downTime)
        assertTrue(moved[0].movedBeyondSlop)
        // The DOWN is at the press point (100,100), the MOVE at the finger (100,130).
        assertEquals(99.8611f, moved[0].xs[0], 0.01f) // 100/720*719
        assertEquals(99.9375f, moved[0].ys[0], 0.01f) // 100/1600*1599
        assertEquals(129.918f, moved[1].ys[0], 0.01f) // 130/1600*1599
        assertTrue(moved[1].movedBeyondSlop)
        val end = drag.onPointerEvent(listOf(PipTouchTracker.Sample(2, 100f, 130f, pressed = false)), 720, 1600, 30_040)
        assertEquals(1, end.size)
        assertEquals(1, end[0].action)
        assertFalse(end[0].isDeferredTap)

        // Two fingers: a POINTER_DOWN (index 1) and its POINTER_UP; last lift a plain UP.
        val two = PipTouchTracker(touchSlop = 8f) { 720 to 1600 }
        two.onDown(5, 100f, 100f, 720, 1600, 40_000)
        assertNotNull(two.flushPendingDown(40_095))
        val pd = two.onPointerEvent(
            listOf(
                PipTouchTracker.Sample(5, 100f, 100f, pressed = true),
                PipTouchTracker.Sample(6, 300f, 500f, pressed = true),
            ),
            720, 1600, 40_100,
        )
        assertEquals(1, pd.size)
        assertEquals(5 or (1 shl 8), pd[0].action) // ACTION_POINTER_DOWN with index 1
        assertEquals(listOf(0, 1), pd[0].pointerIds.toList())
        val pu = two.onPointerEvent(
            listOf(
                PipTouchTracker.Sample(5, 100f, 100f, pressed = true),
                PipTouchTracker.Sample(6, 300f, 500f, pressed = false),
            ),
            720, 1600, 40_120,
        )
        assertEquals(1, pu.size)
        assertEquals(6 or (1 shl 8), pu[0].action) // ACTION_POINTER_UP with index 1
        val last = two.onPointerEvent(listOf(PipTouchTracker.Sample(5, 100f, 100f, pressed = false)), 720, 1600, 40_130)
        assertEquals(1, last.size)
        assertEquals(1, last[0].action)
        assertFalse(two.hasActivePointers)

        // A canceled sample (a child took the pointer) cancels; after a gesture ends, a stray event yields nothing.
        val taken = PipTouchTracker(touchSlop = 8f) { 720 to 1600 }
        taken.onDown(7, 360f, 800f, 720, 1600, 50_000)
        assertNotNull(taken.flushPendingDown(50_095))
        val c = taken.onPointerEvent(listOf(PipTouchTracker.Sample(7, 360f, 800f, pressed = true, canceled = true)), 720, 1600, 50_100)
        assertEquals(1, c.size)
        assertEquals(3, c[0].action) // ACTION_CANCEL
        assertTrue(taken.onPointerEvent(listOf(PipTouchTracker.Sample(7, 360f, 800f, pressed = false)), 720, 1600, 50_200).isEmpty())
        // A tap that never flushed needs no CANCEL.
        val quiet = PipTouchTracker(touchSlop = 8f) { 720 to 1600 }
        quiet.onDown(8, 360f, 800f, 720, 1600, 60_000)
        assertNull(quiet.cancelRemaining(60_050))
        assertFalse(quiet.hasActivePointers)
    }

    @Test fun theStatsLineShowsCountsSizeAndTheLastResult() {
        assertEquals("직접 조작 · 대기", PipTouch.Stats().line())
        val ok = PipTouch.Stats(attempts = 3, ok = 3, last = "UP 359,799 OK", display = "720×1600")
        assertEquals("터치 3회 OK · 720×1600 · UP 359,799 OK", ok.line())
        val bad = PipTouch.Stats(attempts = 4, ok = 2, failed = 2, fallbacks = 1, last = "UP 0,0 injectInputEvent=false mode=0", display = "720×1600")
        assertEquals("터치 실패 2/4 · 대체 1 · UP 0,0 injectInputEvent=false mode=0", bad.line())
        // The default display size (no frame yet) is the policy's default.
        assertEquals(720, BackgroundDisplayPolicy.DEFAULT_WIDTH)
        assertEquals(1600, BackgroundDisplayPolicy.DEFAULT_HEIGHT)
    }

    // ---------------------------------------------------------------- 2. gpt-6-luna reasoning → low

    @Test fun gpt6LunaRecommendsLowReasoningAndKeepsItOnSimpleSteps() {
        assertEquals(ReasoningEffort.LOW, recommendedEffortFor("gpt-6-luna"))
        assertEquals(ReasoningEffort.LOW, recommendedEffortFor(" GPT-6-Luna "))
        assertNull(recommendedEffortFor("gpt-6.2-sol"))
        assertNull(recommendedEffortFor(""))

        // Picking the model while the effort is still 끄기 moves it to the recommended LOW; another level stays.
        val activity = main("ui/MainActivity.kt")
        assertTrue(activity.contains("recommendedEffortFor(id)?.let { rec -> if (effort == ReasoningEffort.NONE) settings.setReasoningEffort(rec) }"))
        val sheet = main("ui/chat/ModelSheet.kt")
        assertTrue(sheet.contains("fun recommendedEffortFor(model: String): ReasoningEffort?"))
        assertTrue(sheet.contains("recommendedEffortFor(model)?.takeIf { it != effort }"))

        // The chosen LOW is not overridden to NONE on a simple step any more; 끄기 stays NONE.
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, simple = true))
        assertEquals(StepEffort.LOW, StepEffort.of(StepEffort.LOW, simple = true, trivial = true))
        assertEquals(StepEffort.NONE, StepEffort.of(StepEffort.NONE, simple = true))
        assertEquals(StepEffort.NONE, StepEffort.of(StepEffort.MEDIUM, simple = true))
        // A blocked LOW step still goes one level up (MEDIUM), and back to LOW on the next ordinary one.
        assertEquals(StepEffort.MEDIUM, StepEffort.of(StepEffort.LOW, blocked = true))
        assertTrue(main("agent/StepEffort.kt").contains("simple -> if (base == LOW) LOW else NONE"))
    }

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("versionCode = 94"))
        assertTrue(build.contains("versionName = \"0.0.94\""))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.94] - 2026-12-26"))
        assertTrue(changelog.contains("[직접 조작]"))
    }
}
