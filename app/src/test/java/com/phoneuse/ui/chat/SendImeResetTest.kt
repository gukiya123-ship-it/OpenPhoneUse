package com.phoneuse.ui.chat

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.77, the owner: "아직도 입력창 보내고 안사라져". Emptying the draft and rebuilding the field (`key(fieldEpoch)`)
 * still left the Korean keyboard's half-composed syllable in the rebuilt field. Every send path now also restarts
 * the IME's input connection (`InputMethodManager.restartInput`) right after the epoch bump, and the fields hold
 * [androidx.compose.ui.text.input.TextFieldValue] so the cleared state is a fresh empty value with the caret at 0.
 *
 * Read from the source: the behaviour is Compose state and an IME call, neither of which runs on the JVM.
 */
class SendImeResetTest {

    private fun source(relative: String): String =
        listOf(File(relative), File("app/$relative")).first { it.isFile }.readText()

    @Test fun theImeResetHelperRestartsTheInputConnection() {
        val helper = source("src/main/java/com/phoneuse/ui/chat/ImeReset.kt")
        assertTrue(helper.contains("rememberImeReset"))
        assertTrue(helper.contains("InputMethodManager"))
        assertTrue(helper.contains("restartInput(view)"))
    }

    @Test fun everySendPathRestartsTheImeWithTheEpochBump() {
        val chat = source("src/main/java/com/phoneuse/ui/chat/ChatScreen.kt")
        val cleared = chat.substringAfter("fun clearSent() {").substringBefore("fun submit()")
        assertTrue("the chat's send restarts the IME", cleared.contains("imeReset()"))
        assertTrue(cleared.contains("FieldSend.CLEARED_FIELD"))
        assertTrue(cleared.contains("fieldEpoch++"))

        val overlay = source("src/main/java/com/phoneuse/overlay/OverlayUi.kt")
        assertTrue(overlay.contains("rememberImeReset()"))
        // Both the working card's send() and the paused bar's priority() bump the epoch and restart the IME.
        // send() and priority() (the rememberImeReset() line is the helper itself, matched by a capital I)
        assertEquals(2, Regex("imeReset\\(\\)").findAll(overlay).count())
        assertTrue(Regex("key\\(fieldEpoch\\)").findAll(overlay).count() == 2)

        val bubble = source("src/main/java/com/phoneuse/overlay/BubblePanel.kt")
        val went = bubble.substringAfter("fun went() {").substringBefore("fun startVoice()")
        assertTrue(went.contains("FieldSend.CLEARED_FIELD"))
        assertTrue(went.contains("fieldEpoch++"))
        assertTrue(went.contains("imeReset()"))
    }

    @Test fun theAssistantSheetHoldsATextFieldValueAndClearsItWithTheCaretAtZero() {
        val assist = source("src/main/java/com/phoneuse/assist/PhoneUseSession.kt")
        assertTrue(assist.contains("mutableStateOf(TextFieldValue(\"\"))"))
        val submit = assist.substringAfter("val submit = {").substringBefore("// \"이 화면에서\"")
        assertTrue(submit, submit.contains("FieldSend.CLEARED_FIELD"))
        assertTrue(submit, submit.contains("fieldEpoch++"))
        assertTrue(submit, submit.contains("imeReset()"))
        assertEquals(1, Regex("key\\(fieldEpoch\\)").findAll(assist).count())
    }

    @Test fun theQuickAskWidgetEmptiesAndRebuildsItsFieldToo() {
        val quick = source("src/main/java/com/phoneuse/widget/QuickAskActivity.kt")
        assertTrue(quick.contains("mutableStateOf(TextFieldValue(\"\"))"))
        assertTrue(quick.contains("key(fieldEpoch)"))
        assertTrue(quick.contains("FieldSend.CLEARED_FIELD"))
        assertTrue(quick.contains("imeReset()"))
        assertTrue(quick.contains("fun commitSend()"))
    }

    @Test fun theClearedFieldIsAnEmptyValueWithTheCaretAtZero() {
        val field = source("src/main/java/com/phoneuse/ui/chat/FieldSend.kt")
        assertTrue(field.contains("TextFieldValue(\"\", TextRange(0))"))
    }
}
