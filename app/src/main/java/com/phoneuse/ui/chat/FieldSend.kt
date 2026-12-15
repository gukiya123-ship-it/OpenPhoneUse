package com.phoneuse.ui.chat

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * What a commit button does to the field it was pressed in — 보내기 · 추가 · 우선 · Enter (v0.0.63, the owner:
 * "작업 중 입력창 보내기 눌러도 글씨가 안 사라진다").
 *
 * Every input that can send goes through this one rule, so no path can deliver the words and leave them in the box:
 * the words are taken (the field empties at once, [Outcome.CLEARED]) or nothing took them (they stay where they are,
 * [Outcome.KEPT], and the screen says why). The field is emptied by [clearedValue], which is a fresh value with no
 * composing syllable and the caret at the start: a keyboard still holding half a Korean syllable has nothing left to
 * put back.
 */
internal object FieldSend {

    /** What one press of a commit button did. */
    enum class Outcome {
        /** Nothing to send: the field was empty. */
        EMPTY,

        /** The words are with the run (or answered its card): the field is emptied now. */
        CLEARED,

        /** Nothing took the words: they stay in the field, with a reason on screen. */
        KEPT,
    }

    /** The field a send leaves behind: no text, the caret at the start, no composition. */
    val CLEARED_FIELD: TextFieldValue = TextFieldValue("", TextRange(0))

    /** [text] pressed with [take] delivering the words; true from it means they were taken. */
    fun commit(text: String, take: (String) -> Boolean): Outcome = when {
        text.isBlank() -> Outcome.EMPTY
        take(text) -> Outcome.CLEARED
        else -> Outcome.KEPT
    }

    /** The field after [outcome]: emptied, or exactly the words that were there. */
    fun valueAfter(outcome: Outcome, value: TextFieldValue): TextFieldValue =
        if (outcome == Outcome.CLEARED) CLEARED_FIELD else value

    /** True when the field has to be emptied (and the text field rebuilt) after [outcome]. */
    fun empties(outcome: Outcome): Boolean = outcome == Outcome.CLEARED
}
