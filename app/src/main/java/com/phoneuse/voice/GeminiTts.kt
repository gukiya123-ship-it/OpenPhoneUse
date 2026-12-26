package com.phoneuse.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.phoneuse.i18n.tr
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Gemini 3.8 Flash TTS — the natural Korean voice (v0.0.95).
 *
 * The phone's own [android.speech.tts.TextToSpeech] and even the on-device Supertonic 3 are a step behind the
 * voices a modern speech model makes: the owner's complaint ("목소리가 다 너무 마음에 안들어") was about exactly
 * that synthesised sound. The Gemini API the app already keeps keys for (the same keys as Settings › 화면과 음성 ›
 * Gemini Live API 키, three of them rotating) also has a text-to-speech model: `gemini-3.8-flash-tts` speaks
 * Korean by itself, in 30 studio voices (Kore, Aoede, Puck, Charon …), and its `:streamGenerateContent` SSE
 * stream hands the reply back as raw 16-bit 24 kHz mono PCM, the first chunk in about 0.7 s — [GeminiSpeaker]
 * writes each chunk into one [AudioTrack] while the rest is still being generated.
 *
 * Everything in this object is pure (no Android calls) so the request body, the SSE frame decoding and the voice
 * list are checked by JVM unit tests; the Android playback lives in [GeminiSpeaker].
 */
object GeminiTts {
    const val TAG = "GeminiTts"

    /** The expressive Flash model (the natural voice), then the lighter one if the first refuses. */
    const val MODEL = "gemini-3.8-flash-tts"
    const val MODEL_LITE = "gemini-3.8-flash-lite-tts"
    val MODELS: List<String> = listOf(MODEL, MODEL_LITE)

    const val BASE = "https://generativelanguage.googleapis.com/v1beta/models/"

    /** The PCM the streaming API returns: 24 kHz, 16-bit little-endian, mono. */
    const val SAMPLE_RATE = 24_000
    const val BYTES_PER_FRAME = 2

    /** Kore: Google's own default voice, a firm, clear female voice — the cleanest Korean of the 30. */
    const val DEFAULT_VOICE = "Kore"

    val JSON = "application/json; charset=utf-8".toMediaType()

    data class Voice(val name: String, val korean: String, val english: String)

    /** A curated dozen of the 30 prebuilt Gemini TTS voices, the Korean-friendly ones first, women then men. */
    val all: List<Voice> = listOf(
        Voice("Kore", "단단하고 또렷한 여성", "Firm, clear female"),
        Voice("Aoede", "산뜻한 여성", "Breezy female"),
        Voice("Zephyr", "밝고 경쾌한 여성", "Bright female"),
        Voice("Leda", "젊고 또렷한 여성", "Youthful female"),
        Voice("Sulafat", "따뜻한 여성", "Warm female"),
        Voice("Vindemiatrix", "온화한 여성", "Gentle female"),
        Voice("Puck", "경쾌한 남성", "Upbeat male"),
        Voice("Charon", "차분한 설명조 남성", "Calm male"),
        Voice("Orus", "단단한 남성", "Firm male"),
        Voice("Fenrir", "힘찬 남성", "Excitable male"),
        Voice("Iapetus", "또렷한 남성", "Clear male"),
        Voice("Achird", "친근한 남성", "Friendly male"),
    )

    val names: Set<String> get() = all.map { it.name }.toSet()

    fun coerce(name: String?): String = name?.takeIf { it in names } ?: DEFAULT_VOICE

    /** "Kore · Firm, clear female" / "Kore · 단단하고 또렷한 여성" — the full line in the voice list. */
    fun label(name: String): String {
        val v = all.firstOrNull { it.name == name } ?: all.first()
        return tr("${v.name} · ${v.english}", "${v.name} · ${v.korean}")
    }

    /** The short value beside the setting: "Kore 여성" / "Kore". */
    fun shortLabel(name: String): String {
        val v = all.firstOrNull { it.name == name } ?: all.first()
        return tr(v.name, "${v.name} · ${v.korean}")
    }

    /** The streaming endpoint (SSE); the key rides in the `x-goog-api-key` header, never in the URL. */
    fun streamUrl(model: String = MODEL): String = BASE + model + ":streamGenerateContent?alt=sse"

    /**
     * The generateContent body: the text to read verbatim, audio as the answer modality, and the prebuilt voice.
     * Plain text only — the model detects Korean by itself and a style note in the prompt would be read aloud.
     */
    fun requestBody(text: String, voice: String): String = buildJsonObject {
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") { addJsonObject { put("text", text) } }
            }
        }
        putJsonObject("generationConfig") {
            putJsonArray("responseModalities") { add("AUDIO") }
            putJsonObject("speechConfig") {
                putJsonObject("voiceConfig") {
                    putJsonObject("prebuiltVoiceConfig") { put("voiceName", coerce(voice)) }
                }
            }
        }
    }.toString()

    /**
     * The PCM bytes in one SSE `data:` event (base64 `inlineData`), or null when the event carries no audio (a
     * usage-only frame, an error frame). Decoded with the JDK's Base64 so a JVM test reads a real-shaped frame.
     */
    fun audioFromEvent(event: String): ByteArray? = runCatching {
        val root = Json.parseToJsonElement(event) as? JsonObject ?: return@runCatching null
        val candidates = root["candidates"]?.jsonArray ?: return@runCatching null
        for (candidate in candidates) {
            val parts = candidate.jsonObject["content"]?.jsonObject?.get("parts")?.jsonArray ?: continue
            for (part in parts) {
                val inline = part.jsonObject["inlineData"]?.jsonObject ?: continue
                val data = inline["data"]?.jsonPrimitive?.contentOrNull ?: continue
                if (data.isEmpty()) continue
                val decoded = Base64.getDecoder().decode(data)
                if (decoded.isNotEmpty()) return@runCatching decoded
            }
        }
        null
    }.getOrNull()

    /** True when the error text is a quota / rate refusal worth trying the next key for. */
    fun retryable(code: Int): Boolean = code == 429 || code == 403 || code == 500 || code == 503
}

/**
 * Plays the Gemini TTS voice through one [AudioTrack]: every SSE chunk is written the moment it arrives, so the
 * first words are heard about a second after the request instead of after the whole sentence is synthesised.
 *
 * One track is kept for the speaker's life, the same way [SupertonicSpeaker] does it for a call: the sentences of
 * a reply are written straight behind each other, so there is no gap while the next request is in flight. [stop]
 * cancels the request and flushes the sound at once (barge-in); [drain] waits for what was already written to be
 * heard, so the call starts listening only after its own last word.
 */
class GeminiSpeaker(
    context: Context,
    /** [AudioAttributes.USAGE_MEDIA] for reading replies aloud and the preview; voice communication on a call. */
    private val usage: Int = AudioAttributes.USAGE_MEDIA,
) {
    private val context: Context = context.applicationContext
    private val stopped = AtomicBoolean(false)

    @Volatile
    private var call: Call? = null

    @Volatile
    private var track: AudioTrack? = null

    /** Frames handed to the track since it was opened or last flushed (the head counts them back as they play). */
    @Volatile
    private var framesWritten = 0L

    /** True while the track is playing what was written. */
    val playing: Boolean get() = track?.playState == AudioTrack.PLAYSTATE_PLAYING

    /** Cuts the request in flight and the sound at once, so the next sentence starts from a clean track. */
    fun stop() {
        stopped.set(true)
        call?.cancel()
        track?.let { t ->
            runCatching { t.pause() }
            runCatching { t.flush() }
        }
        framesWritten = 0
    }

    fun release() {
        stop()
        track?.let { t ->
            runCatching { t.stop() }
            runCatching { t.release() }
        }
        track = null
    }

    /**
     * Speaks [text] in [voice] with the first Gemini [keys] that answers (a key out of quota falls through to the
     * next). Returns null when the whole text was spoken — written into the track, and played out when
     * [flushAtEnd] — or a short reason why it could not be, so the caller can speak with its next voice
     * (Supertonic, then the phone's own TTS). [onSound] is called once, when the first audio arrives.
     */
    suspend fun speak(
        text: String,
        voice: String,
        keys: List<String>,
        http: OkHttpClient,
        flushAtEnd: Boolean = true,
        onSound: () -> Unit = {},
    ): String? = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext null
        val usable = keys.map { it.trim() }.filter { it.isNotEmpty() }
        if (usable.isEmpty()) return@withContext "Gemini 키 없음"
        val body = GeminiTts.requestBody(text, voice)
        val client = http.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .build()
        var last = "응답 없음"
        for (key in usable) {
            stopped.set(false)
            val t = output() ?: return@withContext "오디오 출력을 열 수 없어요"
            if (t.playState != AudioTrack.PLAYSTATE_PLAYING) runCatching { t.play() }
            val request = Request.Builder()
                .url(GeminiTts.streamUrl())
                .header("x-goog-api-key", key)
                .post(body.toRequestBody(GeminiTts.JSON))
                .build()
            val c = client.newCall(request)
            call = c
            var wrote = 0L
            var notified = false
            var carry = 0
            var hasCarry = false
            try {
                c.execute().use { response ->
                    if (!response.isSuccessful) {
                        last = "HTTP ${response.code}"
                        if (!GeminiTts.retryable(response.code)) return@withContext last
                    } else {
                        val source = response.body?.source()
                        if (source == null) {
                            last = "빈 응답"
                        } else {
                            while (!stopped.get()) {
                                val line = source.readUtf8Line() ?: break
                                if (!line.startsWith("data:")) continue
                                val pcm = GeminiTts.audioFromEvent(line.removePrefix("data:").trim()) ?: continue
                                if (pcm.isEmpty()) continue
                                var index = 0
                                if (hasCarry) {
                                    // A chunk that ended on an odd byte left half a 16-bit sample behind.
                                    val pair = byteArrayOf(carry.toByte(), pcm[0])
                                    index = 1
                                    hasCarry = false
                                    wrote += write(t, pair, 0, pair.size)
                                }
                                val usableEnd = index + (pcm.size - index) / 2 * 2
                                if (usableEnd > index) wrote += write(t, pcm, index, usableEnd - index)
                                if (usableEnd < pcm.size) {
                                    carry = pcm[pcm.size - 1].toInt() and 0xFF
                                    hasCarry = true
                                }
                                if (wrote > 0 && !notified) {
                                    notified = true
                                    onSound()
                                }
                                if (stopped.get()) break
                            }
                            if (stopped.get()) return@withContext "중지됨"
                            if (wrote > 0) {
                                if (flushAtEnd) drain()
                                return@withContext null
                            }
                            last = "소리가 비어 있어요"
                        }
                    }
                }
            } catch (e: Throwable) {
                if (stopped.get()) return@withContext "중지됨"
                last = (e.message ?: e.javaClass.simpleName).take(60)
            } finally {
                call = null
            }
        }
        last
    }

    /** Writes [len] bytes of 16-bit mono PCM; returns the bytes the track took (counted in frames). */
    private fun write(t: AudioTrack, buf: ByteArray, offset: Int, len: Int): Long {
        if (len <= 0) return 0
        val n = t.write(buf, offset, len, AudioTrack.WRITE_BLOCKING)
        if (n > 0) framesWritten += n / GeminiTts.BYTES_PER_FRAME
        return if (n > 0) n.toLong() else 0
    }

    /**
     * Waits for the sound already handed to the track to play out — at most the buffer it sits in plus a short
     * margin — so the call starts listening again only after its own last word (the same rule Supertonic's
     * speaker follows).
     */
    fun drain() {
        val t = track ?: return
        val buffered = t.bufferSizeInFrames.takeIf { it > 0 }?.toLong()?.times(1_000)?.div(GeminiTts.SAMPLE_RATE) ?: 250L
        val limit = System.nanoTime() + (buffered + DRAIN_MARGIN_MS) * 1_000_000L
        while (!stopped.get() && System.nanoTime() < limit) {
            if (t.playbackHeadPosition.toLong() >= framesWritten) return
            Thread.sleep(5)
        }
    }

    /** The session's track: opened on first use, kept for every sentence, and reopened if the system took it away. */
    private fun output(): AudioTrack? {
        track?.let { existing ->
            if (existing.state == AudioTrack.STATE_INITIALIZED) return existing
            runCatching { existing.release() }
            track = null
        }
        val min = AudioTrack.getMinBufferSize(
            GeminiTts.SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val t = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(usage)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(GeminiTts.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                // One second of 16-bit mono: the SSE chunks arrive in bursts and the write blocks when it is full.
                .setBufferSizeInBytes(maxOf(min, GeminiTts.SAMPLE_RATE * GeminiTts.BYTES_PER_FRAME))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Throwable) {
            Log.w(GeminiTts.TAG, "audio output could not open", e)
            return null
        }
        framesWritten = 0
        track = t
        return t
    }

    private companion object {
        const val DRAIN_MARGIN_MS = 250L
    }
}
