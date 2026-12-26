package com.phoneuse.voice

import android.speech.tts.TextToSpeech
import com.phoneuse.i18n.tr

/**
 * Settings "데이지 목소리" (v0.0.95): which voice reads answers aloud and speaks the APIMaster hybrid call.
 *
 * One setting holds the choice: a Gemini TTS voice name ("Kore", "Aoede", … — [GeminiTts.names]) for the natural
 * neural voice, or [DEVICE] for the phone's own text-to-speech (offline). The rules live here, without Android, so
 * a JVM test can check them: an unknown or missing value falls back to [DEFAULT] (Kore), and the natural voice is
 * only ever used while a Gemini key is saved — without one the phone's voice speaks, never a silent call.
 */
object DaisyVoicePlan {
    /** The phone's own TTS (the best Korean voice of its engine, picked by [AndroidVoices]). */
    const val DEVICE = "device"

    /** Kore: the natural Gemini voice a fresh install (and an install that never chose) speaks with. */
    const val DEFAULT = GeminiTts.DEFAULT_VOICE

    /** Every value the picker offers: the Gemini voices first, then the phone's own voice. */
    val options: List<String> get() = GeminiTts.all.map { it.name } + DEVICE

    fun coerce(choice: String?): String = when {
        choice == DEVICE -> DEVICE
        choice != null && choice in GeminiTts.names -> choice
        else -> DEFAULT
    }

    /** Where a reading speaks from: the Gemini neural voice, or the phone's own TTS. */
    enum class Path { GEMINI, DEVICE }

    fun path(choice: String?, keys: List<String>): Path =
        if (coerce(choice) != DEVICE && keys.any { it.isNotBlank() }) Path.GEMINI else Path.DEVICE

    /** The Gemini voice name for a choice (coerced, so a stray value still asks for a real voice). */
    fun geminiName(choice: String?): String = GeminiTts.coerce(choice)

    /** The value beside the setting row: "Gemini 자연 음성 · Kore" or "기기 기본 음성 · 오프라인". */
    fun label(choice: String?): String {
        val c = coerce(choice)
        return if (c == DEVICE) {
            tr("Phone voice · offline", "기기 기본 음성 · 오프라인")
        } else {
            tr("Gemini natural voice · $c", "Gemini 자연 음성 · $c")
        }
    }

    /** The line the picker shows for one option. */
    fun optionLabel(option: String): String =
        if (option == DEVICE) {
            tr("Phone voice · offline TTS (best Korean voice of the engine)", "기기 기본 음성 · 오프라인 (엔진의 한국어 최고 음질)")
        } else {
            GeminiTts.label(option)
        }
}

/**
 * Which of the phone's own TTS voices sounds least like a machine (v0.0.95).
 *
 * Android's engine lists every voice it knows with a quality (100–500), a latency and whether it needs the
 * network. Google's Korean network voices (`ko-kr-x-kob-network`, …) are the neural ones — far closer to a person
 * than the built-in local synth the default voice falls back to — and a Samsung engine's named voices are picked
 * the same way through quality and latency. [score] is pure so a JVM test can pin the order: Korean only, never
 * a voice whose data is not installed, quality first, a network / neural voice on top of it, lower latency last.
 */
object AndroidVoices {
    data class Candidate(
        val name: String,
        val locale: String,
        val quality: Int,
        val network: Boolean,
        val notInstalled: Boolean = false,
        val latency: Int = 0,
    )

    fun isKorean(locale: String): Boolean {
        val tag = locale.lowercase().replace('_', '-')
        return tag == "ko" || tag.startsWith("ko-")
    }

    /** Higher is better; a non-Korean or not-installed voice can never be picked ([Int.MIN_VALUE]). */
    fun score(v: Candidate): Int {
        if (!isKorean(v.locale)) return Int.MIN_VALUE
        if (v.notInstalled) return Int.MIN_VALUE
        var s = v.quality * 10
        if (v.network) s += 5_000
        val lower = v.name.lowercase()
        if ("network" in lower) s += 500
        if ("neural" in lower || "wavenet" in lower || "natural" in lower) s += 500
        // Samsung's engine names its voices SMT…; a named voice beats the unnamed default of the same quality.
        if (lower.startsWith("smt")) s += 100
        if ("#female" in lower || "#male" in lower) s += 50
        s -= v.latency.coerceIn(0, 1_000)
        return s
    }

    fun best(candidates: List<Candidate>): Candidate? =
        candidates.filter { isKorean(it.locale) && !it.notInstalled }.maxByOrNull { score(it) }

    /**
     * Sets [engine] to its best Korean voice with a neutral pace and pitch, and returns the chosen voice's name
     * ("" when the engine has no Korean voice or refused it). Called after the engine is ready and again after
     * every `language =` change, because setting a language can reset the voice to the engine's default.
     */
    fun applyBest(engine: TextToSpeech): String {
        val voices = runCatching { engine.voices }.getOrNull().orEmpty()
        if (voices.isEmpty()) return ""
        val byName = voices.associateBy { it.name }
        val candidates = voices.map { v ->
            Candidate(
                name = v.name,
                locale = runCatching { v.locale.toLanguageTag() }.getOrNull() ?: "",
                quality = runCatching { v.quality }.getOrDefault(0),
                network = runCatching { v.isNetworkConnectionRequired }.getOrDefault(false),
                notInstalled = runCatching { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in v.features }.getOrDefault(false),
                latency = runCatching { v.latency }.getOrDefault(0),
            )
        }
        val picked = best(candidates)?.let { byName[it.name] } ?: return ""
        runCatching {
            engine.setSpeechRate(SPEECH_RATE)
            engine.setPitch(PITCH)
        }
        val ok = runCatching { engine.setVoice(picked) }.getOrDefault(TextToSpeech.ERROR)
        return if (ok == TextToSpeech.SUCCESS) picked.name else ""
    }

    /** Neutral, natural pace and pitch: the synth's own tuning, said out loud as a person would. */
    const val SPEECH_RATE = 1.0f
    const val PITCH = 1.0f
}
