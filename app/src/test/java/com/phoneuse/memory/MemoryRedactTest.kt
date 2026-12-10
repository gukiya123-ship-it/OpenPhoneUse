package com.phoneuse.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text the app writes itself: the value of a secret is masked, what only mentions it stays. */
class MemoryRedactTest {
    @Test fun aVerificationCodeIsMaskedWhereItStands() {
        val out = MemorySecrets.redact("인증번호 482913 을 입력해 로그인했어요")
        assertTrue(out, "482913" !in out)
        assertTrue(out, out.contains("인증번호"))
        assertTrue(out, out.contains("로그인"))
        assertNull(MemorySecrets.refusal(out))
    }

    @Test fun aPasswordWrittenAfterAColonIsMasked() {
        val out = MemorySecrets.redact("password: hunter2x 로 저장했어요")
        assertTrue(out, "hunter2x" !in out)
        assertNull(MemorySecrets.refusal(out))
    }

    @Test fun aCardNumberAndAResidentNumberAreMaskedWhole() {
        val card = MemorySecrets.redact("카드 4111 1111 1111 1111 로 결제")
        assertTrue(card, "4111 1111 1111 1111" !in card)
        val rrn = MemorySecrets.redact("주민번호 900101-1234567")
        assertTrue(rrn, "900101-1234567" !in rrn)
    }

    @Test fun anOrdinaryAmountIsNotMasked() {
        assertEquals("생수 2박스 12,900원 주문", MemorySecrets.redact("생수 2박스 12,900원 주문"))
    }

    @Test fun aStandingRuleIsRecognised() {
        assertTrue(MemorySecrets.statesRule("앞으로는 일정은 네이버 캘린더에만 넣어줘"))
        assertTrue(MemorySecrets.statesRule("항상 결제 전에 확인해줘"))
        assertTrue(!MemorySecrets.statesRule("오늘 날씨 알려줘"))
    }
}
