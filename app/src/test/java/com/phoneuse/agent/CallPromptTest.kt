package com.phoneuse.agent

import com.phoneuse.chat.ChatMessage
import com.phoneuse.chat.MessageRole
import com.phoneuse.model.InputItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The call's short prompt: under a kilobyte, no tools, and the clock in it — it is the whole reason a spoken question
 * is answered in a second rather than after a 27 KB instruction set.
 */
class CallPromptTest {
    private fun message(id: Long, role: MessageRole, text: String) =
        ChatMessage(id, 1L, role, text, emptyList(), System.currentTimeMillis())

    @Test
    fun `the call prompt stays under a kilobyte`() {
        val text = CallPrompt.instructions()
        // UTF-8 bytes: Korean is three bytes a character, and the size is what the request waits on.
        assertTrue("${text.toByteArray().size} bytes", text.toByteArray().size < 1024)
        // No tool language: a call turn that needs a tool never gets here (CallRoute).
        listOf("open_app", "finish(", "tool", "JSON").forEach { word ->
            assertTrue(word, !text.contains(word))
        }
        // v0.0.71: conclusion first, verified facts only, real screen confirmation and no blind retry stay in the
        // short spoken prompt without pushing it over the kilobyte budget.
        listOf("결론 먼저", "검증된 사실만", "실제 화면", "두 번 실패하면 다른 길로").forEach { rule ->
            assertTrue(rule, text.contains(rule))
        }
    }

    @Test
    fun `the prompt carries the current time`() {
        val now = ZonedDateTime.of(2026, 12, 12, 3, 13, 0, 0, ZoneId.of("Asia/Seoul"))
        val text = CallPrompt.instructions(now)
        assertTrue(text.contains("2026-12-12"))
        assertTrue(text.contains("03:13"))
    }

    @Test
    fun `only the last few turns are carried, cut to a short length`() {
        val long = "가".repeat(1_000)
        val turns = (1L..10L).map { message(it, if (it % 2 == 0L) MessageRole.ASSISTANT else MessageRole.USER, long) }
        val input = CallPrompt.turns(turns, 6)
        assertEquals(6, input.size)
        val lengths = input.map {
            when (it) {
                is InputItem.UserText -> it.text.length
                is InputItem.AssistantText -> it.text.length
                else -> -1
            }
        }
        // 300 characters and the ellipsis that says there was more.
        assertTrue(lengths.toString(), lengths.all { it == 301 })
    }

    @Test
    fun `nothing is carried when there is no earlier turn`() {
        assertTrue(CallPrompt.turns(emptyList(), 6).isEmpty())
        assertTrue(CallPrompt.turns(listOf(message(1, MessageRole.USER, "  ")), 6).isEmpty())
    }
}
