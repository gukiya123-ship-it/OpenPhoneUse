package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotwordTest {

    @Test fun thePhraseIsHeardThroughSpacingAndPunctuation() {
        assertTrue(Hotword.matches("웬디야"))
        assertTrue(Hotword.matches("웬디야!"))
        assertTrue(Hotword.matches("웬디 야"))
        assertTrue(Hotword.matches("  웬디야  "))
        assertTrue(Hotword.matches("웬디야."))
    }

    @Test fun theNameAloneIsEnough() {
        // A recognizer that ends the phrase with the name is still the phrase: "웬디" is the part that is said.
        assertTrue(Hotword.matches("웬디"))
        assertTrue(Hotword.matches("웬디!"))
        assertTrue(Hotword.matches("왠디야"))
        assertTrue(Hotword.matches("왠디"))
    }

    @Test fun thePhraseIsFoundInsideALongerSentence() {
        // The rest of the sentence is not the hotword's business; the app asks for the order afterwards.
        assertTrue(Hotword.matches("웬디야 유튜브 틀어줘"))
        assertTrue(Hotword.matches("음... 웬디야"))
    }

    @Test fun anEnglishTranscriptOfTheSameNameCounts() {
        assertTrue(Hotword.matches("Wendy"))
        assertTrue(Hotword.matches("wendy"))
        assertTrue(Hotword.matches("Wendy."))
        assertTrue(Hotword.matches("Hey Wendy"))
    }

    @Test fun thePhonesOwnAssistantAndOtherSpeechDoNotWakeIt() {
        assertFalse(Hotword.matches(""))
        assertFalse(Hotword.matches("   "))
        assertFalse(Hotword.matches("하이 빅스비"))
        assertFalse(Hotword.matches("Hi Bixby"))
        assertFalse(Hotword.matches("빅스비"))
        // The old phrases are not the wake word any more.
        assertFalse(Hotword.matches("오픈폰"))
        assertFalse(Hotword.matches("Hi OpenPhone"))
        // The greeting on its own is not the phrase: the name is.
        assertFalse(Hotword.matches("헤이"))
    }

    @Test fun compactKeepsLettersAndDigitsOnly() {
        assertEquals("웬디야", Hotword.compact("웬디야!"))
        assertEquals("wendy2", Hotword.compact("Wendy 2."))
    }
}
