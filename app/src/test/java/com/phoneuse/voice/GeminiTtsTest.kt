package com.phoneuse.voice

import java.util.Base64
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.95 — the natural Gemini TTS voice, checked without a phone:
 *
 * 1. the generateContent body: the text verbatim, AUDIO as the modality, the chosen prebuilt voice (Kore default,
 *    an unknown name coerced to Kore so the request never carries a voice the API would refuse);
 * 2. the SSE `data:` frame: base64 inlineData decoded to PCM bytes (real frame shape), usage-only and malformed
 *    frames ignored;
 * 3. the Settings choice ("데이지 목소리"): a Gemini voice name or "device", and the path rule — Gemini only while
 *    a Gemini key is saved, never a silent reading.
 */
class GeminiTtsTest {

    @Test fun theRequestBodyCarriesTheTextAudioOutAndTheChosenVoice() {
        val body = GeminiTts.requestBody("안녕하세요, 데이지입니다.", "Aoede")
        val root = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject
        val content = root["contents"]!!.jsonArray[0].jsonObject
        assertEquals("user", content["role"]!!.jsonPrimitive.content)
        assertEquals("안녕하세요, 데이지입니다.", content["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        val gen = root["generationConfig"]!!.jsonObject
        assertEquals("AUDIO", gen["responseModalities"]!!.jsonArray[0].jsonPrimitive.content)
        val voice = gen["speechConfig"]!!.jsonObject["voiceConfig"]!!.jsonObject["prebuiltVoiceConfig"]!!.jsonObject
        assertEquals("Aoede", voice["voiceName"]!!.jsonPrimitive.content)
    }

    @Test fun anUnknownVoiceIsCoercedToKore() {
        val body = GeminiTts.requestBody("hi", "not-a-voice")
        val root = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject
        val speech = root["generationConfig"]!!.jsonObject["speechConfig"]!!.jsonObject
        val voice = speech["voiceConfig"]!!.jsonObject["prebuiltVoiceConfig"]!!.jsonObject
        assertEquals(GeminiTts.DEFAULT_VOICE, voice["voiceName"]!!.jsonPrimitive.content)
        assertEquals("Kore", GeminiTts.DEFAULT_VOICE)
        assertEquals("Kore", GeminiTts.coerce(null))
        assertEquals("Kore", GeminiTts.coerce(""))
        assertEquals("Puck", GeminiTts.coerce("Puck"))
    }

    @Test fun theVoiceListHasTheTwelveCuratedVoicesAndTheirLabels() {
        assertEquals(12, GeminiTts.all.size)
        assertEquals(12, GeminiTts.names.size)
        assertTrue("Kore" in GeminiTts.names)
        assertTrue("Aoede" in GeminiTts.names)
        assertTrue("Puck" in GeminiTts.names)
        assertTrue("Charon" in GeminiTts.names)
        assertFalse("alloy" in GeminiTts.names)
        // Korean label: the name and how it sounds.
        assertTrue(GeminiTts.label("Kore").startsWith("Kore · "))
        assertTrue(GeminiTts.label("Kore").contains("여성"))
        assertTrue(GeminiTts.label("Puck").contains("남성"))
    }

    @Test fun theStreamUrlIsSseAndTheKeyNeverRidesInTheUrl() {
        val url = GeminiTts.streamUrl()
        assertTrue(url.startsWith("https://generativelanguage.googleapis.com/v1beta/models/"))
        assertTrue(url.endsWith(":streamGenerateContent?alt=sse"))
        assertTrue(url.contains("gemini-3.8-flash-tts"))
        assertFalse(url.contains("key="))
        assertEquals(24_000, GeminiTts.SAMPLE_RATE)
        assertEquals(2, GeminiTts.BYTES_PER_FRAME)
    }

    @Test fun aRealShapedSseFrameDecodesToItsPcmBytes() {
        val pcm = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val b64 = Base64.getEncoder().encodeToString(pcm)
        val frame = """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/l16; rate=24000; channels=1","data":"$b64"}}],"role":"model"}}],"usageMetadata":{"candidatesTokenCount":2}}"""
        assertArrayEquals(pcm, GeminiTts.audioFromEvent(frame))
    }

    @Test fun aFrameWithoutAudioIsIgnored() {
        assertNull(GeminiTts.audioFromEvent("""{"usageMetadata":{"totalTokenCount":3}}"""))
        assertNull(GeminiTts.audioFromEvent("""{"candidates":[{"content":{"parts":[{"text":"x"}]}}]}"""))
        assertNull(GeminiTts.audioFromEvent("""{"candidates":[{"content":{"parts":[{"inlineData":{"data":""}}]}}]}"""))
        assertNull(GeminiTts.audioFromEvent("not json"))
        assertNull(GeminiTts.audioFromEvent(""))
    }

    @Test fun onlyAQuotaRefusalIsWorthTheNextKey() {
        assertTrue(GeminiTts.retryable(429))
        assertTrue(GeminiTts.retryable(403))
        assertTrue(GeminiTts.retryable(503))
        assertFalse(GeminiTts.retryable(400))
        assertFalse(GeminiTts.retryable(200))
    }

    // ---- Settings "데이지 목소리" (DaisyVoicePlan) ----

    @Test fun theDefaultVoiceIsTheNaturalGeminiKore() {
        assertEquals("Kore", DaisyVoicePlan.DEFAULT)
        assertEquals("Kore", DaisyVoicePlan.coerce(null))
        assertEquals("Kore", DaisyVoicePlan.coerce(""))
        assertEquals("Kore", DaisyVoicePlan.coerce("device-ish"))
        assertEquals("Aoede", DaisyVoicePlan.coerce("Aoede"))
        assertEquals(DaisyVoicePlan.DEVICE, DaisyVoicePlan.coerce(DaisyVoicePlan.DEVICE))
        assertEquals(13, DaisyVoicePlan.options.size)
        assertEquals(DaisyVoicePlan.DEVICE, DaisyVoicePlan.options.last())
        assertTrue(DaisyVoicePlan.optionLabel(DaisyVoicePlan.DEVICE).contains("기기 기본 음성"))
        assertTrue(DaisyVoicePlan.optionLabel("Kore").startsWith("Kore · "))
    }

    @Test fun theNaturalVoiceNeedsAGeminiKeyOtherwiseThePhoneSpeaks() {
        val keys = listOf("AIza-one", "AIza-two")
        // Default (Kore) with a key: the natural voice.
        assertEquals(DaisyVoicePlan.Path.GEMINI, DaisyVoicePlan.path(null, keys))
        assertEquals(DaisyVoicePlan.Path.GEMINI, DaisyVoicePlan.path("Puck", keys))
        // No key (public build, field cleared): the phone's own TTS instead of a silent reading.
        assertEquals(DaisyVoicePlan.Path.DEVICE, DaisyVoicePlan.path("Kore", emptyList()))
        assertEquals(DaisyVoicePlan.Path.DEVICE, DaisyVoicePlan.path("Kore", listOf("  ", "")))
        // "기기 기본 음성" is always the phone's TTS, key or not.
        assertEquals(DaisyVoicePlan.Path.DEVICE, DaisyVoicePlan.path(DaisyVoicePlan.DEVICE, keys))
        assertEquals("Aoede", DaisyVoicePlan.geminiName("Aoede"))
        assertEquals("Kore", DaisyVoicePlan.geminiName(DaisyVoicePlan.DEVICE))
    }
}
