package com.phoneuse.voice

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.phoneuse.ui.chat.appendSpeech
import com.phoneuse.ui.chat.refineSpeech
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The call mode's two text rules with no Android around them: which dictation is cleaned at all (short ones are
 * never sent to the model), and how a long take's cleaned sentence replaces the words already in the field.
 */
class CallVoiceTextTest {

    @Test
    fun `a short take needs no model`() {
        assertFalse(VoicePolish.needsModel("응"))
        assertFalse(VoicePolish.needsModel("카톡 열어줘"))
        assertFalse(VoicePolish.needsModel("내일 시간 돼"))
        // 20 characters is still short: the take is already a sentence the user meant.
        assertFalse(VoicePolish.needsModel("가나다라마바사아자차카타파하가나다라"))
    }

    @Test
    fun `a long take is cleaned in the background`() {
        assertTrue(VoicePolish.needsModel("어 저기 그러니까 내일 모레 오후 세 시에 시간 돼?"))
        assertTrue(VoicePolish.needsModel("음 그 저기 카카오톡으로 엄마한테 문자 보내줘"))
    }

    @Test
    fun `the cleaned sentence replaces the take when nothing was touched`() {
        val draft = TextFieldValue("").appendSpeech("어 저기 내일 모레 시간 돼")
        val refined = draft.refineSpeech("어 저기 내일 모레 시간 돼", "내일 모레 시간 돼?")
        assertEquals("내일 모레 시간 돼?", refined.text)
        assertEquals(refined.text.length, refined.selection.end)
    }

    @Test
    fun `words the user typed after the take stay`() {
        val draft = TextFieldValue("내일 시간 돼 그리고 ").appendSpeech("회의실 예약해줘")
        val later = draft.copy(text = draft.text + " 내일")
        val refined = later.refineSpeech("회의실 예약해줘", "회의실 예약해 줘")
        assertEquals(later.text, refined.text)
    }

    @Test
    fun `an edited take is not overwritten`() {
        // The user put the caret inside the take: they are editing it, so the model's sentence must not land.
        val draft = TextFieldValue("회의실 예약해줘", TextRange(2, 2))
        val refined = draft.refineSpeech("회의실 예약해줘", "회의실 예약해 줘")
        assertEquals(draft.text, refined.text)
    }

    @Test
    fun `an empty field (a sent message) is left empty`() {
        val refined = TextFieldValue("").refineSpeech("회의실 예약해줘", "회의실 예약해 줘")
        assertEquals("", refined.text)
    }
}
