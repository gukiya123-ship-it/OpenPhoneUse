package com.phoneuse.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The owner's error after v0.0.55: `오류: Unexpected char 0x0a at 60 in Authorization value`. A key copied with the
 * line break after it (or the whole rotation field of several keys) reached the header, and the server refused every
 * step. These tests pin the cleaning that keeps it from happening again.
 */
class KeyTextTest {

    /** The owner's own Gemini key is 53 characters, so "Bearer " + key adds up to 60 — the index the server named. */
    private val geminiKey = "AQ." + "x".repeat(50)

    @Test fun theLineBreakThatNamedIndex60IsGone() {
        assertEquals(53, geminiKey.length)
        val pasted = geminiKey + "\n"
        val header = "Bearer " + KeyText.key(pasted)
        assertEquals(60, header.length)
        assertFalse(header.contains('\n'))
        assertEquals("Bearer $geminiKey", header)
    }

    @Test fun lineBreaksSpacesAndCarriageReturnsNeverReachAHeader() {
        assertEquals("sk-abc123", KeyText.key("  sk-abc123 \r\n"))
        assertEquals("sk-abc123", KeyText.key("sk-ab\r\nc123"))
        assertEquals("sk-abc123", KeyText.key("sk-abc 123"))
        assertEquals("", KeyText.key(null))
        assertEquals("", KeyText.key(" \n\r\n "))
        // The header form keeps an inner space (a URL or a message may hold one); only breaks and ends are stripped.
        assertEquals("PC agent", KeyText.header("PC agent\n"))
    }

    @Test fun aFieldOfSeveralKeysGivesOneKey() {
        // The Live field holds one key per line for rotation. Handing all of them to one Bearer header is exactly the
        // v0.0.55 bug: the newline between key 1 and key 2 was the 0x0a the server named.
        val field = "$geminiKey\nAIzaSySecondKeySecondKeySecondKeySecond\nAIzaSyThirdKeyThirdKeyThirdKeyThirdKeyTh"
        val one = KeyText.first(field)
        assertEquals(geminiKey, one)
        assertFalse(one.contains('\n'))
        assertEquals(geminiKey, KeyText.first("$geminiKey,AQ.other"))
        assertEquals(geminiKey, KeyText.first("$geminiKey;AQ.other"))
    }

    @Test fun aStoredValueFromAnOlderBuildIsCleanedWhenItIsRead() {
        // Nothing here knows where the value came from: it is cleaned the same way on the way out.
        val stored = "\nAQ.Ab8keykeykey\n"
        assertTrue(KeyText.key(stored).startsWith("AQ."))
        assertFalse(KeyText.key(stored).contains('\n'))
    }
}
