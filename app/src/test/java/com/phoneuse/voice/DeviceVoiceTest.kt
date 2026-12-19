package com.phoneuse.voice

import com.phoneuse.service.CallProjection
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.81, the owner: "그냥 화면보고 말하면 음성인식해서 알아서 내 말대로 인식되게". Without a real-time API key — or
 * when the model in use is CheaperInference / OpenLux / GPT Plus — Android's own SpeechRecognizer listens, each
 * finished sentence goes straight to the current chat model while the real-time screen stream keeps it looking at
 * the phone, and a call start puts up the screen-share consent once when no flicker-free route is up yet.
 */
class DeviceVoiceTest {
    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).firstOrNull { it.isFile }?.readText()
            ?: error("not found: $relative")

    @Test
    fun stopWordsEndTheOnDeviceVoiceLine() {
        for (words in listOf("그만", "그만해", "멈춰", "멈춰 줘.", "중지", "통화 종료", "통화 끊어", "스톱", "Stop!")) {
            assertTrue("should stop: $words", DeviceVoice.isStop(words))
        }
        for (words in listOf("쿠팡 열어줘", "멈춰 말고 계속", "그만큼 내려가", "주문해")) {
            assertFalse("should not stop: $words", DeviceVoice.isStop(words))
        }
    }

    @Test
    fun eachNewRecognisedSegmentIsTakenOnceAndNeverResent() {
        assertTrue(DeviceVoice.newSegment("", "쿠팡 열어줘") == "쿠팡 열어줘")
        // The recognizer keeps appending to its accumulated text: only the fresh words are dispatched.
        assertTrue(DeviceVoice.newSegment("쿠팡 열어줘", "쿠팡 열어줘 로그인 눌러") == "로그인 눌러")
        // Nothing new: nothing sent again.
        assertTrue(DeviceVoice.newSegment("쿠팡 열어줘", "쿠팡 열어줘").isEmpty())
        // The accumulation was reset (clear): old words must not be sent again, the next segment arrives on its own.
        assertTrue(DeviceVoice.newSegment("쿠팡 열어줘", "다른 말").isEmpty())
        assertTrue(DeviceVoice.newSegment("다른 말", "다른 말 주문해") == "주문해")
    }

    @Test
    fun theScreenShareConsentIsAskedOncePerCallOnlyWhenNeeded() {
        // No mirror and no Android 14+ window capture: put the system consent up.
        assertTrue(CallProjection.shouldPrompt(projectionActive = false, windowCaptureReady = false))
        // The mirror is already attached: nothing to ask.
        assertFalse(CallProjection.shouldPrompt(projectionActive = true, windowCaptureReady = false))
        // Android 14+ window capture works: flicker-free pictures without any dialog.
        assertFalse(CallProjection.shouldPrompt(projectionActive = false, windowCaptureReady = true))
        assertFalse(CallProjection.shouldPrompt(projectionActive = true, windowCaptureReady = true))
        // v0.0.82: a plain task session asks the same way, once, when neither route is up.
        val stream = file("src/main/java/com/phoneuse/service/TaskScreenStream.kt")
        val start = stream.substringAfter("fun start(scope: CoroutineScope)").substringBefore("fun stop()")
        assertTrue(start.contains("CallProjection.reset()"))
        assertTrue(start.contains("CallProjection.maybeStart(ctx)"))
        assertTrue(start.contains("CallSession.state.value.active"))
        assertTrue(start.contains("if (ctx != null && !inCall)"))
        val stop = stream.substringAfter("fun stop()").substringBefore("suspend fun awaitFresh")
        assertTrue(stop.contains("CallProjection.reset()"))
        val projection = file("src/main/java/com/phoneuse/service/CallProjection.kt")
        assertTrue(projection.contains("ProjectionPermissionActivity.start(context.applicationContext)"))
        assertTrue(projection.contains("fun reset()"))
        assertTrue(projection.contains("VirtualDisplaySupport.isActive()"))
        assertTrue(projection.contains("windowCaptureReady()"))
    }

    @Test
    fun aCallWithoutARealtimeKeyListensOnThePhoneAndDrivesTheCurrentModel() {
        val session = file("src/main/java/com/phoneuse/voice/CallSession.kt")
        assertTrue(session.contains("private suspend fun runDeviceVoice("))
        assertTrue(session.contains("private suspend fun onDeviceUtterance("))
        // On-device recognition only: the server transcription endpoint is never used on this path.
        assertTrue(session.contains("stt = { SttConfig(enabled = false, key = \"\") }"))
        assertTrue(session.contains("VoiceRecognizer("))
        // Every sentence goes to the current chat model — the same run the chat uses (any model), immediately.
        assertTrue(session.contains("AppGraph.runner.sendOrSteer(conversation, words, Source.APP)"))
        assertTrue(session.contains("DeviceVoice.newSegment("))
        assertTrue(session.contains("DeviceVoice.isStop(words)"))
        assertTrue(session.contains("AppGraph.runner.streamingText.collect"))
        // Reached when no real-time key is saved, or the live socket failed on every key.
        val run = session.substringAfter("private suspend fun run(context: Context").substringBefore("val stt = runCatching { AppGraph.sttConfigNow() }")
        assertTrue(run.contains("if (runDeviceVoice(context, scope)) return"))
        assertTrue(run.contains("CallProjection.maybeStart(context)"))
        // The old server-STT voice call stays as the fallback when the device has no in-app recognizer.
        assertTrue(session.contains("if (engine == VoiceEngine.Dialog)"))
        assertTrue(session.contains("A call needs Settings › AI speech recognition with a key"))
        // And the consent state is cleared when the call ends.
        assertTrue(session.contains("CallProjection.reset()"))
    }
}
