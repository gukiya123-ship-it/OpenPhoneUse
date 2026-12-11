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

    /** True while the microphone is held open. */
    val open: Boolean get() = record != null

    /** Opens the microphone and the call's audio route. False when another app holds the mic or it cannot open. */
    @SuppressLint("MissingPermission") // the caller has already been granted RECORD_AUDIO (CallSession checks)
    fun start(): Boolean {
        if (running) return true
        val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(min, SttAudio.FRAME * 8),
            )
        } catch (e: Exception) {
            Log.w(TAG, "microphone could not open", e)
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            return false
        }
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

    private fun loop(rec: AudioRecord) {
        val frame = ShortArray(SttAudio.FRAME)
        val take = ByteArrayOutputStream(sampleRate * 2)
        // The 200 ms before the gate opens: a sentence usually starts with a softer sound than its middle.
        val preRoll = ArrayDeque<ShortArray>()
        // True between SPEECH_START and UTTERANCE_END: every frame in between belongs to the take.
        var inTake = false
        runCatching { rec.startRecording() }
        try {
            while (running) {
                val read = rec.read(frame, 0, frame.size)
                if (read < 0) break
                if (read == 0) continue
                val levelRms = SttAudio.rms(frame, read)
                onLevel(SttAudio.level(levelRms))
                val copy = frame.copyOf(read)
                preRoll.addLast(copy)
                if (preRoll.size > PRE_ROLL_FRAMES) preRoll.removeFirst()
                when (vad.frame(levelRms, playing)) {
                    CallVad.Event.NONE -> if (inTake) writePcm(take, copy)
                    CallVad.Event.SPEECH_START -> {
                        inTake = true
                        take.reset()
                        for (kept in preRoll) writePcm(take, kept)
                        onSpeechStart()
                    }
                    CallVad.Event.BARGE_IN -> {
                        // The user spoke over the assistant: the reply stops now, and this sentence is the next take.
                        inTake = true
                        take.reset()
                        for (kept in preRoll) writePcm(take, kept)
                        onBargeIn()
                        onSpeechStart()
                    }
                    CallVad.Event.UTTERANCE_END -> {
                        if (inTake) writePcm(take, copy)
                        inTake = false
                        val pcm = take.toByteArray()
                        take.reset()
                        // A very short blip that still counted (the tail of a cough): not worth a request.
                        if (vad.heard && pcm.size >= sampleRate / 8) onUtterance(SttAudio.wav(pcm, sampleRate))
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

    private fun writePcm(out: ByteArrayOutputStream, samples: ShortArray) {
        for (v in samples) {
            val value = v.toInt()
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
        }
    }

    /** Closes the microphone and puts the audio route back the way it was. */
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
    }
}
