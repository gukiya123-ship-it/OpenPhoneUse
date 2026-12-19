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
        // v0.0.76: the call's instruction is the chat's own, with the owner's standing rules inside it ([CallBrain]).
        val setup = GeminiLiveCall.GeminiLiveSetup.json("gemini-4-live", "Kore", liveInstructions("항상 반말로 짧게"))
        val frame = setup["setup"]!!.jsonObject
        assertEquals("models/gemini-4-live", frame["model"]!!.jsonPrimitive.content)
        // The voice is the one chosen in settings, not a fixed name.
        val speech = frame["generationConfig"]!!.jsonObject["speechConfig"]!!.jsonObject
        val voiceConfig = speech["voiceConfig"]!!.jsonObject["prebuiltVoiceConfig"]!!.jsonObject
        assertEquals("Kore", voiceConfig["voiceName"]!!.jsonPrimitive.content)
        // The phone's hands: a task call and the fast ones the model aims at what it sees (v0.0.68), v0.0.73's
        // point_screen that shows the user where to press instead of pressing, v0.0.80's draw_screen/clear_screen
        // that draw click-through ink over the live screen, and v0.0.81's full single-session set (long press,
        // press by words, scroll, system keys, open app, open link) so ordinary phone work stays in the session.
        val tools = frame["tools"]!!.jsonArray
        val declarations = tools[0].jsonObject["functionDeclarations"]!!.jsonArray
        assertEquals(16, declarations.size)
        assertEquals(
            listOf(
                "run_phone_task", "tap_screen", "swipe_screen", "type_text", "press_back",
                "long_press_screen", "tap_text", "scroll_screen", "press_key", "open_app", "open_url",
                "point_screen", "draw_screen", "clear_screen", "steer_task", "stop_task",
            ),
            declarations.map { it.jsonObject["name"]!!.jsonPrimitive.content },
        )
        // run_phone_task is no longer for ordinary screen work: the tools above do it step by step.
        val taskDesc = declarations[0].jsonObject["description"]!!.jsonPrimitive.content
        assertTrue(taskDesc.contains("only when the live screen tools cannot do it") || taskDesc.contains("Hand a job to the chat's own brain"))
        assertTrue(taskDesc.contains("do not hand that to run_phone_task"))
        // The draw tool speaks the live 0-1000 screen scale, takes a marks array and an optional lifetime.
        val draw = declarations.first { it.jsonObject["name"]!!.jsonPrimitive.content == "draw_screen" }.jsonObject
        val drawParams = draw["parameters"]!!.jsonObject
        assertEquals("ARRAY", drawParams["properties"]!!.jsonObject["marks"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("marks", drawParams["required"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals("NON_BLOCKING", draw["behavior"]!!.jsonPrimitive.content)
        val clear = declarations.first { it.jsonObject["name"]!!.jsonPrimitive.content == "clear_screen" }.jsonObject
        assertEquals("NON_BLOCKING", clear["behavior"]!!.jsonPrimitive.content)
        // v0.0.71: every tool runs NON_BLOCKING, so the call keeps listening and talking while a task works.
        declarations.forEach { d ->
            assertEquals("NON_BLOCKING", d.jsonObject["behavior"]!!.jsonPrimitive.content)
        }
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
        assertTrue(system.contains("You see the user's phone screen"))
        assertTrue(system.contains("0-1000"))
        // ...and any screen, a password, PIN or card field included, is theirs to finish.
        assertTrue(system.contains("password, PIN or card field included"))
        // v0.0.77: the live line is the slim set — the owner's profile, core rules, task tools and voice rules — and
        // stays inside CallBrain.MAX_BYTES (the 27 KB chat set rides in the chat runner behind run_phone_task).
        assertTrue("live system is ${system.toByteArray().size} bytes", system.toByteArray().size <= CallBrain.MAX_BYTES)
        for (piece in listOf(
            "김민국", "20196466", "중앙대학교", "블루미르홀 309관 1112호", "대전", "CPA 2차", "OPIc IH", "재무빅데이터분석사(FDA) 2급",
            "Conclusion first", "steer_task", "run_phone_task", "every tool the chat has", "never hand it back",
        )) {
            assertTrue("missing in live system: $piece", system.contains(piece))
        }
        // Never any Pickle-internal rules or raw secrets.
        assertTrue(!system.contains("Pickle") && !system.contains("SOUL.md"))
        // The behavior field can be left out for a model that refuses it (v0.0.71 retry path).
        val plain = GeminiLiveCall.GeminiLiveSetup.json("gemini-4-live", "Kore", liveInstructions(""), behavior = false)
        val plainDecl = plain["setup"]!!.jsonObject["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray[0].jsonObject
        assertTrue(!plainDecl.containsKey("behavior"))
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

    @Test fun aFinishedToolResultIsScheduledWhenIdleAndCanBeSentPlain() {
        // v0.0.71: a non-blocking tool result is delivered WHEN_IDLE so it does not cut off the user mid-sentence.
        val call = GeminiLiveCall.GeminiLiveProtocol.ToolCall("fc-9", "run_phone_task", "택배 조회")
        val frame = GeminiLiveCall.GeminiLiveProtocol.toolResponse(listOf(call), listOf("택배가 오늘 도착해요"))
        val response = frame["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
        assertEquals("WHEN_IDLE", response["scheduling"]!!.jsonPrimitive.content)
        assertEquals("fc-9", response["id"]!!.jsonPrimitive.content)
        // A model that refuses the scheduling field gets the same answer without it.
        val plain = GeminiLiveCall.GeminiLiveProtocol.toolResponse(listOf(call), listOf("했어요"), scheduling = null)
        val plainResponse = plain["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
        assertTrue(!plainResponse.containsKey("scheduling"))
        assertEquals("했어요", plainResponse["response"]!!.jsonObject["result"]!!.jsonPrimitive.content)
    }

    @Test fun aRefusedBehaviorOrSchedulingFieldIsRecognisedFromTheServerMessage() {
        // Only the server's own "unknown/invalid field" wording triggers the fallback; other errors stay errors.
        assertTrue(GeminiLiveCall.GeminiLiveProtocol.behaviorRefused("Unknown name \"behavior\" at 'setup.tools[0]'"))
        assertTrue(GeminiLiveCall.GeminiLiveProtocol.behaviorRefused("Invalid JSON payload received. Unknown name behavior"))
        assertTrue(GeminiLiveCall.GeminiLiveProtocol.schedulingRefused("Invalid value at 'tool_response.function_responses[0].scheduling'"))
        org.junit.Assert.assertFalse(GeminiLiveCall.GeminiLiveProtocol.behaviorRefused("API key not valid"))
        org.junit.Assert.assertFalse(GeminiLiveCall.GeminiLiveProtocol.schedulingRefused("quota exceeded"))
    }

    @Test fun theLiveSystemTextIsSlimWhileTheChatStillCarriesTheWholeProfile() {
        // v0.0.77: the live instruction is a few kilobytes (voice rules, core rules, owner profile, clock, own rules);
        // the full owner profile and field know-how stay in the chat's own prompt, which run_phone_task runs on.
        val text = liveInstructions("항상 반말로 짧게")
        assertTrue("live text is ${text.toByteArray().size} bytes", text.toByteArray().size <= CallBrain.MAX_BYTES)
        assertTrue(text.contains(com.phoneuse.agent.OwnerProfile.PROFILE))
        assertTrue(text.contains("항상 반말로 짧게"))
        val chat = com.phoneuse.agent.AgentPrompt.build(
            com.phoneuse.agent.Personalization(),
            memoryOn = true,
            autoRemember = true,
            webSearch = true,
        )
        assertTrue(chat.contains(com.phoneuse.agent.OwnerProfile.PROMPT))
        for (piece in listOf(
            "Research and fact-check", "actual site or app screen",
            "stock", "remaining seats", "opening hours",
            "stock AI transitions", "undergraduate Korean", "PDF/docx",
            "timeout about 10 seconds", "망취소", "coupons, points, shipping fees", "임시저장",
            "Two failures at the same place", "overseas payments", "DCC", "Refunds and disputes", "screenshots of the evidence",
            "본인인증", "refresh the original window", "final submit button",
            "네이버 지도", "KakaoMap", "last train", "transfer", "매장에서 먹고 갈 건데",
            "the answer first", "calculation or logical basis", "CPA", "OPIc IH", "삼일회계법인", "actions and numbers",
            "네이버 캘린더", "short 4-5 character title",
            "low-sodium", "nutrition label", "40-50%", "unknown-source links", "verification code", "backup",
            "Multiple schedules and mail",
        )) {
            assertTrue("missing in the chat prompt: $piece", chat.contains(piece))
        }
        assertTrue(!text.contains("Pickle") && !text.contains("SOUL"))
        assertTrue(!text.contains("OPENLUX_KEY") && !text.contains("apiKey"))
    }

    /** The instruction a call is opened with, built the way CallSession builds it: the slim call brain plus own rules. */
    private fun liveInstructions(customRules: String): String = CallBrain.instructions(
        com.phoneuse.agent.Personalization(),
        contextNote = null,
        customRules = customRules,
    )

    @Test fun theVoiceListIsTheApisOwnNames() {
        assertEquals(listOf("Aoede", "Kore", "Zephyr", "Leda", "Puck", "Charon", "Fenrir", "Orus"), LiveVoices.all.map { it.name })
        assertEquals("Aoede", LiveVoices.coerce("nope"))
        assertEquals("Kore", LiveVoices.coerce("Kore"))
        assertTrue(LiveVoices.label("Kore").contains("Kore"))
    }
}
