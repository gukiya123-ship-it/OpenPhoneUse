package com.phoneuse.agent

import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import com.phoneuse.service.IdleWaiter
import com.phoneuse.service.ScrollSettle
import com.phoneuse.service.ScreenSample
import com.phoneuse.service.SettlePolicy
import com.phoneuse.service.Settled
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.1.02 speed pass: faster scroll gestures and settle, an adaptive re-check of a gliding list before it is called
 * the end, and the tightened transition timings of the controller (app launch, back, tap).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class V102SpeedTest {

    private fun node(text: String?, top: Int, actionable: Boolean = true) = UiNode(
        windowId = 0, path = listOf(top), className = "android.widget.TextView", text = text,
        contentDescription = null, hint = null, viewId = null,
        bounds = Bounds(0, top, 1080, top + 180), clickable = actionable,
    )

    private fun screen(vararg nodes: UiNode): CompressedScreen =
        TreeCompressor.compress(ScreenSnapshot("com.daangn", 1080, 2400, nodes.toList()))

    private fun q(vararg words: String) = ScrollUntil.Query.of(words.toList(), null, emptyList())

    @Test
    fun aGlidingListGetsOneMoreLookBeforeItIsCalledTheEnd() = runTest {
        // The first read after the swipe still shows the old screen (the list is gliding); the re-check shows the
        // item. It must not be cut short as the end of the list.
        val screens = listOf(
            screen(node("갤럭시 S26", 300)),
            screen(node("갤럭시 S26", 300)),
            screen(node("갤럭시 S26", 300), node("아이폰 15 프로", 900)),
        )
        var i = 0
        var pauses = 0
        val r = ScrollUntil.run(
            q("아이폰 15"), "down", 5,
            read = { screens[minOf(i++, screens.size - 1)] },
            swipe = { true },
            pause = { pauses++ },
        )
        assertEquals(1, r.swipes)
        assertNotNull(r.found)
        assertEquals("아이폰 15 프로", r.found?.label)
        // One pause after the swipe, one before the re-check.
        assertEquals(2, pauses)
    }

    @Test
    fun aListThatNeverMovesStillEndsAfterTwoSwipes() = runTest {
        val same = screen(node("갤럭시 S26", 300))
        var swipes = 0
        val r = ScrollUntil.run(q("없는 것"), "down", 20, read = { same }, swipe = { swipes++; true }, pause = {})
        assertEquals(ScrollUntil.STALL_LIMIT, swipes)
        assertEquals(ScrollUntil.End.ListEnd, r.end)
    }

    @Test
    fun theScrollSettleIsTighterThanTheV055TapSettle() {
        // v0.1.02: a scroll ends after 42 ms of quiet with a 28 ms stable gap, and caps at 360 / 190 ms.
        assertTrue(ScrollSettle.FULL.quietMs <= 45)
        assertTrue(ScrollSettle.FULL.stableGapMs <= 30)
        assertTrue(ScrollSettle.FULL.capMs <= 360)
        assertTrue(ScrollSettle.QUICK.capMs <= 190)
        assertTrue(ScrollSettle.QUICK.firstEventMs <= 60)
    }

    @Test
    fun aScrollSettlesOnTheFirstStableScreenWellUnderItsCap() = runTest {
        val w = IdleWaiter { currentTime }
        launch {
            delay(10)
            w.onEvent("com.app", IdleWaiter.TYPE_VIEW_SCROLLED)
        }
        val result = w.settle(ScrollSettle.QUICK, waitForChange = true, baseline = "old".hashCode()) {
            ScreenSample("new".hashCode(), busy = false)
        }
        assertEquals(Settled.QUIET, result)
        assertTrue("returned at $currentTime", currentTime in 40..90)
        assertTrue("returned at $currentTime (cap ${ScrollSettle.QUICK.capMs})", currentTime < ScrollSettle.QUICK.capMs)
    }

    @Test
    fun aPageChangeDuringAnAppTransitionEndsTheWaitBeforeTheOldCap() = runTest {
        // The v0.1.02 app-launch policy (see AccessibilityDeviceController.APP_SETTLE): a window state change (a new
        // page arriving) ends the wait at the first clean sample after it. The old policy (firstEventMs 1050,
        // sampleFromMs 1050) could not sample before 1050 ms and waited that long.
        val appSettle = SettlePolicy(firstEventMs = 720, quietMs = 150, capMs = 1500, stableGapMs = 55, animatedCapMs = 900, sampleFromMs = 620)
        val w = IdleWaiter { currentTime }
        launch {
            delay(120)
            w.onEvent("com.app", IdleWaiter.TYPE_WINDOW_STATE_CHANGED)
        }
        val result = w.settle(appSettle, waitForChange = true, baseline = "splash".hashCode()) {
            if (currentTime < 130) ScreenSample("splash".hashCode(), busy = false) else ScreenSample("home".hashCode(), busy = false)
        }
        assertEquals(Settled.PAGE, result)
        assertTrue("returned at $currentTime", currentTime < 400)
        assertTrue("returned at $currentTime (old first-event window was 1050 ms)", currentTime < 1050)
    }

    @Test
    fun theV102TransitionAndScrollTimingsAreInPlace() {
        val controller = file("src/main/java/com/phoneuse/service/AccessibilityDeviceController.kt")
        // Tap settle: 240/90/760/48/320 and its quick twin 120/85/280/44/190.
        assertTrue(controller.contains("val SETTLE = SettlePolicy(firstEventMs = 240, quietMs = 90, capMs = 760, stableGapMs = 48, animatedCapMs = 320)"))
        assertTrue(controller.contains("val QUICK_SETTLE = SettlePolicy(firstEventMs = 120, quietMs = 85, capMs = 280, stableGapMs = 44, animatedCapMs = 190)"))
        // App launch / link: 720 / 1500 ms (was 1050 / 2100), first sample at 620 ms.
        assertTrue(controller.contains("val APP_SETTLE = SettlePolicy(firstEventMs = 720, quietMs = 150, capMs = 1500, stableGapMs = 55, animatedCapMs = 900, sampleFromMs = 620)"))
        assertTrue(controller.contains("val LINK_SETTLE = SettlePolicy(firstEventMs = 420, quietMs = 150, capMs = 1500, stableGapMs = 55, animatedCapMs = 800, sampleFromMs = 420)"))
        // Waiting for a window to appear: 1000 ms cap, polled every 14 ms; a blank window 500 ms.
        assertTrue(controller.contains("const val APP_WINDOW_WAIT_MS = 1000L"))
        assertTrue(controller.contains("const val APP_WINDOW_POLL_MS = 14L"))
        assertTrue(controller.contains("const val BLANK_WAIT_MS = 500L"))

        val smooth = file("src/main/java/com/phoneuse/agent/SmoothScroll.kt")
        assertTrue(smooth.contains("const val SWIPE_MS = 105L"))
        assertTrue(smooth.contains("const val SWIPE_MS_MIN = 85L"))
        assertTrue(smooth.contains("const val SWIPE_MS_MAX = 120L"))
        assertTrue(smooth.contains("const val STEP = 0.70f"))
        assertTrue(smooth.contains("const val JUMP_SHARE = 0.84f"))

        val until = file("src/main/java/com/phoneuse/agent/ScrollUntil.kt")
        assertTrue(until.contains("const val SETTLE_MS = 45L"))
        assertTrue(until.contains("const val FAST_SETTLE_MS = 32L"))

        val watch = file("src/main/java/com/phoneuse/agent/ScreenWatch.kt")
        assertTrue(watch.contains("const val POLL_MS = 90L"))
        assertTrue(watch.contains("const val FIRST_POLL_MS = 40L"))
    }

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()
}
