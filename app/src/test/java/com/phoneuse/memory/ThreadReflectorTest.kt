package com.phoneuse.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a finished run leaves in the "진행 중" list (v0.0.74). */
class ThreadReflectorTest {
    @Test fun aParcelOnItsWayBecomesADeliveryThread() {
        val threads = ThreadReflector.reflect("쿠팡에서 흑미밥 주문해줘", "주문했어요. 배송 중이고 내일 도착 예정이에요.", ok = true)
        assertEquals(1, threads.size)
        assertEquals(ThreadKind.DELIVERY, threads.single().kind)
        assertTrue(threads.single().text.contains("배송"))
    }

    @Test fun anApplicationWaitingForAnAnswerIsAReplyThread() {
        val threads = ThreadReflector.reflect("PwC 지원서 내줘", "지원서를 제출했어요. 답변 기다리는 중이에요.", ok = true)
        assertTrue(threads.any { it.kind == ThreadKind.REPLY })
    }

    @Test fun aBookingAndADeadlineAreDifferentKinds() {
        assertTrue(ThreadReflector.reflect("스터디룸 잡아줘", "스터디룸 예약 완료했어요.", ok = true).any { it.kind == ThreadKind.BOOKING })
        assertTrue(ThreadReflector.reflect("과제 알려줘", "회계감사 과제 마감이 12월 8일이에요.", ok = true).any { it.kind == ThreadKind.DEADLINE })
    }

    @Test fun aDateIsCarriedAsTheDue() {
        val threads = ThreadReflector.reflect("주문해줘", "배송 중이고 12/19 도착 예정이에요.", ok = true)
        assertEquals("12/19", threads.first { it.kind == ThreadKind.DELIVERY }.due)
    }

    @Test fun ordinaryChatLeavesNothing() {
        assertTrue(ThreadReflector.reflect("오늘 날씨 어때", "서울은 맑고 3도예요.", ok = true).isEmpty())
        assertTrue(ThreadReflector.reflect("", null, ok = true).isEmpty())
    }

    @Test fun aFailedRunKeepsOnlyWhatWasReallyDone() {
        // A weak sign (주문했) in a run that did not finish is not a waiting job; it may never have happened.
        val weak = ThreadReflector.reflect("주문해줘", "주문했어요", ok = false)
        assertTrue(weak.isEmpty())
        // A strong sign (배송 중) is a state that exists whatever the run ended with.
        assertTrue(ThreadReflector.reflect("주문해줘", "배송 중이에요", ok = false).any { it.kind == ThreadKind.DELIVERY })
    }

    @Test fun atMostTwoThreadsFromOneRun() {
        val text = "배송 중이고 답변 기다리고 예약 완료했고 마감이 남았어요"
        assertTrue(ThreadReflector.reflect("x", text, ok = true).size <= ThreadReflector.MAX_PER_RUN)
    }
}
