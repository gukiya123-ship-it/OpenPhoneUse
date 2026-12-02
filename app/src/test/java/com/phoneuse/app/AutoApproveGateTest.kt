package com.phoneuse.app

import com.phoneuse.agent.FakeUserGate
import com.phoneuse.risk.RiskCategory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only the payment itself asks; every other step goes through without a card. */
class AutoApproveGateTest {
    @Test fun everyStepButThePaymentGoesAhead() = runTest {
        for (cat in RiskCategory.entries) {
            if (cat == RiskCategory.MONEY) continue
            val inner = FakeUserGate().apply { confirmResult = false }
            assertTrue(cat.name, AutoApproveGate(inner).confirm(cat, "장바구니에서 삭제"))
            assertTrue(cat.name, inner.confirms.isEmpty())
        }
    }

    @Test fun thePaymentStillAsks() = runTest {
        val inner = FakeUserGate().apply { confirmResult = false }
        assertFalse(AutoApproveGate(inner).confirm(RiskCategory.MONEY, "결제하기"))
        assertEquals(RiskCategory.MONEY, inner.confirms.single().first)

        // The user's yes is passed on as it was.
        val yes = FakeUserGate()
        assertTrue(AutoApproveGate(yes).confirm(RiskCategory.MONEY, "결제하기"))
        assertEquals(RiskCategory.MONEY, yes.confirms.single().first)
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
