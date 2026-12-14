package com.phoneuse.voice

/**
 * When the live call would stop sending the microphone's quiet stretches. The Live API bills audio by the second and a
 * free key has a tokens-per-minute ceiling, so a minute of room noise spends the same budget as a minute of talking.
 * The gate keeps a **hangover** of frames after the voice stops so the tail of the last word still reaches the model
 * (and its transcription), and reopens on the first frame at speech level — a sentence never loses its first syllable.
 *
 * One frame is 20 ms ([GeminiLiveCall]'s chunk at 16 kHz), so the default 25 frames is half a second.
 *
 * **Not in the call any more (v0.0.58).** Closing the stream on a quiet stretch broke the real-time call: the Live
 * server's voice detection ends a sentence on the silence it receives, and the gate's last sent frame was not an
 * `audioStreamEnd` (that frame only counts with automatic detection off), so the server never saw a sentence end and
 * never answered. [GeminiLiveCall] now sends every frame. The rule stays here, with its tests, as the one to use if a
 * metered mode comes back and the quiet can be dropped without losing the end of a turn.
 */
class LiveMicGate(
    /** Loudness (0..1, as `levelOf` reports it) at or above which a frame is speech. */
    val speechLevel: Float = 0.055f,
    /** Frames after speech that are still sent: half a second, enough for a soft final consonant. */
    val hangoverFrames: Int = 25,
) {
    private var quiet = 0

    /** Whether this frame goes to the server. A frame at speech level always does and starts a new hangover. */
    fun allows(level: Float): Boolean {
        if (level >= speechLevel) {
            quiet = 0
            return true
        }
        quiet++
        return quiet <= hangoverFrames
    }

    /** How many quiet frames have passed since the last speech frame (for the log and the tests). */
    fun quietFrames(): Int = quiet

    /** Starts the gate over, sending the next frames whatever their level: used when the microphone reopens. */
    fun reset() {
        quiet = 0
    }
}
