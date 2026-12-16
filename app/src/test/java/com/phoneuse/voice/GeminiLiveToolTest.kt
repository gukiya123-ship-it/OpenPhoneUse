package com.phoneuse.voice

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The live call's function-calling frames: the setup that declares `run_phone_task` with the chosen voice and the
 * user's rules, the toolCall the model sends, and the toolResponse the app answers with.
 */
class GeminiLiveToolTest {

    @Test fun theSetupDeclaresThePhoneTaskAndTheChosenVoice() {
        val setup = GeminiLiveCall.GeminiLiveSetup.json("gemini-4-live", "Kore", "항상 반말로 짧게")
        val frame = setup["setup"]!!.jsonObject
        assertEquals("models/gemini-4-live", frame["model"]!!.jsonPrimitive.content)
        // The voice is the one chosen in settings, not a fixed name.
        val speech = frame["generationConfig"]!!.jsonObject["speechConfig"]!!.jsonObject
        val voiceConfig = speech["voiceConfig"]!!.jsonObject["prebuiltVoiceConfig"]!!.jsonObject
        assertEquals("Kore", voiceConfig["voiceName"]!!.jsonPrimitive.content)
        // The phone's hands: one task call and six fast ones the model aims at what it sees (v0.0.68).
        val tools = frame["tools"]!!.jsonArray
        val declarations = tools[0].jsonObject["functionDeclarations"]!!.jsonArray
        assertEquals(7, declarations.size)
        assertEquals(
            listOf("run_phone_task", "tap_screen", "swipe_screen", "type_text", "press_back", "steer_task", "stop_task"),
            declarations.map { it.jsonObject["name"]!!.jsonPrimitive.content },
        )
        val declaration = declarations[0].jsonObject
        assertEquals("run_phone_task", declaration["name"]!!.jsonPrimitive.content)
        val parameters = declaration["parameters"]!!.jsonObject
        assertTrue(parameters["properties"]!!.jsonObject.containsKey("instruction"))
        assertEquals("instruction", parameters["required"]!!.jsonArray[0].jsonPrimitive.content)
        // A point goes as two integers on the screen's own 0-1000 scale.
        val tap = declarations[1].jsonObject["parameters"]!!.jsonObject
        assertEquals("INTEGER", tap["properties"]!!.jsonObject["x"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(listOf("x", "y"), tap["required"]!!.jsonArray.map { it.jsonPrimitive.content })
        // The user's standing rules reach the call's system line.
        val system = frame["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(system.contains("항상 반말로 짧게"))
        // And the model is told it is looking at the screen and can press what it sees.
        assertTrue(system.contains("looking at the user's phone screen"))
        assertTrue(system.contains("0-1000"))
        // ...but never on a password, a PIN or a card number.
        assertTrue(system.contains("password"))
        // Transcriptions stay at the top of setup (the v0.0.52 fix).
        assertTrue(frame.containsKey("inputAudioTranscription"))
        assertTrue(frame.containsKey("outputAudioTranscription"))
    }

    @Test fun theLateTaskResultGoesBackAsAUserTurn() {
        // v0.0.58: a phone task that outlived the wait is answered "still working", and its real result is handed to
        // the model later in the same call as one closed user turn, which is what makes it speak.
        val frame = GeminiLiveCall.GeminiLiveProtocol.clientContent("[폰 작업 결과] 쿠팡에서 택배 조회 끝났어요")
        val content = frame["clientContent"]!!.jsonObject
        assertEquals("true", content["turnComplete"]!!.jsonPrimitive.content)
        val turn = content["turns"]!!.jsonArray[0].jsonObject
        assertEquals("user", turn["role"]!!.jsonPrimitive.content)
        assertEquals(
            "[폰 작업 결과] 쿠팡에서 택배 조회 끝났어요",
            turn["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
        )
        // A long reply is cut to what one spoken turn can carry.
        val long = GeminiLiveCall.GeminiLiveProtocol.clientContent("가".repeat(2_000))
        val text = long["clientContent"]!!.jsonObject["turns"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[0]
            .jsonObject["text"]!!.jsonPrimitive.content
        assertEquals(600, text.length)
    }

    @Test fun anUnknownVoiceFallsBackToTheDefault() {
        val setup = GeminiLiveCall.GeminiLiveSetup.json("gemini-4-live", "NotAVoice")
        val speech = setup["setup"]!!.jsonObject["generationConfig"]!!.jsonObject["speechConfig"]!!.jsonObject
        val voiceConfig = speech["voiceConfig"]!!.jsonObject["prebuiltVoiceConfig"]!!.jsonObject
        assertEquals(LiveVoices.DEFAULT, voiceConfig["voiceName"]!!.jsonPrimitive.content)
    }

    @Test fun theSetupKeepsTheLiveModelOfThisBuild() {
        assertEquals("gemini-4-live", GeminiLiveCall.DEFAULT_MODEL)
        assertEquals("Aoede", GeminiLiveCall.DEFAULT_VOICE)
    }

    @Test fun aToolCallFrameIsReadWithItsIdAndInstruction() {
        val raw = """
            {"toolCall":{"functionCalls":[
              {"id":"fc-1","name":"run_phone_task","args":{"instruction":"쿠팡에서 택배 어디쯤인지 확인해 줘"}},
              {"name":"run_phone_task","args":{"instruction":"알람 맞춰 줘"}}
            ]}}
        """.trimIndent()
        val calls = GeminiLiveCall.GeminiLiveProtocol.parseToolCalls(raw)
        assertEquals(2, calls.size)
        assertEquals("fc-1", calls[0].id)
        assertEquals("run_phone_task", calls[0].name)
        assertEquals("쿠팡에서 택배 어디쯤인지 확인해 줘", calls[0].instruction)
        // A call the server did not number still gets a stable id, so its answer can be paired.
        assertEquals("call-1", calls[1].id)
        assertEquals("알람 맞춰 줘", calls[1].instruction)
    }

    @Test fun theFastToolsKeepTheirArgumentsAndTheirResponseIsPairedById() {
        val raw = """{"toolCall":{"functionCalls":[{"id":"fc-2","name":"tap_screen","args":{"x":870,"y":95}}]}}"""
        val call = GeminiLiveCall.GeminiLiveProtocol.parseToolCalls(raw).single()
        assertEquals("tap_screen", call.name)
        // No instruction: a fast tool carries its point, not a sentence.
        assertEquals("", call.instruction)
        assertEquals(LiveCommand.Tap(870, 95), LiveTools.command(call.name, call.args))
        // Its answer is one line under the same id, as for a task.
        val answer = GeminiLiveCall.GeminiLiveProtocol.toolResponse(listOf(call), listOf("눌렀어요 (939, 111)."))
        val response = answer["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
        assertEquals("fc-2", response["id"]!!.jsonPrimitive.content)
        assertEquals("tap_screen", response["name"]!!.jsonPrimitive.content)
        assertEquals("눌렀어요 (939, 111).", response["response"]!!.jsonObject["result"]!!.jsonPrimitive.content)
    }

    @Test fun somethingThatIsNotAToolCallReadsAsNone() {
        assertEquals(0, GeminiLiveCall.GeminiLiveProtocol.parseToolCalls("""{"serverContent":{"turnComplete":true}}""").size)
        assertEquals(0, GeminiLiveCall.GeminiLiveProtocol.parseToolCalls("not json").size)
        assertEquals(0, GeminiLiveCall.GeminiLiveProtocol.parseToolCalls("""{"toolCall":{"functionCalls":[]}}""").size)
    }

    @Test fun theAnswerCarriesOneResponsePerCallInOrder() {
        val calls = listOf(
            GeminiLiveCall.GeminiLiveProtocol.ToolCall("a", "run_phone_task", "one"),
            GeminiLiveCall.GeminiLiveProtocol.ToolCall("b", "run_phone_task", "two"),
        )
        val frame = GeminiLiveCall.GeminiLiveProtocol.toolResponse(calls, listOf("했어요", "하고 있어요"))
        val responses = frame["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray
        assertEquals(2, responses.size)
        assertEquals("a", responses[0].jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("run_phone_task", responses[0].jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("했어요", responses[0].jsonObject["response"]!!.jsonObject["result"]!!.jsonPrimitive.content)
        assertEquals("b", responses[1].jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("하고 있어요", responses[1].jsonObject["response"]!!.jsonObject["result"]!!.jsonPrimitive.content)
        // A missing result is an empty line, never a crash mid-call.
        val short = GeminiLiveCall.GeminiLiveProtocol.toolResponse(calls.take(1), emptyList())
        assertEquals("", short["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject["response"]!!.jsonObject["result"]!!.jsonPrimitive.content)
    }

    @Test fun theVoiceListIsTheApisOwnNames() {
        assertEquals(listOf("Aoede", "Kore", "Zephyr", "Leda", "Puck", "Charon", "Fenrir", "Orus"), LiveVoices.all.map { it.name })
        assertEquals("Aoede", LiveVoices.coerce("nope"))
        assertEquals("Kore", LiveVoices.coerce("Kore"))
        assertTrue(LiveVoices.label("Kore").contains("Kore"))
    }
}
