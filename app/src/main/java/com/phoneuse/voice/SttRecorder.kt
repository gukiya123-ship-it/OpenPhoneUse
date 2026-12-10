package com.phoneuse.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * One take of the microphone for the server-side recognizer: 16 kHz mono PCM read straight from [AudioRecord],
 * turned into a WAV file when the take ends. It ends on the user's stop, on a pause after speech (see
 * [SilenceGate]), when nothing was said, or at the length cap; the caller transcribes what comes back.
 *
 * The reader runs on the IO dispatcher and reports each frame's loudness for the mic UI. Nothing here needs the
 * main thread, so the dock's panel keeps drawing and the agent stays blocked while the user talks.
 */
class SttRecorder(
    private val sampleRate: Int = SttAudio.SAMPLE_RATE,
    private val gate: SilenceGate = SilenceGate(sampleRate),
) {
    enum class End { STOPPED, SILENCE, NO_SPEECH, CAP }

    sealed interface Take {
        /** [wav] is ready to send; [heard] false when the take held no speech worth a request. */
        data class Recorded(val wav: ByteArray, val heard: Boolean, val end: End) : Take

        /** The microphone could not be opened (another app holds it, or the permission is missing). */
        data object NoMic : Take
    }

    @Volatile
    private var record: AudioRecord? = null

    @Volatile
    private var stopRequested = false

    /** Finishes the take in progress now (the user tapped stop or the panel closed). */
    fun stop() {
        stopRequested = true
    }

    /**
     * Clears a stop left over from the last take. Called on the way into a new take, never inside one, so a stop
     * that lands between the two still ends the take at once.
     */
    fun arm() {
        stopRequested = false
    }

    /** True while a take is open, so a closed panel can still stop it. */
    val recording: Boolean get() = record != null

    @SuppressLint("MissingPermission") // the caller asks for RECORD_AUDIO before opening the mic
    suspend fun take(onLevel: (Float) -> Unit): Take = withContext(Dispatchers.IO) {
        gate.reset()
        val minBytes = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBytes <= 0) return@withContext Take.NoMic
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBytes, SttAudio.FRAME * 4),
            )
        } catch (e: Exception) {
            return@withContext Take.NoMic
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            return@withContext Take.NoMic
        }
        record = rec
        val pcm = ByteArrayOutputStream(sampleRate * 2)
        val frame = ShortArray(SttAudio.FRAME)
        var end = End.CAP
        try {
            rec.startRecording()
            while (currentCoroutineContext().isActive && !stopRequested) {
                val read = rec.read(frame, 0, frame.size)
                if (read <= 0) {
                    // A negative read is a real failure; zero is a moment of nothing yet.
                    if (read < 0) break
                    continue
                }
                for (i in 0 until read) {
                    val v = frame[i].toInt()
                    pcm.write(v and 0xFF)
                    pcm.write((v shr 8) and 0xFF)
                }
                val level = SttAudio.level(SttAudio.rms(frame, read))
                onLevel(level)
                when (gate.frame(SttAudio.rms(frame, read))) {
                    SilenceGate.Decision.KEEP -> Unit
                    SilenceGate.Decision.END_SILENCE -> {
                        end = End.SILENCE
                        break
                    }
                    SilenceGate.Decision.NO_SPEECH -> {
                        end = End.NO_SPEECH
                        break
                    }
                    SilenceGate.Decision.CAP -> {
                        end = End.CAP
                        break
                    }
                }
            }
            if (stopRequested) end = End.STOPPED
        } catch (e: Exception) {
            end = if (gate.heard) End.STOPPED else End.NO_SPEECH
        } finally {
            record = null
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        val bytes = pcm.toByteArray()
        val heard = gate.heard && bytes.size >= sampleRate / 8 // at least 125 ms of audio
        Take.Recorded(SttAudio.wav(bytes, sampleRate), heard, end)
    }
}
