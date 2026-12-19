package com.phoneuse.service

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.80: the flicker-free live capture and the call's stability. The geometry of the window capture is pure and
 * tested here; the Android pieces (MediaProjection callback, window screenshot, the fallback order) are pinned from
 * the source so a refactor cannot quietly put the overlay back into the live picture or drop the projection's
 * lifecycle.
 */
class WindowCaptureTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).firstOrNull { it.isFile }?.readText()
            ?: error("not found: $relative")

    private fun win(
        id: Int,
        type: Int,
        pkg: String? = "com.app",
        layer: Int = 0,
        bounds: IntArray = intArrayOf(0, 0, 1080, 2400),
        title: String? = null,
    ) = WindowCapturePolicy.Window(id, type, pkg, layer, bounds, visible = true, title = title)

    @Test fun theAppAndKeyboardAreCompositedAndOurOwnOverlayIsLeftOut() {
        val list = listOf(
            win(1, WindowCapturePolicy.TYPE_APPLICATION, "com.app", 1),
            // Our SYSTEM_ALERT_WINDOW ink is reported as a system window of our own package.
            win(2, WindowCapturePolicy.TYPE_SYSTEM, "com.phoneuse.kr", 2),
            win(3, WindowCapturePolicy.TYPE_INPUT_METHOD, "com.samsung.android.honeyboard", 3, intArrayOf(0, 1700, 1080, 2400)),
            win(4, android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, "com.phoneuse.kr", 4),
            win(5, WindowCapturePolicy.TYPE_SYSTEM, "com.android.systemui", 0, intArrayOf(0, 0, 1080, 80)),
        )
        val picked = WindowCapturePolicy.select(list, ownPackage = "com.phoneuse.kr")
        // The app and the system bar by layer, the keyboard last; our own ink and the accessibility layer are gone.
        assertEquals(listOf(5, 1, 3), picked.map { it.id })
        // A system window with our ink title is left out even if the package could not be read.
        val titled = WindowCapturePolicy.select(
            listOf(win(1, WindowCapturePolicy.TYPE_APPLICATION), win(6, WindowCapturePolicy.TYPE_SYSTEM, null, title = "PhoneUse guide")),
            ownPackage = "com.phoneuse.kr",
        )
        assertEquals(listOf(1), titled.map { it.id })
        // No app window: nothing to photograph (the caller falls back to the projection or a full screenshot).
        assertTrue(WindowCapturePolicy.select(listOf(win(2, WindowCapturePolicy.TYPE_SYSTEM, "com.phoneuse.kr")), "com.phoneuse.kr").isEmpty())
        // Tiny or invisible windows are skipped.
        assertTrue(
            WindowCapturePolicy.select(
                listOf(win(1, WindowCapturePolicy.TYPE_APPLICATION, bounds = intArrayOf(0, 0, 1, 1))),
                "com.phoneuse.kr",
            ).isEmpty(),
        )
    }

    @Test fun theFrameIsScaledToTheLongSideAndWindowsLandWhereTheyWere() {
        // v0.0.81: the long side caps at 1280 px (Skydive's default) — a 1080x2400 phone becomes 576x1280.
        assertEquals(576 to 1280, WindowCapturePolicy.scaledSize(1080, 2400, 1280))
        assertEquals(540 to 1200, WindowCapturePolicy.scaledSize(1080, 2400, 1200))
        // A screen shorter than the cap is not enlarged.
        assertEquals(400 to 800, WindowCapturePolicy.scaledSize(400, 800, 1280))
        assertEquals(1 to 1, WindowCapturePolicy.scaledSize(0, 0, 1280))
        // A keyboard at the bottom third of a 1080x2400 screen stays at the bottom third of the 540x1200 frame.
        val ime = WindowCapturePolicy.destRect(intArrayOf(0, 1700, 1080, 2400), 1080, 2400, 540, 1200)
        assertTrue(ime.contentEquals(intArrayOf(0, 850, 540, 1200)))
        val split = WindowCapturePolicy.destRect(intArrayOf(540, 0, 1080, 2400), 1080, 2400, 540, 1200)
        assertTrue(split.contentEquals(intArrayOf(270, 0, 540, 1200)))
    }

    @Test fun theLiveFrameTriesWindowCaptureThenTheProjectionThenTheScreenshot() {
        val controller = file("src/main/java/com/phoneuse/service/AccessibilityDeviceController.kt")
        val live = controller.substringAfter("override suspend fun liveFrame(").substringBefore("override fun windowCaptureReady")
        val window = live.indexOf("WindowCapture.captureJpeg")
        val projection = live.indexOf("VirtualDisplaySupport.latestJpeg")
        val screenshot = live.indexOf("capture(copyPixels = true)")
        assertTrue("window capture first", window in 0 until projection)
        assertTrue("projection before the full screenshot", projection in 0 until screenshot)
        assertTrue(live.contains("UPSIDE_DOWN_CAKE"))
        // The projection photographs our overlays, so the ink layer is hidden for that read only.
        assertTrue(live.contains("OverlayInk.hiddenForCapture"))
        assertTrue(live.contains("withoutGuideMarks"))
    }

    @Test fun theProjectionMirrorIsAStreamWithItsLifecycleRegistered() {
        val support = file("src/main/java/com/phoneuse/service/VirtualDisplaySupport.kt")
        // Android 14+ needs the callback before createVirtualDisplay; onStop drops the mirror and tells the service.
        assertTrue(support.contains("registerCallback(callback, Handler(Looper.getMainLooper()))"))
        assertTrue(support.contains("override fun onStop()"))
        assertTrue(support.contains("onProjectionStopped()"))
        assertTrue(support.contains("setOnImageAvailableListener"))
        assertTrue(support.contains("fun latestJpeg("))
        assertTrue(support.contains("maxAgeMs"))
        val attach = support.substringAfter("fun attach(").substringBefore("private fun unregisterCallback")
        assertTrue(attach.indexOf("registerCallback") in 0 until attach.indexOf("projectionCallback = callback"))
        val service = file("src/main/java/com/phoneuse/service/ProjectionService.kt")
        assertTrue(service.contains("VirtualDisplaySupport.attach(projection, this)"))
        assertTrue(service.contains("VirtualDisplaySupport.onStopped = { stopSelf() }"))
        assertTrue(service.contains("VirtualDisplaySupport.onStopped = null"))
    }

    @Test fun theWindowCaptureUsesTakeScreenshotOfWindowOnlyOnAndroid14AndFailsSoftly() {
        val capture = file("src/main/java/com/phoneuse/service/WindowCapture.kt")
        assertTrue(capture.contains("takeScreenshotOfWindow("))
        assertTrue(capture.contains("Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE"))
        assertTrue(capture.contains("hardwareBuffer"))
        assertTrue(capture.contains("buffer.close()"))
        // Any failure returns null so the caller can fall back instead of failing the call.
        assertTrue(capture.contains("catch (t: Throwable)"))
        assertTrue(capture.contains("window capture failed"))
    }

    @Test fun theLivePumpNoticesChangesFromScreenEventsAndSkipsTheTreePoll() {
        val pump = file("src/main/java/com/phoneuse/voice/LiveScreenPump.kt")
        assertTrue(pump.contains("LiveFrame.TICK_MS"))
        assertTrue(pump.contains("LiveDeviceController.lastScreenEventAt()"))
        assertTrue(pump.contains("LiveFrame.due(now, lastAt, changed, gap)"))
        assertTrue(pump.contains("busy() && !flickerFree()"))
        assertTrue(pump.contains("LiveFrame.BUSY_GAP_MS"))
        val gemini = file("src/main/java/com/phoneuse/voice/GeminiLiveCall.kt")
        assertTrue(gemini.contains("LiveScreenPump("))
        assertFalse(gemini.contains("private var screenJob"))
        val openAi = file("src/main/java/com/phoneuse/voice/OpenAiRealtimeCall.kt")
        assertTrue(openAi.contains("LiveScreenPump("))
    }

    @Test fun theDeviceControllerExposesTheCheapLiveSignals() {
        val iface = file("src/main/java/com/phoneuse/agent/DeviceController.kt")
        assertTrue(iface.contains("fun windowCaptureReady(): Boolean = false"))
        assertTrue(iface.contains("fun lastScreenEventAt(): Long = 0L"))
        assertTrue(iface.contains("fun activePackageName(): String? = null"))
        val live = file("src/main/java/com/phoneuse/app/OverlaySession.kt")
        assertTrue(live.contains("override fun windowCaptureReady()"))
        assertTrue(live.contains("override fun lastScreenEventAt()"))
        assertTrue(live.contains("override fun activePackageName()"))
        // With the accessibility service off the live picture still comes from the attached projection.
        val frame = live.substringAfter("override suspend fun liveFrame(").substringBefore("override fun windowCaptureReady")
        assertTrue(frame.contains("VirtualDisplaySupport.latestJpeg"))
    }
}
