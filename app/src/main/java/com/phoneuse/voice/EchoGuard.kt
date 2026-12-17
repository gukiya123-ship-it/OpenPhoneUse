package com.phoneuse.voice

/**
 * Keeps the call from hearing itself (v0.0.73, the IRIS-X guard, sharpened so the stream never stops).
 *
 * Daisy's own voice leaves the speaker and comes back through the microphone. The platform echo canceller
 * ([android.media.AcousticEchoCanceler], on since v0.0.71) takes most of it, but a loud reply, a phone held against a
 * table or an earpiece at full volume still leaks through: the server's voice detection then hears "speech" that is
 * Daisy's, and she cuts her own sentence off — the self barge-in the owner hears as "말하다가 뚝 끊겨".
 *
 * So while a reply is playing, the microphone's audio is not sent at all: the frame that goes up is silence of the same
 * length. The stream stays continuous (v0.0.58 taught us what a stream that stops costs: the server's own detection
 * never hears the end of the turn and the call sits there without answering), but nothing of the reply's echo reaches
 * the model. [tailMs] of the same silence follows the last played frame — the 200 ms of room reverb that outlives the
 * speaker — so the guard is still shut when the echo is dying away.
 *
 * A real barge-in still works, because the microphone is still *heard* (just not sent): a steady, loud voice over the
 * reply — [bargeFrames] frames in a row above [bar] — answers [Route.Interrupt], and the caller drops the queued reply
 * and sends the frames it held back, so the first syllable the user said is not lost on the way.
 *
 * Pure: the caller passes whether a reply is playing, how long since the last played frame, and the loudness of this
 * frame, so every rule here is checked in a unit test without a phone.
 */
class EchoGuard(
    /** How long the guard stays shut after the last played frame: room reverb is short, but it is not zero. */
    val tailMs: Long = 200,
    /** Consecutive loud frames that count as the user taking the turn over the reply. */
    val bargeFrames: Int = 6,
    /** How many of the frames held back during a reply are kept to send after a barge-in: half a second. */
    val heldFrames: Int = 25,
) {
    /** What the call does with one microphone frame. */
    enum class Route {
        /** The frame is the user's voice: send it. */
        SEND,

        /** A reply is playing (or just stopped): send silence instead, and keep the frame in case of a barge-in. */
        MUTE,

        /** The user is talking over the reply: stop it and send what was held back. */
        INTERRUPT,
    }

    private var streak = 0

    /** The longest the tail is given, in frames, for the log and the tests. */
    val tailFrames: Int get() = (tailMs / FRAME_MS).toInt().coerceAtLeast(0)

    /**
     * [playing] whether a reply chunk is queued or sounding right now, [sinceSpeechMs] how long ago the last one was
     * (a huge number before anything played this call), [level] this frame's loudness (0..1, as `levelOf` reports it),
     * and [bar] the loudness that counts as speech over the reply for this room.
     */
    fun route(playing: Boolean, sinceSpeechMs: Long, level: Float, bar: Float): Route {
        if (playing) {
            streak = if (level >= bar) streak + 1 else 0
            if (streak >= bargeFrames) {
                streak = 0
                return Route.INTERRUPT
            }
            return Route.MUTE
        }
        streak = 0
        return if (sinceSpeechMs < tailMs) Route.MUTE else Route.SEND
    }

    /** Starts the guard over: used when the microphone reopens. */
    fun reset() {
        streak = 0
    }

    /** Frames that were held back during the reply and may be sent after a barge-in, oldest first. */
    fun keep(held: ArrayDeque<ByteArray>, frame: ByteArray) {
        held.addLast(frame)
        while (held.size > heldFrames) held.removeFirst()
    }

    companion object {
        /** One microphone frame of the call: 20 ms at 16 kHz, mono PCM16. */
        const val FRAME_MS = 20L
    }
}
