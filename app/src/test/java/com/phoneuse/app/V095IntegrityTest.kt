package com.phoneuse.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.phoneuse.security.SecretBox
import com.phoneuse.voice.DaisyVoicePlan
import com.phoneuse.voice.GeminiTts
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.95 — the robotic default voice replaced by the natural Gemini TTS voice, with an easy voice picker:
 *
 * 1. `GeminiTts` (gemini-3.8-flash-tts, SSE streaming, x-goog-api-key header, 24 kHz PCM into one AudioTrack) and
 *    `GeminiSpeaker`;
 * 2. Settings › 화면과 음성 › "데이지 목소리" (a Gemini voice or "기기 기본 음성") + "목소리 미리 듣기", stored in
 *    SettingsStore as `daisy_voice` and defaulting to Kore;
 * 3. the natural voice reads chat replies (ReadAloud) and speaks the APIMaster hybrid call (CallVoice /
 *    CallSession), with Supertonic 3 → the phone's own TTS (its best Korean voice, AndroidVoices) as fallback.
 */
class V095IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    // ---------------------------------------------------------------- 1. the natural Gemini voice

    @Test fun theGeminiVoiceIsTheFlashTtsStreamedAsSseWithTheKeyInTheHeader() {
        val tts = main("voice/GeminiTts.kt")
        assertTrue(tts.contains("const val MODEL = \"gemini-3.8-flash-tts\""))
        assertTrue(tts.contains(":streamGenerateContent?alt=sse"))
        assertTrue(tts.contains(".header(\"x-goog-api-key\", key)"))
        assertFalse(tts.contains("?key="))
        assertTrue(tts.contains("const val DEFAULT_VOICE = \"Kore\""))
        assertTrue(tts.contains("const val SAMPLE_RATE = 24_000"))
        assertTrue(tts.contains("const val BYTES_PER_FRAME = 2"))
        assertTrue(tts.contains("putJsonArray(\"responseModalities\") { add(\"AUDIO\") }"))
        assertTrue(tts.contains("prebuiltVoiceConfig"))
        assertEquals("Kore", GeminiTts.DEFAULT_VOICE)
        assertEquals(2, GeminiTts.MODELS.size)
    }

    @Test fun theSpeakerStreamsIntoOneTrackAndStopsOnBargeIn() {
        val tts = main("voice/GeminiTts.kt")
        assertTrue(tts.contains("class GeminiSpeaker("))
        assertTrue(tts.contains("AudioTrack.WRITE_BLOCKING"))
        assertTrue(tts.contains("AudioFormat.ENCODING_PCM_16BIT"))
        assertTrue(tts.contains("fun stop()"))
        assertTrue(tts.contains("call?.cancel()"))
        assertTrue(tts.contains("fun drain()"))
        assertTrue(tts.contains("playbackHeadPosition"))
        assertTrue(tts.contains("GeminiTts.retryable(response.code)"))
    }

    @Test fun theAndroidVoicePickerPrefersTheBestKoreanVoice() {
        val voices = main("voice/DaisyVoice.kt")
        assertTrue(voices.contains("object AndroidVoices"))
        assertTrue(voices.contains("fun applyBest(engine: TextToSpeech): String"))
        assertTrue(voices.contains("engine.setVoice(picked)"))
        assertTrue(voices.contains("isNetworkConnectionRequired"))
        assertTrue(voices.contains("KEY_FEATURE_NOT_INSTALLED"))
        assertTrue(voices.contains("const val SPEECH_RATE = 1.0f"))
        assertTrue(voices.contains("const val PITCH = 1.0f"))
        assertTrue(voices.contains("object DaisyVoicePlan"))
        assertTrue(voices.contains("const val DEVICE = \"device\""))
        assertTrue(voices.contains("const val DEFAULT = GeminiTts.DEFAULT_VOICE"))
    }

    // ---------------------------------------------------------------- 2. the setting and its picker

    @Test fun theVoiceSettingIsStoredAndDefaultsToKore() = runBlocking {
        val prefs = MemoryPrefs()
        val settings = SettingsStore(prefs, PlainBox())
        assertEquals(GeminiTts.DEFAULT_VOICE, settings.daisyVoice.first())
        assertEquals("Kore", DaisyVoicePlan.DEFAULT)
        settings.setDaisyVoice("Puck")
        assertEquals("Puck", settings.daisyVoice.first())
        settings.setDaisyVoice("nonsense")
        assertEquals("Kore", settings.daisyVoice.first())
        settings.setDaisyVoice(DaisyVoicePlan.DEVICE)
        assertEquals("device", settings.daisyVoice.first())
        val store = main("app/SettingsStore.kt")
        assertTrue(store.contains("val daisyVoice: Flow<String>"))
        assertTrue(store.contains("suspend fun setDaisyVoice(v: String)"))
        assertTrue(store.contains("DAISY_VOICE = stringPreferencesKey(\"daisy_voice\")"))
    }

    @Test fun settingsShowsTheVoicePickerAndThePreviewButton() {
        val screen = main("ui/settings/SettingsScreen.kt")
        assertTrue(screen.contains("tr(\"Daisy voice\", \"데이지 목소리\")"))
        assertTrue(screen.contains("tr(\"Preview voice\", \"목소리 미리 듣기\")"))
        assertTrue(screen.contains("tr(\"Play\", \"미리 듣기\")"))
        assertTrue(screen.contains("Choice.DAISY_VOICE"))
        assertTrue(screen.contains("com.phoneuse.app.ReadAloud.preview(context)"))
        assertTrue(screen.contains("settings.setDaisyVoice(v)"))
        val choices = main("ui/settings/SettingsChoices.kt")
        assertTrue(choices.contains("DAISY_VOICE"))
        assertTrue(choices.contains("val DAISY_VOICE_LABELS"))
        assertTrue(choices.contains("DaisyVoicePlan.options.map"))
    }

    // ---------------------------------------------------------------- 3. wired into reading aloud and calls

    @Test fun readAloudUsesTheNaturalVoiceAndFallsBackToThePhones() {
        val read = main("app/ReadAloud.kt")
        assertTrue(read.contains("DaisyVoicePlan.path(choice, keys) == DaisyVoicePlan.Path.GEMINI"))
        assertTrue(read.contains("GeminiSpeaker(app, AudioAttributes.USAGE_MEDIA)"))
        assertTrue(read.contains("speaker.speak(plain, DaisyVoicePlan.geminiName(choice), keys, AppGraph.http, flushAtEnd = true)"))
        assertTrue(read.contains("suspend fun preview(context: Context): String"))
        assertTrue(read.contains("AndroidVoices.applyBest(engine)"))
        assertTrue(read.contains("speakWithPhone(app, plain, language)"))
    }

    @Test fun theHybridCallSpeaksWithTheGeminiVoiceThenSupertonicThenThePhone() {
        val tts = main("voice/SupertonicTts.kt")
        assertTrue(tts.contains("private val choice: String = DaisyVoicePlan.DEFAULT"))
        assertTrue(tts.contains("private val geminiKeys: List<String> = emptyList()"))
        assertTrue(tts.contains("GeminiSpeaker(context, AudioAttributes.USAGE_VOICE_COMMUNICATION)"))
        assertTrue(tts.contains("if (useGemini) {"))
        assertTrue(tts.contains("gemini.speak(text, voice, geminiKeys, http, flushAtEnd = flushAtEnd)"))
        assertTrue(tts.contains("LABEL_GEMINI"))
        assertTrue(tts.contains("if (choice != DaisyVoicePlan.DEVICE && supertonic.ready &&"))
        assertTrue(tts.contains("if (system.speak(text)) {"))
        // The phone's own TTS is tuned to the best Korean voice before every sentence.
        assertTrue(tts.contains("AndroidVoices.applyBest(e)"))
        assertTrue(tts.contains("AndroidVoices.applyBest(engine)"))
        assertTrue(tts.contains("var voiceName: String = \"\""))

        val session = main("voice/CallSession.kt")
        assertEquals(2, Regex("CallVoice\\(context, daisyVoice, geminiKeys\\)").findAll(session).count())
        assertTrue(session.contains("AppGraph.settings.daisyVoice.first()"))
        assertTrue(session.contains("AppGraph.settings.liveKeys.first()"))
        assertTrue(session.contains("tts = callVoice.label.ifBlank { it.tts }"))

        val callScreen = main("ui/voice/CallScreen.kt")
        assertTrue(callScreen.contains("if (tts.startsWith(\"Gemini\")) return tts"))
    }

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("versionCode = 95"))
        assertTrue(build.contains("versionName = \"0.0.95\""))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.95] - 2026-12-26"))
        assertTrue(changelog.contains("데이지 목소리"))
        assertTrue(changelog.contains("미리 듣기"))
    }

    private class MemoryPrefs : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val lock = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            lock.withLock { transform(state.value).also { state.value = it } }
    }

    private class PlainBox : SecretBox {
        override fun seal(plain: String) = "sealed:$plain"
        override fun open(sealed: String): String? = sealed.removePrefix("sealed:").takeIf { sealed.startsWith("sealed:") }
    }
}
