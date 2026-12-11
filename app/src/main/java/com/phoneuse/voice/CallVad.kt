package com.phoneuse.voice

/**
 * When the call's microphone hears a sentence begin and end — the silence gate of a phone call rather than of a
 * dictation. The controls are the ones a hands-free call needs:
 *
 * - the talker starts after a short, loud enough stretch ([startMs] over [speechRms]), so a fan or a passing bus does
 *   not open the microphone;
 * - the sentence ends after [endSilenceMs] of quiet, which sends it to be recognised without the user tapping
 *   anything (a call wants the answer to start as the user stops talking, so it is short);
 * - a hinge of a cough or a chair does not become a take ([minSpeechMs]);
 * - a very long sentence is cut at [maxMs] so recognition still comes back;
 * - while the assistant is speaking, the bar is higher ([bargeRms]) and steadier ([bargeMs]) than normal speech,
 *   because its own voice comes back through the microphone: the user has to speak over it, which is exactly the
 *   moment [Event.BARGE_IN] means "stop reading and listen to me". The echo canceller on a Samsung phone leaves
 *   a good part of the assistant's own words in the signal, so [bargeRms] stays low enough for a normal voice to
 *   talk over the sound without shouting.
 *
 * The thresholds are set for a phone held at the ear or on a table: `VOICE_COMMUNICATION` on a Samsung device (with
 * the OS noise gate and AGC) delivers ordinary speech far quieter than a bare microphone would, so the speech bar is
 * taken low (-50 dBFS); room noise stays under it, and [CallEar] lifts the take itself for recognition.
 *
 * Pure arithmetic, no Android: the caller feeds one frame's loudness at a time and acts on the event.
 */
class CallVad(
    /**
     * Amplitude average that counts as speech in a quiet room (about -50 dBFS): low, because the call's audio source
     * on a Samsung phone gates ordinary speech down to a fraction of it, and a gate that never opens hears nothing.
     */
    private val speechRms: Double = 120.0,
    /** Amplitude that has to be beaten while the assistant speaks (the echo of its own voice is below this). */
    private val bargeRms: Double = 550.0,
    private val startMs: Long = 160,
    private val bargeMs: Long = 300,
    /** Quiet after the last word that ends the sentence; a call's reply starts as soon as the user stops. */
    private val endSilenceMs: Long = 550,
    private val minSpeechMs: Long = 260,
    private val maxMs: Long = 30_000,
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

    /** True when the take being collected holds enough speech to be worth recognising. */
    val heard: Boolean get() = run >= minSpeechMs

    fun reset() {
        started = false
        speech = 0
        quiet = 0
        run = 0
        barge = 0
    }

    /** One frame of [rms] (an amplitude average), with whether the assistant is speaking right now. */
    fun frame(rms: Double, playing: Boolean): Event {
        val voiced = rms >= if (playing) bargeRms else speechRms
        if (playing) {
            // Barge-in is only ever about starting: a sentence the user began before the reply is not interrupted by
            // the reply, and is not counted twice.
            if (started) {
                if (voiced) {
                    run += frameMs
                    quiet = 0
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
                return Event.BARGE_IN
            }
            return Event.NONE
        }
        barge = 0
        if (!started) {
            if (voiced) speech += frameMs else speech = 0
            if (speech >= startMs) {
                started = true
                quiet = 0
                run = speech
                return Event.SPEECH_START
            }
            return Event.NONE
        }
        if (voiced) {
            run += frameMs
            quiet = 0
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
}
