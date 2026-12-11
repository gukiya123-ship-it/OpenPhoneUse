package com.phoneuse.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.phoneuse.i18n.tr
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Supertonic 3, the on-device neural text-to-speech the call mode speaks with (sherpa-onnx's Android build).
 *
 * The model is far too large to ship inside the APK (about 145 MB of ONNX files), so it is downloaded once, into the
 * app's own files, the first time a call starts. Until every file is there — and whenever the download or the engine
 * fails — the phone's own [TextToSpeech] speaks instead, so a call is never silent. [SupertonicModel] holds the file
 * list and the addresses; [SupertonicVoices] is the one download (progress on [SupertonicVoices.model]);
 * [SupertonicSpeaker] turns text into sound.
 */
object SupertonicModel {
    /** The model's own name on Hugging Face; the folder it is cached in is the same. */
    const val NAME = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"

    /**
     * Where the files come from: sherpa-onnx's own copy of the Supertonic 3 release, one file each, so the download
     * can resume per file instead of starting a 130 MB archive over.
     */
    private const val HOST = "https://huggingface.co/csukuangfj2/$NAME/resolve/main/"

    /** One file of the model, with the exact size it must have to count as complete. */
    data class Part(val name: String, val bytes: Long) {
        val url: String get() = HOST + name
    }

    /**
     * Every file the engine reads, smallest first: the manifest and the voice load in a second, the neural nets after
     * them. The sizes are the release's own; a file of another size is downloaded again rather than trusted.
     */
    val PARTS: List<Part> = listOf(
        Part("tts.json", 8_253),
        Part("unicode_indexer.bin", 262_144),
        Part("voice.bin", 517_168),
        Part("duration_predictor.int8.onnx", 3_700_147),
        Part("vocoder.int8.onnx", 25_991_073),
        Part("text_encoder.int8.onnx", 36_416_150),
        Part("vector_estimator.int8.onnx", 78_400_833),
    )

    /** What the whole model weighs; the download's progress is measured against it. */
    val TOTAL_BYTES: Long = PARTS.sumOf { it.bytes }

    /**
     * The folder the model is cached in. It is made here as well as in [partFile], because a fresh install has no
     * `files/tts` at all and the first call writes into it before anything else has reason to.
     */
    fun folder(context: Context): File = File(context.filesDir, "tts/$NAME").also { it.mkdirs() }

    fun file(context: Context, name: String): File = partFile(folder(context), name)

    /**
     * Creates [dir] and hands back `[dir]/[name]`. A download that opened its stream in a folder nobody had made yet
     * failed with `ENOENT (No such file or directory)`, so every writer goes through here.
     */
    fun partFile(dir: File, name: String): File {
        dir.mkdirs()
        return File(dir, name)
    }

    /** True when every file is there at its exact size, i.e. the engine can be built. */
    fun complete(context: Context): Boolean = PARTS.all { file(context, it.name).length() == it.bytes }

    /** Bytes already on disk (a partial file counts up to its own length), for the progress line. */
    fun present(context: Context): Long =
        PARTS.sumOf { part -> file(context, part.name).length().coerceIn(0L, part.bytes) }

    /** The config that reads the cached files (an absolute path, so no asset manager is involved). */
    fun engineConfig(context: Context): OfflineTtsConfig {
        val dir = folder(context).absolutePath + "/"
        val supertonic = OfflineTtsSupertonicModelConfig(
            durationPredictor = dir + "duration_predictor.int8.onnx",
            textEncoder = dir + "text_encoder.int8.onnx",
            vectorEstimator = dir + "vector_estimator.int8.onnx",
            vocoder = dir + "vocoder.int8.onnx",
            ttsJson = dir + "tts.json",
            unicodeIndexer = dir + "unicode_indexer.bin",
            voiceStyle = dir + "voice.bin",
        )
        return OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                supertonic = supertonic,
                // Two threads: enough to speak a sentence in well under its own length on a phone, four left the
                // rest of the call (listening, the agent) short of cores.
                numThreads = 2,
                debug = false,
                provider = "cpu",
            ),
            // A reply is spoken sentence by sentence, so the first sound comes before the last sentence is made.
            maxNumSentences = 2,
            silenceScale = 0.2f,
        )
    }
}

/** Where the Supertonic model stands, for the call screen's one line. */
sealed interface VoiceModel {
    /** No model on the phone yet (the phone's own voice speaks meanwhile). */
    data object Missing : VoiceModel

    /** Being fetched; [done] of [total] bytes. */
    data class Downloading(val done: Long, val total: Long) : VoiceModel {
        val percent: Int get() = if (total <= 0) 0 else ((done * 100) / total).toInt().coerceIn(0, 100)
    }

    /** Every file is here; the engine can be built. */
    data object Ready : VoiceModel

    /** The download was refused or failed; the next call tries again. */
    data class Failed(val reason: String) : VoiceModel
}

/**
 * The model's one download in this process. [ensure] starts it (and does nothing when it is already running or done),
 * [model] is what the call screen shows, and [cancel] stops it — a partial file stays on disk, so the next call
 * resumes instead of starting the biggest file over.
 */
object SupertonicVoices {
    private const val TAG = "Supertonic"

    private val _model = MutableStateFlow<VoiceModel>(VoiceModel.Missing)
    val model: StateFlow<VoiceModel> = _model.asStateFlow()

    private val lock = Mutex()
    private var job: Job? = null

    /** Reads what is already on disk into [model], so a warm start shows Ready before any download. */
    fun sync(context: Context) {
        if (_model.value is VoiceModel.Downloading) return
        _model.value = when {
            SupertonicModel.complete(context) -> VoiceModel.Ready
            else -> VoiceModel.Missing
        }
    }

    /**
     * Downloads every missing file once, reporting the whole model's progress. A no-op while a download runs, and
     * when the model is complete. A failure is kept in [model] so the caller can say why the phone's voice speaks.
     */
    fun ensure(context: Context, http: OkHttpClient, scope: CoroutineScope): Job {
        val running = job
        if (running?.isActive == true) return running
        // A finished job — a completed download or one that failed — is not reused, so the call after a [Failed]
        // state starts the download again, resuming whatever reached the disk.
        val app = context.applicationContext
        val started = scope.launch(Dispatchers.IO) {
            lock.withLock {
                if (SupertonicModel.complete(app)) {
                    _model.value = VoiceModel.Ready
                    return@withLock
                }
                val client = http.newBuilder()
                    // The biggest file is 78 MB: the read timeout is per read, and no call-wide limit is wanted.
                    .callTimeout(0, TimeUnit.MILLISECONDS)
                    .readTimeout(60, TimeUnit.SECONDS)
                    .build()
                try {
                    var done = SupertonicModel.present(app)
                    _model.value = VoiceModel.Downloading(done, SupertonicModel.TOTAL_BYTES)
                    for (part in SupertonicModel.PARTS) {
                        currentCoroutineContext().ensureActive()
                        if (SupertonicModel.file(app, part.name).length() == part.bytes) continue
                        fetch(client, app, part) { partDone ->
                            _model.value = VoiceModel.Downloading(
                                done + partDone,
                                SupertonicModel.TOTAL_BYTES,
                            )
                        }
                        done += part.bytes
                        _model.value = VoiceModel.Downloading(done, SupertonicModel.TOTAL_BYTES)
                    }
                    if (SupertonicModel.complete(app)) {
                        _model.value = VoiceModel.Ready
                    } else {
                        _model.value = VoiceModel.Failed(tr("The files came back incomplete", "받은 파일이 온전하지 않아요"))
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "model download failed", e)
                    _model.value = VoiceModel.Failed((e.message ?: e.javaClass.simpleName).take(120))
                }
            }
        }
        job = started
        return started
    }

    /**
     * Tries the download again after a failure, for the call screen's tap on the reason line. A download already
     * running is returned as it is; a failed one has finished, so a fresh attempt starts at once.
     */
    fun retry(context: Context, http: OkHttpClient): Job {
        job?.takeIf { it.isActive }?.let { return it }
        job = null
        if (!SupertonicModel.complete(context.applicationContext)) {
            _model.value = VoiceModel.Missing
        }
        return ensure(context, http, retryScope)
    }

    /** A retry outlives the call screen that asked for it, so it does not run in a composition's scope. */
    private val retryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Stops the download in progress; what arrived stays on disk for the next call. */
    fun cancel() {
        job?.cancel()
        job = null
    }

    /**
     * One file, resuming a half-written one with a Range request. Bytes land in `<name>.part` and are renamed only
     * when the file has exactly the release's size, so a claim of completeness is never a guess.
     */
    private fun fetch(client: OkHttpClient, context: Context, part: SupertonicModel.Part, onProgress: (Long) -> Unit) {
        val target = SupertonicModel.file(context, part.name)
        // The folder the stream below is opened in, made before anything is written into it (a fresh install has none).
        target.parentFile?.mkdirs()
        if (target.length() == part.bytes) {
            onProgress(part.bytes)
            return
        }
        if (target.length() > part.bytes) target.delete()
        val partial = File(target.parentFile, part.name + ".part")
        var have = partial.length().takeIf { it in 0 until part.bytes } ?: 0L.also { partial.delete() }
        val request = Request.Builder()
            .url(part.url)
            .header("User-Agent", "PhoneUse-Android")
            .apply { if (have > 0) header("Range", "bytes=$have-") }
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for ${part.name}")
            // A server that ignores Range answers 200 with the whole file: start over rather than append to it.
            if (have > 0 && response.code != 206) {
                partial.delete()
                have = 0
            }
            val body = response.body ?: throw IOException("empty body for ${part.name}")
            var written = have
            // Appending keeps the bytes a previous call already fetched; a fresh file starts empty.
            java.io.FileOutputStream(partial, have > 0).use { out ->
                val sink = java.io.BufferedOutputStream(out, 1 shl 16)
                val buffer = ByteArray(1 shl 16)
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        sink.write(buffer, 0, read)
                        written += read
                        onProgress(written.coerceAtMost(part.bytes))
                        if (written > part.bytes) break
                    }
                }
                sink.flush()
            }
            if (written != part.bytes) throw IOException("${part.name}: $written of ${part.bytes} bytes")
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) throw IOException("could not keep ${part.name}")
            onProgress(part.bytes)
        }
    }
}

/**
 * Speaks with Supertonic 3 through sherpa-onnx: the reply is generated sentence by sentence and every finished piece
 * goes straight into an [AudioTrack], so the first words are heard while the rest is still being made. [stop] cuts
 * both the generation and the sound at once — the barge-in of the call mode leans on that.
 *
 * Building the engine loads about 145 MB of ONNX files and can take a few seconds, so it is done off the main thread,
 * once per call, and only after the model is on disk.
 */
class SupertonicSpeaker(private val context: Context) {
    private val engine = object {
        @Volatile var tts: OfflineTts? = null
        @Volatile var failed = false
    }
    private val playing = object {
        @Volatile var track: AudioTrack? = null
        val stop = AtomicBoolean(false)
    }

    /** True once the engine is built (the model is on disk and the native side accepted it). */
    val ready: Boolean get() = engine.tts != null

    /** Builds the engine from the cached files. Blocking; false when the files are missing or it could not start. */
    fun load(): Boolean {
        engine.tts?.let { return true }
        if (engine.failed) return false
        if (!SupertonicModel.complete(context)) return false
        return try {
            val config = SupertonicModel.engineConfig(context)
            val built = OfflineTts(assetManager = null, config = config)
            engine.tts = built
            true
        } catch (e: Throwable) {
            // A native refusal (an incompatible build, or too little memory) is final for this process.
            Log.w("Supertonic", "engine could not start", e)
            engine.failed = true
            false
        }
    }

    /**
     * Speaks [text] (plain, no Markdown) with the language code [language] ("ko"), returning once the sound has
     * finished or [stop] cut it. False when the engine is not ready — the caller then uses the phone's own voice.
     */
    fun speak(text: String, language: String = "ko"): Boolean {
        val tts = engine.tts ?: return false
        if (text.isBlank()) return false
        playing.stop.set(false)
        val rate = tts.sampleRate().takeIf { it > 0 } ?: 44_100
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(min, rate * 2)) // a quarter second in floats
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Throwable) {
            Log.w("Supertonic", "audio output could not open", e)
            return false
        }
        playing.track = track
        var written = 0L
        try {
            track.play()
            val config = GenerationConfig(
                silenceScale = 0.2f,
                speed = 1.0f,
                sid = 0,
                numSteps = 5,
                extra = mapOf("lang" to language),
            )
            tts.generateWithConfigAndCallback(text, config) { samples ->
                if (playing.stop.get()) {
                    1 // a non-zero return ends the generation where it stands
                } else {
                    val n = track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
                    if (n > 0) written += n
                    0
                }
            }
            // The writes queue faster than the sound plays: wait for the last frame, cut short by a stop.
            val limit = System.nanoTime() + (written * 1_000_000_000L / rate) + 2_000_000_000L
            while (!playing.stop.get() && track.playbackHeadPosition.toLong() < written && System.nanoTime() < limit) {
                Thread.sleep(20)
            }
            true
        } catch (e: Throwable) {
            Log.w("Supertonic", "speaking failed", e)
            return false
        } finally {
            playing.track = null
            runCatching { track.stop() }
            runCatching { track.release() }
        }
        return true
    }

    /** Cuts the sound and the generation in progress (the user started talking). */
    fun stop() {
        playing.stop.set(true)
        playing.track?.let { track ->
            runCatching { track.pause() }
            runCatching { track.flush() }
        }
    }

    fun release() {
        stop()
        runCatching { engine.tts?.free() }
        engine.tts = null
    }
}

/**
 * The phone's own [TextToSpeech], the call's fallback voice while the Supertonic model downloads or when it cannot
 * run. [speak] waits until the utterance has been read (or [stop] cut it), so the call knows when the reply is over.
 */
class SystemSpeaker(private val context: Context) {
    private var tts: TextToSpeech? = null
    private val ready = CompletableDeferred<Boolean>()
    private var done: CompletableDeferred<Unit>? = null
    private val stopped = AtomicBoolean(false)

    private fun engine(): TextToSpeech? {
        tts?.let { return it }
        val created = TextToSpeech(context.applicationContext) { status ->
            val ok = status == TextToSpeech.SUCCESS
            tts?.let { if (ok) it.language = Locale.KOREAN }
            ready.complete(ok)
        }
        created.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                done?.complete(Unit)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                done?.complete(Unit)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                done?.complete(Unit)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                done?.complete(Unit)
            }
        })
        tts = created
        return created
    }

    /** Reads [text]; false when the phone has no working voice. */
    suspend fun speak(text: String): Boolean {
        if (text.isBlank()) return false
        val engine = withContext(Dispatchers.Main) { engine() } ?: return false
        // A voice that never reports itself ready must not leave the call waiting on it.
        val ok = withTimeoutOrNull(6_000L) { ready.await() } ?: false
        if (!ok) return false
        stopped.set(false)
        val max = (TextToSpeech.getMaxSpeechInputLength() - 1).coerceAtLeast(1)
        val parts = text.chunked(max)
        val utterance = "phoneuse-call-${System.nanoTime()}"
        val finished = CompletableDeferred<Unit>()
        done = finished
        return withContext(Dispatchers.Main) {
            engine.language = Locale.KOREAN
            parts.forEachIndexed { index, part ->
                engine.speak(
                    part,
                    if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                    null,
                    if (index == parts.lastIndex) utterance else "$utterance-$index",
                )
            }
            true
        }.also {
            // Bounded by the length of the sentence: a voice that never calls back ends its turn anyway.
            withTimeoutOrNull(3_000L + text.length * 90L) { finished.await() }
            done = null
        }
    }

    fun stop() {
        stopped.set(true)
        runCatching { tts?.stop() }
        done?.complete(Unit)
    }

    fun release() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
    }
}

/**
 * The voice a call speaks with: Supertonic 3 when its model is on the phone and the engine could be built, the
 * phone's own text-to-speech otherwise. [prepare] builds the neural engine once (off the main thread); until then
 * [speak] uses the phone's voice, and a call that starts while the model downloads simply keeps that voice.
 */
class CallVoice(private val context: Context) {
    private val supertonic = SupertonicSpeaker(context)
    private val system = SystemSpeaker(context)

    /** Which voice the last sentence came out in, for the call screen's line. */
    @Volatile
    var engineLabel: String = ""
        private set

    /** Builds the neural engine if the model is here. Blocking (a few seconds); call off the main thread. */
    fun prepare() {
        if (supertonic.ready) return
        if (supertonic.load()) engineLabel = LABEL_SUPERTONIC
    }

    /** True while Supertonic is the voice (otherwise the phone's own TTS speaks). */
    val neural: Boolean get() = supertonic.ready

    /**
     * Speaks [text] and returns the label of the voice that read it, or null when nothing could. Blocking: the caller
     * runs it off the main thread and stops it with [stop] for a barge-in.
     */
    suspend fun speak(text: String, language: String = "ko"): String? {
        if (text.isBlank()) return null
        val module = language.substringBefore('-').lowercase(Locale.ROOT).ifEmpty { "ko" }
        if (supertonic.ready && withContext(Dispatchers.Default) { supertonic.speak(text, module) }) {
            engineLabel = LABEL_SUPERTONIC
            return LABEL_SUPERTONIC
        }
        if (system.speak(text)) {
            engineLabel = LABEL_SYSTEM
            return LABEL_SYSTEM
        }
        return null
    }

    fun stop() {
        supertonic.stop()
        system.stop()
    }

    fun release() {
        supertonic.release()
        system.release()
    }

    companion object {
        val LABEL_SUPERTONIC = "Supertonic 3"
        val LABEL_SYSTEM = tr("Phone voice", "휴대폰 기본 음성")
    }
}
