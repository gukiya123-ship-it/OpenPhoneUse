package com.phoneuse.app

import com.phoneuse.agent.AgentEvent
import com.phoneuse.model.Citation
import com.phoneuse.overlay.AgentPhase
import com.phoneuse.overlay.AgentUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentEventReducerTest {
    private val start = AgentUiState(AgentPhase.IDLE, listOf("시작"), null)

    @Test fun thinkingSetsPhase() {
        assertEquals(AgentPhase.THINKING, reduce(start, AgentEvent.Thinking).phase)
    }

    @Test fun actingAddsLine() {
        val s = reduce(start, AgentEvent.Acting("탭: 설정"))
        assertEquals(AgentPhase.ACTING, s.phase)
        assertEquals(listOf("시작", "탭: 설정"), s.lines)
    }

    @Test fun logAddsLineKeepingPhase() {
        val s = reduce(start.copy(phase = AgentPhase.ACTING), AgentEvent.Log("hi"))
        assertEquals(AgentPhase.ACTING, s.phase)
        assertEquals(listOf("시작", "hi"), s.lines)
    }

    @Test fun usageLeavesStateUnchanged() {
        assertEquals(start, reduce(start, AgentEvent.Usage(1, 2, 3, 4)))
    }

    @Test fun finishedAndFailedGoIdleWithLine() {
        val f = reduce(start, AgentEvent.Finished("끝"))
        assertEquals(AgentPhase.IDLE, f.phase)
        assertEquals("완료: 끝", f.lines.last())
        val x = reduce(start, AgentEvent.Failed("앗"))
        assertEquals(AgentPhase.IDLE, x.phase)
        assertEquals("실패: 앗", x.lines.last())
    }

    @Test fun aFinishOnASignInScreenSaysWhatIsLeftToTheUser() {
        val wall = reduce(start, AgentEvent.Finished("로그인이 필요해요", loginWall = true))
        assertEquals(AgentPhase.IDLE, wall.phase)
        assertEquals("로그인이 필요해요 · 이 화면에서 마무리해 주세요", wall.lines.last())
    }

    @Test fun keepsOnlyLastThreeLines() {
        val s = withLine(withLine(withLine(start, "a"), "b"), "c")
        assertEquals(listOf("a", "b", "c"), s.lines)
    }

    @Test fun terminalEventClearsCard() {
        val s = reduce(start.copy(card = com.phoneuse.overlay.DockCard.HandOff("x", 1)), AgentEvent.Finished("k"))
        assertEquals(null, s.card)
    }

    @Test fun cancelledGoesIdleWithStoppedLine() {
        val s = reduce(start.copy(phase = AgentPhase.ACTING), AgentEvent.Cancelled)
        assertEquals(AgentPhase.IDLE, s.phase)
        assertEquals("중단됨", s.lines.last())
    }

    @Test fun aSearchKeepsEveryQueryItRan() {
        val s = reduce(start, AgentEvent.Searching(listOf("주말 전시", "국립현대미술관 예약"), "ws_1"))
        assertEquals("웹 검색: \"주말 전시\", \"국립현대미술관 예약\"", s.lines.last())
    }

    @Test fun aSearchWhoseQueriesAreNotInYetSaysItStarted() {
        val s = reduce(start, AgentEvent.Searching(emptyList(), "ws_1"))
        assertEquals("웹 검색 중…", s.lines.last())
    }

    @Test fun blankQueriesCountAsNoQuery() {
        assertEquals("웹 검색 중…", searchLine(listOf(" ", "")))
    }

    @Test fun theSourcesLineNamesTheSitesItFound() {
        val sources = listOf(
            Citation("네이버 지도", "https://map.naver.com/p/search/x"),
            Citation("중앙대", "https://www.cau.ac.kr/index.do"),
            Citation("같은 사이트", "https://map.naver.com/p/entry"),
        )
        assertEquals("웹 검색 완료 · 출처 3건 (map.naver.com, cau.ac.kr)", sourcesLine(sources))
        val s = reduce(start, AgentEvent.Sources(sources))
        assertEquals("웹 검색 완료 · 출처 3건 (map.naver.com, cau.ac.kr)", s.lines.last())
    }

    @Test fun aLongSourceListNamesTheFirstSixSitesAndTheFullCount() {
        val sources = (1..8).map { Citation("site $it", "https://site$it.example/page") }
        assertEquals(
            "웹 검색 완료 · 출처 8건 (site1.example, site2.example, site3.example, site4.example, site5.example, site6.example)",
            sourcesLine(sources),
        )
    }

    @Test fun noSourcesLeaveTheStateAlone() {
        assertEquals(start, reduce(start, AgentEvent.Sources(emptyList())))
        assertNull(sourcesLine(emptyList()))
    }
}
