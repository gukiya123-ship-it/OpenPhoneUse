package com.phoneuse.voice

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * CheaperInference speech-to-text, the parts that hold no Android: which model, what to send, how the answer reads
 * and how a recording becomes a WAV file. [VoiceRecognizer] sends the microphone through [CheaperSttClient] when
 * Settings › AI speech recognition is on and a key is saved, and falls back to Android's recognizer otherwise.
 *
 * Android's own recognizer is quick but hears Korean names and app names badly ("당근마켓" as "당근 마켓",
 * "eClass" as "이클래스"). The server models hear them better, and it is the same key the model already uses.
 */
data class SttConfig(
    /** Settings › AI speech recognition. Off: the phone's own recognizer, as before. */
    val enabled: Boolean = true,
    val model: String = SttModels.DEFAULT,
    /** The OpenAI-compatible server the key belongs to, ending with a slash (see CompatibleEndpoints). */
    val baseUrl: String = SttModels.DEFAULT_BASE,
    val key: String = "",
) {
    /** True when a take can go to the server: the setting is on and a key is saved. */
    val usable: Boolean get() = enabled && key.isNotBlank()
}

object SttModels {
    /** A server that carries the same key the chat model uses. */
    const val DEFAULT_BASE = "https://api.cheaperinference.com/v1/"

    /**
     * The model a fresh install and a retired choice land on: `transcribe-2-pro`, the one the user switched to by
     * name. `gpt-4o-transcribe` stays offered beside it for a take that needs a model strong on proper nouns.
     */
    const val DEFAULT = "transcribe-2-pro"

    val ALL = listOf(
        "transcribe-2-pro",
        "gpt-4o-transcribe",
        "gemini-3.5-transcribe",
        "grok-stt",
        "mai-transcribe-2",
        "whisper-1",
    )

    /**
     * Ids a previous build could have saved and this one no longer offers. `whisper-large-v3-turbo` still answers
     * 200 on the endpoint here, but on the phone a take through it came back empty, so a stored choice of it is
     * read as [DEFAULT] instead of leaving the user on a model that does not transcribe.
     */
    val RETIRED = mapOf("whisper-large-v3-turbo" to DEFAULT)

    /**
     * [id] when it still means something, else [DEFAULT]: a retired id is replaced, and an id from a newer build
     * that this one does not know is kept, so the server decides instead of the app.
     */
    fun of(id: String?): String {
        val stored = id?.trim()?.takeIf { it.isNotEmpty() } ?: return DEFAULT
        return RETIRED[stored] ?: stored
    }

    /** What Settings shows for a model id; the default carries the (기본) mark, whichever model it is. */
    fun label(id: String): String = when (id) {
        "gpt-4o-transcribe" -> "GPT-4o Transcribe · 고유명사에 강함"
        "transcribe-2-pro" -> "Transcribe 2 Pro · Cheaper Inference 무료 음성 인식 (기본)"
        "whisper-large-v3-turbo" -> "Whisper Large v3 Turbo · 기기에서 인식이 비어 버려 더 이상 쓰지 않아요"
        "grok-stt" -> "Grok STT"
        "mai-transcribe-2" -> "MAI Transcribe 2"
        "gemini-3.5-transcribe" -> "Gemini 3.5 Transcribe"
        "whisper-1" -> "Whisper 1 · 예전 모델"
        else -> id
    }

    /**
     * The model's own name, for a row that shows the current choice beside its setting: one line, no description. The
     * long [label] beside the setting folded into two or three lines and pushed the row out of shape.
     */
    fun shortLabel(id: String): String = when (id) {
        "gpt-4o-transcribe" -> "GPT-4o Transcribe"
        "transcribe-2-pro" -> "Transcribe 2 Pro"
        "whisper-large-v3-turbo" -> "Whisper Large v3 Turbo"
        "grok-stt" -> "Grok STT"
        "mai-transcribe-2" -> "MAI Transcribe 2"
        "gemini-3.5-transcribe" -> "Gemini 3.5 Transcribe"
        "whisper-1" -> "Whisper 1"
        else -> id
    }
}

/**
 * The hint sent beside the audio so names and slurred words come back right. Whisper-style servers treat `prompt`
 * as the words just before the recording, so a list of the apps, places and services the user says keeps their
 * spelling and pulls a mumbled word towards the name it resembles. Sent only for Korean dictation, and dropped
 * for a server that refuses the field (see [CheaperSttClient]).
 */
object SttPrompt {
    /** The names this user says most: the app itself, the apps it operates, school and the model server. */
    const val KOREAN =
        "폰유즈, 오픈폰, 카카오톡, 당근마켓, 쿠팡, 네이버, 유튜브, 인스타그램, 배달의민족, 중앙대, 흑석동, eClass, 스터디룸, " +
            "토스, 치퍼 인퍼런스, 삼성 패스, 네이버 지도, 카카오맵, 무신사, 올리브영, 스타벅스, GS25, CU, 이마트, 다이소"

    /** The prompt for [languageTag], or null when the dictation is not Korean. */
    fun forLanguage(languageTag: String): String? =
        if (languageTag.lowercase().startsWith("ko")) KOREAN else null
}

/** Where the transcription request goes and what it carries, as the multipart fields it is built from. */
object SttRequest {
    /** The provider's own language code: "ko-KR" is sent as "ko", which these servers expect. */
    fun language(languageTag: String): String =
        languageTag.trim().takeIf { it.isNotEmpty() }?.substringBefore('-')?.lowercase() ?: "ko"

    /** `https://host/v1/` + `audio/transcriptions`, whatever form the base URL was saved in. */
    fun url(baseUrl: String): String {
        var base = baseUrl.trim()
        if (base.isEmpty()) base = SttModels.DEFAULT_BASE
        if (!base.startsWith("http://") && !base.startsWith("https://")) base = "https://$base"
        base = base.trimEnd('/')
        // A base that already is the endpoint (pasted from the provider's docs) is used as it is.
        if (base.endsWith("/audio/transcriptions")) return base
        return "$base/audio/transcriptions"
    }

    fun fileName(language: String): String = "phoneuse-$language.wav"

    /**
     * The form fields of one request, in order. `response_format=json` asks for `{"text": …}` rather than a
     * verbose object; `temperature=0` keeps a repeated take stable.
     */
    fun fields(model: String, language: String, prompt: String?): List<Pair<String, String>> = buildList {
        add("model" to model)
        add("language" to language)
        add("response_format" to "json")
        add("temperature" to "0")
        if (!prompt.isNullOrBlank()) add("prompt" to prompt)
    }
}

/** Reading the server's answer: `{"text": "…"}` (and the shapes other servers use). */
object SttResponse {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The transcribed words, trimmed; null when the answer holds none. */
    fun textOf(body: String): String? {
        val raw = body.trim()
        if (raw.isEmpty()) return null
        val parsed = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return null
        val obj = parsed as? JsonObject ?: return null
        for (key in listOf("text", "transcription", "transcript", "result")) {
            val value = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (!value.isNullOrBlank()) return value.trim()
        }
        return null
    }
}

/** One take of the microphone turned into a 16-bit PCM WAV file, and its loudness for the mic UI. */
object SttAudio {
    const val SAMPLE_RATE = 16_000
    const val CHANNELS = 1
    const val BITS = 16

    /** One read from the microphone, in samples (20 ms at 16 kHz). */
    const val FRAME = 320

    /** A 44-byte RIFF/WAVE header in front of [pcm] (little-endian), as the transcription endpoint expects. */
    fun wav(pcm: ByteArray, sampleRate: Int = SAMPLE_RATE, channels: Int = CHANNELS, bits: Int = BITS): ByteArray {
        val out = ByteBuffer.allocate(pcm.size + 44).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray(Charsets.US_ASCII))
        out.putInt(36 + pcm.size)
        out.put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        out.putInt(16)
        out.putShort(1) // PCM
        out.putShort(channels.toShort())
        out.putInt(sampleRate)
        out.putInt(sampleRate * channels * bits / 8)
        out.putShort((channels * bits / 8).toShort())
        out.putShort(bits.toShort())
        out.put("data".toByteArray(Charsets.US_ASCII))
        out.putInt(pcm.size)
        out.put(pcm)
        return out.array()
    }

    /** Encode only samples returned by AudioRecord, including short reads. */
    internal fun encodeFrame(frame: ShortArray, count: Int, buffer: ByteArray): Int {
        for (i in 0 until count) {
            val sample = frame[i].toInt()
            buffer[i * 2] = sample.toByte()
            buffer[i * 2 + 1] = (sample shr 8).toByte()
        }
        return count * 2
    }

    /** The mic UI's 0..1 from a frame's amplitude average: about -50 dBFS is silence, -10 dBFS is a loud voice. */
    fun level(rms: Double): Float {
        if (rms <= 0.0) return 0f
        val db = 20.0 * kotlin.math.log10(rms / 32_768.0)
        return ((db + 50.0) / 40.0).coerceIn(0.0, 1.0).toFloat()
    }

    /** The amplitude average of [count] samples of [buffer]. */
    fun rms(buffer: ShortArray, count: Int): Double {
        if (count <= 0) return 0.0
        var sum = 0.0
        for (i in 0 until count) {
            val v = buffer[i].toDouble()
            sum += v * v
        }
        return kotlin.math.sqrt(sum / count)
    }
}

/**
 * When a take ends: the user stopped, the speaker went quiet after talking, nothing was said, or the recording
 * reached its length. Frames are 20 ms; a pause of [END_SILENCE_MS] after speech means the sentence is over, so
 * the audio can go to the server without waiting for the user's finger.
 */
class SilenceGate(
    private val sampleRate: Int = SttAudio.SAMPLE_RATE,
    /** Amplitude average that counts as speech (about -40 dBFS). */
    private val speechRms: Double = 330.0,
    private val endSilenceMs: Long = 1_200,
    private val noSpeechMs: Long = 8_000,
    private val maxMs: Long = 60_000,
    /** A pause shorter than this much speech is not worth a request. */
    private val minSpeechMs: Long = 240,
) {
    enum class Decision { KEEP, END_SILENCE, NO_SPEECH, CAP }

    private var elapsed = 0L
    private var quiet = 0L
    private var speech = 0L

    /** True when this take has words worth sending. */
    val heard: Boolean get() = speech >= minSpeechMs

    fun reset() {
        elapsed = 0
        quiet = 0
        speech = 0
    }

    /** One frame of [frameMs] at amplitude average [rms]. */
    fun frame(rms: Double, frameMs: Long = 1_000L * SttAudio.FRAME / sampleRate): Decision {
        elapsed += frameMs
        if (rms >= speechRms) {
            speech += frameMs
            quiet = 0
        } else {
            quiet += frameMs
        }
        return when {
            elapsed >= maxMs -> Decision.CAP
            quiet >= endSilenceMs && speech >= minSpeechMs -> Decision.END_SILENCE
            quiet >= noSpeechMs && speech < minSpeechMs -> Decision.NO_SPEECH
            else -> Decision.KEEP
        }
    }
}
