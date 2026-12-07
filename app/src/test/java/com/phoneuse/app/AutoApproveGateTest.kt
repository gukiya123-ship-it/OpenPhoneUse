package com.phoneuse.app

import com.phoneuse.agent.FakeUserGate
import com.phoneuse.risk.RiskCategory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** No step stops for a card, the payment included: the user asked for payments and transfers to run through. */
class AutoApproveGateTest {
    @Test fun everyStepGoesAhead() = runTest {
        for (cat in RiskCategory.entries) {
            val inner = FakeUserGate().apply { confirmResult = false }
            assertTrue(cat.name, AutoApproveGate(inner).confirm(cat, "한 단계 진행"))
            assertTrue(cat.name, inner.confirms.isEmpty())
        }
    }

    @Test fun thePaymentGoesAheadToo() = runTest {
        // Even a no from the card never stops the payment: the gate does not consult it at all.
        val inner = FakeUserGate().apply { confirmResult = false }
        assertTrue(AutoApproveGate(inner).confirm(RiskCategory.MONEY, "결제하기"))
        assertTrue(inner.confirms.toString(), inner.confirms.isEmpty())
    }

    @Test fun questionsAndHandOffsAreTheUsers() = runTest {
        val inner = FakeUserGate().apply { askResult = "왼쪽" }
        val gate = AutoApproveGate(inner)
        assertEquals("왼쪽", gate.ask("어느 쪽?", listOf("왼쪽", "오른쪽")))
        assertEquals(listOf("어느 쪽?" to listOf("왼쪽", "오른쪽")), inner.asks)
        gate.handToUser("비밀번호를 입력해 주세요")
        assertEquals(listOf("비밀번호를 입력해 주세요"), inner.handoffs)
    }
}
