package com.phoneuse.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.util.Log
import java.io.ByteArrayOutputStream

/**
 * The call's microphone: one [AudioRecord] held open for the whole call, so nothing has to be restarted between
 * sentences and the user's voice is heard while the assistant is speaking (that is what barge-in needs).
 *
 * Frames are 20 ms; [CallVad] decides where a sentence begins and ends, and each finished sentence is handed over as
 * a 16 kHz mono WAV. While [playing] is true the echo canceller keeps the assistant's own voice out of the take where
 * the device supports it, and [CallVad] asks for a louder, longer stretch before it calls the user's voice.
 *
 * The source is `VOICE_RECOGNITION` where the phone offers it: it is the route meant for speech recognition, built
 * for a steady level rather than for a call's uplink, so Samsung's noise gate and AGC do not push ordinary speech
 * under the gate's threshold (`VOICE_COMMUNICATION` did exactly that and the call heard nothing). Where that source
 * cannot be opened the call falls back to `VOICE_COMMUNICATION`, then the bare microphone. The take is lifted by
 * [CallGain] so a quiet sentence still reaches the recogniser at a level it works well with; no noise suppressor is
 * switched on, because on this route it is one more thing that eats the first syllable. Before it is uploaded the take
 * loses the dead air in front of and behind the words ([CallTrim]), so less of the call's silence is sent to be
 * decoded.
 *
 * Runs on its own thread; [stop] ends it and releases the microphone and the call's audio route.
 */
class CallEar(
    private val context: Context,
    private val onLevel: (Float) -> Unit = {},
    private val onSpeechStart: () -> Unit = {},
    private val onBargeIn: () -> Unit = {},
    private val onUtterance: (ByteArray) -> Unit,
    private val sampleRate: Int = SttAudio.SAMPLE_RATE,
) {
    private val vad = CallVad(frameMs = 1_000L * SttAudio.FRAME / sampleRate)

    @Volatile
    var playing: Boolean = false

    @Volatile
    private var running = false

    private var thread: Thread? = null
    private var record: AudioRecord? = null
    private var canceler: AcousticEchoCanceler? = null
    private var audio: AudioManager? = null
    private var previousMode = AudioManager.MODE_NORMAL
    private var previousSpeaker = false

    /** The source the microphone was opened with, for the log when a sentence is not heard. */
    @Volatile
    var sourceName: String = ""
        private set

    /** True while the microphone is held open. */
    val open: Boolean get() = record != null

    /** Opens the microphone and the call's audio route. False when another app holds the mic or it cannot open. */
    @SuppressLint("MissingPermission") // the caller has already been granted RECORD_AUDIO (CallSession checks)
    fun start(): Boolean {
        if (running) return true
        val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val rec = openSource(min) ?: return false
        record = rec
        // The call's own route: speakerphone, and the platform's echo canceller on this recording session where the
        // device offers one, so the assistant's voice does not come back as the user's.
        audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        audio?.let { manager ->
            previousMode = manager.mode
            @Suppress("DEPRECATION")
            val speaker = manager.isSpeakerphoneOn
            previousSpeaker = speaker
            runCatching { manager.mode = AudioManager.MODE_IN_COMMUNICATION }
            runCatching { manager.isSpeakerphoneOn = true }
        }
        canceler = runCatching {
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } else null
        }.getOrNull()
        vad.reset()
        running = true
        val worker = Thread({ loop(rec) }, "PhoneUseCallEar").apply { isDaemon = true }
        thread = worker
        worker.start()
        return true
    }

    /**
     * Opens the microphone with the first source of [sources] the phone accepts, and keeps its name in [sourceName].
     * A source that cannot be opened is released and the call moves on to the next instead of hearing nothing.
     */
    @SuppressLint("MissingPermission") // the caller has already been granted RECORD_AUDIO (CallSession checks)
    private fun openSource(min: Int): AudioRecord? {
        for ((source, name) in SOURCES) {
            val rec = try {
                AudioRecord(
                    source,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(min, SttAudio.FRAME * 8),
                )
            } catch (e: Exception) {
                Log.w(TAG, "microphone could not open with $name", e)
                null
            }
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                sourceName = name
                return rec
            }
            rec?.let { runCatching { it.release() } }
        }
        Log.w(TAG, "no microphone source could be opened")
        return null
    }

    private fun loop(rec: AudioRecord) {
        val frame = ShortArray(SttAudio.FRAME)
        val spectrum = VoiceSpectrum(sampleRate)
        val pcm = java.nio.ByteBuffer.allocate(frame.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val take = ByteArrayOutputStream(sampleRate * 2)
        // The 200 ms before the gate opens: a sentence usually starts with a softer sound than its middle.
        val preRoll = ArrayDeque<ShortArray>()
        // True between SPEECH_START and UTTERANCE_END: every frame in between belongs to the take.
        var inTake = false
        // The take's lift (see [CallGain]); the gate above always reads the raw level.
        var gain = 1.0
        var logged = 0
        runCatching { rec.startRecording() }
        try {
            while (running) {
                val read = rec.read(frame, 0, frame.size)
                if (read < 0) break
                if (read == 0) continue
                pcm.clear()
                pcm.asShortBuffer().put(frame,0,read)
                spectrum.feed(pcm.array(),read * 2)?.let { com.phoneuse.overlay.LiveMeter.submit(it) }
                val levelRms = SttAudio.rms(frame, read)
                onLevel(SttAudio.level(levelRms))
                // The first frames of a call say whether this phone hands back a level worth gating on at all.
                if (logged < LEVEL_LOG_FRAMES) {
                    Log.i(TAG, "$sourceName rms=${levelRms.toInt()}")
                    logged++
                }
                if (!playing) gain = CallGain.next(gain, CallGain.target(levelRms))
                val copy = frame.copyOf(read)
                preRoll.addLast(copy)
                if (preRoll.size > PRE_ROLL_FRAMES) preRoll.removeFirst()
                when (vad.frame(levelRms, playing)) {
                    CallVad.Event.NONE -> if (inTake) writePcm(take, copy, gain)
                    CallVad.Event.SPEECH_START -> {
                        inTake = true
                        take.reset()
                        for (kept in preRoll) writePcm(take, kept, gain)
                        onSpeechStart()
                    }
                    CallVad.Event.BARGE_IN -> {
                        // The user spoke over the assistant: the reply stops now, and this sentence is the next take.
                        inTake = true
                        take.reset()
                        for (kept in preRoll) writePcm(take, kept, gain)
                        onBargeIn()
                        onSpeechStart()
                    }
                    CallVad.Event.UTTERANCE_END -> {
                        if (inTake) writePcm(take, copy, gain)
                        inTake = false
                        val pcm = take.toByteArray()
                        take.reset()
                        // A very short blip that still counted (the tail of a cough): not worth a request.
                        if (vad.heard && pcm.size >= sampleRate / 8) {
                            // The dead air in front of and behind the words is not uploaded: the file is smaller and
                            // the recogniser answers sooner (see [CallTrim]).
                            onUtterance(SttAudio.wav(CallTrim.pcm(pcm, sampleRate), sampleRate))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "call microphone stopped", e)
        } finally {
            runCatching { rec.stop() }
            runCatching { rec.release() }
            record = null
        }
    }

    /** Writes [samples] as 16-bit little-endian PCM, lifted by [gain] and clipped where it would wrap. */
    private fun writePcm(out: ByteArrayOutputStream, samples: ShortArray, gain: Double = 1.0) {
        for (v in samples) {
            val value = if (gain == 1.0) v.toInt() else (v * gain).toInt().coerceIn(-32_768, 32_767)
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
        }
    }

    /** Closes the microphone and puts the audio route back the way it was. */
    /**
     * Routes the call's sound: the speaker (the default, so the answer is heard without holding the phone to an ear),
     * or the earpiece. Applied to the call's own audio manager, which [stop] puts back as it was.
     */
    fun setSpeaker(on: Boolean) {
        audio?.let { manager -> runCatching { manager.isSpeakerphoneOn = on } }
    }

    fun stop() {
        running = false
        thread?.let { worker ->
            thread = null
            runCatching { worker.join(600) }
        }
        runCatching { canceler?.enabled = false }
        runCatching { canceler?.release() }
        canceler = null
        record?.let { rec ->
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        record = null
        audio?.let { manager ->
            runCatching { manager.mode = previousMode }
            runCatching { manager.isSpeakerphoneOn = previousSpeaker }
        }
        audio = null
        vad.reset()
    }

    private companion object {
        const val TAG = "CallEar"
        const val PRE_ROLL_FRAMES = 10 // 200 ms at 20 ms a frame
        const val LEVEL_LOG_FRAMES = 5

        /**
         * The sources tried in order: speech recognition's own route first (a steady level, no call-uplink gating),
         * then the call route (the echo canceller works best with it), then whatever microphone there is.
         */
        val SOURCES = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION",
            MediaRecorder.AudioSource.VOICE_COMMUNICATION to "VOICE_COMMUNICATION",
            MediaRecorder.AudioSource.MIC to "MIC",
        )
    }
}
