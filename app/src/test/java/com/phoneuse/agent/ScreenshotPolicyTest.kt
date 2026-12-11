package com.phoneuse.agent

import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The adaptive screenshot mode's rule (settings "모델에 보내는 화면 내용: 자동"): the picture goes with a step only
 * where the element list cannot carry the screen, and never at all when the user chose text only.
 */
class ScreenshotPolicyTest {
    private fun node(text: String?, y: Int, clickable: Boolean = true) = UiNode(
        windowId = 0, path = listOf(y), className = "android.widget.Button", text = text,
        contentDescription = null, hint = null, viewId = null,
        bounds = Bounds(100, y, 300, y + 60), clickable = clickable,
    )

    private fun screen(vararg roots: UiNode) = TreeCompressor.compress(ScreenSnapshot("com.app", 1080, 2400, roots.toList()))

    /** A screen the model can work from by number: several named controls. */
    private val rich = screen(node("검색", 100), node("장바구니", 200), node("마이", 300), node("홈", 400), node("더보기", 500))

    /** Many nodes, almost none of them named: a web view or a canvas that draws its own buttons. */
    private val poor = screen(*(0 until 8).map { node(null, 100 + it * 100, clickable = it % 2 == 0) }.toTypedArray())

    /** Nothing on the list to name: a photo, a video frame, a map, a screen still loading. */
    private val nameless = screen(node(null, 100), node("", 200, clickable = false))

    /** Not one element: an image-only screen the accessibility tree does not describe. */
    private val empty = screen()

    @Test fun aRichTreeGoesTextOnlyInAutoMode() {
        assertFalse(ScreenshotPolicy.attach(ScreenshotMode.AUTO, rich, unchangedStreak = 0))
    }

    @Test fun aThinTreeCarriesItsPictureInAutoMode() {
        assertTrue(ScreenshotPolicy.attach(ScreenshotMode.AUTO, poor, unchangedStreak = 0))
        assertTrue(ScreenshotPolicy.attach(ScreenshotMode.AUTO, nameless, unchangedStreak = 0))
        assertTrue(ScreenshotPolicy.attach(ScreenshotMode.AUTO, empty, unchangedStreak = 0))
    }

    @Test fun twoStepsThatChangedNothingAskForThePicture() {
        // No change at all after the first: the second answer carries it.
        assertFalse(ScreenshotPolicy.attach(ScreenshotMode.AUTO, rich, unchangedStreak = 0))
        assertFalse(ScreenshotPolicy.attach(ScreenshotMode.AUTO, rich, unchangedStreak = 1))
        assertTrue(ScreenshotPolicy.attach(ScreenshotMode.AUTO, rich, unchangedStreak = 2))
    }

    @Test fun theModelCanAskForThePictureAtAnyStep() {
        assertTrue(ScreenshotPolicy.attach(ScreenshotMode.AUTO, rich, unchangedStreak = 0, requested = true))
    }

    @Test fun aWithheldScreenIsNeverPictured() {
        val blocked = withBlocked(empty)
        assertFalse(ScreenshotPolicy.treeIsThin(blocked, unchangedStreak = 0))
        assertFalse(ScreenshotPolicy.attach(ScreenshotMode.AUTO, blocked, unchangedStreak = 5))
    }

    @Test fun alwaysSendsEveryStepAndOffNeverSends() {
        for (s in listOf(rich, poor, nameless, empty)) {
            assertTrue(ScreenshotPolicy.attach(ScreenshotMode.ALWAYS, s, unchangedStreak = 0))
            assertFalse(ScreenshotPolicy.attach(ScreenshotMode.OFF, s, unchangedStreak = 0))
            assertFalse(ScreenshotPolicy.attach(ScreenshotMode.OFF, s, unchangedStreak = 5, requested = true))
        }
        assertTrue(ScreenshotMode.ALWAYS.sendsScreenshots)
        assertTrue(ScreenshotMode.AUTO.sendsScreenshots)
        assertFalse(ScreenshotMode.OFF.sendsScreenshots)
    }

    private fun withBlocked(s: CompressedScreen): CompressedScreen = CompressedScreen(
        s.text, s.elements, s.labels, s.packageName, s.fullLabels, s.displayWidth, s.displayHeight,
        s.density, s.listContinues, captureBlocked = true, popup = s.popup,
    )
}
