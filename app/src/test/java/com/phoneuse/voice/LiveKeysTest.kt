package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Several Gemini keys in one field: how they are read, masked, and when a call may move to the next one. */
class LiveKeysTest {

    @Test fun oneKeyReadsBackAsItself() {
        assertEquals(listOf("AIzaSyABC123"), LiveKeys.parse("AIzaSyABC123"))
        // A paste with spaces around it is the same key.
        assertEquals(listOf("AIzaSyABC123"), LiveKeys.parse("  AIzaSyABC123\n"))
    }

    @Test fun severalKeysAreSplitByCommaSemicolonOrNewline() {
        val raw = "AIzaOne, AIzaTwo\nAIzaThree;AIzaFour\r\nAIzaFive"
        assertEquals(listOf("AIzaOne", "AIzaTwo", "AIzaThree", "AIzaFour", "AIzaFive"), LiveKeys.parse(raw))
    }

    @Test fun blankLinesAndRepeatsAreDropped() {
        assertEquals(listOf("a", "b"), LiveKeys.parse("a,, ,b\n\na\n"))
        assertEquals(emptyList<String>(), LiveKeys.parse("   \n\n"))
        assertEquals(0, LiveKeys.count(""))
    }

    @Test fun aKeyIsShownOnlyByItsEnd() {
        assertEquals("••••AB12", LiveKeys.masked("AIzaSyTestAB12"))
        assertFalse(LiveKeys.masked("AIzaSyTestAB12").contains("SyTest"))
        assertEquals("••••", LiveKeys.masked("ab"))
    }

    @Test fun quotaErrorsAreToldFromBrokenKeys() {
        assertTrue(LiveKeys.quota("RESOURCE_EXHAUSTED: quota exceeded"))
        assertTrue(LiveKeys.quota("429 Too Many Requests"))
        assertTrue(LiveKeys.quota("Rate limit reached for generate_content_free_tier"))
        assertFalse(LiveKeys.quota("API key not valid. Please pass a valid API key."))
        assertFalse(LiveKeys.quota("The model is not found"))
        assertFalse(LiveKeys.quota(null))
    }

    @Test fun anUpdateAddsOnlyTheKeysAnInstallIsMissing() {
        // The field has the first key; the build now carries three. The two new ones join the end, in order.
        assertEquals("a\nb\nc", LiveKeys.merge("a", "a,b,c"))
        // Nothing saved yet: the build's keys are the field.
        assertEquals("a\nb", LiveKeys.merge("", "a,b"))
        // The user's own key stays first and is never reordered or dropped.
        assertEquals("mine\na\nb", LiveKeys.merge("mine", "a,b"))
        // Same list: no change at all.
        assertEquals("a\nb", LiveKeys.merge("a\nb", "a,b"))
        assertEquals("", LiveKeys.merge("", ""))
    }

    @Test fun rotationWalksTheListAndWraps() {
        assertEquals(1, LiveKeys.next(0, 3))
        assertEquals(2, LiveKeys.next(1, 3))
        assertEquals(0, LiveKeys.next(2, 3))
        assertEquals(0, LiveKeys.next(0, 0))
    }
}
