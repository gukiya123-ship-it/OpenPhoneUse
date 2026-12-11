package com.phoneuse.voice

/**
 * The call's input gain: how much a take is lifted before it goes to recognition.
 *
 * The call's own audio route (speakerphone, the platform's noise gate and AGC on `VOICE_COMMUNICATION`) hands back a
 * quieter signal than a plain microphone does on some phones — a Samsung device in particular — so a sentence that is
 * perfectly clear to a person in the room arrives at the recogniser near the noise floor. [CallVad] is set low enough
 * to still hear it; this lifts the audio itself to a level a speech model works well with.
 *
 * Only the take is scaled, never the level [CallVad] decides on: amplifying the room would open the microphone on its
 * own noise. The gain moves slowly in both directions (fast up, slow down) so it does not pump inside a sentence, and
 * never goes below 1 (nothing is ever made quieter). Pure arithmetic, tested on the JVM.
 */
object CallGain {
    /** The amplitude average a take aims for (about -21 dBFS): well above the noise floor, below clipping. */
    const val TARGET_RMS = 3_000.0

    /** The most a quiet take is lifted (about +15 dB); past it noise comes up as much as the voice. */
    const val MAX_GAIN = 6.0

    /** Below this the frame is room noise only, and lifting it would only make the noise louder. */
    const val NOISE_FLOOR = 40.0

    private const val RISE = 0.25
    private const val FALL = 0.08

    /** The gain this frame asks for: 1 for a loud enough take, up to [MAX_GAIN] for a quiet one. */
    fun target(rms: Double): Double = when {
        rms < NOISE_FLOOR || rms >= TARGET_RMS -> 1.0
        else -> (TARGET_RMS / rms).coerceIn(1.0, MAX_GAIN)
    }

    /** The gain used for this frame, moved part of the way from [current] towards [target]. */
    fun next(current: Double, target: Double): Double {
        val toward = if (target > current) RISE else FALL
        return current + (target - current) * toward
    }
}
