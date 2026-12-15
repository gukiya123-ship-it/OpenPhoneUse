package com.phoneuse.ui.chat

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.63, the owner: "작업 중 입력창 보내기 눌러도 글씨가 안 사라진다". One rule for every commit button
 * (보내기 · 추가 · 우선 · Enter): what was taken is out of the field at once, what was not stays where it was.
 */
class FieldSendTest {

    @Test fun aTakenMessageIsClearedWithTheCaretAtTheStart() {
        val typed = TextFieldValue("카톡 열어서 엄마한테 보내줘", TextRange(14))
        val outcome = FieldSend.commit(typed.text) { true }
        assertEquals(FieldSend.Outcome.CLEARED, outcome)
        val after = FieldSend.valueAfter(outcome, typed)
        assertEquals("", after.text)
        assertEquals(TextRange(0), after.selection)
        assertEquals(null, after.composition)
    }

    @Test fun aRefusedMessageStaysExactlyAsItWas() {
        val typed = TextFieldValue("다른 대화에서 답을 기다리는 중", TextRange(3))
        val outcome = FieldSend.commit(typed.text) { false }
        assertEquals(FieldSend.Outcome.KEPT, outcome)
        assertFalse(FieldSend.empties(outcome))
        assertEquals(typed, FieldSend.valueAfter(outcome, typed))
    }

    @Test fun anEmptyFieldSendsNothingAndIsNotToldItWasRefused() {
        val outcome = FieldSend.commit("   \n ", { true })
        // A blank press neither delivers nor shows "couldn't send": the button had nothing to do.
        assertEquals(FieldSend.Outcome.EMPTY, outcome)
        assertFalse(FieldSend.empties(outcome))
    }

    @Test fun theSentWordsAreHandedOverOnceAsTyped() {
        var seen: String? = null
        var calls = 0
        FieldSend.commit("지도 앱 켜줘") { text ->
            calls++
            seen = text
            true
        }
        assertEquals(1, calls)
        // Not trimmed in the hand-over: the field's own words are what the run reads (the runner trims).
        assertEquals("지도 앱 켜줘", seen)
    }

    /**
     * The owner's case, through the dock's own draft: a message taken during a task empties the panel's field, and the
     * value the dock is told to show is the empty one even when the keyboard's half-composed syllable is still in the
     * old value.
     */
    @Test fun aSendDuringWorkEmptiesTheDocksFieldEvenMidSyllable() {
        val dock = PanelDraft(7)
        dock.value = TextFieldValue("카톡 열고 ", TextRange(6, 6), TextRange(5, 6))
        val outcome = FieldSend.commit(dock.value.text) { text ->
            // What the dock's host does with the words: an instruction to the run in progress.
            dock.submit { it == text }
        }
        assertEquals(FieldSend.Outcome.CLEARED, outcome)
        assertEquals("", dock.value.text)
        val shown = FieldSend.valueAfter(outcome, dock.value)
        assertEquals("", shown.text)
        assertEquals(null, shown.composition)
    }

    /** A card's answer and an urgent task go through the same rule: taken, so the field empties. */
    @Test fun answeringACardAndSendingAnUrgentTaskBothClear() {
        val answer = FieldSend.commit("응, 그거 맞아", { true })
        val urgent = FieldSend.commit("이것부터 해", { true })
        assertEquals(FieldSend.Outcome.CLEARED, answer)
        assertEquals(FieldSend.Outcome.CLEARED, urgent)
        assertTrue(FieldSend.empties(answer) && FieldSend.empties(urgent))
    }

    @Test fun anUrgentTaskTheRunRefusesFallsBackToAKeptField() {
        // runner.prioritize() is false when nothing runs: the caller then sends the words the usual way, and only
        // that second answer decides the field.
        val outcome = FieldSend.commit("이것부터 해", { false })
        assertEquals(FieldSend.Outcome.KEPT, outcome)
        assertFalse(FieldSend.empties(outcome))
    }
}
