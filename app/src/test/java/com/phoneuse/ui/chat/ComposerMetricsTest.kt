package com.phoneuse.ui.chat

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.phoneuse.ui.chat.ComposerMetrics.State

/**
 * The typing field is what the user asked to be wider, so its width is checked as a number: on a 360dp phone (the
 * narrowest common Android width) the field must still take most of the line, and no button may shrink below a thumb.
 *
 * v0.0.62 adds the state the owner complained about: while a task runs and words are typed, the field used to share
 * its row with 추가 · 우선 as well, and was left a sliver to type into. Those two moved to a line of their own, so the
 * field's width no longer depends on the run — which is what these tests now hold.
 */
class ComposerMetricsTest {

    @Test fun anIdleFieldTakesMoreThanHalfOfANarrowPhone() {
        val width = ComposerMetrics.fieldWidth(360.dp, State.IDLE)
        assertEquals(204.dp, width)
        assertTrue("360dp screen left only the $width field", width > 180.dp)
    }

    @Test fun theFieldIsMeasurablyWiderThanTheComposerBeforeTheChange() {
        // The composer until 0.0.34: 12dp side inset, 5dp frame, 44dp buttons, 4dp gaps, 4dp text insets.
        fun before(screen: Int, buttons: Int) =
            screen - (12 * 2 + 5 * 2 + 44 * buttons + 4 * buttons + 4 + 4)

        assertEquals(30, (ComposerMetrics.fieldWidth(360.dp, State.IDLE) - before(360, 3).dp).value.toInt())
        assertTrue(ComposerMetrics.fieldWidth(360.dp, State.TYPING) - before(360, 4).dp >= 24.dp)
        assertTrue(ComposerMetrics.fieldWidth(360.dp, State.RUNNING_WITH_WORDS) - before(360, 5).dp >= 24.dp)
    }

    @Test fun aRunningTaskNoLongerSqueezesTheWordsTypedIntoIt() {
        // The whole complaint: 작업 중 입력창. The field must be exactly as wide while a task runs as it is when
        // nothing runs and the same number of buttons is drawn — 추가/우선 take no width from it any more.
        assertEquals(
            ComposerMetrics.fieldWidth(360.dp, State.TYPING),
            ComposerMetrics.fieldWidth(360.dp, State.RUNNING_WITH_WORDS),
        )
        assertEquals(
            ComposerMetrics.fieldWidth(320.dp, State.TYPING),
            ComposerMetrics.fieldWidth(320.dp, State.RUNNING_WITH_WORDS),
        )
        assertTrue(ComposerMetrics.fieldWidth(360.dp, State.RUNNING_WITH_WORDS) >= 160.dp)
        assertTrue(ComposerMetrics.fieldWidth(320.dp, State.RUNNING_WITH_WORDS) >= 120.dp)
    }

    @Test fun theSteeringChipsAreNotInTheFieldRow() {
        // What it would cost to put them back in the row: two chips of their drawn width on top of the buttons.
        val chipsInRow = ComposerMetrics.buttons(State.RUNNING_WITH_WORDS) + listOf(46.dp, 46.dp)
        assertTrue(
            "the chips still look like part of the row",
            ComposerMetrics.fieldWidth(320.dp, chipsInRow) < 120.dp,
        )
        State.entries.forEach { assertTrue(ComposerMetrics.buttons(it).size <= 4) }
    }

    @Test fun theClearButtonIsOnTheRowWheneverThereAreWords() {
        listOf(State.TYPING, State.RUNNING_WITH_WORDS).forEach { state ->
            val buttons = ComposerMetrics.buttons(state)
            // + · × · 🎤 · send: four items, and the × is one of the two icon-sized ones.
            assertEquals("$state draws ${buttons.size} buttons", 4, buttons.size)
            assertEquals(
                ComposerMetrics.AttachButton + ComposerMetrics.IconButton * 2 + ComposerMetrics.CommitButton,
                buttons.fold(0.dp) { sum, b -> sum + b },
            )
        }
        // Nothing typed: the × is not drawn, and the field has that width back.
        assertEquals(3, ComposerMetrics.buttons(State.IDLE).size)
        assertTrue(
            ComposerMetrics.fieldWidth(360.dp, State.IDLE) > ComposerMetrics.fieldWidth(360.dp, State.TYPING),
        )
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
        val small = ComposerMetrics.fieldWidth(360.dp, State.IDLE)
        val large = ComposerMetrics.fieldWidth(412.dp, State.IDLE)
        assertEquals(52.dp, large - small)
    }

    @Test fun theSteeringLineSitsAboveTheFieldWithItsOwnGap() {
        // A line of its own needs a gap to the field below it, and it is small enough not to lift the composer much.
        assertTrue(ComposerMetrics.SteeringGap >= ComposerMetrics.Gap)
        assertTrue(ComposerMetrics.SteeringGap <= 12.dp)
    }
}
