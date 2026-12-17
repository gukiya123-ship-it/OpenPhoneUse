package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The echo guard of the call (v0.0.73): while a reply plays, and for 200 ms after its last frame, the microphone's
 * audio is replaced by silence of the same length, so Daisy never hears her own voice through the speaker and cuts her
 * own sentence off. A real voice over the reply still takes the turn, and what was held back goes up after it so the
 * first syllable is not lost.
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
        assertEquals(10, g.tailFrames)
    }

    @Test fun theTailAfterTheReplyIsStillShut() {
        val g = EchoGuard()
        assertEquals(EchoGuard.Route.MUTE, g.route(playing = false, sinceSpeechMs = 0L, level = 0.5f, bar = bar))
        assertEquals(EchoGuard.Route.MUTE, g.route(playing = false, sinceSpeechMs = 199L, level = 0.0f, bar = bar))
        assertEquals(EchoGuard.Route.SEND, g.route(playing = false, sinceSpeechMs = 200L, level = 0.0f, bar = bar))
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

    @Test fun aReopenedMicrophoneStartsClean() {
        val g = EchoGuard()
        repeat(5) { g.route(playing = true, sinceSpeechMs = 0L, level = 0.8f, bar = bar) }
        g.reset()
        assertEquals(EchoGuard.Route.MUTE, g.route(playing = true, sinceSpeechMs = 0L, level = 0.8f, bar = bar))
    }
}
