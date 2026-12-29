package com.phoneuse.voice

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.81: the owner's "완전히 스카이다이브랑 똑같이" — ordinary phone work is done in the live session itself,
 * one fast tool after another, instead of being handed to the chat's slower task loop. Both engines share the same
 * executor ([LiveDirect]), the same interrupt gate ([ReplyGate]), and Skydive's 1280 px / quality 70 frames.
 */
class LiveSingleSessionTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).firstOrNull { it.isFile }?.readText()
            ?: error("not found: $relative")

    @Test fun theCallTextTellsTheModelToWorkThePhoneItself() {
        val text = CallBrain.instructions()
        for (tool in listOf(
            "long_press_screen", "tap_text", "scroll_screen", "press_key", "open_app", "open_url",
            "tap_screen", "swipe_screen", "type_text", "press_back", "point_screen", "draw_screen", "clear_screen",
        )) {
            assertTrue("missing tool in the call text: $tool", text.contains(tool))
        }
        // Multi-step screen work stays in the live session; run_phone_task is only for what the tools cannot do.
        assertTrue(text.contains("multi-step job"))
        assertTrue(text.contains("never hand ordinary screen work to run_phone_task"))
        assertTrue(text.contains("run_phone_task is only for what the screen tools cannot do"))
        assertTrue(text.contains("The tools are on the 0-1000 screen scale"))
        assertTrue("call text is ${text.toByteArray().size} bytes", text.toByteArray().size <= CallBrain.MAX_BYTES)
    }

    @Test
    fun bothEnginesRunTheSameSharedExecutor() {
        val gemini = file("src/main/java/com/phoneuse/voice/GeminiLiveCall.kt")
        val openAi = file("src/main/java/com/phoneuse/voice/OpenAiRealtimeCall.kt")
        val shared = file("src/main/java/com/phoneuse/voice/LiveDirect.kt")
        for (src in listOf(gemini, openAi)) {
            assertTrue(src.contains("LiveDirect("))
            assertTrue(src.contains("liveDirect.answer("))
            assertTrue(src.contains("ReplyGate()"))
            assertTrue(src.contains("replyGate.interrupt()"))
            assertFalse(src.contains("LiveAudioOut("))
            assertTrue(src.contains("screenPump?.requestFrame()"))
            assertTrue(src.contains("replyGate.onTurnEnd()"))
            assertTrue(src.contains("LiveFrame.MAX_EDGE"))
            assertTrue(src.contains("LiveFrame.QUALITY"))
            // The old private copies of the fast actions are gone: one executor, no drift between lanes.
            assertFalse(src.contains("private suspend fun direct("))
            assertFalse(src.contains("private suspend fun pointAt("))
            assertFalse(src.contains("private suspend fun swipeTo("))
        }
        // The executor knows every command and runs it on the same accessibility engine the agent uses.
        for (word in listOf(
            "LiveCommand.Tap", "LiveCommand.LongPress", "LiveCommand.TapText", "LiveCommand.Swipe", "LiveCommand.Scroll",
            "LiveCommand.Type", "GlobalAction.BACK", "GlobalAction.HOME", "GlobalAction.RECENTS",
            "GlobalAction.NOTIFICATIONS", "GlobalAction.QUICK_SETTINGS", "LiveCommand.OpenApp", "LiveCommand.OpenUrl",
            "LiveCommand.Point", "LiveCommand.Draw", "LiveCommand.ClearMarks", "LiveDeviceController.launchApp",
            "LiveDeviceController.longPress", "LiveDeviceController.openUri", "LiveDeviceController.installedApps",
            "TreeCompressor.compress",
        )) {
            assertTrue("missing in LiveDirect: $word", shared.contains(word))
        }
    }

    @Test
    fun theOpenAiLaneCancelsTheReplyOnTheServerToo() {
        val openAi = file("src/main/java/com/phoneuse/voice/OpenAiRealtimeCall.kt")
        assertTrue(openAi.contains("OpenAiRealtimeProtocol.cancelResponse()"))
        val proto = openAi.substringAfter("object OpenAiRealtimeProtocol")
        assertTrue(proto.contains("fun cancelResponse()"))
        assertTrue(proto.contains("\"response.cancel\""))
        assertTrue(proto.contains("\"long_press_screen\""))
        assertTrue(proto.contains("\"tap_text\""))
        assertTrue(proto.contains("\"scroll_screen\""))
        assertTrue(proto.contains("\"press_key\""))
        assertTrue(proto.contains("\"open_app\""))
        assertTrue(proto.contains("\"open_url\""))
    }

    @Test
    fun theInterruptGateDropsTheRestOfACutOffReplyUntilTheTurnEnds() {
        val gate = ReplyGate()
        assertFalse(gate.suppressed)
        gate.interrupt()
        assertTrue(gate.suppressed)
        // Still dropped a moment later: the socket may deliver more chunks of the same reply.
        assertTrue(gate.suppressed)
        gate.onTurnEnd()
        assertFalse(gate.suppressed)
        // A new reply after the turn end is heard again.
        gate.interrupt()
        gate.onTurnEnd()
        assertFalse(gate.suppressed)
    }

    @Test
    fun theGeminiSetupDeclaresEverySingleSessionToolWithItsArguments() {
        val setup = GeminiLiveCall.GeminiLiveSetup.json("gemini-4-live").toString()
        for (piece in listOf(
            "\"long_press_screen\"", "\"tap_text\"", "\"scroll_screen\"", "\"press_key\"", "\"open_app\"", "\"open_url\"",
            "Long-press one point", "Find a visible control by its words", "Scroll the screen one screenful",
            "Press a system key", "Open an installed app", "Open a web or app link", "quick_settings",
        )) {
            assertTrue("missing in setup: $piece", setup.contains(piece))
        }
        // Every declared live tool is NON_BLOCKING so the conversation keeps flowing while the phone moves.
        val declarations = GeminiLiveCall.GeminiLiveSetup.json("gemini-4-live")
        assertTrue(declarations.toString().contains("\"behavior\":\"NON_BLOCKING\""))
    }
}
