package com.phoneuse.agent

import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.UiNode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When a step is plainly simple: a mechanical step came back OK and the screen it left has only a handful of
 * controls. Everything else keeps the normal effort — a screen the app could not read, a long list, a step that
 * failed.
 */
class SimpleStepTest {
    private fun node(clickable: Boolean = true) = UiNode(
        windowId = 1, path = emptyList(), className = "android.widget.Button", text = "x",
        contentDescription = null, hint = null, viewId = null,
        bounds = com.phoneuse.screen.Bounds(0, 0, 100, 100), clickable = clickable,
    )

    private fun screen(actions: Int, captureBlocked: Boolean = false, listContinues: Boolean = false): CompressedScreen {
        val elements = LinkedHashMap<Int, UiNode>()
        repeat(actions) { elements[it] = node() }
        return CompressedScreen(
            text = "화면", elements = elements, labels = emptyMap(), packageName = "com.example.app",
            fullLabels = emptyMap(), displayWidth = 1080, displayHeight = 2400,
            captureBlocked = captureBlocked, listContinues = listContinues,
        )
    }

    @Test fun aTapThatLandedOnAShortScreenIsSimple() {
        assertTrue(SimpleStep.of("tap", "OK\n\n# Screen\n…", screen(6)))
        assertTrue(SimpleStep.of("press_key", "OK", screen(1)))
        assertTrue(SimpleStep.of("scroll", "OK", screen(SimpleStep.MAX_ACTIONS)))
        // v0.0.77: the rest of the mechanical set — a drag, a pinch (in/out) and a scroll-until.
        for (tool in listOf("drag", "pinch", "pinch_in", "pinch_out", "scroll_until", "wait")) {
            assertTrue(tool, SimpleStep.of(tool, "OK", screen(6)))
        }
    }

    @Test fun theTrivialToolsAreTheOnesWithNothingToDecide() {
        for (tool in listOf("scroll", "scroll_until", "wait", "press_key")) assertTrue(tool, SimpleStep.trivial(tool))
        for (tool in listOf("tap", "type_text", "open_app", null)) assertFalse("$tool", SimpleStep.trivial(tool))
    }

    @Test fun aLongScreenIsNot() {
        assertFalse(SimpleStep.of("tap", "OK", screen(SimpleStep.MAX_ACTIONS + 1)))
        assertFalse(SimpleStep.of("tap", "OK", screen(200)))
    }

    @Test fun anOrdinaryAppScreenIsSimple() {
        // v0.0.57: a chat or shop screen lists 20 to 80 buttons. At the old bound of 12 almost every real screen took
        // the slow model; a busy one is still the fast lane now.
        assertTrue(SimpleStep.of("tap", "OK", screen(30)))
        assertTrue(SimpleStep.of("type_text", "OK", screen(48)))
        assertTrue("a busy screen at the cap", SimpleStep.of("scroll", "OK", screen(SimpleStep.MAX_ACTIONS)))
    }

    @Test fun aStepThatFailedOrChangedNothingIsNot() {
        assertFalse(SimpleStep.of("tap", "STOPPED: the screen changed", screen(3)))
        assertFalse(SimpleStep.of("tap", "ERROR: nothing", screen(3)))
        assertFalse(SimpleStep.of("tap", "OK", screen(3, captureBlocked = true)))
        // v0.0.77: a screen whose list continues is still simple — the scroll tools joined the mechanical set.
        assertTrue(SimpleStep.of("scroll", "OK", screen(3, listContinues = true)))
        assertFalse(SimpleStep.of("tap", "OK", null))
    }

    @Test fun aStepThatWasNotMechanicalIsNot() {
        // A batch, a card, a question and a screen read are decisions the effort belongs to.
        for (tool in listOf("batch", "batch_actions", "get_screen", "screenshot", "finish", "show_card", "system_shortcut", "delegate")) {
            assertFalse(tool, SimpleStep.of(tool, "OK", screen(3)))
        }
        assertFalse(SimpleStep.of(null, "OK", screen(3)))
        assertFalse(SimpleStep.of("tap", null, screen(3)))
    }
}
