package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The echo guard of the call (v0.0.73, tail and hold widened in v0.0.75): while a reply plays, and for its tail after
 * the last frame, the microphone's audio is replaced by silence of the same length, so Daisy never hears her own voice
 * through the speaker and cuts her own sentence off. A real voice over the reply still takes the turn, and what was
 * held back goes up after it so the first syllable is not lost — the last 200 ms of it and no more.
 */
class EchoGuardTest {

    private val bar = 0.42f

    @Test fun aQuietRoomWithNoReplySendsEverything() {
        val g = EchoGuard()
        assertEquals(EchoGuard.Route.SEND, g.route(playing = false, sinceSpeechMs = Long.MAX_VALUE, level = 0.05f, bar = bar))
    }

    @Test fun aReplyMutesTheMicrophone() {
        val g = EchoGuard()
        // Even a loud frame is muted while the reply plays: that is the point — Daisy's own echo is loud.
        assertEquals(EchoGuard.Route.MUTE, g.route(playing = true, sinceSpeechMs = 0L, level = 0.9f, bar = bar))
        // The tail covers the speaker's own buffer (LiveAudioOut keeps eight times the platform minimum) and the room.
        assertEquals(17, g.tailFrames)
        assertEquals(340L, g.tailMs)
    }

    @Test fun theTailAfterTheReplyIsStillShut() {
        val g = EchoGuard()
        assertEquals(EchoGuard.Route.MUTE, g.route(playing = false, sinceSpeechMs = 0L, level = 0.5f, bar = bar))
        assertEquals(EchoGuard.Route.MUTE, g.route(playing = false, sinceSpeechMs = 199L, level = 0.0f, bar = bar))
        // v0.0.73 opened the guard here, while the track was still playing its buffer: 340 ms keeps it shut past that.
        assertEquals(EchoGuard.Route.MUTE, g.route(playing = false, sinceSpeechMs = 339L, level = 0.0f, bar = bar))
        assertEquals(EchoGuard.Route.SEND, g.route(playing = false, sinceSpeechMs = 340L, level = 0.0f, bar = bar))
    }

    @Test fun aSteadyVoiceOverTheReplyTakesTheTurn() {
        val g = EchoGuard()
        repeat(5) {
            assertEquals(EchoGuard.Route.MUTE, g.route(playing = true, sinceSpeechMs = 0L, level = 0.8f, bar = bar))
        }
        assertEquals(EchoGuard.Route.INTERRUPT, g.route(playing = true, sinceSpeechMs = 0L, level = 0.8f, bar = bar))
        // And the streak starts over, so one shout does not become two interruptions.
        assertEquals(EchoGuard.Route.MUTE, g.route(playing = true, sinceSpeechMs = 0L, level = 0.8f, bar = bar))
    }

    @Test fun aSingleLoudFrameDoesNotCutTheReply() {
        val g = EchoGuard()
        repeat(5) { g.route(playing = true, sinceSpeechMs = 0L, level = 0.8f, bar = bar) }
        // A click or a door: loud for one frame, then quiet again.
        assertEquals(EchoGuard.Route.MUTE, g.route(playing = true, sinceSpeechMs = 0L, level = 0.1f, bar = bar))
        repeat(5) { assertEquals(EchoGuard.Route.MUTE, g.route(playing = true, sinceSpeechMs = 0L, level = 0.8f, bar = bar)) }
        assertEquals(EchoGuard.Route.INTERRUPT, g.route(playing = true, sinceSpeechMs = 0L, level = 0.8f, bar = bar))
    }

    @Test fun theHeldFramesAreBounded() {
        val g = EchoGuard(heldFrames = 3)
        val held = ArrayDeque<ByteArray>()
        repeat(5) { g.keep(held, byteArrayOf(it.toByte())) }
        assertEquals(3, held.size)
        assertEquals(2.toByte(), held.first().first())
        assertEquals(4.toByte(), held.last().first())
    }

    /** v0.0.75: a barge-in sends the last 200 ms it held back, not half a second of the reply's own echo. */
    @Test fun aBargeInSendsAtMostTwoHundredMillisecondsOfWhatWasHeld() {
        val g = EchoGuard()
        val held = ArrayDeque<ByteArray>()
        // A three-second reply at fifty frames a second: everything was held back, and the queue keeps the last 10.
        repeat(150) { g.keep(held, byteArrayOf((it % 128).toByte())) }
        assertEquals(10, held.size)
        assertEquals(200L, held.size * EchoGuard.FRAME_MS)
        assertTrue(held.size < 25)
        assertEquals((140 % 128).toByte(), held.first().first())
        assertEquals((149 % 128).toByte(), held.last().first())
    }

    @Test fun aReopenedMicrophoneStartsClean() {
        val g = EchoGuard()
        repeat(5) { g.route(playing = true, sinceSpeechMs = 0L, level = 0.8f, bar = bar) }
        g.reset()
        assertEquals(EchoGuard.Route.MUTE, g.route(playing = true, sinceSpeechMs = 0L, level = 0.8f, bar = bar))
    }
}
