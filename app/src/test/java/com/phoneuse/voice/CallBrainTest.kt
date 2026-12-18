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
 * v0.0.77, the owner: "통화할때도 아직도 실시간 급아니고". v0.0.76 put the chat's whole 27 KB instruction set into the
 * live session, and that prefix was paid for before the first spoken token of every call. Now the live session gets
 * the slim set (a few KB): how a spoken answer sounds, the core rules, the owner's profile, the clock, and whatever
 * memory note and own rules fit inside [CallBrain.MAX_BYTES]. The full tools and the 27 KB set ride in the chat
 * runner behind `run_phone_task`, which is still the chat's own prompt ([AgentPrompt.build]).
 */
class CallBrainTest {

    private val personal = Personalization(callName = "민국", polite = false, about = "중앙대 경영학부 4학년")

    private fun instructions(note: String? = null, rules: String = "") = CallBrain.instructions(
        personal,
        contextNote = note,
        customRules = rules,
        now = ZonedDateTime.of(2026, 12, 17, 18, 30, 0, 0, ZoneId.of("Asia/Seoul")),
    )

    private fun bytes(text: String) = text.toByteArray(Charsets.UTF_8).size

    @Test fun theLiveInstructionIsSlimAndTheChatKeepsTheFullSet() {
        val text = instructions()
        // The whole system instruction, rule field set: well under the 4 KB ceiling, ~3 KB in practice.
        assertTrue("live instruction is ${bytes(text)} bytes", bytes(text) <= CallBrain.MAX_BYTES)
        assertTrue("static part is ${bytes(text)} bytes", bytes(text) <= 3072)
        // The 27 KB chat set is NOT in it: that is the whole point of the slim live session.
        val chat = AgentPrompt.build(personal, memoryOn = true, autoRemember = true, webSearch = true, pc = true)
        assertTrue(bytes(chat) > 4 * CallBrain.MAX_BYTES)
        assertFalse("the live text still carries the chat prompt", text.contains(chat))
        assertFalse(text.contains("OwnerProfile field know-how"))
        // The owner's profile still rides in the call, and the full profile is still the chat's own block.
        assertTrue(text.contains(OwnerProfile.PROFILE))
        assertTrue(text.contains("김민국"))
        assertTrue(chat.contains(OwnerProfile.PROMPT))
    }

    @Test fun theCallSpeaksAloudAndKnowsIt() {
        val text = instructions()
        assertTrue(text.startsWith("You are 데이지"))
        assertTrue(text.contains("Spoken Korean"))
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
        // No gate: any screen, a password, PIN or card field included, is the call's to finish.
        assertTrue(text.contains("password, PIN or card field included"))
        assertTrue(text.contains("never hand it back"))
    }

    @Test fun theMemoriesAndTheOpenJobsRideInFrontOfTheCall() {
        val note = "[진행 중]\n[3] 답변 대기 · PwC 지원서 (기한 12/20)\n\n[기억]\n[7] 취향 · 저나트륨"
        val text = instructions(note)
        assertTrue(text.contains("[3] 답변 대기 · PwC 지원서"))
        assertTrue(text.contains("[7] 취향 · 저나트륨"))
        assertTrue("with the note: ${bytes(text)}", bytes(text) <= CallBrain.MAX_BYTES)
        // A call with nothing to carry says nothing about it.
        assertFalse(instructions().contains("[기억]"))
    }

    @Test fun theOwnersRulesComeAfterEverythingElse() {
        val text = instructions(rules = "항상 반말로 짧게")
        val rulesAt = text.indexOf("항상 반말로 짧게")
        assertTrue(rulesAt > text.indexOf("You are not a different assistant on a call"))
        assertTrue(rulesAt > text.indexOf(OwnerProfile.PROFILE))
        // A long field is cut to what one call reads, not sent whole, and the ceiling holds.
        val long = instructions(rules = "가".repeat(5_000))
        assertTrue(bytes(long) <= CallBrain.MAX_BYTES)
        assertTrue(long.length < 5_000)
    }

    @Test fun aHugeNoteAndHugeRulesStillFitUnderTheCeiling() {
        val text = instructions(note = "기억 ".repeat(2_000), rules = "규칙 ".repeat(2_000))
        assertTrue("bytes ${bytes(text)}", bytes(text) <= CallBrain.MAX_BYTES)
    }

    @Test fun theClockIsInTheCallSoItIsAnsweredFromThePhone() {
        val text = instructions()
        assertTrue(text.contains("2026-12-17"))
        assertTrue(text.contains("18:30"))
    }

    @Test fun thePersonalizationAloudIsKeptInThreeTones() {
        assertTrue(instructions(), instructions().contains("Call the user '민국'."))
        assertTrue(instructions().contains("반말"))
        val polite = CallBrain.instructions(Personalization(polite = true))
        assertTrue(polite.contains("존댓말"))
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

    @Test fun theCallSessionBuildsTheSlimInstructionAndNeverTheChatPrompt() {
        // The wiring itself: the live call passes the slim set, and the chat prompt is not built in the call path.
        val source = File("src/main/java/com/phoneuse/voice/CallSession.kt")
            .takeIf { it.isFile } ?: File("app/src/main/java/com/phoneuse/voice/CallSession.kt")
        val text = source.readText()
        assertFalse("CallSession still builds the 27 KB chat prompt for the live call", text.contains("AgentPrompt.build("))
        assertTrue(text.contains("CallBrain.instructions("))
        assertTrue(text.contains("AgentPrompt.threadNote("))
        assertTrue(text.contains("AgentPrompt.memoryNote("))
        // The call's own turns are kept in the chat, and the chat's turns are given to the call.
        assertTrue(text.contains("onTurn = { heard, spoken -> rememberTurn(heard, spoken) }"))
        assertTrue(text.contains("seedHistory(call)"))
    }

    @Test fun theLiveCallNeverUsesTheSharedHttpCallTimeoutAndKeepsTheSocketAlive() {
        // v0.0.77: the shared HTTP client's 180 s call timeout cut a live call off mid-task; the live socket turns
        // it off and pings so a dead line is noticed at once.
        val source = File("src/main/java/com/phoneuse/voice/GeminiLiveCall.kt")
            .takeIf { it.isFile } ?: File("app/src/main/java/com/phoneuse/voice/GeminiLiveCall.kt")
        val text = source.readText()
        assertTrue(text.contains("callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)"))
        assertTrue(text.contains("pingInterval(PING_MS, java.util.concurrent.TimeUnit.MILLISECONDS)"))
        assertTrue(text.contains("scheduleReconnect("))
        assertTrue(text.contains("historyFrame(turns)"))
    }

    @Test fun aPhoneTaskIsAnsweredAtOnceAndItsResultIsFollowedInTheBackground() {
        // v0.0.77: the tool response is no longer held for up to 20 seconds while the task works.
        val source = File("src/main/java/com/phoneuse/voice/CallSession.kt")
            .takeIf { it.isFile } ?: File("app/src/main/java/com/phoneuse/voice/CallSession.kt")
        val text = source.readText()
        assertFalse(text.contains("TOOL_WAIT_MS"))
        assertTrue(text.contains("followTask(conversation)"))
        assertTrue(text.contains("Started in the background."))
        assertTrue(text.contains("liveCall?.tell(line)"))
    }
}
