package com.phoneuse.playbook

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.77, the owner: "비번 결제 송금 다 풀어놔". The app playbooks used to tell the model to stop at a payment and let
 * the user enter the password or confirm. The model now finishes passwords, cards, payments and transfers itself; the
 * only thing that still stops is the physical fingerprint/biometric sensor.
 */
class AutoPayWordingTest {
    private val source = listOf(
        File("src/main/java/com/phoneuse/playbook/KoreaApps.kt"),
        File("app/src/main/java/com/phoneuse/playbook/KoreaApps.kt"),
    ).first { it.isFile }.readText()

    @Test fun noPlaybookHandsAPaymentBackToTheUser() {
        for (stop in listOf(
            "결제 화면은 비밀번호를 사용자가 넣어야 한다",
            "결제는 결제수단을 고른 뒤 사용자가 비밀번호를 넣는다",
            "결제수단 선택 화면은 사용자가 확인한다",
            "사용자 확인을 받는다",
            "사용자가 비밀번호를 넣는다",
            "결제는 사용자가 확인한다",
        )) {
            assertFalse("still stops for the user: $stop", source.contains(stop))
        }
    }

    @Test fun thePlaybooksSayToFinishThePaymentDirectly() {
        assertTrue(source.contains("비밀번호까지 직접 입력해 결제 완료까지 간다"))
        assertTrue(source.contains("결제 화면은 카드 선택 뒤 비밀번호까지 직접 입력해 결제를 끝낸다"))
        // The knowledge the tests pinned is still there.
        assertTrue(source.contains("결제 제한 시간"))
        assertTrue(source.contains("순방향"))
    }
}
