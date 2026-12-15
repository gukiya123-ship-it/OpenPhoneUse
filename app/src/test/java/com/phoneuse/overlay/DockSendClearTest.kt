package com.phoneuse.overlay

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.63, the owner: "작업 중 입력창 보내기 눌러도 글씨가 안 사라진다". Both buttons of the dock's working card go
 * through the one rule (FieldSend) and both empty the field the moment the words are taken; the field is rebuilt after
 * a send so a half-composed syllable cannot put the sent words back.
 */
class DockSendClearTest {

    private fun file(relative: String): File =
        listOf(File(relative), File("app/$relative")).firstOrNull { it.isFile }
            ?: error("not found: $relative (from ${File(".").absolutePath})")

    private fun source() = file("src/main/java/com/phoneuse/overlay/OverlayUi.kt").readText()

    @Test fun theSendButtonEmptiesTheFieldItself() {
        val send = source().substringAfter("fun send() {").substringBefore("// 우선")
        assertTrue("send() must go through FieldSend", send.contains("FieldSend.commit"))
        assertTrue(
            "send() must empty the field it is drawn in, not only the draft it was handed",
            send.contains("onDraftChange(com.phoneuse.ui.chat.FieldSend.valueAfter"),
        )
        assertTrue("the emptied field is a new node", send.contains("fieldEpoch++"))
    }

    @Test fun thePriorityButtonEmptiesTheFieldToo() {
        // The path that used to leave the words behind (v0.0.62 checked only the send button).
        val priority = source().substringAfter("fun priority() {").substringBefore("// A paused run gets its own bar")
        assertTrue("priority() must go through FieldSend", priority.contains("FieldSend.commit"))
        assertTrue(
            "priority() must empty the field it is drawn in",
            priority.contains("onDraftChange(com.phoneuse.ui.chat.FieldSend.valueAfter"),
        )
        assertTrue("the emptied field is a new node", priority.contains("fieldEpoch++"))
    }

    @Test fun bothFieldsOfTheDockAreRebuiltWithTheSameCount() {
        // The working card's pill and the paused bar's field: one epoch for both, so either can be the one on screen.
        assertEquals(2, Regex("key\\(fieldEpoch\\)").findAll(source()).count())
    }
}
