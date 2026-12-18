package com.phoneuse.voice

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The live call's speaker pipeline (v0.0.71): chunks leave in order on a thread of their own, enqueueing never waits
 * on the audio device, and a clear for a barge-in drops what is queued.
 */
class LiveAudioOutTest {
    private class FakeSink : LiveAudioOut.Sink {
        val written = CopyOnWriteArrayList<String>()
        val writtenLatch = CountDownLatch(1)
        val writeStarted = CountDownLatch(1)
        val pauses = AtomicInteger()
        val flushes = AtomicInteger()
        val releases = AtomicInteger()

        @Volatile
        var blockWrite: CountDownLatch? = null

        override fun play() {}

        override fun write(pcm: ByteArray): Int {
            written.add(String(pcm))
            writeStarted.countDown()
            blockWrite?.await(3, TimeUnit.SECONDS)
            writtenLatch.countDown()
            return pcm.size
        }

        override fun pause() {
            pauses.incrementAndGet()
        }

        override fun flush() {
            flushes.incrementAndGet()
        }

        override fun release() {
            releases.incrementAndGet()
        }
    }

    @Test fun chunksAreWrittenInOrderOnTheWriterThread() {
        val sink = FakeSink()
        val out = LiveAudioOut({ sink })
        out.start()
        out.enqueue("one".toByteArray())
        out.enqueue("two".toByteArray())
        out.enqueue("three".toByteArray())
        // Wait until all three have been written (the fake's write counts down once per chunk).
        val deadline = System.currentTimeMillis() + 2_000
        while (sink.written.size < 3 && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertEquals(listOf("one", "two", "three"), sink.written)
        out.close()
    }

    @Test fun enqueueDoesNotWaitOnABlockedAudioWrite() {
        val sink = FakeSink()
        val release = CountDownLatch(1)
        sink.blockWrite = release
        val out = LiveAudioOut({ sink })
        out.start()
        out.enqueue("first".toByteArray())
        assertTrue(sink.writeStarted.await(1, TimeUnit.SECONDS))
        // The writer is stuck inside a blocking write. Enqueueing more must return at once (no socket stall).
        val t0 = System.nanoTime()
        repeat(50) { out.enqueue("more-$it".toByteArray()) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("enqueue took ${ms}ms while the sink was blocked", ms < 200)
        release.countDown()
        out.close()
    }

    @Test fun clearDropsQueuedChunksAndPausesAndFlushesTheTrack() {
        val sink = FakeSink()
        val release = CountDownLatch(1)
        sink.blockWrite = release
        val out = LiveAudioOut({ sink })
        out.start()
        out.enqueue("first".toByteArray())
        assertTrue(sink.writeStarted.await(1, TimeUnit.SECONDS))
        out.enqueue("second".toByteArray())
        out.enqueue("third".toByteArray())
        assertTrue(out.pending >= 2)
        out.clear()
        assertEquals(0, out.pending)
        assertFalse(out.playing)
        assertTrue(sink.pauses.get() >= 1)
        assertTrue(sink.flushes.get() >= 1)
        release.countDown()
        Thread.sleep(80)
        // The two queued chunks never reached the track.
        assertEquals(listOf("first"), sink.written)
        out.close()
    }

    @Test fun closeReleasesTheSinkAndIgnoresLaterChunks() {
        val sink = FakeSink()
        val out = LiveAudioOut({ sink })
        out.start()
        out.enqueue("first".toByteArray())
        assertTrue(sink.writeStarted.await(1, TimeUnit.SECONDS))
        out.close()
        out.enqueue("late".toByteArray())
        assertEquals(1, sink.releases.get())
        assertEquals(0, out.pending)
        assertEquals(listOf("first"), sink.written)
    }

    @Test fun theBufferIsFourTimesThePlatformMinimum() {
        // v0.0.77: four times the platform minimum (was 8 / 6) — less audio queued ahead of the speaker.
        assertTrue(LiveAudioOut.BUFFER_FACTOR >= 4)
        assertTrue(LiveAudioOut.MIN_BUFFER_FACTOR >= 4)
        assertTrue(LiveAudioOut.BUFFER_FACTOR <= 6)
        assertTrue(LiveAudioOut.OUT_RATE == 24_000)
    }
}
