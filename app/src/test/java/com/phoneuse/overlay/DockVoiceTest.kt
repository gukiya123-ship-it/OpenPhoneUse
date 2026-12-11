package com.phoneuse.overlay

import com.phoneuse.assist.VoiceBridge
import com.phoneuse.voice.VoiceError
import com.phoneuse.voice.VoicePhase
import com.phoneuse.voice.VoiceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DockVoiceTest {

    private val spoken = mutableListOf<String>()
    private var fake: FakeDictation? = null
    private var mic = true

    @After fun closeAnySession() {
        VoiceBridge.activeSession.value?.let(VoiceBridge::interrupt)
    }

    private fun TestScope.dock(language: String = "ko-KR"): DockVoice = DockVoice(
        scope = this,
        onSpeech = { spoken += it },
        hasMic = { mic },
        language = { language },
        makeDictation = { onText, onPartial, onInterrupted, onAudioActivity, _ ->
            FakeDictation(onText, onPartial, onInterrupted, onAudioActivity).also { fake = it }
        },
    )

    @Test fun theMicOpensThePanelInTheAskedLanguage() = runTest {
        val voice = dock(language = "en-US")
        voice.start()
        advanceUntilIdle()

        assertEquals("en-US", fake!!.startedWith)
        assertTrue(voice.state.value.active)
        assertTrue(voice.state.value.listening)
        voice.cancel()
    }

    @Test fun theAgentWaitsWhileTheUserSpeaks() = runTest {
        val voice = dock()
        voice.start()
        advanceUntilIdle()

        // The device controller waits on this session instead of reading the screen mid-sentence.
        assertNotNull(VoiceBridge.activeSession.value)

        voice.cancel()
        assertNull(VoiceBridge.activeSession.value)
    }

    @Test fun whatWasSaidGoesIntoTheFieldOnce() = runTest {
        val voice = dock()
        voice.start()
        advanceUntilIdle()
        fake!!.hear("내일 날씨")
        fake!!.finish("내일 날씨 알려줘")

        assertEquals(listOf("내일 날씨 알려줘"), spoken)
        assertFalse(voice.state.value.active)
        assertNull(VoiceBridge.activeSession.value)
        // The take is released, so the recognizer (and its microphone) goes with it.
        assertEquals(1, fake!!.cancels)
    }

    @Test fun cancellingLeavesTheFieldAlone() = runTest {
        val voice = dock()
        voice.start()
        advanceUntilIdle()
        fake!!.hear("지워질 말")
        voice.cancel()

        assertTrue(spoken.isEmpty())
        assertFalse(voice.state.value.active)
        assertNull(VoiceBridge.activeSession.value)
    }

    @Test fun closingTheDockKeepsWhatWasHeard() = runTest {
        val voice = dock()
        voice.start()
        advanceUntilIdle()
        fake!!.hear("내일 날씨")

        voice.interrupt()

        assertEquals(listOf("내일 날씨"), spoken)
        assertFalse(voice.state.value.active)
    }

    @Test fun tappingTheMicAgainFinishesThePhrase() = runTest {
        val voice = dock()
        voice.start()
        advanceUntilIdle()
        voice.toggle()
        runCurrent()

        assertEquals(1, fake!!.stops)
        assertEquals(VoicePhase.PROCESSING, voice.state.value.phase)
        voice.cancel()
    }

    @Test fun withoutTheMicrophoneThePanelSaysSoAndNeverListens() = runTest {
        mic = false
        val voice = dock()
        voice.start()
        advanceUntilIdle()

        assertNull(fake)
        assertEquals(VoiceError.PERMISSION, voice.state.value.error)
        assertNull(VoiceBridge.activeSession.value)
        assertTrue(spoken.isEmpty())
    }

    @Test fun anErrorClosesThePanelAfterAMoment() = runTest {
        val voice = dock()
        voice.start()
        advanceUntilIdle()
        fake!!.failWith(VoiceError.NO_MATCH)
        runCurrent()
        assertTrue(voice.state.value.active)

        advanceTimeBy(2_600)
        runCurrent()

        assertFalse(voice.state.value.active)
        assertNull(VoiceBridge.activeSession.value)
    }

    /** Stands in for [com.phoneuse.voice.VoiceRecognizer]: the test says what was heard and how it ended. */
    private class FakeDictation(
        private val onText: (String) -> Unit,
        private val onPartial: (String) -> Unit,
        private val onInterrupted: (String) -> Unit,
        private val onAudioActivity: () -> Unit,
    ) : DockDictation {
        private val _state = MutableStateFlow(VoiceState())
        override val state: StateFlow<VoiceState> = _state.asStateFlow()

        var startedWith: String? = null
        var stops = 0
        var cancels = 0

        override fun start(languageTag: String) {
            startedWith = languageTag
            _state.value = VoiceState(phase = VoicePhase.LISTENING)
            onAudioActivity()
        }

        override fun stop() {
            stops++
            _state.value = _state.value.copy(phase = VoicePhase.PROCESSING, level = 0f)
        }

        override fun clearSpoken() = Unit

        override fun cancel() {
            cancels++
        }

        fun hear(words: String) {
            _state.value = _state.value.copy(partial = words)
            onPartial(words)
        }

        fun finish(words: String) {
            _state.value = VoiceState()
            onText(words)
        }

        fun failWith(error: VoiceError) {
            _state.value = VoiceState(phase = VoicePhase.ERROR, error = error)
        }

        @Suppress("unused") private fun interrupted() = onInterrupted(_state.value.spoken)
    }
}
