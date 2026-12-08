package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotwordTest {

    @Test fun thePhraseIsHeardThroughSpacingAndPunctuation() {
        assertTrue(Hotword.matches("헤이 웬디"))
        assertTrue(Hotword.matches("헤이웬디"))
        assertTrue(Hotword.matches("헤이, 웬디."))
        assertTrue(Hotword.matches("  헤이 웬디  "))
        assertTrue(Hotword.matches("헤이 웬디!"))
    }

    @Test fun theSyllablesRecognitionUsuallyWritesInsteadAreAccepted() {
        // The same two words come back spelled a few ways, and a wake word that misses them is not a wake word.
        assertTrue(Hotword.matches("헤이왠디"))
        assertTrue(Hotword.matches("해이 웬디"))
        assertTrue(Hotword.matches("해이웬디"))
    }

    @Test fun thePhraseIsFoundInsideALongerSentence() {
        // The rest of the sentence is not the hotword's business; the app asks for the order afterwards.
        assertTrue(Hotword.matches("헤이 웬디 유튜브 틀어줘"))
        assertTrue(Hotword.matches("음... 헤이 웬디"))
    }

    @Test fun anEnglishTranscriptOfTheSameWordsCounts() {
        assertTrue(Hotword.matches("Hey Wendy"))
        assertTrue(Hotword.matches("hey wendy"))
        assertTrue(Hotword.matches("Hey, Wendy."))
        assertTrue(Hotword.matches("Hey Wendi"))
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
        // The name alone is not enough: the greeting is the part nobody else answers to.
        assertFalse(Hotword.matches("웬디"))
        assertFalse(Hotword.matches("헤이"))
    }

    @Test fun compactKeepsLettersAndDigitsOnly() {
        assertEquals("헤이웬디", Hotword.compact("헤이, 웬디!"))
        assertEquals("heywendy2", Hotword.compact("Hey Wendy 2."))
    }
}
