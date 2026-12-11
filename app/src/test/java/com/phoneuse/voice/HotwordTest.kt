package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotwordTest {

    @Test fun thePhraseIsHeardThroughSpacingAndPunctuation() {
        assertTrue(Hotword.matches("데이지야"))
        assertTrue(Hotword.matches("데이지야!"))
        assertTrue(Hotword.matches("데이지 야"))
        assertTrue(Hotword.matches("  데이지야  "))
        assertTrue(Hotword.matches("데이지야."))
    }

    @Test fun theNameAloneIsEnough() {
        // A recognizer that ends the phrase with the name is still the phrase: "데이지" is the part that is said.
        assertTrue(Hotword.matches("데이지"))
        assertTrue(Hotword.matches("데이지!"))
        assertTrue(Hotword.matches("대이지야"))
        assertTrue(Hotword.matches("대이지"))
        assertTrue(Hotword.matches("데지야"))
    }

    @Test fun aGreetingInFrontOfTheNameIsAccepted() {
        assertTrue(Hotword.matches("하이 데이지"))
        assertTrue(Hotword.matches("하이데이지"))
        assertTrue(Hotword.matches("헤이 데이지"))
        assertTrue(Hotword.matches("헤이 데이지야"))
        assertTrue(Hotword.matches("Hi Daisy"))
        assertTrue(Hotword.matches("Hey Daisy!"))
    }

    @Test fun thePhraseIsFoundInsideALongerSentence() {
        // The rest of the sentence is not the hotword's business; the app asks for the order afterwards.
        assertTrue(Hotword.matches("데이지야 유튜브 틀어줘"))
        assertTrue(Hotword.matches("음... 데이지야"))
    }

    @Test fun anEnglishTranscriptOfTheSameNameCounts() {
        assertTrue(Hotword.matches("Daisy"))
        assertTrue(Hotword.matches("daisy"))
        assertTrue(Hotword.matches("Daisy."))
        assertTrue(Hotword.matches("DAISY"))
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
        assertFalse(Hotword.matches("웬디야"))
        assertFalse(Hotword.matches("Wendy"))
        // The greeting on its own is not the phrase: the name is.
        assertFalse(Hotword.matches("헤이"))
        // A word that only starts like the name is not it.
        assertFalse(Hotword.matches("데일리 리포트"))
    }

    @Test fun thePhraseTheAppShowsIsTheNameCalledOut() {
        assertEquals("데이지야", Hotword.SPOKEN)
        assertEquals("Daisy", Hotword.SPOKEN_EN)
        // Every accepted spelling is compacted already, so matching never has to normalise twice.
        for (phrase in Hotword.PHRASES) assertEquals(phrase, Hotword.compact(phrase))
    }

    @Test fun compactKeepsLettersAndDigitsOnly() {
        assertEquals("데이지야", Hotword.compact("데이지야!"))
        assertEquals("daisy2", Hotword.compact("Daisy 2."))
    }
}
