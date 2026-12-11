package com.phoneuse.voice

import com.phoneuse.app.VoiceLanguage
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class VoiceStateTest {
    private fun run(vararg events: VoiceEvent): VoiceState = events.fold(VoiceState()) { s, e -> s.reduce(e) }

    @Test fun partialResultsShowLiveAndFinalEndsTheSession() {
        val listening = run(VoiceEvent.Start, VoiceEvent.Ready, VoiceEvent.Partial("내일 날씨"), VoiceEvent.Partial("내일 날씨 알려줘 "))
        assertEquals(VoicePhase.LISTENING, listening.phase)
        assertEquals("내일 날씨 알려줘", listening.partial)

        val ending = listening.reduce(VoiceEvent.EndOfSpeech)
        assertEquals(VoicePhase.PROCESSING, ending.phase)
        assertEquals(0f, ending.level)
        // A late partial while finishing still updates the words.
        assertEquals("내일 날씨 알려줘요", ending.reduce(VoiceEvent.Partial("내일 날씨 알려줘요")).partial)

        assertEquals(VoiceState(), ending.reduce(VoiceEvent.Final(listOf("내일 날씨 알려줘"))))
    }

    @Test fun anEmptyPartialKeepsTheWordsAlreadyShown() {
        val s = run(VoiceEvent.Start, VoiceEvent.Ready, VoiceEvent.Partial("버스"), VoiceEvent.Partial(" "))
        assertEquals("버스", s.partial)
    }

    @Test fun startingIsListeningButNotYetReady() {
        val s = run(VoiceEvent.Start)
        assertEquals(VoicePhase.STARTING, s.phase)
        assertTrue(s.listening)
        assertTrue(s.active)
        assertFalse(VoiceState().active)
    }

    @Test fun loudnessIsTrackedOnlyWhileListening() {
        val s = run(VoiceEvent.Start, VoiceEvent.Ready, VoiceEvent.Rms(4f))
        assertEquals(0.5f, s.level, 0.001f)
        val idle = VoiceState()
        assertSame(idle, idle.reduce(VoiceEvent.Rms(8f)))
    }

    @Test fun rmsMapsToZeroToOne() {
        assertEquals(0f, rmsLevel(-10f))
        assertEquals(0f, rmsLevel(-2f))
        assertEquals(1f, rmsLevel(10f))
        assertEquals(1f, rmsLevel(30f))
    }

    @Test fun eventsAfterCancelAreIgnored() {
        val idle = run(VoiceEvent.Start, VoiceEvent.Ready, VoiceEvent.Reset)
        assertEquals(VoiceState(), idle)
        assertEquals(VoiceState(), idle.reduce(VoiceEvent.Partial("늦게 온 말")))
        assertEquals(VoiceState(), idle.reduce(VoiceEvent.EndOfSpeech))
        assertEquals(VoiceState(), idle.reduce(VoiceEvent.Failed(VoiceError.NETWORK)))
    }

    @Test fun failureShowsTheErrorAndDropsTheWords() {
        val s = run(VoiceEvent.Start, VoiceEvent.Ready, VoiceEvent.Partial("abc"), VoiceEvent.Failed(VoiceError.NETWORK))
        assertEquals(VoicePhase.ERROR, s.phase)
        assertEquals(VoiceError.NETWORK, s.error)
        assertEquals("", s.partial)
        assertTrue(s.active)
        assertFalse(s.listening)
        assertEquals(VoiceState(), s.reduce(VoiceEvent.Reset))
        // Trying again from the error starts a fresh session.
        assertEquals(VoiceState(phase = VoicePhase.STARTING), s.reduce(VoiceEvent.Start))
    }

    @Test fun finalTextPrefersTheResultThenWhatWasHeard() {
        val heard = VoiceState(phase = VoicePhase.PROCESSING, partial = "지하철만")
        assertEquals("버스 말고 지하철만", finalText(heard, listOf("  ", " 버스 말고 지하철만 ")))
        assertEquals("지하철만", finalText(heard, emptyList()))
        assertNull(finalText(VoiceState(phase = VoicePhase.PROCESSING), emptyList()))
        assertNull(finalText(VoiceState(phase = VoicePhase.PROCESSING), listOf("")))
    }

    // A pause is only the end of one segment: the dictation goes on until the user stops it.

    @Test fun aPauseKeepsTheDictationGoing() {
        val s = run(
            VoiceEvent.Start,
            VoiceEvent.Ready,
            VoiceEvent.Partial("내일 날씨"),
            VoiceEvent.Segment("내일 날씨"),
            VoiceEvent.Partial("알려줘"),
        )
        assertEquals(VoicePhase.LISTENING, s.phase)
        assertTrue(s.listening)
        assertEquals("내일 날씨", s.committed)
        assertEquals("알려줘", s.partial)
        assertEquals("내일 날씨 알려줘", s.spoken)
    }

    @Test fun manyPausesJoinIntoOneText() {
        val s = run(
            VoiceEvent.Start, VoiceEvent.Ready,
            VoiceEvent.Partial("내일"), VoiceEvent.Segment("내일 날씨"),
            VoiceEvent.Partial("알려줘"), VoiceEvent.Segment("알려줘"),
            VoiceEvent.Partial("아침에"), VoiceEvent.Segment("아침에"),
        )
        assertEquals("내일 날씨 알려줘 아침에", s.spoken)
        assertEquals(VoicePhase.LISTENING, s.phase)
        assertEquals("", s.partial)
    }

    @Test fun aSegmentTheEngineSendsAgainAddsNothing() {
        assertEquals("버스만", joinSpoken("버스만", "버스만"))
        assertEquals("버스만 타", joinSpoken("버스만", "버스만 타"))
        assertEquals("버스만 타", joinSpoken("버스", "버스만 타"))
        assertEquals("내일 날씨 알려줘", joinSpoken("내일 날씨 알려줘", "알려줘"))
        // An engine repeating itself is dropped; two identical segments merge (a rare, deliberate repeat).
        assertEquals("네", joinSpoken("네", "네"))
        assertEquals("", joinSpoken("  ", "  "))

        val s = run(
            VoiceEvent.Start, VoiceEvent.Ready,
            VoiceEvent.Segment("버스만"), VoiceEvent.Segment("버스만"), VoiceEvent.Segment("버스만 타"),
        )
        assertEquals("버스만 타", s.spoken)
    }

    @Test fun theSameButtonStopsAndKeepsEverySegment() {
        val s = run(
            VoiceEvent.Start, VoiceEvent.Ready,
            VoiceEvent.Segment("회계감사"),
            VoiceEvent.Partial("정리해"),
            VoiceEvent.EndOfSpeech,
        )
        assertEquals(VoicePhase.PROCESSING, s.phase)
        assertEquals("회계감사 정리해", s.spoken)
        assertEquals("회계감사 정리해 줘", finalText(s, listOf("정리해 줘")))
        assertEquals("회계감사 정리해", finalText(s, emptyList()))
        assertEquals(VoiceState(), s.reduce(VoiceEvent.Final(emptyList())))
    }

    @Test fun clearingDropsTheWordsAndKeepsListening() {
        val s = run(
            VoiceEvent.Start, VoiceEvent.Ready,
            VoiceEvent.Segment("잘못 들은 말"), VoiceEvent.Partial("또 잘못"),
            VoiceEvent.ClearSpoken,
        )
        assertEquals(VoicePhase.LISTENING, s.phase)
        assertEquals("", s.spoken)
        assertFalse(s.hasSpoken)
        val again = s.reduce(VoiceEvent.Partial("다시 말한 말"))
        assertEquals("다시 말한 말", again.spoken)
        // Nothing to clear when nothing was heard.
        assertEquals(VoiceState(), VoiceState().reduce(VoiceEvent.ClearSpoken))
    }

    @Test fun aManualStopWithNothingSaidEndsEmpty() {
        val s = run(VoiceEvent.Start, VoiceEvent.Ready, VoiceEvent.EndOfSpeech)
        assertNull(finalText(s, emptyList()))
        // Nothing to keep: the input shows "didn't catch that" rather than ending with empty text.
        val ended = s.reduce(VoiceEvent.Failed(VoiceError.NO_MATCH))
        assertEquals(VoicePhase.ERROR, ended.phase)
        assertEquals(VoiceError.NO_MATCH, ended.error)
    }

    @Test fun aFailureKeepsTheSegmentsAlreadyHeard() {
        val s = run(
            VoiceEvent.Start, VoiceEvent.Ready,
            VoiceEvent.Segment("회의실 예약"),
            VoiceEvent.Partial("오후 세 시"),
            VoiceEvent.Failed(VoiceError.NETWORK),
        )
        assertEquals(VoicePhase.ERROR, s.phase)
        assertEquals(VoiceError.NETWORK, s.error)
        assertEquals("", s.spoken)
    }

    @Test fun errorCodesMapToTheInlineMessages() {
        // Values of SpeechRecognizer.ERROR_*.
        assertEquals(VoiceError.NETWORK, voiceErrorOf(1))
        assertEquals(VoiceError.NETWORK, voiceErrorOf(2))
        assertEquals(VoiceError.AUDIO, voiceErrorOf(3))
        assertEquals(VoiceError.NETWORK, voiceErrorOf(4))
        assertEquals(VoiceError.UNAVAILABLE, voiceErrorOf(5))
        assertEquals(VoiceError.NO_MATCH, voiceErrorOf(6))
        assertEquals(VoiceError.NO_MATCH, voiceErrorOf(7))
        assertEquals(VoiceError.BUSY, voiceErrorOf(8))
        assertEquals(VoiceError.PERMISSION, voiceErrorOf(9))
        assertEquals(VoiceError.BUSY, voiceErrorOf(10))
        assertEquals(VoiceError.NETWORK, voiceErrorOf(11))
        assertEquals(VoiceError.LANGUAGE, voiceErrorOf(12))
        assertEquals(VoiceError.LANGUAGE, voiceErrorOf(13))
        assertEquals(VoiceError.UNAVAILABLE, voiceErrorOf(99))
    }

    @Test fun everyErrorHasAShortKoreanMessage() {
        for (e in VoiceError.values()) {
            assertTrue(e.name, e.message.isNotBlank() && e.message.length < 40)
        }
        assertEquals("잘 못 들었어요. 다시 말해 주세요", VoiceError.NO_MATCH.message)
    }

    @Test fun languageFollowsTheVoiceSettingThenTheDevice() {
        assertEquals("ko-KR", speechLanguageTag(VoiceLanguage.KOREAN, Locale.US))
        assertEquals("en-US", speechLanguageTag(VoiceLanguage.ENGLISH, Locale.KOREA))
        assertEquals("ja-JP", speechLanguageTag(VoiceLanguage.SYSTEM, Locale.JAPAN))
    }

    @Test fun googleRecognizerIsNamedExplicitlyNeverOurStub() {
        val own = "com.phoneuse" to "com.phoneuse.assist.StubRecognitionService"
        val tts = "com.google.android.tts" to "com.google.android.apps.speech.tts.googletts.service.GoogleTTSRecognitionService"
        val gsa = "com.google.android.googlequicksearchbox" to "com.google.android.voicesearch.serviceapi.GoogleRecognitionService"
        val other = "com.samsung.android.bixby.agent" to "com.samsung.Recognizer"

        assertEquals(VoiceEngine.Service(gsa.first, gsa.second), pickVoiceEngine(listOf(own, other, tts, gsa), "com.phoneuse", true))
        assertEquals(VoiceEngine.Service(tts.first, tts.second), pickVoiceEngine(listOf(own, other, tts), "com.phoneuse", true))
        assertEquals(VoiceEngine.Service(other.first, other.second), pickVoiceEngine(listOf(own, other), "com.phoneuse", false))
    }

    @Test fun withoutAServiceUseOnDeviceThenTheDialog() {
        val own = "com.phoneuse" to "com.phoneuse.assist.StubRecognitionService"
        assertEquals(VoiceEngine.OnDevice, pickVoiceEngine(listOf(own), "com.phoneuse", onDeviceAvailable = true))
        assertEquals(VoiceEngine.Dialog, pickVoiceEngine(listOf(own), "com.phoneuse", onDeviceAvailable = false))
        assertEquals(VoiceEngine.Dialog, pickVoiceEngine(emptyList(), "com.phoneuse", onDeviceAvailable = false))
    }

    @Test fun savedChoiceWinsBeforeSettingsLoad() = runTest {
        assertEquals(VoiceLanguage.KOREAN, voiceLanguageNow(null, read = { VoiceLanguage.KOREAN }))
    }

    @Test fun loadedValueIsUsedWithoutReading() = runTest {
        assertEquals(VoiceLanguage.ENGLISH, voiceLanguageNow(VoiceLanguage.ENGLISH, read = { error("not read") }))
    }

    @Test fun unreadableOrSlowSettingsFollowTheDevice() = runTest {
        assertEquals(VoiceLanguage.SYSTEM, voiceLanguageNow(null, read = { throw java.io.IOException() }))
        assertEquals(VoiceLanguage.SYSTEM, voiceLanguageNow(null, read = { delay(5_000); VoiceLanguage.KOREAN }, timeoutMs = 100))
    }

    @Test fun aSpeakerLabelNeverShowsWhileTheWordsAreArriving() {
        // The partial is drawn in the panel the moment it comes: the label is taken off there too.
        val s = run(VoiceEvent.Start, VoiceEvent.Ready, VoiceEvent.Partial("Speaker 1: 내일"))
        assertEquals("내일", s.partial)
        val mid = s.reduce(VoiceEvent.Partial("Speaker 1: 내일 시간 돼?"))
        assertEquals("내일 시간 돼?", mid.partial)
        // A partial that is only a label leaves what was shown.
        assertEquals("내일 시간 돼?", mid.reduce(VoiceEvent.Partial("Speaker 1:")).partial)
    }
}
