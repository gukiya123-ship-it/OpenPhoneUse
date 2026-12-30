package com.phoneuse.voice

import java.io.File
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.80: the OpenAI Realtime lane and the engine choice. The protocol is pure JSON, so every frame the call sends
 * and every event it reads is checked here without a key or a phone, together with the setting and the wiring that
 * `CallSession` uses to pick the engine.
 */
class OpenAiRealtimeTest {
    @Test fun audioRetryKeepsTheSchema() {
        for (legacy in listOf(false, true)) {
            val session = OpenAiRealtimeProtocol.sessionUpdate("test", legacy = legacy, audioOutput = true)["session"]!!.jsonObject
            val key = if (legacy) "modalities" else "output_modalities"
            assertEquals("audio", session[key]!!.jsonArray.single().jsonPrimitive.content)
        }
    }

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).firstOrNull { it.isFile }?.readText()
            ?: error("not found: $relative")

    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject

    // ---- Engine choice ----

    @Test fun autoPrefersGeminiAndFallsToOpenAiOnlyWithoutAGeminiKey() {
        // v0.0.91 (SkyLive's order): AUTO takes the APIMaster hybrid first when the chat brain is there; without it
        // the OpenAI key comes next and Gemini Live last.
        assertEquals(LiveEngine.COMPAT, chooseLiveEngine(LiveBackend.AUTO, "AIza-key", "sk-key"))
        assertEquals(LiveEngine.OPENAI, chooseLiveEngine(LiveBackend.AUTO, "AIza-key", "sk-key", compat = false))
        assertEquals(LiveEngine.GEMINI, chooseLiveEngine(LiveBackend.AUTO, "AIza-key", "", compat = false))
        assertNull(chooseLiveEngine(LiveBackend.AUTO, "", "", compat = false))
        // An explicit choice whose key is missing takes the next engine with a key rather than the slow voice.
        assertEquals(LiveEngine.OPENAI, chooseLiveEngine(LiveBackend.GEMINI, "", "sk-key", compat = false))
        assertEquals(LiveEngine.GEMINI, chooseLiveEngine(LiveBackend.OPENAI, "AIza-key", "", compat = false))
        // An explicit choice with its key present stays on that engine (COMPAT is only the fallback when it is missing).
        assertEquals(LiveEngine.GEMINI, chooseLiveEngine(LiveBackend.GEMINI, "AIza-key", "sk-key"))
        assertEquals(LiveEngine.COMPAT, chooseLiveEngine(LiveBackend.GEMINI, "", "sk-key"))
        assertNull(chooseLiveEngine(LiveBackend.OPENAI, "", "", compat = false))
        assertEquals(LiveBackend.AUTO, LiveBackend.parse(null))
        assertEquals(LiveBackend.OPENAI, LiveBackend.parse("openai"))
        assertEquals(LiveBackend.GEMINI, LiveBackend.parse("GEMINI"))
        assertEquals(LiveBackend.COMPAT, LiveBackend.parse("compat"))
        assertEquals(LiveBackend.AUTO, LiveBackend.parse("nonsense"))
    }

    // ---- Frames the call sends ----

    @Test fun theSocketUrlAndVoices() {
        // v0.0.91: the default model is the Realtime mini model (gpt-realtime-2.1-mini); the full 2.1 is an option.
        assertEquals("wss://api.openai.com/v1/realtime?model=gpt-realtime-2.1-mini", OpenAiRealtimeProtocol.url())
        assertEquals("wss://api.openai.com/v1/realtime?model=gpt-realtime-mini", OpenAiRealtimeProtocol.url(" gpt-realtime-mini "))
        assertEquals("wss://api.openai.com/v1/realtime?model=gpt-realtime-2.1", OpenAiRealtimeProtocol.url("gpt-realtime-2.1"))
        assertEquals("coral", OpenAiRealtimeProtocol.voiceOf("Aoede"))
        assertEquals("sage", OpenAiRealtimeProtocol.voiceOf("Kore"))
        assertEquals("alloy", OpenAiRealtimeProtocol.voiceOf(null))
        assertTrue(OpenAiRealtimeProtocol.voiceOf("unknown") in OpenAiRealtimeProtocol.VOICES)
    }

    @Test fun theSessionUpdateCarriesTheInstructionsVoiceAudioAndTools() {
        val frame = OpenAiRealtimeProtocol.sessionUpdate("너는 데이지야", voice = "sage", tools = OpenAiRealtimeProtocol.tools())
        assertEquals("session.update", frame["type"]!!.jsonPrimitive.content)
        val session = frame["session"]!!.jsonObject
        assertEquals("너는 데이지야", session["instructions"]!!.jsonPrimitive.content)
        assertFalse(session.containsKey("voice"))
        assertEquals("pcm16", session["input_audio_format"]!!.jsonPrimitive.content)
        assertFalse(session.containsKey("output_audio_format"))
        assertEquals("text", session["output_modalities"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals("server_vad", session["turn_detection"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(session.containsKey("input_audio_transcription"))
        val names = session["tools"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        for (name in listOf(
            "run_phone_task", "tap_screen", "swipe_screen", "type_text", "press_back", "long_press_screen", "tap_text",
            "scroll_screen", "press_key", "open_app", "open_url", "point_screen", "draw_screen", "clear_screen",
            "steer_task", "stop_task",
        )) {
            assertTrue("missing tool $name", name in names)
        }
        assertEquals(16, names.size)
        val draw = session["tools"]!!.jsonArray.first { it.jsonObject["name"]!!.jsonPrimitive.content == "draw_screen" }.jsonObject
        assertEquals("object", draw["parameters"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        // The legacy retry swaps output_modalities for modalities (an API that refuses the newer field).
        val legacy = OpenAiRealtimeProtocol.sessionUpdate("x", legacy = true)["session"]!!.jsonObject
        assertFalse(legacy.containsKey("output_modalities"))
        assertEquals("text", legacy["modalities"]!!.jsonArray[0].jsonPrimitive.content)
        // Transcription can be left out when the API refuses the field.
        assertFalse(OpenAiRealtimeProtocol.sessionUpdate("x", transcribe = false)["session"]!!.jsonObject.containsKey("input_audio_transcription"))
    }

    @Test fun audioAndPicturesUseTheRealtimeInputFrames() {
        val pcm = byteArrayOf(1, 2, 3, 4)
        val append = OpenAiRealtimeProtocol.audioAppend(pcm)
        assertEquals("input_audio_buffer.append", append["type"]!!.jsonPrimitive.content)
        assertEquals(Base64.getEncoder().encodeToString(pcm), append["audio"]!!.jsonPrimitive.content)
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01)
        val image = OpenAiRealtimeProtocol.imageItem(jpeg)
        assertEquals("conversation.item.create", image["type"]!!.jsonPrimitive.content)
        val content = image["item"]!!.jsonObject["content"]!!.jsonArray.single().jsonObject
        assertEquals("input_image", content["type"]!!.jsonPrimitive.content)
        assertTrue(content["image_url"]!!.jsonPrimitive.content.startsWith("data:image/jpeg;base64,"))
        val text = OpenAiRealtimeProtocol.textItem("끝났어")
        assertEquals("input_text", text["item"]!!.jsonObject["content"]!!.jsonArray.single().jsonObject["type"]!!.jsonPrimitive.content)
        val output = OpenAiRealtimeProtocol.functionOutput("call_1", "OK: 눌렀어요")
        val item = output["item"]!!.jsonObject
        assertEquals("function_call_output", item["type"]!!.jsonPrimitive.content)
        assertEquals("call_1", item["call_id"]!!.jsonPrimitive.content)
        assertEquals("response.create", OpenAiRealtimeProtocol.responseCreate()["type"]!!.jsonPrimitive.content)
        // v0.0.81: the interrupt button cancels the reply on the server as well as locally.
        assertEquals("response.cancel", OpenAiRealtimeProtocol.cancelResponse()["type"]!!.jsonPrimitive.content)
    }

    // ---- Events the call reads ----

    @Test fun serverEventsAreReadIntoTheCallsActions() {
        assertEquals(OpenAiRealtimeProtocol.Event.Ready, OpenAiRealtimeProtocol.parse("""{"type":"session.updated"}"""))
        val pcm = byteArrayOf(5, 6, 7)
        val audio = OpenAiRealtimeProtocol.parse(
            """{"type":"response.audio.delta","delta":"${Base64.getEncoder().encodeToString(pcm)}"}""",
        )
        assertEquals(OpenAiRealtimeProtocol.Event.Ignore, audio)
        // The newer API names the same events output_audio_*.
        assertTrue(OpenAiRealtimeProtocol.parse("""{"type":"response.output_audio.delta","delta":"${Base64.getEncoder().encodeToString(pcm)}"}""") is OpenAiRealtimeProtocol.Event.Ignore)
        assertEquals(
            OpenAiRealtimeProtocol.Event.OutputText("안녕"),
            OpenAiRealtimeProtocol.parse("""{"type":"response.audio_transcript.delta","delta":"안녕"}"""),
        )
        assertEquals(
            OpenAiRealtimeProtocol.Event.OutputText("하세요"),
            OpenAiRealtimeProtocol.parse("""{"type":"response.output_audio_transcript.delta","delta":"하세요"}"""),
        )
        assertEquals(
            OpenAiRealtimeProtocol.Event.InputText("닫아 줘", true),
            OpenAiRealtimeProtocol.parse("""{"type":"conversation.item.input_audio_transcription.completed","transcript":"닫아 줘"}"""),
        )
        assertEquals(OpenAiRealtimeProtocol.Event.SpeechStarted, OpenAiRealtimeProtocol.parse("""{"type":"input_audio_buffer.speech_started"}"""))
        assertEquals(OpenAiRealtimeProtocol.Event.TurnDone, OpenAiRealtimeProtocol.parse("""{"type":"response.done"}"""))
        val call = OpenAiRealtimeProtocol.parse(
            """{"type":"response.output_item.done","item":{"type":"function_call","call_id":"c9","name":"tap_screen","arguments":"{\"x\":500,\"y\":250}"}}""",
        ) as OpenAiRealtimeProtocol.Event.FunctionCall
        assertEquals("c9", call.callId)
        assertEquals("tap_screen", call.name)
        assertEquals(500, call.args["x"]!!.jsonPrimitive.content.toInt())
        val err = OpenAiRealtimeProtocol.parse("""{"type":"error","error":{"message":"Unknown name output_modalities"}}""") as OpenAiRealtimeProtocol.Event.Failure
        assertTrue(OpenAiRealtimeProtocol.refusedField(err.message, "output_modalities"))
        // Unknown events and garbage are ignored, never thrown.
        assertEquals(OpenAiRealtimeProtocol.Event.Ignore, OpenAiRealtimeProtocol.parse("""{"type":"rate_limits.updated"}"""))
        assertEquals(OpenAiRealtimeProtocol.Event.Ignore, OpenAiRealtimeProtocol.parse("not json"))
        assertEquals(OpenAiRealtimeProtocol.Event.Ignore, OpenAiRealtimeProtocol.parse("""{"type":"response.output_item.done","item":{"type":"message"}}"""))
    }

    @Test fun theCallSessionAndSettingsKnowTheOpenAiLane() {
        val session = file("src/main/java/com/phoneuse/voice/CallSession.kt")
        assertTrue(session.contains("CallEngines.resolve(backend, keys)"))
        assertTrue(session.contains("OpenAiRealtimeCall("))
        assertTrue(session.contains("private suspend fun runOpenAiLive("))
        assertTrue(session.contains("private var liveCall: LiveVoiceCall?"))
        val store = file("src/main/java/com/phoneuse/app/SettingsStore.kt")
        assertTrue(store.contains("val liveBackend: Flow<com.phoneuse.voice.LiveBackend>"))
        assertTrue(store.contains("suspend fun setLiveBackend("))
        val screen = file("src/main/java/com/phoneuse/ui/settings/SettingsScreen.kt")
        assertTrue(screen.contains("Choice.LIVE_BACKEND"))
        assertTrue(screen.contains("실시간 통화 엔진"))
        val choices = file("src/main/java/com/phoneuse/ui/settings/SettingsChoices.kt")
        assertTrue(choices.contains("val LIVE_BACKEND_LABELS"))
        // The Gemini lane implements the same interface, so the session drives either one.
        val gemini = file("src/main/java/com/phoneuse/voice/GeminiLiveCall.kt")
        assertTrue(gemini.contains(") : LiveVoiceCall {"))
        val openAi = file("src/main/java/com/phoneuse/voice/OpenAiRealtimeCall.kt")
        assertTrue(openAi.contains("class OpenAiRealtimeCall("))
        assertTrue(openAi.contains(") : LiveVoiceCall {"))
        assertTrue(openAi.contains("Authorization"))
        assertTrue(openAi.contains("Bearer "))
        // The OpenAI key is only the user's own API key, never the ChatGPT plan sign-in.
        assertTrue(session.contains("AuthMode.API_KEY"))
        assertFalse(session.contains("AuthMode.CHATGPT"))
    }
}
