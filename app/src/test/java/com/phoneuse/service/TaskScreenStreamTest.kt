package com.phoneuse.service

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.81, the owner: "통화가 아니라 화면보고 실시간으로 움직이는 스카이다이브처럼". A plain task — a typed request on
 * CheaperInference / OpenLux / GPT Plus included — keeps a real-time 1 fps stream of 1280 px / quality 70 frames in
 * memory and reads the cached frame at each step, and every tap, swipe, scroll and typing is shown on the
 * click-through overlay at the target just before it happens.
 */
class TaskScreenStreamTest {
    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).firstOrNull { it.isFile }?.readText()
            ?: error("not found: $relative")

    @Test
    fun theStreamKeepsSkydiveSizedFramesAtOnePerSecond() {
        val stream = file("src/main/java/com/phoneuse/service/TaskScreenStream.kt")
        assertTrue(stream.contains("const val MAX_EDGE = LiveFrame.MAX_EDGE"))
        assertTrue(stream.contains("const val QUALITY = LiveFrame.QUALITY"))
        assertEquals(1_000L, TaskScreenStream.MIN_GAP_MS)
        assertEquals(150L, TaskScreenStream.ACTION_GAP_MS)
        assertEquals(120L, TaskScreenStream.TICK_MS)
        assertTrue(TaskScreenStream.MAX_EDGE == 1280)
        assertTrue(TaskScreenStream.QUALITY == 70)
        // A changed screen (the accessibility event clock) brings a new frame; an action asks for one right away;
        // an idle screen is refreshed on a timer. Never a fixed sleep before a capture.
        assertTrue(stream.contains("lastEventAt"))
        assertTrue(stream.contains("requestNow()"))
        assertTrue(stream.contains("awaitFresh("))
        assertTrue(stream.contains("rawFrame(MAX_EDGE, QUALITY)"))
        assertFalse(stream.contains("Thread.sleep("))
    }

    @Test
    fun theStepReadsTheCachedFrameInsteadOfTakingAScreenshotAgain() {
        val controller = file("src/main/java/com/phoneuse/service/AccessibilityDeviceController.kt")
        val marked = controller.substringAfter("override suspend fun markedScreenshot(").substringBefore("private suspend fun markCached(")
        assertTrue("marked frame comes from the stream cache", marked.indexOf("TaskScreenStream.latest()") in 0 until marked.indexOf("capture(copyPixels = true)"))
        assertTrue(marked.contains("TaskScreenStream.awaitFresh("))
        assertTrue(controller.contains("private suspend fun markCached("))
        assertTrue(controller.contains("BitmapFactory.decodeByteArray(jpeg"))
        // A plain screenshot with no marks is the cached JPEG itself, no decode or re-encode at all.
        val shot = controller.substringAfter("override suspend fun screenshot()").substringBefore("override suspend fun liveFrame(")
        assertTrue(shot.contains("TaskScreenStream.latest()?.let { return it }"))
        // The grid picture and the capture probe use the same cache.
        assertTrue(controller.contains("gridCached(cached)"))
        assertTrue(controller.substringAfter("override suspend fun canCaptureScreen()").substringBefore("override suspend fun markedScreenshot(").contains("TaskScreenStream.lastBlocked()"))
        // v0.1.02: the step picture's long side is 1440 px at quality 76 (v0.0.81-0.1.01: Skydive's 1280 px / 70),
        // so a vision model can read small Korean labels and numbers on the screen.
        assertTrue(controller.contains("const val MAX_EDGE = 1440"))
        assertTrue(controller.contains("const val JPEG_QUALITY = 76"))
        assertTrue(controller.contains("const val STREAM_WAIT_MS = 450L"))
        // The live call and the task stream share one capture chain.
        val raw = controller.substringAfter("internal suspend fun rawFrame(").substringBefore("override fun windowCaptureReady")
        assertTrue(raw.indexOf("WindowCapture.captureJpeg") in 0 until raw.indexOf("VirtualDisplaySupport.latestJpeg"))
        assertTrue(raw.indexOf("VirtualDisplaySupport.latestJpeg") in 0 until raw.lastIndexOf("capture(copyPixels = true)"))
    }

    @Test
    fun theStreamRunsForEveryTaskNotOnlyForCalls() {
        val app = file("src/main/java/com/phoneuse/PhoneUseApp.kt")
        assertTrue(app.contains("TaskScreenStream.init(this)"))
        assertTrue(app.contains("AppGraph.runner.running.collect"))
        assertTrue(app.contains("TaskScreenStream.start(hudScope)"))
        assertTrue(app.contains("TaskScreenStream.stop()"))
        // The stream follows the accessibility service and does nothing when it is off.
        val stream = file("src/main/java/com/phoneuse/service/TaskScreenStream.kt")
        assertTrue(stream.contains("PhoneUseAccessibilityService.instance?.takeIf { it.isConnectionLive() }"))
        assertTrue(stream.contains("controller.rawFrame("))
    }

    @Test
    fun everyActionAsksForAFreshFrameAndShowsItsTargetOnTheClickThroughOverlay() {
        val controller = file("src/main/java/com/phoneuse/service/AccessibilityDeviceController.kt")
        // An action straight after another is not served from a frame taken before it.
        assertTrue("requestNow wired after actions", Regex("TaskScreenStream\\.requestNow\\(\\)").findAll(controller).count() >= 9)
        assertTrue(controller.contains("private fun announceTarget("))
        for (kind in listOf("GuideItem.box(", "GuideItem.circle(", "GuideItem.arrow(", "GuideItem.ripple(")) {
            assertTrue("missing target mark $kind", controller.contains(kind))
        }
        // Before a press: box/circle + ripple; a swipe or drag: an arrow from start to end; a scroll: a direction arrow;
        // typing: a box with the field's label. All on the click-through layer (FLAG_NOT_TOUCHABLE in GuideOverlay).
        val tap = controller.substringAfter("override suspend fun tap(").substringBefore("override suspend fun longPress(")
        assertTrue(tap.contains("announceTarget("))
        assertTrue(tap.contains("GuideItem.circle("))
        assertTrue(tap.contains("GuideItem.ripple("))
        assertTrue(tap.contains("TaskScreenStream.requestNow()"))
        val swipe = controller.substringAfter("override suspend fun swipe(").substringBefore("override suspend fun drag(")
        assertTrue(swipe.contains("GuideItem.arrow("))
        assertTrue(swipe.contains("tr(\"swipe\", \"밀기\")"))
        assertTrue(swipe.contains("TaskScreenStream.requestNow()"))
        val typing = controller.substringAfter("override suspend fun setText(").substringBefore("override suspend fun imeEnter(")
        assertTrue(typing.contains("GuideItem.box("))
        assertTrue(typing.contains("tr(\"Type\", \"입력\")"))
        assertTrue(typing.contains("TaskScreenStream.requestNow()"))
        val click = controller.substringAfter("override suspend fun click(").substringBefore("override suspend fun swipe(")
        assertTrue(click.contains("GuideItem.box("))
        assertTrue(click.contains("TaskScreenStream.requestNow()"))
        val scroll = controller.substringAfter("override suspend fun scroll(").substringBefore("private fun scrollByAction(")
        assertTrue(scroll.contains("GuideItem.arrow("))
        assertTrue(scroll.contains("tr(\"scroll \$direction\", \"스크롤\")"))
        assertTrue(controller.contains("const val TARGET_TTL_MS = 2_200L"))
    }
}
