package com.phoneuse.overlay

import com.phoneuse.risk.RiskCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentUiStateTest {
    @Test
    fun koreanNamesCoverEveryCategory() {
        val names = RiskCategory.entries.associateWith { it.koreanName() }
        assertEquals(
            mapOf(
                RiskCategory.MONEY to "결제",
                RiskCategory.SECURITY to "보안",
                RiskCategory.DELETE to "삭제",
                RiskCategory.SEND to "전송",
                RiskCategory.CHANGE to "변경",
            ),
            names,
        )
    }

    @Test
    fun aQuestionThatIsStillShownIsAnsweredWithItsId() {
        val ask = DockCard.Ask("받는 사람 이름은?", emptyList(), 3)
        assertEquals(DockSubmit.ANSWER, dockSubmitRoute(ask, ask, "엄마", paused = false))
        val answers = mutableListOf<Pair<Long, String>>()
        val steers = mutableListOf<String>()
        assertTrue(
            submitFromDock(ask, ask, "  엄마 ", false, { id, t -> answers.add(id to t); true }, { steers.add(it); true }, { true }),
        )
        // A free-form question has no option buttons: the typed text is the only way to answer it.
        assertEquals(listOf(3L to "엄마"), answers)
        assertTrue(steers.isEmpty())
    }

    @Test
    fun aQuestionThatMovedOnIsNeverAnswered() {
        val asked = DockCard.Ask("어느 쪽?", listOf("왼쪽", "오른쪽"), 7)
        // Typed while that question was up; sent after it was answered elsewhere or the run ended and it is gone.
        assertEquals(DockSubmit.STEER, dockSubmitRoute(asked, null, "그냥 왼쪽으로", paused = false))
        // A newer question replaced it: the words are not an answer to a question the user never saw.
        val newer = DockCard.Ask("몇 개?", emptyList(), 8)
        assertEquals(DockSubmit.STEER, dockSubmitRoute(asked, newer, "두 개", paused = false))

        val answers = mutableListOf<Pair<Long, String>>()
        val steers = mutableListOf<String>()
        assertTrue(
            submitFromDock(asked, null, "그냥 왼쪽으로", false, { id, t -> answers.add(id to t); true }, { steers.add(it); true }, { true }),
        )
        assertTrue(answers.isEmpty())
        assertEquals(listOf("그냥 왼쪽으로"), steers)
    }

    @Test
    fun anEndedRunTakesTheTextAsItsNextInstruction() {
        // No card at all (the run is working), which is where a submit after the card closed lands.
        assertEquals(DockSubmit.STEER, dockSubmitRoute(null, null, " 더 빨리", paused = false))
        assertEquals(DockSubmit.STEER, dockSubmitRoute(DockCard.HandOff("로그인", 4), null, "됐어", paused = false))
        assertEquals(
            DockSubmit.STEER,
            dockSubmitRoute(DockCard.Confirm(RiskCategory.MONEY, "결제", 8), null, "그만", paused = false),
        )
    }

    @Test
    fun aPausedRunTakesTheTextAsTheInstructionThatCarriesOn() {
        assertEquals(DockSubmit.RESUME, dockSubmitRoute(null, null, "이어서 해줘", paused = true))
        val resumed = mutableListOf<String>()
        assertTrue(submitFromDock(null, null, "이어서 해줘", true, { _, _ -> false }, { false }, { resumed.add(it); true }))
        assertEquals(listOf("이어서 해줘"), resumed)
    }

    @Test
    fun blankTextIsNeverSent() {
        assertEquals(DockSubmit.REFUSED, dockSubmitRoute(null, null, "   ", paused = false))
        assertFalse(submitFromDock(null, null, " \n ", false, { _, _ -> true }, { true }, { true }))
    }

    @Test
    fun aRefusedSubmitKeepsTheWords() {
        // The runner had nothing to take it (the run is ending and no next message could start): the field keeps it.
        assertFalse(submitFromDock(null, null, "더 빨리", false, { _, _ -> false }, { false }, { false }))
    }
}
