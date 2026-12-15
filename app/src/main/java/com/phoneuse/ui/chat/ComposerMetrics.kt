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
 *
 * Since v0.0.62 the 추가/우선 chips of a running task are on a line of their own above the field ([SteeringGap]), so
 * the field keeps the width it has while typing whether or not a task is running — that was the state in which the
 * words were squeezed into a sliver and read sideways.
 */
object ComposerMetrics {
    /** Side inset the conversation leaves above the composer (the bottom column in ChatScreen). */
    val ScreenInset = 6.dp
    /** The pill's own frame around its row. */
    val Frame = 3.dp
    /** Space between two items of the row. */
    val Gap = 2.dp
    /** Space between the steering line (추가 · 우선) and the field's row. */
    val SteeringGap = 6.dp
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

    /** What the composer is doing; it decides which buttons share the field's row. */
    enum class State {
        /** Nothing typed, no task running: +, 🎤 and send. */
        IDLE,

        /** Words typed: the × joins them. */
        TYPING,

        /** A task runs, nothing typed: +, 🎤 and stop. */
        RUNNING,

        /** A task runs and words are typed: +, ×, 🎤 and stop — 추가/우선 sit on the steering line above. */
        RUNNING_WITH_WORDS,
    }

    /** The buttons on the field's row, in the order they are drawn. The steering chips are never among them. */
    fun buttons(state: State, showMic: Boolean = true, attach: Boolean = true): List<Dp> {
        val row = ArrayList<Dp>(4)
        if (attach) row += AttachButton
        if (state == State.TYPING || state == State.RUNNING_WITH_WORDS) row += IconButton
        if (showMic) row += IconButton
        row += CommitButton
        return row
    }

    /**
     * The width the text itself gets on a [screen] wide phone in [state].
     *
     * The field and the buttons are siblings in one row, so the gaps are one per button (one more item than gaps).
     */
    fun fieldWidth(screen: Dp, state: State, showMic: Boolean = true, attach: Boolean = true): Dp =
        fieldWidth(screen, buttons(state, showMic, attach))

    /** The same, for a row of [buttons] handed in directly. */
    fun fieldWidth(screen: Dp, buttons: List<Dp>, fieldStart: Dp = FieldStart): Dp {
        val used = ScreenInset * 2 + Frame * 2 + Gap * buttons.size + fieldStart + FieldEnd +
            buttons.fold(0.dp) { sum, b -> sum + b }
        return screen - used
    }
}
