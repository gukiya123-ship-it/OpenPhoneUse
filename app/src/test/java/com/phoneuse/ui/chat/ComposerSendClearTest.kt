package com.phoneuse.ui.chat

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.63, the owner: "작업 중 입력창 보내기 눌러도 글씨가 안 사라진다". The chat's 보내기 · 추가 · 우선 go through the
 * same rule as the dock's, empty the field at once, and rebuild it so the keyboard cannot put the sent words back.
 */
class ComposerSendClearTest {

    private fun file(relative: String): File =
        listOf(File(relative), File("app/$relative")).firstOrNull { it.isFile }
            ?: error("not found: $relative (from ${File(".").absolutePath})")

    private fun screen() = file("src/main/java/com/phoneuse/ui/chat/ChatScreen.kt").readText()

    @Test fun theChatsSendGoesThroughTheOneRule() {
        val submit = screen().substringAfter("fun submit() {").substringBefore("// 우선")
        assertTrue(submit.contains("FieldSend.commit"))
        assertTrue("a taken message empties the field", submit.contains("FieldSend.Outcome.CLEARED -> clearSent()"))
        // A refused one keeps the words, with the reason it used to give.
        assertTrue(submit.contains("지시가 입력창에 남아 있어요"))
    }

    @Test fun priorityEmptiesTheFieldAndFallsBackToASend() {
        val priority = screen().substringAfter("fun priority() {").substringBefore("val progress")
        assertTrue(priority.contains("FieldSend.commit"))
        assertTrue(priority.contains("FieldSend.Outcome.CLEARED -> clearSent()"))
        assertTrue("nothing running: it goes as an ordinary send", priority.contains("FieldSend.Outcome.KEPT -> submit()"))
    }

    @Test fun anEmptiedFieldIsRebuiltAndKeepsTheCaret() {
        val cleared = screen().substringAfter("fun clearSent() {").substringBefore("fun submit()")
        assertTrue(cleared.contains("FieldSend.CLEARED_FIELD"))
        assertTrue(cleared.contains("fieldEpoch++"))
        assertTrue("the rebuilt field takes the caret again, so the keyboard stays", cleared.contains("focusRequest++"))
        assertEquals(1, Regex("key\\(fieldEpoch\\)").findAll(file("src/main/java/com/phoneuse/ui/chat/Composer.kt").readText()).count())
    }
}
