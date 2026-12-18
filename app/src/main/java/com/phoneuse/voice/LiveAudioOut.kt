package com.phoneuse.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * The Gemini Live call's speaker pipeline (v0.0.71): every PCM chunk the model sends is queued here and written to
 * the [AudioTrack] on one dedicated thread, so the WebSocket reader never waits on a full audio buffer.
 *
 * Before this, `speak` wrote straight to the track from the socket's `onMessage` callback: when the track's small
 * buffer filled up, that write blocked the callback and every message behind it — the next audio chunk, a tool call,
 * an interruption, the microphone loop's own uplink — so the voice stuttered and the call felt stuck.
 *
 * The buffer is [BUFFER_FACTOR] times the platform minimum (at least [MIN_BUFFER_FACTOR]), and [clear] drops every
 * queued chunk and pauses/flushes the track at once for a barge-in or a server `interrupted` event, so the reply
 * still stops in the same frame.
 *
 * [Sink] is the tiny surface of [AudioTrack] used here, so the queue's order, clear and close behaviour can be
 * checked in a unit test without a phone.
 */
internal class LiveAudioOut(
    private val sinkFactory: () -> Sink = { AudioTrackSink() },
    private val onIdle: () -> Unit = {},
) {
    interface Sink {
        fun play()
        fun write(pcm: ByteArray): Int
        fun pause()
        fun flush()
        fun release()
    }

    private val lock = Object()
    private val queue = ArrayDeque<ByteArray>()
    private var running = false
    private var closed = false

    /** True while chunks are queued or being written: the microphone's echo guard reads it. */
    private var active = false

    /** Bumped on every [clear]; a chunk popped before the bump is not written after it. */
    private var epoch = 0L

    private var worker: Thread? = null

    @Volatile
    private var sink: Sink? = null

    val playing: Boolean get() = synchronized(lock) { active }

    /** Pending chunks; for the unit test. */
    val pending: Int get() = synchronized(lock) { queue.size }

    fun start() {
        synchronized(lock) {
            if (running || closed) return
            running = true
            worker = Thread({ loop() }, "GeminiLiveAudio").apply {
                isDaemon = true
                start()
            }
        }
    }

    /** Queues one chunk of 24 kHz mono PCM16. Never blocks on the audio device. */
    fun enqueue(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        synchronized(lock) {
            if (closed || !running) return
            queue.addLast(pcm)
            active = true
            lock.notifyAll()
        }
    }

    /** Drops what is queued and silences the sound already buffered in the track — the barge-in path. */
    fun clear() {
        synchronized(lock) {
            queue.clear()
            epoch++
            active = false
        }
        val s = sink
        runCatching { s?.pause() }
        runCatching { s?.flush() }
    }

    private fun loop() {
        var s: Sink? = null
        try {
            while (true) {
                val chunk: ByteArray
                val myEpoch: Long
                synchronized(lock) {
                    while (running && queue.isEmpty()) {
                        active = false
                        lock.wait()
                    }
                    if (!running) return
                    chunk = queue.removeFirst()
                    myEpoch = epoch
                    active = true
                }
                if (s == null) {
                    s = runCatching { sinkFactory() }.getOrNull() ?: continue
                    sink = s
                }
                if (stale(myEpoch)) continue
                runCatching { s!!.play() }
                runCatching { s!!.write(chunk) }
                // A clear during the write: the chunk may have landed after the flush, so flush once more.
                if (stale(myEpoch)) {
                    runCatching { s!!.pause() }
                    runCatching { s!!.flush() }
                    continue
                }
                val idle = synchronized(lock) {
                    if (queue.isEmpty()) {
                        active = false
                        true
                    } else {
                        false
                    }
                }
                if (idle) onIdle()
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun stale(myEpoch: Long): Boolean = synchronized(lock) { closed || epoch != myEpoch }

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            running = false
            queue.clear()
            epoch++
            active = false
            lock.notifyAll()
        }
        val s = sink
        sink = null
        runCatching { s?.pause() }
        runCatching { s?.flush() }
        runCatching { s?.release() }
        worker?.interrupt()
        worker = null
    }

    /** The real [AudioTrack]: 24 kHz mono PCM16, assistant usage, buffer [BUFFER_FACTOR] times the platform minimum. */
    class AudioTrackSink : Sink {
        private val track: AudioTrack = run {
            val min = AudioTrack.getMinBufferSize(OUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val bytes = (if (min > 0) min else FALLBACK_MIN_BYTES) * BUFFER_FACTOR
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(OUT_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(bytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }

        override fun play() {
            track.play()
        }

        override fun write(pcm: ByteArray): Int = track.write(pcm, 0, pcm.size)

        override fun pause() {
            track.pause()
        }

        override fun flush() {
            track.flush()
        }

        override fun release() {
            track.release()
        }
    }

    companion object {
        const val OUT_RATE = 24_000
        const val FALLBACK_MIN_BYTES = 3840

        /**
         * Four times the platform minimum buffer (v0.0.77: 8 was several hundred ms of audio waiting ahead of the
         * speaker, which is latency the user hears as a slow answer and as echo after the last chunk). Four still
         * absorbs a short stall in the writer thread.
         */
        const val BUFFER_FACTOR = 4
        const val MIN_BUFFER_FACTOR = 4
    }
}
