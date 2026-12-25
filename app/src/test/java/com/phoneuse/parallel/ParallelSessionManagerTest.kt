package com.phoneuse.parallel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.85: parallel web sessions — the mini-aside SessionManager structure on Daisy's web agent:
 * 기본 동시 5 · 최대 8 · 열린 세션 12 · onTrimMemory OOM 가드 (trimCompleted) · attention event.
 */
class ParallelSessionManagerTest {

    @Test fun capsMatchMiniAside() {
        assertEquals(5, ParallelSessionManager.DEFAULT_MAX_CONCURRENT)
        assertEquals(1, ParallelSessionManager.MIN_CONCURRENT)
        assertEquals(8, ParallelSessionManager.MAX_CONCURRENT_LIMIT)
        assertEquals(12, ParallelSessionManager.MAX_SESSIONS)
        assertEquals(24, ParallelSessionManager.TITLE_MAX_CHARS)
        assertEquals(10, ParallelSessionManager.TRIM_LOW)
        assertEquals(15, ParallelSessionManager.TRIM_CRITICAL)
        val m = ParallelSessionManager()
        assertEquals(5, m.maxConcurrent())
        m.setMaxConcurrent(100)
        assertEquals(8, m.maxConcurrent())
        m.setMaxConcurrent(0)
        assertEquals(1, m.maxConcurrent())
        m.setMaxConcurrent(5)
    }

    @Test fun fiveRunAtOnceAndTheRestWaitInLine() {
        val m = ParallelSessionManager()
        val ids = (1..7).map { i -> m.add("질문 $i", now = 100L + i).second!!.id }
        assertEquals(7, m.count())
        val first = m.promote(now = 200L)
        assertEquals(5, first.size)
        assertEquals(5, m.runningCount())
        // Two wait as QUEUED until a slot frees.
        val waiting = m.sessions().filter { it.state == ParallelState.QUEUED }
        assertEquals(2, waiting.size)
        // Finish one: the next queued one starts.
        m.markDone(ids[0], "끝", now = 300L)
        val next = m.promote(now = 400L)
        assertEquals(1, next.size)
        assertEquals(ParallelState.RUNNING, m.get(next[0].id)!!.state)
        assertEquals(5, m.runningCount())
    }

    @Test fun maxEightConcurrentWhenRaisedAndTwelveOpenCap() {
        val m = ParallelSessionManager()
        m.setMaxConcurrent(8)
        for (i in 1..12) assertTrue(m.add("작업 $i", now = i.toLong()).first == ParallelSessionManager.StartResult.STARTED)
        assertEquals(12, m.count())
        val over = m.add("열세 번째", now = 99L)
        assertEquals(ParallelSessionManager.StartResult.MAX_SESSIONS, over.first)
        assertNull(over.second)
        assertEquals(8, m.promote(now = 100L).size)
        assertEquals(4, m.sessions().count { it.state == ParallelState.QUEUED })
    }

    @Test fun emptyGoalAndActiveChatAreRefused() {
        val m = ParallelSessionManager()
        assertEquals(ParallelSessionManager.StartResult.EMPTY_GOAL, m.add("   ").first)
        val (r, s) = m.add("첫 질문", conversationId = 7L)
        assertEquals(ParallelSessionManager.StartResult.STARTED, r)
        assertNotNull(s)
        m.promote()
        assertEquals(ParallelSessionManager.StartResult.ALREADY_ACTIVE, m.add("또", conversationId = 7L).first)
        // A finished one lets the same chat run another task.
        m.markDone(s!!.id, "done")
        assertEquals(ParallelSessionManager.StartResult.STARTED, m.add("또", conversationId = 7L).first)
    }

    @Test fun titleComesFromTheFirstLineClipped() {
        assertEquals("오늘 서울 날씨 알려줘", ParallelSessionManager.titleFromGoal("오늘 서울 날씨 알려줘\n자세히"))
        val long = "가".repeat(40)
        val t = ParallelSessionManager.titleFromGoal(long)
        assertEquals(24, t.length)
        assertTrue(t.endsWith("…"))
    }

    @Test fun aBackgroundFinishRaisesAttentionButTheVisibleChatDoesNot() {
        val events = ArrayList<ParallelSessionManager.Attention>()
        val m = ParallelSessionManager()
        m.setListener(object : ParallelSessionManager.Listener {
            override fun onChanged() {}
            override fun onAttention(a: ParallelSessionManager.Attention) { events += a }
        })
        val a = m.add("A", conversationId = 1L).second!!
        val b = m.add("B", conversationId = 2L).second!!
        m.promote()
        m.setVisible(1L)
        m.markDone(a.id, "끝났어요")
        assertTrue(events.isEmpty())
        m.markDone(b.id, "B 결과")
        assertEquals(1, events.size)
        assertEquals(ParallelSessionManager.AttentionKind.COMPLETED, events[0].kind)
        assertEquals(b.id, events[0].sessionId)
        assertTrue(events[0].bannerText().contains("B"))
        assertTrue(m.get(b.id)!!.unread)
    }

    @Test fun trimCompletedReleasesOnlyFinishedBackgroundSessions() {
        val m = ParallelSessionManager()
        // Four slots so the fifth session stays QUEUED (it must never be picked by a trim).
        m.setMaxConcurrent(4)
        val done1 = m.add("완료1", conversationId = 10L, now = 10L).second!!
        val done2 = m.add("완료2", conversationId = 11L, now = 20L).second!!
        val visible = m.add("보는 중", conversationId = 12L, now = 30L).second!!
        val running = m.add("진행 중", conversationId = 13L, now = 40L).second!!
        val queued = m.add("대기", conversationId = 14L, now = 50L).second!!
        m.promote(now = 60L)
        // queued stays queued when the cap is 5 and 4 run? 4 active → promote marks all four RUNNING.
        m.markDone(done1.id, "ok", now = 100L)
        m.markDone(done2.id, "ok", now = 200L)
        m.setVisible(12L)
        m.markDone(visible.id, "ok", now = 300L)

        // Low: only the single oldest finished background session.
        val low = m.trimCompleted(ParallelSessionManager.TRIM_LOW)
        assertEquals(listOf(done1.id), low.map { it.id })
        // Critical: the rest of the finished background ones; the visible chat, running and queued stay.
        val critical = m.trimCompleted(ParallelSessionManager.TRIM_CRITICAL)
        assertEquals(listOf(done2.id), critical.map { it.id })
        assertTrue(m.get(visible.id)!!.state == ParallelState.DONE && !m.get(visible.id)!!.resourcesTrimmed)
        assertTrue(m.get(running.id)!!.state == ParallelState.RUNNING)
        assertTrue(m.get(queued.id)!!.state == ParallelState.QUEUED)
        // Already trimmed ones are not picked twice.
        assertTrue(m.trimCompleted(ParallelSessionManager.TRIM_CRITICAL).isEmpty())
        // Other levels do nothing.
        assertTrue(m.trimCompleted(5).isEmpty())
        assertEquals(2, m.trimmedCount())
    }

    @Test fun queuedSessionNeverTriggersTrimAndNeedsUserCountsAsActive() {
        val m = ParallelSessionManager()
        val s = m.add("질문", conversationId = 5L).second!!
        m.promote()
        m.markNeedsUser(s.id, "확인 필요")
        assertEquals(ParallelState.NEEDS_USER, m.get(s.id)!!.state)
        assertTrue(m.get(s.id)!!.active)
        assertTrue(m.trimCompleted(ParallelSessionManager.TRIM_CRITICAL).isEmpty())
        assertEquals(1, m.activeCount())
    }

    @Test fun stoppedAndErrorEndTheSessionWithoutAClaimOnARun() {
        val m = ParallelSessionManager()
        val a = m.add("A", conversationId = 1L).second!!
        m.promote()
        m.markStopped(a.id)
        assertEquals(ParallelState.ERROR, m.get(a.id)!!.state)
        assertFalse(m.get(a.id)!!.active)
        val b = m.add("B", conversationId = 2L).second!!
        m.promote()
        m.markError(b.id, "boom")
        assertFalse(m.get(b.id)!!.active)
        assertFalse(m.get(b.id)!!.active)
    }
}
