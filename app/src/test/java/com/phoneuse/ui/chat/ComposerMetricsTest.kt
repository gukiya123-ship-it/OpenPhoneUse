package com.phoneuse.ui.chat

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The typing field is what the user asked to be wider, so its width is checked as a number: on a 360dp phone (the
 * narrowest common Android width) the field must still take most of the line, and no button may shrink below a thumb.
 */
class ComposerMetricsTest {
    // What the row draws, in the order it draws it. The mic is always there (ChatScreen passes showMic = true).
    private val idle = listOf(ComposerMetrics.AttachButton, ComposerMetrics.IconButton, ComposerMetrics.CommitButton)
    private val typing = listOf(
        ComposerMetrics.AttachButton,
        ComposerMetrics.IconButton,
        ComposerMetrics.IconButton,
        ComposerMetrics.CommitButton,
    )
    private val runningWithWords = listOf(
        ComposerMetrics.AttachButton,
        ComposerMetrics.IconButton,
        ComposerMetrics.IconButton,
        ComposerMetrics.SendArrow,
        ComposerMetrics.CommitButton,
    )

    @Test fun anIdleFieldTakesMoreThanHalfOfANarrowPhone() {
        val width = ComposerMetrics.fieldWidth(360.dp, idle)
        assertEquals(204.dp, width)
        assertTrue("360dp screen left only the $width field", width > 180.dp)
    }

    @Test fun theFieldIsMeasurablyWiderThanTheComposerBeforeTheChange() {
        // The composer until 0.0.34: 12dp side inset, 5dp frame, 44dp buttons, 4dp gaps, 4dp text insets.
        fun before(screen: Int, buttons: Int) =
            screen - (12 * 2 + 5 * 2 + 44 * buttons + 4 * buttons + 4 + 4)

        assertEquals(30, (ComposerMetrics.fieldWidth(360.dp, idle) - before(360, 3).dp).value.toInt())
        assertTrue(ComposerMetrics.fieldWidth(360.dp, typing) - before(360, 4).dp >= 24.dp)
        assertTrue(ComposerMetrics.fieldWidth(360.dp, runningWithWords) - before(360, 5).dp >= 24.dp)
    }

    @Test fun evenTheBusiestRowKeepsRoomToReadWhatIsTyped() {
        assertTrue(ComposerMetrics.fieldWidth(360.dp, runningWithWords) >= 112.dp)
        assertTrue(ComposerMetrics.fieldWidth(320.dp, runningWithWords) >= 72.dp)
    }

    @Test fun everyButtonKeepsAThumbSizedTarget() {
        val all = listOf(
            ComposerMetrics.AttachButton,
            ComposerMetrics.IconButton,
            ComposerMetrics.SendArrow,
            ComposerMetrics.CommitButton,
        )
        all.forEach { assertTrue("$it is below the ${ComposerMetrics.MinButton} floor", it >= ComposerMetrics.MinButton) }
        // The button that ends a message is the one that stays full size.
        assertTrue(ComposerMetrics.CommitButton > ComposerMetrics.IconButton)
    }

    @Test fun aWiderScreenGivesTheExtraRoomToTheField() {
        val small = ComposerMetrics.fieldWidth(360.dp, idle)
        val large = ComposerMetrics.fieldWidth(412.dp, idle)
        assertEquals(52.dp, large - small)
    }
}
