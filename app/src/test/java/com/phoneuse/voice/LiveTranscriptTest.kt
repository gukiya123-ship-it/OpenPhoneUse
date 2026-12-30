package com.phoneuse.voice

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class LiveTranscriptTest {
    private val transcript = LiveTranscript()
    private fun read(json: String, suppressed: Boolean = false) =
        transcript.read(Json.parseToJsonElement(json).jsonObject, suppressed)
    private fun words(text: String) = read("""{"outputTranscription":{"text":"$text"}}""")
    private fun finish() = read("""{"turnComplete":true}""")

    @Test fun audioIsIgnoredAndDeltasPreserveSpaces() {
        assertNull(words("지도"))
        assertNull(read("""{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm","data":"AAA="}}]}}"""))
        words(" 열었어요")
        assertEquals("지도 열었어요", finish())
        assertEquals("", finish())
    }

    @Test fun cumulativeSnapshotsAndInterruptedTurns() {
        words("확인")
        words("확인했어요")
        assertEquals("확인했어요", finish())
        words("취소")
        read("""{"interrupted":true}""")
        assertEquals("", finish())
        assertEquals("", read("""{"outputTranscription":{"text":"late"},"turnComplete":true}""", true))
        words("다음")
        assertEquals("다음", finish())
    }

    @Test fun distinguishTextRejectionFromUnknownField() {
        assertTrue(textOutputRefused("Unsupported output_modalities: ['text']"))
        assertTrue(textOutputRefused("This model only supports audio output, not text"))
        assertFalse(textOutputRefused("Unknown name output_modalities"))
    }
}
