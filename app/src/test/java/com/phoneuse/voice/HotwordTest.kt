package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotwordTest {

    @Test fun thePhraseIsHeardThroughSpacingAndPunctuation() {
        assertTrue(Hotword.matches("하이 오픈폰"))
        assertTrue(Hotword.matches("하이오픈폰"))
        assertTrue(Hotword.matches("하이, 오픈 폰."))
        assertTrue(Hotword.matches("  오픈폰  "))
        assertTrue(Hotword.matches("하이 오픈 폰!"))
    }

    @Test fun thePhraseIsFoundInsideALongerSentence() {
        // The rest of the sentence is not the hotword's business; the app asks for the order afterwards.
        assertTrue(Hotword.matches("하이 오픈폰 유튜브 틀어줘"))
        assertTrue(Hotword.matches("음... 하이 오픈폰"))
    }

    @Test fun anEnglishTranscriptOfTheSameWordsCounts() {
        assertTrue(Hotword.matches("Hi OpenPhone"))
        assertTrue(Hotword.matches("hi open phone"))
        assertTrue(Hotword.matches("OpenPhone."))
    }

    @Test fun otherSpeechDoesNotWakeIt() {
        assertFalse(Hotword.matches(""))
        assertFalse(Hotword.matches("   "))
        assertFalse(Hotword.matches("폰 열어줘"))
        assertFalse(Hotword.matches("오픈해 줘"))
        assertFalse(Hotword.matches("open the phone"))
        assertFalse(Hotword.matches("하이"))
    }

    @Test fun compactKeepsLettersAndDigitsOnly() {
        assertEquals("하이오픈폰", Hotword.compact("하이, 오픈 폰!"))
        assertEquals("hiopenphone2", Hotword.compact("Hi OpenPhone 2."))
    }
}
