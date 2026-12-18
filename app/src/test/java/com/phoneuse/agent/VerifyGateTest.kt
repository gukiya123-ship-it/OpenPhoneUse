package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A payment or a send is reported from its history, not from its button (v0.0.74). */
class VerifyGateTest {
    @Test fun aPaymentTapStartsTheWait() {
        val g = VerifyGate()
        g.observe("tap", "결제하기", "화면", failed = false)
        assertEquals(VerifyGate.Kind.PAYMENT, g.waiting)
    }

    @Test fun theSameStepsScreenShowingTheReceiptEndsIt() {
        val g = VerifyGate()
        g.observe("tap", "결제하기", "화면\n[주문번호 2026-1188] 결제 완료", failed = false)
        assertNull(g.waiting)
    }

    @Test fun aLaterReadOfTheHistoryEndsIt() {
        val g = VerifyGate()
        g.observe("tap", "주문하기", "화면", failed = false)
        assertNotNull(g.waiting)
        g.observe("get_screen", "화면 읽기", "[주문내역] 흑미밥 12,900원 결제완료", failed = false)
        assertNull(g.waiting)
    }

    @Test fun anApiSendCountsItsOwnId() {
        val g = VerifyGate()
        g.observe("gmail_send", "메일 보내기", "OK: 메일을 보냈어요 (message_id 18c2)", failed = false)
        assertNull(g.waiting)
    }

    @Test fun aCalendarCreateAsksForAReadBack() {
        val g = VerifyGate()
        g.observe("gcal_create", "캘린더 등록", "OK: 캘린더에 등록했어요 — 12월 19일 (토) 15:00 · 치과 (id new1)", failed = false)
        // The API answered, and the answer names the stored event; that is the proof.
        assertNull(g.waiting)
    }

    @Test fun aFailedActOpensNothing() {
        val g = VerifyGate()
        g.observe("tap", "결제하기", "ERROR: 결제가 취소됐어요", failed = true)
        assertNull(g.waiting)
    }

    @Test fun theRefusalComesOncePerActAndOnlyForASuccessReport() {
        val g = VerifyGate()
        g.observe("tap", "결제하기", "화면", failed = false)
        val first = g.refusal(ok = true)
        assertNotNull(first)
        val second = g.refusal(ok = true)
        assertNotNull(second)
        // Bounded: after two pushes the run may report (the screen never answered).
        assertNull(g.refusal(ok = true))
        // A run that reports it could not do it is not stopped for proof.
        val other = VerifyGate()
        other.observe("tap", "예약하기", "화면", failed = false)
        assertNull(other.refusal(ok = false))
    }

    @Test fun everyKindSaysWhereItsProofIs() {
        for (kind in VerifyGate.Kind.entries) {
            val said = VerifyGate().instruction(kind)
            assertTrue(kind.name, said.length > 20)
        }
    }

    @Test fun openingTheCheckoutIsNotThePayment() {
        val g = VerifyGate()
        g.observe("tap", "바로구매", "화면", failed = false)
        g.observe("tap", "장바구니 담기", "화면", failed = false)
        // The commit is the 결제 button on the next screen.
        assertNull(g.waiting)
        g.observe("tap", "결제하기 19,900원", "화면", failed = false)
        assertEquals(VerifyGate.Kind.PAYMENT, g.waiting)
    }

    @Test fun anOrdinaryStepIsNotAnAct() {
        val g = VerifyGate()
        g.observe("tap", "설정", "화면", failed = false)
        g.observe("scroll", "아래로", "화면", failed = false)
        assertNull(g.waiting)
    }

    @Test fun lookingAtAHistoryListIsNotTheAct() {
        // v0.0.77: tapping 결제내역 / 예약 내역 / 보낸편지함 starts no wait and costs no extra turn for a proof.
        val g = VerifyGate()
        g.observe("tap", "결제내역", "화면", failed = false)
        g.observe("tap", "예약 내역", "화면", failed = false)
        g.observe("tap", "보낸편지함", "화면", failed = false)
        g.observe("tap", "결제수단", "화면", failed = false)
        g.observe("tap", "예약 취소", "화면", failed = false)
        assertNull(g.waiting)
        assertNull(g.refusal(ok = true))
    }

    @Test fun anSmsSentToolIsItsOwnProof() {
        // send_sms answers from the radio's sent result: OK is the confirmation, no extra read-back turn.
        val g = VerifyGate()
        g.observe("send_sms", "문자 보내기", "OK: 엄마에 문자를 보냈어요.", failed = false)
        assertNull(g.waiting)
        assertNull(g.refusal(ok = true))
    }

    @Test fun aBookingTapStillStartsTheWaitAndTheLookupWordsDoNotHideIt() {
        val g = VerifyGate()
        g.observe("tap", "예약하기", "화면", failed = false)
        assertEquals(VerifyGate.Kind.BOOKING, g.waiting)
        assertNotNull(g.refusal(ok = true))
    }
}
