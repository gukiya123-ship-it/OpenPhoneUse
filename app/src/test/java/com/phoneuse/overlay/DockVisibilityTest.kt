package com.phoneuse.overlay

import com.phoneuse.risk.RiskCategory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the dock draws at the bottom of the screen during a run (v0.0.72). The owner asked for it to go altogether
 * ("작업중에 밑에 뜨는 거 그냥 없애주라 화면 가리니까 불편하다"), and the run's controls moved to the floating button.
 */
class DockVisibilityTest {

    @Test fun aWorkingRunDrawsNothingAtTheBottom() {
        assertFalse(DockVisibility.shows(AgentUiState()))
        assertFalse(DockVisibility.shows(AgentUiState(phase = AgentPhase.THINKING, lines = listOf("카톡 여는 중"))))
        // The one-line bar a run used to fold down to is gone with the card.
        assertFalse(DockVisibility.shows(AgentUiState(phase = AgentPhase.ACTING, compact = true, lines = listOf("탭"))))
        // Paused is the floating button's to show now, not a bar over the app.
        assertFalse(DockVisibility.shows(AgentUiState(phase = AgentPhase.IDLE, paused = true)))
    }

    @Test fun aCardIsStillDrawnBecauseTheRunWaitsOnIt() {
        assertTrue(DockVisibility.shows(AgentUiState(card = DockCard.Ask("어느 계정으로 할까요?", listOf("A", "B")))))
        assertTrue(DockVisibility.shows(AgentUiState(card = DockCard.Confirm(RiskCategory.MONEY, "결제할까요?"))))
        assertTrue(DockVisibility.shows(AgentUiState(card = DockCard.HandOff("지문을 눌러 주세요"))))
    }
}
