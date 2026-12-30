package com.phoneuse.app

import android.content.pm.ActivityInfo
import com.phoneuse.virtual.AppAudioKey
import com.phoneuse.virtual.AppMuter
import com.phoneuse.virtual.AppsAfterTask
import com.phoneuse.virtual.AudioMuteLedger
import com.phoneuse.virtual.BackgroundDisplayPolicy
import com.phoneuse.virtual.DisplayOrientation
import com.phoneuse.virtual.KeptTask
import com.phoneuse.virtual.PipTouchPolicy
import com.phoneuse.virtual.PipTouchTracker
import com.phoneuse.virtual.SettleBehind
import com.phoneuse.virtual.ShizukuShellProtocol
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.90 — Mika's last four features, ported to Daisy:
 *
 * 1. `PipInput` direct touch: the `[직접 조작]` chip in the full-bleed PIP card (overlay and in-app alike) turns the
 *    card's touches into a live MotionEvent stream injected into the virtual display (`INPUT_TOUCH`, Mika's
 *    `sendTouchEvent` / `VirtualScreenTouch`), so a captcha, password or login can be pressed inside the PIP.
 * 2. `DisplayOrientationWatch` + `freezeDisplayRotation`: a landscape app on the background display gets its display
 *    rotated (the watch in the shell service, the pure rotation rule in `DisplayOrientation`), and the PIP window
 *    takes the new shape by itself.
 * 3. `AppsAfterTask` + `SettleBehind`: when a task ends, kept tasks move behind the main screen (Recents, at the page
 *    the task reached) and are waited until out of sight; playing ones close; the next task opening the app brings
 *    the kept one back (`resumeKept`).
 * 4. `resizeDisplay`: a PIP resize debounces, then resizes the real VirtualDisplay onto a new ImageReader with a
 *    phone viewport (`viewportFor`), and falls back to the old display when the shell refuses.
 */
class V090IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    // ---------------------------------------------------------------- 1. PipInput direct touch

    @Test fun theDirectTouchToggleIsOnBothEndsOfTheSharedPipCard() {
        // Wire: a new INPUT_TOUCH op on the existing input transaction.
        assertEquals(5, ShizukuShellProtocol.INPUT_TOUCH)
        assertEquals(10, ShizukuShellProtocol.TOUCH_MAX_POINTERS)

        // Shell: the streamed MotionEvent (Mika's sendTouchEvent) — multi-pointer validation, release waited for.
        val service = main("virtual/ShizukuShellService.kt")
        assertTrue(service.contains("private fun sendTouchEvent("))
        assertTrue(service.contains("ShizukuShellProtocol.INPUT_TOUCH -> {"))
        assertTrue(service.contains("ACTION_POINTER_DOWN"))
        assertTrue(service.contains("ACTION_POINTER_UP"))
        // v0.0.94: the refusal reason rides back with the inject answer (injectError → Pair<Boolean, String>).
        assertTrue(service.contains("injectError(ev, displayId, waitForFinish = masked == android.view.MotionEvent.ACTION_UP || masked == android.view.MotionEvent.ACTION_CANCEL)"))

        val link = main("virtual/ShizukuLink.kt")
        assertTrue(link.contains("suspend fun touch("))
        assertTrue(link.contains("ShizukuShellProtocol.INPUT_TOUCH"))
        assertTrue(link.contains("data class TouchReply("))

        val display = main("virtual/BackgroundDisplay.kt")
        assertTrue(display.contains("suspend fun touchEvent(action: Int, downTime: Long, eventTime: Long, ids: IntArray, xs: FloatArray, ys: FloatArray): TouchOutcome"))
        assertTrue(display.contains("val reply = ShizukuLink.touch(id, action, downTime, eventTime, ids, xs, ys)"))

        // The shared full-bleed card: the chip, the switch and the touch modifier that replaces the drag gestures.
        val card = main("overlay/PipCard.kt")
        assertTrue(card.contains("directTouchAvailable: Boolean = false"))
        assertTrue(card.contains("directTouch: Boolean = false"))
        assertTrue(card.contains(".then(if (directTouch) touchModifier else gestureModifier)"))
        assertTrue(card.contains("\"직접 조작\""))
        assertTrue(card.contains("PipModeChip("))
        assertTrue(card.contains("internal fun rememberDirectTouchModifier(enabled: Boolean): Modifier"))
        assertTrue(card.contains("if (down.isConsumed) return@awaitEachGesture"))
        // v0.0.94: Mika's focus-safe pipeline — hold flush, channel + single consumer, fingerprint cancel.
        assertTrue(card.contains("tracker.cancelRemaining(SystemClock.uptimeMillis())"))
        assertTrue(card.contains("PipTouch.consume(channel, lastHostFocusGain::get)"))
        assertTrue(card.contains("PipTouch.stats.collectAsState()"))
        // No floating controls / resize handle over the picture the user operates.
        assertTrue(card.contains("if (controls && !directTouch) {"))
        assertTrue(card.contains("if (!directTouch) {"))

        // Both ends (system overlay PIP + in-app mini card) show the chip and pass the same modifier.
        val pip = main("overlay/SystemPip.kt")
        assertTrue(pip.contains("val directTouch by PipTouch.enabled.collectAsState()"))
        assertTrue(pip.contains("val directAvailable = bgLive"))
        assertTrue(pip.contains("val touchMod = rememberDirectTouchModifier(directTouch && directAvailable)"))
        assertTrue(pip.contains("onToggleDirectTouch = { PipTouch.toggle() }"))
        assertTrue(pip.contains("touchModifier = touchMod,"))
        val viewer = main("ui/split/WorkViewer.kt")
        assertTrue(viewer.contains("val directTouch by com.phoneuse.virtual.PipTouch.enabled.collectAsState()"))
        assertTrue(viewer.contains("val touchMod = com.phoneuse.overlay.rememberDirectTouchModifier(directTouch && directAvailable)"))
        assertTrue(viewer.contains("onToggleDirectTouch = { com.phoneuse.virtual.PipTouch.toggle() }"))
    }

    @Test fun directTouchMapsTheCardToTheDisplayAndStreamsTheGesture() {
        // 0..1 mapping (Mika's TouchScale).
        assertEquals(0.5f, PipTouchPolicy.normalize(50f, 100f), 0.0001f)
        assertEquals(0f, PipTouchPolicy.normalize(-5f, 100f), 0.0001f)
        assertEquals(1f, PipTouchPolicy.normalize(150f, 100f), 0.0001f)
        assertEquals(0f, PipTouchPolicy.normalize(Float.NaN, 100f), 0.0001f)
        assertEquals(0f, PipTouchPolicy.normalize(10f, 0f), 0.0001f)
        assertEquals(0f, PipTouchPolicy.toDisplay(0f, 720), 0.0001f)
        assertEquals(719f, PipTouchPolicy.toDisplay(1f, 720), 0.0001f)
        assertEquals(359.5f, PipTouchPolicy.toDisplay(0.5f, 720), 0.0001f)
        assertEquals(0f, PipTouchPolicy.toDisplay(0.5f, 1), 0.0001f)

        // Android MotionEvent action values the tracker emits (inlined constants).
        val down = 0
        val up = 1
        val move = 2
        val cancel = 3
        val pointerDown = 5
        val pointerUp = 6

        val tracker = PipTouchTracker(touchSlop = 8f) { 720 to 1600 }
        // v0.0.94 (Mika's focus-safe tracker): a quick tap sends nothing at once — the DOWN is held back while the
        // host window's focus settles — and one deferred-tap packet goes out on lift.
        tracker.onDown(id = 7, x = 360f, y = 800f, width = 720, height = 1600, downTimeMs = 1000)
        assertTrue(tracker.hasActivePointers)
        assertFalse(tracker.isDownFlushed)
        assertTrue(tracker.onPointerEvent(listOf(PipTouchTracker.Sample(7, 360f, 800f, pressed = false)), 720, 1600, 1040).let {
            it.size == 1 && it[0].action == up && it[0].isDeferredTap && it[0].downTime == 1000L && it[0].eventTime == 1040L &&
                it[0].pointerIds.toList() == listOf(0) && kotlin.math.abs(it[0].xs[0] - 359.5f) < 0.0001f &&
                kotlin.math.abs(it[0].ys[0] - 799.5f) < 0.0001f
        })
        assertFalse(tracker.hasActivePointers)

        // A hold: the deferred DOWN is flushed at the hold time (downTime moved to the flush so the long-press clock
        // starts when the display sees the press), then the UP.
        val hold = PipTouchTracker(touchSlop = 8f) { 720 to 1600 }
        hold.onDown(1, 360f, 800f, 720, 1600, 2000)
        val flushed = hold.flushPendingDown(2095)
        assertNotNull(flushed)
        assertEquals(down, flushed!!.action)
        assertEquals(2095L, flushed.downTime)
        assertEquals(2095L, flushed.eventTime)
        assertEquals(359.5f, flushed.xs[0], 0.0001f)
        val holdUp = hold.onPointerEvent(listOf(PipTouchTracker.Sample(1, 360f, 800f, pressed = false)), 720, 1600, 2200)
        assertEquals(1, holdUp.size)
        assertEquals(up, holdUp[0].action)
        assertFalse(holdUp[0].isDeferredTap)
        assertEquals(2095L, holdUp[0].downTime)
        assertFalse(hold.hasActivePointers)

        // Inside the slop deadzone nothing is sent; past it the DOWN flushes at the press point and MOVEs follow.
        val swipe = PipTouchTracker(touchSlop = 12f) { 720 to 1600 }
        swipe.onDown(3, 200f, 400f, 720, 1600, 3000)
        assertTrue(swipe.onPointerEvent(listOf(PipTouchTracker.Sample(3, 200f, 408f, pressed = true)), 720, 1600, 3016).isEmpty())
        val s1 = swipe.onPointerEvent(listOf(PipTouchTracker.Sample(3, 200f, 420f, pressed = true)), 720, 1600, 3020)
        assertEquals(listOf(down, move), s1.map { it.action })
        assertEquals(3000L, s1[0].downTime)
        assertTrue(s1[0].movedBeyondSlop)
        assertEquals(3000L, s1[1].downTime)
        assertEquals(3020L, s1[1].eventTime)
        assertEquals(419.7375f, s1[1].ys[0], 0.01f)
        val s2 = swipe.onPointerEvent(listOf(PipTouchTracker.Sample(3, 200f, 800f, pressed = true)), 720, 1600, 3032)
        assertEquals(1, s2.size)
        assertEquals(move, s2[0].action)
        val s3 = swipe.onPointerEvent(listOf(PipTouchTracker.Sample(3, 200f, 800f, pressed = false)), 720, 1600, 3040)
        assertEquals(1, s3.size)
        assertEquals(up, s3[0].action)
        assertFalse(s3[0].isDeferredTap)
        assertFalse(swipe.hasActivePointers)

        // Two fingers: the second one is a POINTER_DOWN with index 1; lifting it is POINTER_UP index 1.
        val two = PipTouchTracker(touchSlop = 8f) { 720 to 1600 }
        two.onDown(1, 100f, 100f, 720, 1600, 4000)
        assertNotNull(two.flushPendingDown(4095))
        val pd = two.onPointerEvent(
            listOf(
                PipTouchTracker.Sample(1, 100f, 100f, pressed = true),
                PipTouchTracker.Sample(2, 300f, 500f, pressed = true),
            ),
            720, 1600, 4100,
        )
        assertEquals(1, pd.size)
        assertEquals(pointerDown or (1 shl 8), pd[0].action)
        assertEquals(listOf(0, 1), pd[0].pointerIds.toList())
        val lift = two.onPointerEvent(
            listOf(
                PipTouchTracker.Sample(1, 100f, 100f, pressed = true),
                PipTouchTracker.Sample(2, 300f, 500f, pressed = false),
            ),
            720, 1600, 4120,
        )
        assertEquals(1, lift.size)
        assertEquals(pointerUp or (1 shl 8), lift[0].action)
        // ACTION_POINTER_UP carries every pointer still in the event (the lifting one at its index), as Android expects.
        assertEquals(listOf(0, 1), lift[0].pointerIds.toList())
        // Last finger up is a plain UP and ends the gesture.
        val last = two.onPointerEvent(listOf(PipTouchTracker.Sample(1, 100f, 100f, pressed = false)), 720, 1600, 4130)
        assertEquals(1, last.size)
        assertEquals(up, last[0].action)
        assertFalse(two.hasActivePointers)

        // Cancel when the toggle goes off mid-gesture (only after a DOWN went out); a tap that never flushed needs none.
        val c = PipTouchTracker(touchSlop = 8f) { 720 to 1600 }
        c.onDown(9, 360f, 800f, 720, 1600, 5000)
        assertNull(c.cancelRemaining(5050))
        assertFalse(c.hasActivePointers)
        c.onDown(9, 360f, 800f, 720, 1600, 6000)
        assertNotNull(c.flushPendingDown(6095))
        val ca = c.cancelRemaining(6100)
        assertNotNull(ca)
        assertEquals(cancel, ca!!.action)
        assertEquals(6095L, ca.downTime)
        assertFalse(c.hasActivePointers)
        assertNull(c.cancelRemaining(6200))

        // A child taking the pointer (canceled sample) cancels the streamed fingers.
        val taken = PipTouchTracker(touchSlop = 8f) { 720 to 1600 }
        taken.onDown(4, 360f, 800f, 720, 1600, 7000)
        assertNotNull(taken.flushPendingDown(7095))
        val tc = taken.onPointerEvent(listOf(PipTouchTracker.Sample(4, 360f, 800f, pressed = true, canceled = true)), 720, 1600, 7100)
        assertEquals(1, tc.size)
        assertEquals(cancel, tc[0].action)

        // A stray event after the gesture ended produces nothing.
        assertTrue(taken.onPointerEvent(listOf(PipTouchTracker.Sample(5, 10f, 10f, pressed = false)), 720, 1600, 8000).isEmpty())
    }

    // ---------------------------------------------------------------- 2. orientation watch

    @Test fun theDisplayTurnsForALandscapeAppOnTopOfIt() {
        val portrait = 720
        val landscape = 1600
        // Portrait buffer (natural portrait): a landscape app needs a quarter turn (rotation 1) …
        assertEquals(1, DisplayOrientation.rotation(portrait, landscape, current = 0, appWidth = 1600, appHeight = 720))
        // … and a portrait app at rotation 1 turns back to 0.
        assertEquals(0, DisplayOrientation.rotation(portrait, landscape, current = 1, appWidth = 720, appHeight = 1600))
        // Already the right orientation: nothing to do.
        assertNull(DisplayOrientation.rotation(portrait, landscape, current = 0, appWidth = 720, appHeight = 1600))
        assertNull(DisplayOrientation.rotation(portrait, landscape, current = 1, appWidth = 1600, appHeight = 720))
        // Window sizes unreadable: the requested orientation decides; unspecified → unknown.
        assertEquals(1, DisplayOrientation.rotation(portrait, landscape, 0, 0, 0, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE))
        assertEquals(1, DisplayOrientation.rotation(portrait, landscape, 0, 0, 0, ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE))
        assertEquals(0, DisplayOrientation.rotation(portrait, landscape, 1, 0, 0, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT))
        assertNull(DisplayOrientation.rotation(portrait, landscape, 0, 0, 0, ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED))
        // A square buffer has no landscape to turn to; a landscape buffer is a half turn for the same orientation.
        assertNull(DisplayOrientation.rotation(500, 500, 0, 1600, 720))
        assertNull(DisplayOrientation.rotation(1600, 720, 0, 1600, 720))

        val service = main("virtual/ShizukuShellService.kt")
        assertTrue(service.contains("private fun ensureOrientationWatch()"))
        assertTrue(service.contains("DisplayOrientationWatch("))
        assertTrue(service.contains("sync = ::syncDisplayOrientations"))
        assertTrue(service.contains("private fun syncDisplayOrientations()"))
        assertTrue(service.contains("freezeDisplayRotation"))
        assertTrue(service.contains("wm user-rotation -d \$id lock \$rotation"))
        assertTrue(service.contains("DisplayOrientation.rotation("))
        assertTrue(service.contains("if (Build.VERSION.SDK_INT < 34) return"))
        assertTrue(service.contains("ensureOrientationWatch()") && service.contains("startAwake(id)"))
        assertTrue(service.contains("watch?.close()"))
        assertTrue(service.contains("if (displays.isEmpty()) orientationWatch.also { orientationWatch = null } else null"))

        val watch = main("virtual/DisplayOrientationWatch.kt")
        assertTrue(watch.contains("internal class DisplayOrientationWatch("))
        assertTrue(watch.contains("registerTaskStackListener"))
        assertTrue(watch.contains("ITaskStackListener"))
        assertTrue(watch.contains("const val POLL_MS = 500L"))

        // The PIP window takes the new shape when the frame turns sideways.
        val pip = main("overlay/SystemPip.kt")
        assertTrue(pip.contains("private var lastFrameAspect = 0f"))
        assertTrue(pip.contains("if (aspect > 0f && kotlin.math.abs(aspect - lastFrameAspect) > 0.01f) {"))
        assertTrue(pip.contains("if (view != null) applySize()"))
        // And the resized window never ends up past an edge.
        val applySize = pip.substringAfter("private fun applySize()").substringBefore("if (backgroundShows(inputs)) BackgroundDisplay.scheduleResize(w, h)")
        assertTrue(applySize.contains("SystemPipPolicy.clampWindow(p.x, p.y, w, h, bb.width(), bb.height())"))
    }

    // ---------------------------------------------------------------- 3. AppsAfterTask + SettleBehind

    @Test fun appsAfterTaskDecidesKeepOrCloseAndTheSettleWaitsForThem() {
        fun task(id: Int, pkg: String, playing: Boolean? = false, standard: Boolean = true, own: Boolean = false, muted: Boolean = false) =
            AppsAfterTask.Task(id, listOf(AppsAfterTask.keyOf(pkg, 0, 0)), standard, own, playing, muted)

        // Default: keep an idle app; close one playing audio; own and non-app pages close.
        val fates = AppsAfterTask.decide(
            listOf(
                task(1, "com.kakao.talk"),
                task(2, "com.google.android.youtube", playing = true),
                task(3, "com.phoneuse.kr", own = true),
                task(4, "com.android.launcher", standard = false),
                task(5, "com.example.muted", playing = null, muted = true),
                task(6, "com.example.unknown", playing = null, muted = false),
            ),
            keep = emptySet(), close = emptySet(),
        )
        assertTrue(fates[0].keep)
        assertEquals(AppsAfterTask.Why.Default, fates[0].why)
        assertFalse(fates[1].keep)
        assertEquals(AppsAfterTask.Why.Playing, fates[1].why)
        assertFalse(fates[2].keep)
        assertEquals(AppsAfterTask.Why.Own, fates[2].why)
        assertFalse(fates[3].keep)
        assertEquals(AppsAfterTask.Why.NotApp, fates[3].why)
        assertFalse(fates[4].keep)
        assertEquals(AppsAfterTask.Why.PlaybackUnknown, fates[4].why)
        assertTrue(fates[5].keep)

        // The model's marks win over the default (and close wins over keep).
        val marked = AppsAfterTask.decide(
            listOf(task(7, "com.a"), task(8, "com.b", playing = true)),
            keep = setOf("com.a"), close = setOf("com.b"),
        )
        assertTrue(marked[0].keep)
        assertEquals(AppsAfterTask.Why.Marked, marked[0].why)
        assertFalse(marked[1].keep)
        assertEquals(AppsAfterTask.Why.Marked, marked[1].why)

        // Recheck after the move: it started playing → closed; a marked keep stays.
        val defaultKeep = AppsAfterTask.Fate(task(9, "com.c"), true, AppsAfterTask.Why.Default)
        assertEquals(AppsAfterTask.Why.Playing, AppsAfterTask.recheck(defaultKeep, true).why)
        assertTrue(AppsAfterTask.recheck(defaultKeep, false).keep)
        val markedKeep = defaultKeep.copy(why = AppsAfterTask.Why.Marked)
        assertTrue(AppsAfterTask.recheck(markedKeep, true).keep)

        // dumpsys audio: only started players; unreadable (no section) → null.
        val dump = """
            PlaybackActivityMonitor dump time: 12:00:00
              AudioPlaybackConfiguration piid:12 u/pid:10123/456 state:started type:android.media
              AudioPlaybackConfiguration piid:13 u/pid:10124/457 state:stopped type:android.media
              AudioPlaybackConfiguration piid:14 u/pid:-1/458 state:started type:android.media
        """.trimIndent()
        assertEquals(setOf(10123), AppsAfterTask.playingUids(dump))
        assertNull(AppsAfterTask.playingUids("no audio service here"))
        assertEquals("com.google.android.youtube:playing", AppsAfterTask.closedEntry(fates[1]))
        assertEquals("kept 1, closed 1 (playing 1)", AppsAfterTask.diagnosticsLine(1, listOf("x:playing"), null))
        assertEquals("none", AppsAfterTask.diagnosticsLine(0, emptyList(), null))

        // Keys and user takeover.
        assertEquals("com.kakao.talk", AppsAfterTask.keyOf("com.kakao.talk", 0, 0))
        assertEquals("com.kakao.talk@10", AppsAfterTask.keyOf("com.kakao.talk", 10, 0))
        assertEquals(setOf("com.a", "com.b@10"), AppsAfterTask.normalize(arrayOf("com.a", " com.b@10 ", ""), 0))
        assertTrue(KeptTask("com.a", 1000L).userTookOver(1001L))
        assertFalse(KeptTask("com.a", 1000L).userTookOver(1000L))
        assertFalse(KeptTask("com.a", 1000L).userTookOver(null))

        // SettleBehind: still visible → wait & reorder (every 750 ms); all behind → done; timeout → fallback.
        val moved = setOf(1, 2)
        val wait = SettleBehind.plan(moved, listOf(SettleBehind.Seen(1, true, true), SettleBehind.Seen(2, true, false)), elapsedMs = 100, sinceReorderMs = null)
        assertTrue(wait is SettleBehind.Plan.Wait)
        assertEquals(setOf(1), (wait as SettleBehind.Plan.Wait).reorder)
        val waitNoReorder = SettleBehind.plan(moved, listOf(SettleBehind.Seen(1, true, true), SettleBehind.Seen(2, true, false)), elapsedMs = 100, sinceReorderMs = 200)
        assertEquals(emptySet<Int>(), (waitNoReorder as SettleBehind.Plan.Wait).reorder)
        val done = SettleBehind.plan(moved, listOf(SettleBehind.Seen(1, true, false), SettleBehind.Seen(2, true, false)), elapsedMs = 200, sinceReorderMs = null)
        assertTrue(done is SettleBehind.Plan.Done)
        assertEquals(setOf(1, 2), (done as SettleBehind.Plan.Done).kept)
        assertTrue(done.fallback.isEmpty())
        val timeout = SettleBehind.plan(moved, listOf(SettleBehind.Seen(1, true, true), SettleBehind.Seen(2, false, false)), elapsedMs = SettleBehind.TIMEOUT_MS, sinceReorderMs = null)
        assertEquals(setOf(1), (timeout as SettleBehind.Plan.Done).fallback)
        assertEquals(setOf(2), timeout.gone)
        assertEquals(2_000L, SettleBehind.TIMEOUT_MS)
        assertEquals(750L, SettleBehind.REORDER_EVERY_MS)
        assertEquals(100L, SettleBehind.POLL_MS)
        // closeOut: a timed-out task still visible falls back; one the user opened from behind is left alone.
        val final = SettleBehind.closeOut(
            moved = setOf(1, 2, 3),
            fallback = setOf(1),
            seen = listOf(SettleBehind.Seen(1, true, true), SettleBehind.Seen(2, true, true), SettleBehind.Seen(3, false, false)),
        )
        assertEquals(setOf(1), final.fallback)
        assertEquals(setOf(2), final.kept)
        assertEquals(setOf(3), final.gone)

        // Wiring: the shell transaction, the kept map with resumeKept before a fresh start, and the runner's end-of-task hook.
        assertTrue(ShizukuShellProtocol.TRANSACTION_SETTLE_AFTER_TASK == 6)
        val service = main("virtual/ShizukuShellService.kt")
        assertTrue(service.contains("private fun settleAfterTask(displayId: Int): Triple<Int, Int, String>"))
        assertTrue(service.contains("private fun sortAndMove(displayId: Int): Sorting"))
        assertTrue(service.contains("private fun keepBehind(row: Any): Behind"))
        assertTrue(service.contains("private fun settleBehind(moved: Set<Int>): SettleBehind.Plan.Done?"))
        assertTrue(service.contains("private fun closeOut(displayId: Int, sorting: Sorting, settled: SettleBehind.Plan.Done?): Pair<Int, Int>"))
        assertTrue(service.contains("WindowContainerTransaction"))
        assertTrue(service.contains("moveRootTaskToDisplay"))
        assertTrue(service.contains("private fun resumeKept(displayId: Int, packageName: String, userId: Int): Boolean"))
        assertTrue(service.contains("if (runCatching { resumeKept(displayId, packageName, myUser) }.getOrDefault(false)) return ShizukuShellProtocol.APP_STARTED"))
        assertTrue(service.contains("TRANSACTION_SETTLE_AFTER_TASK -> {"))
        assertTrue(service.contains("private fun playingUids(): Map<Int, Set<String>>?"))
        assertTrue(main("virtual/ShizukuLink.kt").contains("suspend fun settleAfterTask(displayId: Int): Triple<Int, Int, String>?"))
        assertTrue(main("virtual/AppsAfterTask.kt").contains("object AppsAfterTask"))
        assertTrue(main("virtual/SettleBehind.kt").contains("object SettleBehind"))
        assertTrue(main("virtual/AppsAfterTask.kt").contains("internal data class KeptTask"))
        val display = main("virtual/BackgroundDisplay.kt")
        assertTrue(display.contains("suspend fun settleAfterTask(): Result<Unit>"))
        val settle = display.substringAfter("suspend fun settleAfterTask()").substringBefore("suspend fun swipe(")
        assertTrue(settle.contains("ShizukuLink.settleAfterTask(id)"))
        assertTrue(settle.contains("_runningApp.value = null"))
        assertFalse(settle.contains("force-stop"))
        val runner = main("app/AgentRunner.kt")
        assertEquals(1, Regex("BackgroundDisplay\\.settleAfterTask\\(\\)").findAll(runner).count())
        assertTrue(runner.contains("com.phoneuse.virtual.BackgroundDisplay.usedByRun.value &&"))
    }

    // ---------------------------------------------------------------- 4. resizeDisplay

    @Test fun aPipResizeResizesTheRealVirtualDisplayWithAPhoneViewport() {
        // The viewport follows the preview's pixels (long side ≤ 2048) with at least 320 dp on its short side.
        assertEquals(Triple(720, 1600, 280), BackgroundDisplayPolicy.viewportFor(720, 1600, 280))
        assertEquals(Triple(495, 1100, 248), BackgroundDisplayPolicy.viewportFor(495, 1100, 440))
        assertEquals(Triple(495, 223, 112), BackgroundDisplayPolicy.viewportFor(495, 223, 440))
        assertEquals(Triple(922, 2048, 375), BackgroundDisplayPolicy.viewportFor(1080, 2400, 440))
        assertEquals(Triple(200, 200, 100), BackgroundDisplayPolicy.viewportFor(200, 200, 440))
        assertEquals(Triple(1536, 2048, 225), BackgroundDisplayPolicy.viewportFor(3000, 4000, 440))
        // Nonsense falls back to the default phone viewport instead of crashing.
        assertEquals(Triple(720, 1600, 280), BackgroundDisplayPolicy.viewportFor(0, 0, 0))

        // The buffer keeps its rotation when a new logical size is given (Mika's DisplayFrameGeometry.resized).
        assertEquals(720 to 1600, BackgroundDisplayPolicy.resized(720, 1600, android.view.Surface.ROTATION_0, 720, 1600))
        assertEquals(720 to 1600, BackgroundDisplayPolicy.resized(720, 1600, android.view.Surface.ROTATION_90, 1600, 720))
        assertEquals(495 to 1100, BackgroundDisplayPolicy.resized(720, 1600, android.view.Surface.ROTATION_0, 495, 1100))

        assertEquals(7, ShizukuShellProtocol.TRANSACTION_RESIZE_DISPLAY)
        assertEquals(350L, ShizukuShellProtocol.RESIZE_DEBOUNCE_MS)

        val service = main("virtual/ShizukuShellService.kt")
        assertTrue(service.contains("private fun resizeDisplay(displayId: Int, surface: Surface, width: Int, height: Int, dpi: Int): Boolean"))
        assertTrue(service.contains("vd.resize(width, height, dpi)"))
        assertTrue(service.contains("vd.surface = surface"))
        assertTrue(service.contains("oldSurface?.release()"))
        assertTrue(service.contains("TRANSACTION_RESIZE_DISPLAY -> {"))
        assertTrue(service.contains("vd.resize(oldMode.physicalWidth, oldMode.physicalHeight, old.densityDpi)"))
        assertTrue(main("virtual/ShizukuLink.kt").contains("suspend fun resizeDisplay(displayId: Int, surface: Surface, width: Int, height: Int, dpi: Int): Boolean?"))

        val display = main("virtual/BackgroundDisplay.kt")
        assertTrue(display.contains("fun scheduleResize(widthPx: Int, heightPx: Int)"))
        assertTrue(display.contains("suspend fun resize(width: Int, height: Int, dpi: Int): Boolean"))
        val resize = display.substringAfter("suspend fun resize(width: Int, height: Int, dpi: Int): Boolean").substringBefore("suspend fun settleAfterTask()")
        assertTrue(resize.contains("ImageReader.newInstance(bw, bh, PixelFormat.RGBA_8888, 2)"))
        assertTrue(resize.contains("BackgroundDisplayPolicy.resized("))
        // v0.0.92: the dpi handed to the shell is the clamped value.
        assertTrue(resize.contains("ShizukuLink.resizeDisplay(id, next.surface, bw, bh, safeDpi) == true"))
        assertTrue(resize.contains("old.setOnImageAvailableListener(null, null)"))
        // Refused by the shell: the new reader is closed and the old display keeps running (safe fallback).
        assertTrue(resize.contains("the shell refused"))
        assertTrue(resize.contains("return@withContext false"))
        assertTrue(resize.contains("prefs(ctx).edit().putString(KEY_SIZE"))

        // Both resize ends schedule it; the overlay does it when its window is refitted.
        val pip = main("overlay/SystemPip.kt")
        assertTrue(pip.contains("if (backgroundShows(inputs)) BackgroundDisplay.scheduleResize(w, h)"))
        val viewer = main("ui/split/WorkViewer.kt")
        assertTrue(viewer.contains("com.phoneuse.virtual.BackgroundDisplay.scheduleResize("))
    }

    // ---------------------------------------------------------------- 5. AppMuter / AudioMuteLedger (steering)

    @Test fun appsRunningOnTheVirtualDisplayAreMutedAndTheSoundComesBackAtTheTaskEnd() {
        // Keys: the main user is the bare package; another user gets package@user.
        assertEquals("com.kakao.talk", AppAudioKey.of("com.kakao.talk"))
        assertEquals("com.kakao.talk@10", AppAudioKey.of("com.kakao.talk", 10))
        assertEquals("com.kakao.talk" to null, AppAudioKey.parse("com.kakao.talk"))
        assertEquals("com.kakao.talk" to 10, AppAudioKey.parse("com.kakao.talk@10"))
        assertNull(AppAudioKey.parse("not a key"))

        // Ledger: mode before is recorded, mute uses deny, restore writes allow for an unset (default) op.
        assertEquals("deny", AudioMuteLedger.MUTED_MODE)
        assertEquals("allow", AudioMuteLedger.restoreMode(null))
        assertEquals("allow", AudioMuteLedger.restoreMode("default"))
        assertEquals("ignore", AudioMuteLedger.restoreMode("ignore"))
        assertEquals("ignore", AudioMuteLedger.parseSetMode("PLAY_AUDIO: ignore; time=+1s ago"))
        assertNull(AudioMuteLedger.parseSetMode("No operations."))
        assertEquals("allow", AudioMuteLedger.readMode("No operations."))
        assertEquals("deny", AudioMuteLedger.readMode("PLAY_AUDIO: deny; time=+3s ago"))
        val text = AudioMuteLedger.format(mapOf("com.a" to "ignore", "com.b@10" to "default"))
        assertEquals(mapOf("com.a" to "ignore", "com.b@10" to "default"), AudioMuteLedger.parse(text))

        val file = java.io.File.createTempFile("daisy_audio_mute", ".txt")
        try {
            val ledger = AudioMuteLedger(file)
            ledger.put("com.a", "ignore")
            ledger.put("com.b@10", "default")
            // Written to the file, so a killed shell service can recover it.
            val reopened = AudioMuteLedger(file)
            assertTrue(reopened.contains("com.a"))
            assertEquals("ignore", reopened["com.a"])
            // A restore that failed keeps the record for next time; a successful one drops it.
            assertFalse(reopened.restoreAll { key, _ -> key == "com.b@10" })
            assertTrue(reopened.contains("com.a"))
            assertFalse(reopened.contains("com.b@10"))
            assertEquals("ignore", AudioMuteLedger.restoreMode(reopened["com.a"]))
            assertTrue(reopened.restoreAll { _, _ -> true })
            assertTrue(AudioMuteLedger(file).isEmpty())
        } finally {
            file.delete()
        }

        // AppMuter: mute before the launch; a refused launch takes the early mute back; task end takes them all.
        val muter = AppMuter { it == "com.phoneuse.kr" }
        assertTrue(muter.shouldMute("com.kakao.talk"))
        assertFalse(muter.shouldMute("com.phoneuse.kr"))
        muter.noteMuted("com.kakao.talk", early = true)
        assertFalse(muter.shouldMute("com.kakao.talk"))
        muter.opened("com.kakao.talk")
        assertFalse(muter.takeEarly("com.kakao.talk"))
        muter.noteMuted("com.refused", early = true)
        assertTrue(muter.takeEarly("com.refused"))
        muter.noteRestored("com.refused")
        // Restored: it can be muted again next time.
        assertTrue(muter.shouldMute("com.refused"))
        assertEquals(setOf("com.kakao.talk"), muter.takeAll())
        assertTrue(muter.mutedKeys().isEmpty())

        // Wiring: the shell transaction, the app side calls and the restore at settle / disable / destroy.
        assertEquals(8, ShizukuShellProtocol.TRANSACTION_AUDIO)
        assertEquals(1, ShizukuShellProtocol.AUDIO_MUTE)
        assertEquals(2, ShizukuShellProtocol.AUDIO_RESTORE)
        assertEquals(3, ShizukuShellProtocol.AUDIO_RESTORE_ALL)
        assertEquals(4, ShizukuShellProtocol.AUDIO_MODE)
        val service = main("virtual/ShizukuShellService.kt")
        assertTrue(service.contains("private val audioLedger by lazy { AudioMuteLedger(File(\"/data/local/tmp\", \"daisy_audio_mute\")) }"))
        assertTrue(service.contains("private fun audioMuted(packageName: String, user: Int?, muted: Boolean): Boolean"))
        assertTrue(service.contains("private fun restoreAudioMode(packageName: String, user: Int?, mode: String): Boolean"))
        assertTrue(service.contains("private fun restoreAllAudio(): Boolean"))
        assertTrue(service.contains("TRANSACTION_AUDIO -> {"))
        assertTrue(service.contains("appops \$verb --user \$u \$packageName PLAY_AUDIO"))
        assertTrue(service.contains("private fun recoverMuted()"))
        assertTrue(service.contains("runCatching { recoverMuted() }"))
        // Restored when the task ends, when the shell service is destroyed, and recovered at the next start.
        val settle = service.substringAfter("private fun settleAfterTask(displayId: Int)").substringBefore("private fun sortAndMove")
        assertTrue(settle.contains("restoreAllAudio()"))
        assertTrue(service.contains("runCatching { restoreAllAudio() }"))
        val link = main("virtual/ShizukuLink.kt")
        assertTrue(link.contains("suspend fun muteAudio(packageName: String, userId: Int = -1): Boolean?"))
        assertTrue(link.contains("suspend fun restoreAudio(packageName: String, userId: Int = -1): Boolean?"))
        assertTrue(link.contains("suspend fun restoreAllAudio(): Boolean?"))
        val display = main("virtual/BackgroundDisplay.kt")
        assertTrue(display.contains("private val audioMuter = AppMuter"))
        assertTrue(display.contains("if (audioMuter.shouldMute(packageName) && ShizukuLink.muteAudio(packageName) == true) {"))
        assertTrue(display.contains("undoEarlyMute(packageName)"))
        assertTrue(display.contains("private suspend fun restoreAllMuted()"))
        assertTrue(display.contains("audioMuter.takeAll()"))
        val openApp = display.substringAfter("suspend fun openApp(packageName: String): Result<String> {").substringBefore("val resolved = ShellAccess.exec(")
        assertTrue(openApp.contains("audioMuter.noteMuted(packageName, early = true)"))
        assertTrue(openApp.contains("audioMuter.opened(packageName)"))
    }

    // ---------------------------------------------------------------- 6. ScreenOffFocus + screen-off operation (steering)

    @Test fun theBackgroundDisplayKeepsWorkingWithTheMainScreenOff() {
        // The focus window display may take the top focus (OWN_FOCUS, no STEAL_TOP_FOCUS_DISABLED); task displays never do.
        val task = ShizukuShellProtocol.displayFlags(36, trusted = true)
        assertTrue(task and ShizukuShellProtocol.FLAG_OWN_FOCUS != 0)
        assertTrue(task and ShizukuShellProtocol.FLAG_STEAL_TOP_FOCUS_DISABLED != 0)
        val focus = ShizukuShellProtocol.displayFlags(36, trusted = true, focusWindow = true)
        assertTrue(focus and ShizukuShellProtocol.FLAG_OWN_FOCUS != 0)
        assertTrue(focus and ShizukuShellProtocol.FLAG_STEAL_TOP_FOCUS_DISABLED == 0)
        // Older Android (before 16) has neither the focus window nor its flag change.
        val old = ShizukuShellProtocol.displayFlags(33, trusted = true, focusWindow = true)
        assertTrue(old and ShizukuShellProtocol.FLAG_OWN_FOCUS == 0)
        assertTrue(old and ShizukuShellProtocol.FLAG_STEAL_TOP_FOCUS_DISABLED == 0)

        val service = main("virtual/ShizukuShellService.kt")
        assertTrue(service.contains("internal val screenOffFocus: ScreenOffFocus? by lazy {"))
        assertTrue(service.contains("if (Build.VERSION.SDK_INT >= 36) ScreenOffFocus("))
        assertTrue(service.contains("if (trusted) runCatching { screenOffFocus?.add(id) }"))
        assertTrue(service.contains("runCatching { screenOffFocus?.remove(id) }"))
        assertTrue(service.contains("runCatching { screenOffFocus?.clear() }"))
        assertTrue(service.contains("private fun openFocusWindow(): AutoCloseable?"))
        assertTrue(service.contains("ShizukuShellProtocol.displayFlags(Build.VERSION.SDK_INT, trusted = true, focusWindow = true)"))
        assertTrue(service.contains("ImageReader.newInstance(120, 160, PixelFormat.RGBA_8888, 2)"))
        assertTrue(service.contains("internal fun registerMainScreenWatch("))
        // The virtual display is woken by its own display id and kept awake while the main screen is off (v0.0.88).
        assertTrue(service.contains("wakeUpWithDisplayId"))
        assertTrue(service.contains("if (!mainScreenOn()) wakeDisplayGroup(id)"))
        assertTrue(service.contains("private fun awakeBeforeUse(id: Int)"))
        // The partial wake lock that keeps the CPU running with the screen off lives in KeepAliveService, held by
        // every run and by the background display itself.
        val keepAlive = main("service/KeepAliveService.kt")
        assertTrue(keepAlive.contains("PowerManager.PARTIAL_WAKE_LOCK"))
        assertTrue(main("app/AgentRunner.kt").contains("KeepAlive.acquire(context, KEEP_ALIVE_RUN)"))
        assertTrue(main("virtual/BackgroundDisplay.kt").contains("KeepAlive.acquire(context, KEEP_ALIVE)"))

        val focusFile = main("virtual/ScreenOffFocus.kt")
        assertTrue(focusFile.contains("class ScreenOffFocusActivity : Activity()"))
        assertTrue(focusFile.contains("if (Build.VERSION.SDK_INT < 36 || display?.name != ScreenOffFocus.NAME) {"))
        assertTrue(focusFile.contains("internal class ScreenOffFocus("))
        assertTrue(focusFile.contains("const val NAME = \"daisy-screen-off-focus\""))
        val manifest = file("src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("android:name=\".virtual.ScreenOffFocusActivity\""))
        assertTrue(manifest.contains("android:exported=\"true\""))
        assertTrue(manifest.contains("android:permission=\"android.permission.INTERACT_ACROSS_USERS_FULL\""))
    }

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("versionCode = 103"))
        assertTrue(build.contains("versionName = \"0.1.03\""))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.90] - 2026-12-25"))
        assertTrue(changelog.contains("## [0.0.89] - 2026-12-25"))
    }
}
