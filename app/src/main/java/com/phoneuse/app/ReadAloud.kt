package com.phoneuse.app

import android.content.Context
import android.media.AudioAttributes
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.phoneuse.i18n.tr
import com.phoneuse.voice.AndroidVoices
import com.phoneuse.voice.DaisyVoicePlan
import com.phoneuse.voice.GeminiSpeaker
import com.phoneuse.voice.SystemSpeaker
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "소리 내어 읽기": replies read aloud, one at a time (a new one replaces the last).
 *
 * v0.0.95: the voice is Settings › 화면과 음성 › "데이지 목소리". By default that is the natural Gemini TTS voice
 * ([GeminiTts] — Kore, or whichever of the 12 was picked) streamed into one AudioTrack as it arrives; the phone's
 * own TextToSpeech is the fallback (and the chosen voice when "기기 기본 음성" is picked), tuned to its best
 * Korean voice ([AndroidVoices]) instead of whatever default the engine hands out. A Gemini failure (no key, out
 * of quota, network) is never silent: the phone's voice reads the same text.
 */
object ReadAloud {
    private const val TAG = "ReadAloud"
    private const val UTTERANCE = "phoneuse-reply"

    /** What "미리 듣기" reads: one short, ordinary sentence in Daisy's voice. */
    const val SAMPLE_KO = "안녕하세요, 저는 데이지예요. 오늘 무엇이든 편하게 물어보세요."
    const val SAMPLE_EN = "Hi, I'm Daisy. Ask me anything."

    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: Pair<String, Locale>? = null

    /** Each reading's chunks share a number; only the last chunk's end clears [speaking]. */
    private var reading = 0

    @Volatile
    private var lastChunk: String? = null

    /** The readings run off the main thread; a new one or [stop] cancels the last. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** The natural voice's AudioTrack session (media usage: the volume keys control it like any reply). */
    private var gemini: GeminiSpeaker? = null

    /** The Korean voice the phone's TTS was set to at init — set again after every `language =` change. */
    @Volatile
    private var koreanVoice: Voice? = null

    private val _speaking = MutableStateFlow(false)

    /** True while a reply is being read; the chat's menu offers "읽기 멈추기" then. */
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    /** Reads [text] (Markdown marks dropped) in [language] (a BCP-47 tag; null = the device language). */
    @Synchronized
    fun speak(context: Context, text: String, language: String? = null) {
        val plain = plain(text)
        if (plain.isBlank()) return
        cancelLocked()
        val app = context.applicationContext
        val launched = scope.launch {
            val choice = daisyVoiceNow()
            val keys = geminiKeysNow()
            if (DaisyVoicePlan.path(choice, keys) == DaisyVoicePlan.Path.GEMINI) {
                _speaking.value = true
                val speaker = geminiSpeaker(app)
                val error = runCatching {
                    speaker.speak(plain, DaisyVoicePlan.geminiName(choice), keys, AppGraph.http, flushAtEnd = true)
                }.getOrElse { it.message ?: it.javaClass.simpleName }
                if (error == null) {
                    _speaking.value = false
                    return@launch
                }
                Log.w(TAG, "Gemini voice failed ($error) — the phone's voice reads it")
                _speaking.value = false
            }
            withContext(Dispatchers.Main.immediate) { speakWithPhone(app, plain, language) }
        }
        job = launched
    }

    @Synchronized
    fun stop() {
        cancelLocked()
    }

    @Synchronized
    private fun cancelLocked() {
        job?.cancel()
        job = null
        pending = null
        lastChunk = null
        gemini?.stop()
        tts?.stop()
        _speaking.value = false
    }

    /**
     * Settings › 화면과 음성 › "목소리 미리 듣기": reads one sentence with the voice chosen right now and returns
     * the line to show under the row — which voice spoke and for how long, or why it could not and which voice
     * read it instead. Runs the exact path [speak] does, so what is heard here is what a reply will sound like.
     */
    suspend fun preview(context: Context): String {
        stop()
        val app = context.applicationContext
        val choice = daisyVoiceNow()
        val keys = geminiKeysNow()
        val sample = tr(SAMPLE_EN, SAMPLE_KO)
        if (DaisyVoicePlan.path(choice, keys) == DaisyVoicePlan.Path.GEMINI) {
            val voice = DaisyVoicePlan.geminiName(choice)
            val speaker = geminiSpeaker(app)
            _speaking.value = true
            val began = SystemClock.elapsedRealtime()
            val error = runCatching {
                speaker.speak(sample, voice, keys, AppGraph.http, flushAtEnd = true)
            }.getOrElse { it.message ?: it.javaClass.simpleName }
            _speaking.value = false
            if (error == null) {
                val secs = (SystemClock.elapsedRealtime() - began) / 1000.0
                return tr(
                    "Gemini · $voice · ${"%.1f".format(secs)}s played",
                    "Gemini · $voice · ${"%.1f".format(secs)}초 재생",
                )
            }
            Log.w(TAG, "Gemini preview failed ($error) — trying the phone's voice")
            val phone = SystemSpeaker(app)
            _speaking.value = true
            val ok = runCatching { phone.speak(sample) }.getOrDefault(false)
            val picked = phone.voiceName
            _speaking.value = false
            phone.release()
            return if (ok) {
                tr(
                    "Gemini failed ($error) → phone voice" + if (picked.isNotBlank()) " ($picked)" else "",
                    "Gemini 실패($error) → 기기 음성으로 대신 재생" + if (picked.isNotBlank()) " ($picked)" else "",
                )
            } else {
                tr("Could not play: $error", "재생하지 못했어요: $error")
            }
        }
        val phone = SystemSpeaker(app)
        _speaking.value = true
        val ok = runCatching { phone.speak(sample) }.getOrDefault(false)
        val picked = phone.voiceName
        _speaking.value = false
        phone.release()
        return when {
            !ok -> tr("The phone voice could not play", "기기 음성으로 재생하지 못했어요")
            picked.isNotBlank() -> tr("Phone voice · $picked", "기기 음성 · $picked 재생")
            else -> tr("Phone voice played", "기기 음성으로 재생")
        }
    }

    private fun geminiSpeaker(app: Context): GeminiSpeaker =
        gemini ?: GeminiSpeaker(app, AudioAttributes.USAGE_MEDIA).also { gemini = it }

    private suspend fun daisyVoiceNow(): String =
        runCatching { AppGraph.settings.daisyVoice.first() }.getOrDefault(DaisyVoicePlan.DEFAULT)

    private suspend fun geminiKeysNow(): List<String> =
        runCatching { AppGraph.settings.liveKeys.first() }.getOrDefault(emptyList())

    // ---- the phone's own TextToSpeech (fallback / the chosen "기기 기본 음성") ----

    @Synchronized
    private fun speakWithPhone(context: Context, plain: String, language: String?) {
        val locale = language?.let { Locale.forLanguageTag(it) } ?: Locale.getDefault()
        val engine = tts
        if (engine == null) {
            pending = plain to locale
            tts = TextToSpeech(context.applicationContext) { status -> onInit(status) }
            return
        }
        if (!ready) {
            pending = plain to locale
            return
        }
        say(engine, plain, locale)
    }

    @Synchronized
    private fun onInit(status: Int) {
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            Log.w(TAG, "text-to-speech unavailable ($status)")
            engine.shutdown()
            tts = null
            pending = null
            return
        }
        ready = true
        koreanVoice = runCatching { AndroidVoices.applyBest(engine) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { picked -> engine.voices?.firstOrNull { it.name == picked } }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _speaking.value = true
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId == lastChunk) _speaking.value = false
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == lastChunk) _speaking.value = false
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (utteranceId == lastChunk) _speaking.value = false
            }
        })
        pending?.let { (text, locale) -> say(engine, text, locale) }
        pending = null
    }

    private fun say(engine: TextToSpeech, text: String, locale: Locale) {
        if (engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) engine.language = locale
        // Setting a language can drop the chosen voice back to the engine's default; for Korean, put the best
        // voice back (v0.0.95's Google network / high-quality pick, see AndroidVoices).
        if (locale.language == "ko") {
            koreanVoice?.let { v -> runCatching { engine.voice = v } }
        }
        // Long answers go in pieces the engine accepts; the first flushes whatever was being read.
        val max = TextToSpeech.getMaxSpeechInputLength() - 1
        val parts = text.chunked(max)
        val id = ++reading
        lastChunk = "$UTTERANCE-$id-${parts.lastIndex}"
        parts.forEachIndexed { i, part ->
            engine.speak(part, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "$UTTERANCE-$id-$i")
        }
    }

    /** The reply as it should sound: no Markdown marks, links read by their text. */
    fun plain(markdown: String): String =
        markdown
            .replace(Regex("""```[\s\S]*?```"""), " ")
            .replace(Regex("""!?\[([^\]]*)]\((?:[^()]|\([^()]*\))*\)"""), "$1")
            .replace(Regex("""(?m)^\s{0,3}(#{1,6}\s+|>\s?|[-*+]\s+|\d+\.\s+)"""), "")
            .replace(Regex("""[*_`~|]"""), "")
            .replace(Regex("""[ \t]+"""), " ")
            .trim()
}
