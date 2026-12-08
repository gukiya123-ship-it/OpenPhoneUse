package com.phoneuse.agent

import com.phoneuse.screen.Bounds
import com.phoneuse.screen.PopupGuard
import com.phoneuse.screen.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the app closes an interruption itself, and when it leaves the decision to the model. */
class PopupAutoCloseTest {
    private val close = UiNode(
        windowId = 1, path = emptyList(), className = "android.widget.ImageButton", text = "닫기",
        contentDescription = null, hint = null, viewId = null, bounds = Bounds(940, 60, 1040, 160), clickable = true,
    )

    private fun popup(label: String, kind: PopupGuard.Kind = PopupGuard.Kind.AD) = PopupGuard.Popup(kind, close, label)

    @Test fun aSkipControlIsClosedByItself() {
        assertTrue(PopupAutoClose().allows(popup("건너뛰기"), now = 1_000))
        assertTrue(PopupAutoClose().allows(popup("오늘 그만 보기"), now = 1_000))
        assertTrue(PopupAutoClose().allows(popup("No thanks"), now = 1_000))
    }

    @Test fun aPlainCloseOnASmallWindowIsLeftToTheModel() {
        // A dialog the task itself opened can look like this: closing it would undo the step.
        assertFalse(PopupAutoClose().allows(popup("닫기"), now = 1_000))
        assertFalse(PopupAutoClose().allows(popup("닫기", PopupGuard.Kind.AD), now = 1_000))
    }

    @Test fun aFullScreenInterstitialIsClosedByItself() {
        assertTrue(PopupAutoClose().allows(popup("닫기", PopupGuard.Kind.INTERSTITIAL), now = 1_000))
    }

    @Test fun aSecondCloseWaitsForTheCooldown() {
        val gate = PopupAutoClose(cooldownMs = 10_000)
        assertTrue(gate.allows(popup("건너뛰기"), now = 1_000))
        gate.closed(1_000)
        assertFalse(gate.allows(popup("건너뛰기"), now = 5_000))
        assertTrue(gate.allows(popup("건너뛰기"), now = 11_000))
    }

    @Test fun aRunClosesOnlySoManyByItself() {
        val gate = PopupAutoClose(cooldownMs = 0, maxPerRun = 2)
        assertTrue(gate.allows(popup("건너뛰기"), now = 1))
        gate.closed(1)
        assertTrue(gate.allows(popup("건너뛰기"), now = 2))
        gate.closed(2)
        assertFalse(gate.allows(popup("건너뛰기"), now = 3))
        assertEquals(2, gate.count)
    }
}
