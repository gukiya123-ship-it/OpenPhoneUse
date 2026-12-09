package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodeFinderTest {
    @Test
    fun findsCodeAfterKoreanTrigger() {
        assertEquals("482913", CodeFinder.find("[카카오뱅크] 인증번호 482913을 5분 안에 입력하세요."))
        assertEquals("4829", CodeFinder.find("인증코드: 4829"))
        assertEquals("123456", CodeFinder.find("OTP 123 456"))
    }

    @Test
    fun noTriggerNoCode() {
        assertNull(CodeFinder.find("482913"))
        assertNull(CodeFinder.find("잔액 1,200원입니다"))
    }

    @Test
    fun phoneNumberIsNotACode() {
        assertNull(CodeFinder.find("인증번호 문의 010 1234 5678"))
        assertNull(CodeFinder.find("인증 98765 43210"))
    }

    @Test
    fun dateAndAmountAreNotCodes() {
        assertNull(CodeFinder.find("인증 2026-12-10"))
        assertNull(CodeFinder.find("인증번호 안내 ₩22000"))
    }

    @Test
    fun triggerInOneFieldCoversThemAll() {
        assertEquals(
            "4829",
            CodeFinder.findIn(listOf("로그인 인증번호", "토스", "Use 4829 within 5 min")),
        )
    }

    @Test
    fun maskHidesOnlyWhenATriggerIsPresent() {
        assertEquals("인증번호 ••••••", CodeFinder.mask("인증번호 482913"))
        assertEquals("잔액 1200원", CodeFinder.mask("잔액 1200원"))
    }
}
