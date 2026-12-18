package com.phoneuse.overlay

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.76, the owner: "아직도 추가입력할때 안사라져". The floating order sheet's field is emptied and rebuilt on every
 * send, exactly as the chat's and the dock's are, so a Korean syllable the IME was still holding cannot land back in
 * it after the words left. The chip rows that used to sit above the field are gone too.
 *
 * Read from the source, because the behaviour is Compose state: what is checked is that the rule is there and that
 * every input which sends text goes through it.
 */
class BubbleSendClearTest {

    private fun file(relative: String): File =
        listOf(File(relative), File("app/$relative")).firstOrNull { it.isFile }
            ?: error("not found: $relative (from ${File(".").absolutePath})")

    private fun sheet() = file("src/main/java/com/phoneuse/overlay/BubblePanel.kt").readText()

    private fun assist() = file("src/main/java/com/phoneuse/assist/PhoneUseSession.kt").readText()

    @Test fun theOrderSheetRebuildsItsFieldAfterEverySend() {
        val went = sheet().substringAfter("fun went() {").substringBefore("fun startVoice()")
        // v0.0.77: the cleared value is FieldSend.CLEARED_FIELD (empty, caret 0) and the IME connection is restarted.
        assertTrue(went, went.contains("draft = com.phoneuse.ui.chat.FieldSend.CLEARED_FIELD"))
        assertTrue("a sent order leaves a new field behind", went.contains("fieldEpoch++"))
        assertTrue("the IME's half-composed syllable is dropped", went.contains("imeReset()"))
        assertEquals(1, Regex("key\\(fieldEpoch\\)").findAll(sheet()).count())
    }

    @Test fun theOrderSheetsSendAndItsVoicePathBothEmptyTheField() {
        val send = sheet().substringAfter("fun send() {").substringBefore("val shape")
        assertTrue(send.contains("if (!refused) went()"))
        // Holding the button sends what was heard through the same went(): one hold, one emptied field.
        val voice = sheet().substringAfter("if (autoSend) {").substringBefore("voiceRequest = id")
        assertTrue(voice, voice.contains("went()"))
    }

    @Test fun theAssistantSheetRebuildsItsFieldToo() {
        assertTrue(assist().contains("var fieldEpoch by remember"))
        assertEquals(1, Regex("key\\(fieldEpoch\\)").findAll(assist()).count())
        val submit = assist().substringAfter("val submit = {").substringBefore("// \"이 화면에서\"")
        assertTrue(submit, submit.contains("FieldSend.CLEARED_FIELD"))
        assertTrue(submit, submit.contains("fieldEpoch++"))
        assertTrue(submit, submit.contains("imeReset()"))
    }

    @Test fun nothingIsDrawnAboveTheCommandFieldAnyMore() {
        val source = sheet()
        assertFalse("the one-tap chip UI is removed", source.contains("OneTapChips"))
        assertFalse(source.contains("ScreenChips"))
        // The chip composable and the mode row went with it.
        assertFalse(source.contains("private fun ActionChip("))
        for (path in listOf(
            "src/main/java/com/phoneuse/overlay/OneTapChips.kt",
            "src/main/java/com/phoneuse/overlay/ScreenChips.kt",
        )) {
            assertFalse("$path is deleted", listOf(File(path), File("app/$path")).any { it.isFile })
        }
    }

    @Test fun theAccessibilityServiceNoLongerReadsAScreenForChips() {
        val service = file("src/main/java/com/phoneuse/service/PhoneUseAccessibilityService.kt").readText()
        assertFalse(service.contains("scheduleScreenChips"))
        assertFalse(service.contains("CHIP_DEBOUNCE_MS"))
    }
}
