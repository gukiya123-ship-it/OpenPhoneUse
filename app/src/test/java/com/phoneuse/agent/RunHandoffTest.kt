package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The order of work around an urgent task: it goes first, the paused run comes back right after it, once. */
class RunHandoffTest {

    @Test fun anUrgentTaskGoesFirstAndTheRunningOneIsKept() {
        val handoff = RunHandoff()
        assertTrue(handoff.holdUrgent("택시 불러줘", conversationId = 7L, request = "카톡 답장 정리해 줘", summary = "3개 읽음"))
        val urgent = handoff.takeUrgent()
        assertEquals("택시 불러줘", urgent?.text)
        assertEquals(7L, urgent?.conversationId)
        // The held run is still there, waiting for after the urgent one.
        assertEquals("카톡 답장 정리해 줘", handoff.peekHeld()?.request)
        assertTrue(handoff.hasWork())
    }

    @Test fun thePausedRunComesBackOnceAndOnlyAfterTheUrgentOne() {
        val handoff = RunHandoff()
        handoff.holdUrgent("급한 일", 1L, "하던 일", "절반")
        // While the urgent task is still waiting, there is no resume to take: the order cannot be swapped.
        assertNull(handoff.takeHeld())
        handoff.takeUrgent()
        assertEquals("하던 일", handoff.takeHeld()?.request)
        assertNull("the paused run came back twice", handoff.takeHeld())
        assertFalse(handoff.hasWork())
    }

    @Test fun anEmptyUrgentTaskHoldsNothing() {
        val handoff = RunHandoff()
        assertFalse(handoff.holdUrgent("   ", 1L, "하던 일", ""))
        assertNull(handoff.urgent())
        assertNull(handoff.peekHeld())
    }

    @Test fun theContinuationCarriesTheRequestAndWhatWasDone() {
        val text = RunHandoff.continuation(RunHandoff.Held(1L, "네이버에서 우산 사 줘", "장바구니까지 담음"))
        assertTrue(text.contains("네이버에서 우산 사 줘"))
        assertTrue(text.contains("장바구니까지 담음"))
        assertTrue(text.contains("이어서"))
        // Nothing done yet still reads as a sentence, never a blank note.
        val fresh = RunHandoff.continuation(RunHandoff.Held(1L, "", ""))
        assertFalse(fresh.contains("\"\""))
        assertTrue(fresh.contains("잠시 멈춘 작업"))
    }

    @Test fun aStopClearsBothSoNothingComesBackByItself() {
        val handoff = RunHandoff()
        handoff.holdUrgent("급한 일", 1L, "하던 일", "")
        handoff.clear()
        assertNull(handoff.takeUrgent())
        assertNull(handoff.takeHeld())
        assertFalse(handoff.hasWork())
    }

    @Test fun droppingThePausedRunKeepsTheUrgentOne() {
        val handoff = RunHandoff()
        handoff.holdUrgent("급한 일", 1L, "하던 일", "")
        handoff.clearHeld()
        assertEquals("급한 일", handoff.takeUrgent()?.text)
        assertNull(handoff.takeHeld())
    }

    @Test fun anUrgentTaskGivenDuringAnUrgentTaskStacksAndUnwindsInOrder() {
        val handoff = RunHandoff()
        // The first task is paused for A.
        handoff.holdUrgent("A", 1L, "첫 작업", "조금 함")
        assertEquals("A", handoff.takeUrgent()?.text)
        // While A runs, B is urgent: A is paused too, on top of the first task.
        handoff.holdUrgent("B", 1L, "A", "A 하던 중")
        assertEquals("B", handoff.takeUrgent()?.text)
        assertEquals("A", handoff.takeHeld()?.request)
        assertEquals("첫 작업", handoff.takeHeld()?.request)
        assertNull(handoff.takeHeld())
        assertFalse(handoff.hasWork())
    }
}
