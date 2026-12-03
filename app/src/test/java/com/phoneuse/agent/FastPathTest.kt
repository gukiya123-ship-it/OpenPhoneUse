package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FastPathTest {
    private val steps = listOf("탭: 검색", "입력: 무선 이어폰", "탭: 검색")

    @Test fun aMechanicalRouteIsStored() {
        val route = FastPath.route("com.coupang", steps, at = 1L)!!
        assertEquals("com.coupang", route.app)
        assertEquals(steps, route.steps)
        assertEquals(1, route.uses)
    }

    @Test fun aRouteThatSpendsIsNeverStored() {
        assertNull(FastPath.route("com.coupang", listOf("탭: 검색", "탭: 결제하기"), at = 1L))
        assertNull(FastPath.route("com.toss", listOf("탭: 송금", "입력: 10000"), at = 1L))
        assertNull(FastPath.route("com.coupang", listOf("탭: 장바구니", "탭: 주문하기"), at = 1L))
    }

    @Test fun aRouteOfOneStepIsNoShortcut() {
        assertNull(FastPath.route("com.coupang", listOf("탭: 검색"), at = 1L))
    }

    @Test fun aLongRouteIsCutAtTheLimit() {
        val many = (1..20).map { "탭: 항목 $it" }
        assertEquals(FastPath.MAX_STEPS, FastPath.route("com.app", many, at = 1L)!!.steps.size)
    }

    @Test fun theSameStepsMergeAndCountUses() {
        val first = FastPath.route("com.app", steps, at = 1L)!!
        val again = FastPath.keep(FastPath.keep(emptyList(), first), first)
        assertEquals(1, again.size)
        assertEquals(2, again.first().uses)
    }

    @Test fun bestMatchesTheTaskWords() {
        val search = FastPath.route("com.app", listOf("탭: 검색", "입력: 이어폰"), at = 1L)!!
        val cart = FastPath.route("com.app", listOf("탭: 장바구니", "탭: 보관함"), at = 2L)!!
        val routes = listOf(cart, search)
        assertEquals(search, FastPath.best(routes, "이어폰 사줘"))
        assertNull(FastPath.best(routes, "날씨 알려줘"))
    }

    @Test fun theMoreUsedRouteWinsOnATie() {
        val a = FastRoute("com.app", listOf("탭: 검색", "입력: 신발"), uses = 5, at = 1L)
        val b = FastRoute("com.app", listOf("탭: 검색", "입력: 신발 추천"), uses = 1, at = 2L)
        assertEquals(a, FastPath.best(listOf(b, a), "신발 검색"))
    }

    @Test fun theNoteOffersTheRouteAsOneBatch() {
        val note = FastPath.note(FastPath.route("com.app", steps, at = 1L)!!)!!
        assertTrue(note, note.contains("빠른 경로") || note.contains("Fast path"))
        assertTrue(note, note.contains("탭: 검색 → 입력: 무선 이어폰 → 탭: 검색"))
        assertTrue(note, note.contains("batch"))
    }

    @Test fun aStepWithoutAMechanicalVerbIsNotReusable() {
        assertTrue(FastPath.reusable("탭: 검색"))
        assertTrue(FastPath.reusable("스크롤: 목록"))
        assertFalse(FastPath.reusable("카드를 선택했다"))
        assertFalse(FastPath.reusable("탭: 결제하기"))
    }
}
