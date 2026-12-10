package com.phoneuse.ui.chat

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The widths the composer line is drawn with, kept in one place so the typing area can be measured as a number
 * instead of judged by eye.
 *
 * Every round button on the row takes its width away from the field, and so does the pill's frame, the gap between
 * items and the screen's own side inset. The field is what the user reads and types into, so those are as small as
 * they can be while a thumb still finds each button: the send/stop circle, the one that ends a message, stays full
 * size, and nothing here goes below [MinButton].
 */
object ComposerMetrics {
    /** Side inset the conversation leaves above the composer (the bottom column in ChatScreen). */
    val ScreenInset = 6.dp
    /** The pill's own frame around its row. */
    val Frame = 3.dp
    /** Space between two items of the row. */
    val Gap = 2.dp
    /** The + / × attach circle. */
    val AttachButton = 40.dp
    /** The clear × and the 🎤. */
    val IconButton = 40.dp
    /** The send-instruction arrow drawn while a task runs with words typed. */
    val SendArrow = 40.dp
    /** The filled send / stop circle: the one thumb target that keeps the full 44dp. */
    val CommitButton = 44.dp
    /** Text inset inside the field, first thing after the attach button. */
    val FieldStart = 6.dp
    /** The same inset when there is no attach button before the text. */
    val FieldStartAlone = 10.dp
    /** Text inset at the field's end, before the first button after it. */
    val FieldEnd = 2.dp
    /** Narrowest a round button may become on this row. */
    val MinButton = 36.dp

    /**
     * The width the text itself gets on a [screen] wide phone when the row draws [buttons] beside it.
     *
     * The field and the buttons are siblings in one row, so the gaps are one per button (one more item than gaps).
     */
    fun fieldWidth(screen: Dp, buttons: List<Dp>, fieldStart: Dp = FieldStart): Dp {
        val used = ScreenInset * 2 + Frame * 2 + Gap * buttons.size + fieldStart + FieldEnd +
            buttons.fold(0.dp) { sum, b -> sum + b }
        return screen - used
    }
}
