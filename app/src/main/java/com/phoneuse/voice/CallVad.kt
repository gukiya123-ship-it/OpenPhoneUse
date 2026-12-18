package com.phoneuse.voice

/**
 * When the call's microphone hears a sentence begin and end — the silence gate of a phone call rather than of a
 * dictation. The controls are the ones a hands-free call needs:
 *
 * - the talker starts after a short, loud enough stretch ([startMs] over the gate), so a fan or a passing bus does
 *   not open the microphone;
 * - the sentence ends after [endSilenceMs] of quiet, which sends it to be recognised without the user tapping
 *   anything (a call wants the answer to start as the user stops talking, so it is short);
 * - a hinge of a cough or a chair does not become a take ([minSpeechMs]);
 * - a very long take is cut at [maxMs] so recognition still comes back;
 * - while the assistant is speaking, the bar is higher ([bargeRms]) and steadier ([bargeMs]) than normal speech,
 *   because its own voice comes back through the microphone: the user has to speak over it, which is exactly the
 *   moment [Event.BARGE_IN] means "stop reading and listen to me". The echo canceller on a Samsung phone leaves
 *   a good part of the assistant's own words in the signal, so [bargeRms] stays low enough for a normal voice to
 *   talk over the sound without shouting.
 *
 * The gate is not one number. The microphone is opened on the `VOICE_RECOGNITION` route, which hands the room over as
 * it is (no OS noise gate): a fan, a fridge or a ventilated room sits above a fixed bar and never drops below it, and
 * a gate waiting for the level to fall under that fixed bar never sees the end of a sentence — the take ran on for
 * 15-20 seconds and the recogniser was never sent anything (v0.0.47's bug, from a bar of 120 on a route that had just
 * stopped being noise gated). So the room's own floor [noiseFloor] is learned as a moving average, and the bar a voice
 * has to clear is the higher of [speechRms] and [NOISE_FACTOR] times that floor, never above [GATE_CAP]: a quiet room
 * opens at [speechRms], a noisy one asks the voice to beat its noise, and in both cases the room itself stays under
 * the bar, so [endSilenceMs] of it ends the sentence at once.
 *
 * What the floor learns from matters as much as the number: only frames that look like a room — steady, within
 * [STEADY_SPREAD] of its own short-term mean — and only while the take is not clearly a voice. A voice changes with
 * every syllable and leaves the floor alone, so a soft talker is never gated out by their own level; a fan, or a room
 * that gets noisy mid-sentence, is learned within a second and the take ends instead of running on.
 *
 * Pure arithmetic, no Android: the caller feeds one frame's loudness at a time and acts on the event.
 */
class CallVad(
    /**
     * Amplitude average that counts as speech in a quiet room: well above the floor of a still room, and low enough
     * that an ordinary talking voice clears it by a wide margin (a bare microphone hands back 800-3000 for one).
     */
    private val speechRms: Double = 180.0,
    /** Amplitude that has to be beaten while the assistant speaks (the echo of its own voice is below this). */
    private val bargeRms: Double = 550.0,
    /** v0.0.77: the talker is heard sooner (120 ms, was 160), barge-in after 200 ms (was 300), and the sentence ends
     *  250 ms after the last word (was 350) — a call answers as soon as the user stops. */
    private val startMs: Long = 120,
    private val bargeMs: Long = 200,
    /** Quiet after the last word that ends the sentence; a call's reply starts as soon as the user stops. */
    private val endSilenceMs: Long = 250,
    private val minSpeechMs: Long = 200,
    /**
     * The longest a take may run. A sentence of an instruction is over in a few seconds, and a take that goes on
     * longer is a room that was taken for a voice: cutting it here (instead of the half minute a dictation allows) is
     * what keeps the worst case a few seconds rather than the fifteen to twenty a stuck take used to cost.
     */
    private val maxMs: Long = 12_000,
    private val frameMs: Long = 20,
) {
    enum class Event {
        NONE,

        /** The user began a sentence; the caller starts collecting audio. */
        SPEECH_START,

        /** The sentence is over; the audio collected since [SPEECH_START] is one take. */
        UTTERANCE_END,

        /** The user spoke over the assistant's voice; the caller stops the sound and starts a new take. */
        BARGE_IN,
    }

    private var started = false
    private var speech = 0L
    private var quiet = 0L
    private var run = 0L
    private var barge = 0L

    /** The loudest frame of the take being collected: a take that never rose above the bar is the room, not a voice. */
    private var peak = 0.0

    /** The room's own level, as a moving average of the frames that sounded like a room. */
    private var noiseFloor = 0.0

    /** The level of the last frames and how much it moves, to tell a steady room from a voice. */
    private var mean = 0.0
    private var spread = 0.0

    /**
     * The level a frame must reach to count as a voice: [speechRms] in a quiet room, [NOISE_FACTOR] times the room's
     * own floor in a noisy one, never above [GATE_CAP] (a voice is only ever asked to be so loud).
     */
    val gate: Double get() = minOf(GATE_CAP, maxOf(speechRms, noiseFloor * NOISE_FACTOR))

    /**
     * True when the take just collected is worth recognising: long enough, and louder than the bar it was judged by.
     * The second half is what keeps a room that is louder than [speechRms] from becoming a take: the take such a room
     * starts ends as soon as the bar rises over it, and what it collected is the room, so it is dropped rather than
     * sent to be decoded.
     */
    val heard: Boolean get() = run >= minSpeechMs && peak >= gate

    /** True while the last frames hold one level (a room) rather than moving with every syllable (a voice). */
    private val steady: Boolean get() = mean > 0 && spread <= mean * STEADY_SPREAD

    fun reset() {
        started = false
        speech = 0
        quiet = 0
        run = 0
        barge = 0
        peak = 0.0
        noiseFloor = 0.0
        mean = 0.0
        spread = 0.0
    }

    /** One frame of [rms] (an amplitude average), with whether the assistant is speaking right now. */
    fun frame(rms: Double, playing: Boolean): Event {
        // The room is learned only while nobody is reading aloud (the room is then full of the assistant's echo), from
        // frames that hold one level, and — inside a take — only until that take has shown a level clearly above the
        // bar, after which it is a voice and its own loudness must not lift the bar it is judged by.
        if (!playing) {
            mean += (rms - mean) * MEAN_ALPHA
            spread += (kotlin.math.abs(rms - mean) - spread) * MEAN_ALPHA
            if (steady && (!started || peak < gate * VOICE_MARGIN)) {
                // Fast before the first take (a loud room must not open one at all), slow inside it (so a pause, or a
                // word or two, does not move the bar far).
                noiseFloor += (rms - noiseFloor) * (if (started) FLOOR_ALPHA_TAKE else FLOOR_ALPHA_IDLE)
            }
        }
        return if (playing) play(rms) else listen(rms)
    }

    /** A frame with nobody reading aloud: the gate opens, holds and closes a take. */
    private fun listen(rms: Double): Event {
        barge = 0
        val voiced = rms >= gate
        if (!started) {
            if (voiced) speech += frameMs else speech = 0
            if (speech >= startMs) {
                started = true
                quiet = 0
                run = speech
                peak = rms
                return Event.SPEECH_START
            }
            return Event.NONE
        }
        if (voiced) {
            run += frameMs
            quiet = 0
            peak = maxOf(peak, rms)
        } else {
            quiet += frameMs
        }
        return when {
            run >= maxMs -> {
                started = false
                Event.UTTERANCE_END
            }
            quiet >= endSilenceMs && run >= minSpeechMs -> {
                started = false
                Event.UTTERANCE_END
            }
            // Quiet before anything was really said (a knock, a cough): no take, but the next words still count.
            quiet >= endSilenceMs -> {
                started = false
                Event.NONE
            }
            else -> Event.NONE
        }
    }

    /** A frame while the assistant speaks: only a voice over its own echo is news, and it starts a take of its own. */
    private fun play(rms: Double): Event {
        val voiced = rms >= bargeRms
        // Barge-in is only ever about starting: a sentence the user began before the reply is not interrupted by the
        // reply, and is not counted twice.
        if (started) {
            if (voiced) {
                run += frameMs
                quiet = 0
                peak = maxOf(peak, rms)
            } else {
                quiet += frameMs
            }
            return when {
                run >= maxMs -> {
                    started = false
                    Event.UTTERANCE_END
                }
                quiet >= endSilenceMs && run >= minSpeechMs -> {
                    started = false
                    Event.UTTERANCE_END
                }
                else -> Event.NONE
            }
        }
        if (voiced) barge += frameMs else barge = 0
        if (barge >= bargeMs) {
            started = true
            run = barge
            speech = barge
            quiet = 0
            peak = rms
            return Event.BARGE_IN
        }
        return Event.NONE
    }

    private companion object {
        /** How many times the room's own floor a voice has to beat: 2.2 keeps a fan from opening the gate, and a voice
         * over it still ends the sentence as soon as it stops. */
        const val NOISE_FACTOR = 2.2

        /** No voice is asked to be louder than this, however noisy the room: this is where the gate stops rising. */
        const val GATE_CAP = 600.0

        /** A level within this share of its own mean for a few frames is a room; a voice moves more than that. */
        const val STEADY_SPREAD = 0.25

        /** How much of a frame goes into that mean: about ten frames, a fifth of a second. */
        const val MEAN_ALPHA = 0.1

        /** How much of a frame goes into the floor before a take starts: fast, so a loud room is known at once. */
        const val FLOOR_ALPHA_IDLE = 0.25

        /** And inside a take: slow, so a word or a pause does not move the bar far. */
        const val FLOOR_ALPHA_TAKE = 0.02

        /** A take whose loudest frame is not this much over the bar is not a voice yet (it may still be the room). */
        const val VOICE_MARGIN = 1.6
    }
}
