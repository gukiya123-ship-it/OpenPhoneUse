package com.phoneuse.voice

import com.phoneuse.agent.AgentPrompt
import com.phoneuse.agent.OwnerProfile
import com.phoneuse.agent.Personalization
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * v0.0.76, the owner: "왜 채팅이랑 통화랑 다른애같지? 지능이 아예 다른데?". The call is no longer a second assistant with
 * a short persona line of its own: its system instruction is the chat's own instruction set, the same memory and
 * open-thread blocks a chat message carries, and a short block about speaking out loud.
 */
class CallBrainTest {

    private val chat = AgentPrompt.build(
        Personalization(callName = "민국", polite = false, about = "중앙대 경영학부 4학년"),
        memoryOn = true,
        autoRemember = true,
        webSearch = true,
        pc = true,
    )

    private fun instructions(note: String? = null, rules: String = "") = CallBrain.instructions(
        chat,
        contextNote = note,
        customRules = rules,
        now = ZonedDateTime.of(2026, 12, 17, 18, 30, 0, 0, ZoneId.of("Asia/Seoul")),
    )

    @Test fun theCallCarriesTheChatsOwnInstructionSetWordForWord() {
        val text = instructions()
        // The whole chat prompt, unchanged: a rule added to the chat reaches a call with no second copy to edit.
        assertTrue("the chat prompt is missing from the call", text.contains(chat))
        // And the pieces the owner cares about are in it, so the two really are one assistant.
        for (piece in listOf("김민국", "네이버 지도", "검색 스니펫", "담백한", "Conclusion first")) {
            assertTrue("missing: $piece", text.contains(piece))
        }
        assertTrue(text.contains(OwnerProfile.LIVE_RULES))
    }

    @Test fun theCallSpeaksAloudAndKnowsIt() {
        val text = instructions()
        assertTrue(text.startsWith("You are 데이지"))
        assertTrue(text.contains("spoken Korean"))
        assertTrue(text.contains("no lists, no markdown, no emoji"))
        // The same brain, said to it plainly: not a different assistant on a call.
        assertTrue(text.contains("You are not a different assistant on a call"))
        // The phone's hands: the fast tools and the one task call, the PC and every chat tool behind it.
        for (tool in listOf("tap_screen", "swipe_screen", "type_text", "press_back", "point_screen", "steer_task", "stop_task", "run_phone_task")) {
            assertTrue("missing tool in the call text: $tool", text.contains(tool))
        }
        assertTrue(text.contains("the user's PC"))
        assertTrue(text.contains("pc_click"))
        assertTrue(text.contains("every tool the chat has"))
    }

    @Test fun theMemoriesAndTheOpenJobsRideInFrontOfTheCall() {
        val note = "[진행 중]\n[3] 답변 대기 · PwC 지원서 (기한 12/20)\n\n[기억]\n[7] 취향 · 저나트륨"
        val text = instructions(note)
        assertTrue(text.contains("[3] 답변 대기 · PwC 지원서"))
        assertTrue(text.contains("[7] 취향 · 저나트륨"))
        // A call with nothing to carry says nothing about it.
        assertFalse(instructions().contains("[기억]"))
    }

    @Test fun theOwnersRulesComeAfterEverythingElse() {
        val text = instructions(rules = "항상 반말로 짧게")
        val rulesAt = text.indexOf("항상 반말로 짧게")
        assertTrue(rulesAt > text.indexOf(chat))
        assertTrue(rulesAt > text.indexOf("You are not a different assistant on a call"))
        // A long field is cut to what one call reads, not sent whole.
        val long = instructions(rules = "가".repeat(5_000))
        assertTrue(long.length < chat.length + 5_000)
    }

    @Test fun theClockIsInTheCallSoItIsAnsweredFromThePhone() {
        val text = instructions()
        assertTrue(text.contains("2026-12-17"))
        assertTrue(text.contains("18:30"))
    }

    @Test fun theSetupSendsExactlyTheComposedInstruction() {
        val text = instructions()
        val setup = GeminiLiveCall.GeminiLiveSetup.json("gemini-4-live", "Kore", text)
        val sent = setup["setup"]!!.jsonObject["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0]
            .jsonObject["text"]!!.jsonPrimitive.content
        assertEquals(text, sent)
    }

    @Test fun theCallStartsWithTheConversationsOwnTurns() {
        val frame = GeminiLiveCall.GeminiLiveProtocol.historyFrame(
            listOf(
                true to "쿠팡에서 흑미밥 시켜 줘",
                false to "주문했어요. 3시에 와요.",
                true to "   ",
            ),
        )
        val content = frame["clientContent"]!!.jsonObject
        // Context, not a question: the turn stays open so the model does not answer the history.
        assertEquals("false", content["turnComplete"]!!.jsonPrimitive.content)
        val turns = content["turns"]!!.jsonArray
        assertEquals(2, turns.size)
        assertEquals("user", turns[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("model", turns[1].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals(
            "쿠팡에서 흑미밥 시켜 줘",
            turns[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
        )
        // One long turn is cut: a call carries the gist of the chat, not all of it.
        val long = GeminiLiveCall.GeminiLiveProtocol.historyFrame(listOf(true to "가".repeat(2_000)))
        val text = long["clientContent"]!!.jsonObject["turns"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[0]
            .jsonObject["text"]!!.jsonPrimitive.content
        assertEquals(GeminiLiveCall.GeminiLiveProtocol.HISTORY_TURN_MAX, text.length)
    }

    @Test fun theCallSessionBuildsTheInstructionFromTheChatsOwnBuilder() {
        // The wiring itself: a call must not go back to a prompt of its own.
        val source = File("src/main/java/com/phoneuse/voice/CallSession.kt")
            .takeIf { it.isFile } ?: File("app/src/main/java/com/phoneuse/voice/CallSession.kt")
        val text = source.readText()
        assertTrue(text.contains("AgentPrompt.build("))
        assertTrue(text.contains("CallBrain.instructions("))
        assertTrue(text.contains("AgentPrompt.threadNote("))
        assertTrue(text.contains("AgentPrompt.memoryNote("))
        // The call's own turns are kept in the chat, and the chat's turns are given to the call.
        assertTrue(text.contains("onTurn = { heard, spoken -> rememberTurn(heard, spoken) }"))
        assertTrue(text.contains("seedHistory(call)"))
    }
}
