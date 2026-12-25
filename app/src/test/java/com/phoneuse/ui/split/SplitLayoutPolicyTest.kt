package com.phoneuse.ui.split

import com.phoneuse.ui.fold.Posture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.0.84: large screens (>= 840dp) split into chat + live task viewer; phones keep the v0.0.83 layout. */
class SplitLayoutPolicyTest {

    @Test fun expandedWidthFrom840DpUsesTheSplitLayout() {
        assertEquals(840, SplitLayoutPolicy.EXPANDED_WIDTH_DP)
        assertTrue(SplitLayoutPolicy.shouldUseSplitLayout(840, Posture.FLAT))
        assertTrue(SplitLayoutPolicy.shouldUseSplitLayout(1280, Posture.FLAT))
        // A large DeX / split window in multi-window is still wide enough.
        assertTrue(SplitLayoutPolicy.shouldUseSplitLayout(1000, Posture.FLAT))
        // Phones and the unfolded fold (< 840dp) keep the old layout.
        assertFalse(SplitLayoutPolicy.shouldUseSplitLayout(839, Posture.FLAT))
        assertFalse(SplitLayoutPolicy.shouldUseSplitLayout(360, Posture.FLAT))
        assertFalse(SplitLayoutPolicy.shouldUseSplitLayout(832, Posture.BOOK))
    }

    @Test fun tabletopAndOtherScreensDoNotSplit() {
        assertFalse(SplitLayoutPolicy.shouldUseSplitLayout(1280, Posture.TABLETOP))
        assertFalse(SplitLayoutPolicy.shouldUseSplitLayout(1280, Posture.FLAT, isChatScreen = false))
    }

    @Test fun theUserCanFoldTheSplitAway() {
        assertFalse(SplitLayoutPolicy.shouldUseSplitLayout(1280, Posture.FLAT, collapsed = true))
        assertTrue(SplitLayoutPolicy.shouldUseSplitLayout(1280, Posture.FLAT, collapsed = false))
    }

    @Test fun theDividerFractionIsClamped() {
        assertEquals(SplitLayoutPolicy.LEFT_FRACTION, SplitLayoutPolicy.clampFraction(0.45f), 0.0001f)
        assertEquals(SplitLayoutPolicy.MIN_FRACTION, SplitLayoutPolicy.clampFraction(0.01f), 0.0001f)
        assertEquals(SplitLayoutPolicy.MAX_FRACTION, SplitLayoutPolicy.clampFraction(0.99f), 0.0001f)
    }

    @Test fun theViewerShowsBackgroundOnlyWhenThisRunUsesIt() {
        assertEquals(
            WorkViewerMode.BACKGROUND,
            SplitLayoutPolicy.viewerMode(running = true, backgroundActive = true, backgroundUsedByRun = true, backgroundRunningApp = false, backgroundCaptureFailed = false),
        )
        // Running on the phone's own screen even while the background display is on: show the main mirror.
        assertEquals(
            WorkViewerMode.MIRROR,
            SplitLayoutPolicy.viewerMode(running = true, backgroundActive = true, backgroundUsedByRun = false, backgroundRunningApp = false, backgroundCaptureFailed = false),
        )
        // Background frames unreadable: fall back to the main screen, never a frozen background picture.
        assertEquals(
            WorkViewerMode.MIRROR,
            SplitLayoutPolicy.viewerMode(running = true, backgroundActive = true, backgroundUsedByRun = true, backgroundRunningApp = false, backgroundCaptureFailed = true),
        )
        assertEquals(
            WorkViewerMode.MIRROR,
            SplitLayoutPolicy.viewerMode(running = true, backgroundActive = false, backgroundUsedByRun = false, backgroundRunningApp = false, backgroundCaptureFailed = false),
        )
    }

    @Test fun idleViewerShowsABackgroundAppOrTheEmptyState() {
        assertEquals(
            WorkViewerMode.BACKGROUND,
            SplitLayoutPolicy.viewerMode(running = false, backgroundActive = true, backgroundUsedByRun = false, backgroundRunningApp = true, backgroundCaptureFailed = false),
        )
        assertEquals(
            WorkViewerMode.IDLE,
            SplitLayoutPolicy.viewerMode(running = false, backgroundActive = true, backgroundUsedByRun = false, backgroundRunningApp = false, backgroundCaptureFailed = false),
        )
        assertEquals(
            WorkViewerMode.IDLE,
            SplitLayoutPolicy.viewerMode(running = false, backgroundActive = false, backgroundUsedByRun = false, backgroundRunningApp = false, backgroundCaptureFailed = false),
        )
        // A background app whose frames cannot be read does not keep the viewer on a dead picture.
        assertEquals(
            WorkViewerMode.IDLE,
            SplitLayoutPolicy.viewerMode(running = false, backgroundActive = true, backgroundUsedByRun = false, backgroundRunningApp = true, backgroundCaptureFailed = true),
        )
    }

    @Test fun contentScaleFitMappingPutsTheMarkerOnTheSamePixel() {
        // A 720x1600 display picture in a 1000x600 view: scale = min(1000/720, 600/1600) = 0.375, width 270, centred.
        val box = SplitLayoutPolicy.fitTransform(720, 1600, 1000f, 600f)
        assertEquals(0.375f, box.scale, 0.0001f)
        assertEquals((1000f - 270f) / 2f, box.left, 0.0001f)
        assertEquals(0f, box.top, 0.0001f)
        // The centre of the display lands on the centre of the view.
        assertEquals(500f, box.x(360f), 0.001f)
        assertEquals(300f, box.y(800f), 0.001f)
        // A zero size never divides by zero.
        assertEquals(0f, SplitLayoutPolicy.fitTransform(0, 0, 100f, 100f).scale, 0f)
    }

    @Test fun elapsedAndAgoText() {
        assertEquals("0:00", SplitLayoutPolicy.elapsedText(0))
        assertEquals("0:09", SplitLayoutPolicy.elapsedText(9_400))
        assertEquals("1:05", SplitLayoutPolicy.elapsedText(65_000))
        assertEquals("12:00", SplitLayoutPolicy.elapsedText(720_000))
        assertEquals("방금 전", SplitLayoutPolicy.agoText(5_000))
        assertEquals("30초 전", SplitLayoutPolicy.agoText(30_000))
        assertEquals("2분 전", SplitLayoutPolicy.agoText(125_000))
        assertEquals("3시간 전", SplitLayoutPolicy.agoText(3 * 3_600_000L + 5_000))
        assertEquals("2일 전", SplitLayoutPolicy.agoText(2 * 86_400_000L))
    }

    @Test fun theManifestLetsTheWindowBeAnySize() {
        val manifest = listOf(
            java.io.File("src/main/AndroidManifest.xml"),
            java.io.File("app/src/main/AndroidManifest.xml"),
            java.io.File("../src/main/AndroidManifest.xml"),
        ).first { it.isFile }.readText()
        assertTrue(manifest.contains("android:resizeableActivity=\"true\""))
        assertTrue(manifest.contains("orientation|screenSize|smallestScreenSize"))
    }
}
