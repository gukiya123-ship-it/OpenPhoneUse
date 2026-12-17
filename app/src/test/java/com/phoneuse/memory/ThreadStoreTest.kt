package com.phoneuse.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The open-threads file (v0.0.74): one row per job, closed when it ends, and still there after a restart. */
class ThreadStoreTest {
    private var clock = 1_000_000L

    private fun temp(): File = File(Files.createTempDirectory("threads").toFile(), ThreadStore.FILE_NAME)

    private fun store(file: File = temp()) = ThreadStore(file) { clock }

    @Test fun aThreadIsOpenAndDueSoonestFirst() {
        val s = store()
        clock += 100
        val reply = s.add(NewThread("PwC 지원서 답변 기다리는 중", ThreadKind.REPLY, due = "2026-12-20"))
        clock += 100
        val delivery = s.add(NewThread("쿠팡 흑미밥 배송 중", ThreadKind.DELIVERY))
        clock += 100
        val deadline = s.add(NewThread("회계감사 과제 제출", ThreadKind.DEADLINE, due = "2026-12-18"))
        assertEquals(3, s.open().size)
        // Dated ones first, earliest due first; the undated delivery last.
        assertEquals(listOf(reply.id, deadline.id, delivery.id), s.open().map { it.id })
        assertTrue(s.all().first { it.id == reply.id }.open)
    }

    @Test fun theSameSentenceTwiceIsOneRow() {
        val s = store()
        val a = s.add(NewThread("쿠팡 흑미밥 배송 중", ThreadKind.DELIVERY))
        clock += 500
        val b = s.add(NewThread("  쿠팡   흑미밥 배송 중 ", ThreadKind.DELIVERY, due = "12/19"))
        assertEquals(a.id, b.id)
        assertEquals(1, s.all().size)
        // The due date filled in on the second sight, and the row moved with it.
        assertEquals("12/19", s.get(a.id)!!.due)
        assertEquals(clock, s.get(a.id)!!.updatedAt)
    }

    @Test fun resolvingClosesItWithWhatEndedIt() {
        val s = store()
        val t = s.add(NewThread("PwC 답변 기다리는 중", ThreadKind.REPLY))
        clock += 100
        val done = s.resolve(t.id, "서류 통과 메일 받음")!!
        assertFalse(done.open)
        assertEquals(ThreadStatus.DONE, done.status)
        assertEquals("서류 통과 메일 받음", done.resolution)
        assertTrue(s.open().isEmpty())
        // Already closed: a second resolve does nothing.
        assertNull(s.resolve(t.id, "again"))
        // Kept for a while, so "그거 어떻게 됐지" has an answer.
        assertEquals(1, s.all().size)
    }

    @Test fun aQueryFindsTheRowByItsWords() {
        val s = store()
        val t = s.add(NewThread("중앙대 스터디룸 예약 완료", ThreadKind.BOOKING))
        assertEquals(t.id, s.find("스터디룸 예약")!!.id)
        assertEquals(t.id, s.find("스터디룸")!!.id)
        assertNull(s.find("전혀 다른 말"))
    }

    @Test fun openThreadsSurviveARestart() {
        val file = temp()
        val first = store(file)
        first.add(NewThread("PwC 답변 기다리는 중", ThreadKind.REPLY, due = "12/20", conversationId = 7, origin = "지원"))
        val again = store(file)
        val t = again.all().single()
        assertEquals("PwC 답변 기다리는 중", t.text)
        assertEquals(ThreadKind.REPLY, t.kind)
        assertEquals("12/20", t.due)
        assertEquals(7L, t.conversationId)
        assertEquals("지원", t.origin)
    }

    @Test fun tooManyOpenThreadsDropTheOldest() {
        val s = store()
        repeat(ThreadStore.MAX_OPEN + 3) { i ->
            clock += 100
            s.add(NewThread("일 $i", ThreadKind.OTHER))
        }
        assertEquals(ThreadStore.MAX_OPEN, s.open().size)
        assertTrue(s.all().any { it.status == ThreadStatus.DROPPED })
    }

    @Test fun closedRowsArePrunedOpenOnesAreNot() {
        val s = store()
        val done = s.add(NewThread("끝난 일", ThreadKind.OTHER))
        s.resolve(done.id)
        val open = s.add(NewThread("진행 중인 일", ThreadKind.OTHER))
        s.prune(nowMs = clock + ThreadStore.KEEP_CLOSED_MS + 1)
        assertEquals(listOf(open.id), s.all().map { it.id })
    }

    @Test fun aBrokenFileStartsEmptyAndIsKept() {
        val file = temp()
        file.writeText("[[[")
        val s = store(file)
        assertTrue(s.all().isEmpty())
        assertNotNull(file.parentFile!!.listFiles()?.firstOrNull { it.name.startsWith("threads.broken-") })
    }
}
