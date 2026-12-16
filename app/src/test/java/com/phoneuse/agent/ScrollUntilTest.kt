package com.phoneuse.agent

import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollUntilTest {
    private fun node(text: String?, top: Int, actionable: Boolean = true, visible: Boolean = true) = UiNode(
        windowId = 0, path = listOf(top), className = "android.widget.TextView", text = text,
        contentDescription = null, hint = null, viewId = null,
        bounds = Bounds(0, top, 1080, top + 180), clickable = actionable, visibleToUser = visible,
    )

    private fun screen(vararg nodes: UiNode, pkg: String = "com.daangn"): CompressedScreen =
        TreeCompressor.compress(ScreenSnapshot(pkg, 1080, 2400, nodes.toList()))

    private fun q(vararg words: String, exclude: List<String> = emptyList()) =
        ScrollUntil.Query.of(words.toList(), null, exclude)

    @Test fun matchesIgnoringSpacingAndCase() {
        val s = screen(node("아이폰15 프로 256GB", 400), node("갤럭시 S26", 700), node("iPhone 15 Pro", 1000))
        val hit = ScrollUntil.match(s, q("아이폰 15"))
        assertNotNull(hit)
        assertTrue(hit!!.label, hit.label.contains("아이폰15"))
        // The words are matched without their spacing, so the way the screen writes them does not matter.
        assertEquals("iPhone 15 Pro", ScrollUntil.match(s, q("IPHONE 15"))?.label)
        assertNotNull(ScrollUntil.match(s, q("iphone15pro")))
    }

    @Test fun skipsExcludedLabels() {
        val s = screen(node("아이폰 15 광고", 300), node("아이폰 15 프로", 600))
        val hit = ScrollUntil.match(s, q("아이폰 15", exclude = listOf("광고")))
        assertNotNull(hit)
        assertTrue(hit!!.label, hit.label.contains("프로"))
    }

    @Test fun excludedAloneMeansNoMatch() {
        val s = screen(node("아이폰 15 · 판매완료", 300))
        assertNull(ScrollUntil.match(s, q("아이폰 15", exclude = listOf("판매완료"))))
    }

    @Test fun prefersTheTappableCardOverItsCaption() {
        // A caption above the card has the same words; the card below it is what a finger would tap.
        val s = screen(node("아이폰 15 프로", 100, actionable = false), node("아이폰 15 프로", 500))
        val hit = ScrollUntil.match(s, q("아이폰 15 프로"))
        assertNotNull(hit)
        assertTrue(hit!!.actionable)
        assertEquals(500 + 90, hit.y)
    }

    @Test fun exactLabelBeatsAContainingOne() {
        val s = screen(node("아이폰 15 프로 케이스", 200), node("아이폰 15", 800))
        val hit = ScrollUntil.match(s, q("아이폰 15"))
        assertEquals("아이폰 15", hit?.label)
    }

    @Test fun regexMatchesTheLabel() {
        val s = screen(node("맥북 프로 14 M5", 300))
        assertNotNull(ScrollUntil.match(s, ScrollUntil.Query.of(emptyList(), "맥북.*M5", emptyList())))
    }

    @Test fun hiddenElementsAreNotMatches() {
        val s = screen(node("아이폰 15", 300, visible = false))
        assertNull(ScrollUntil.match(s, q("아이폰 15")))
    }

    @Test fun anItemAlreadyOnScreenCostsNoSwipe() = runTest {
        val first = screen(node("아이폰 15", 400))
        var swipes = 0
        val r = ScrollUntil.run(q("아이폰 15"), "down", 12, read = { first }, swipe = { swipes++; true }, pause = {})
        assertEquals(0, r.swipes)
        assertEquals(0, swipes)
        assertNotNull(r.found)
        assertTrue(r.report(), r.report().startsWith("FOUND: [1]"))
    }

    @Test fun findsTheItemAfterSomeSwipes() = runTest {
        val screens = listOf(
            screen(node("갤럭시 S26", 300)),
            screen(node("픽셀 11", 300)),
            screen(node("갤럭시 S26", 300), node("아이폰 15 프로", 900)),
        )
        var i = 0
        val r = ScrollUntil.run(q("아이폰 15"), "down", 12, read = { screens[i++] }, swipe = { true }, pause = {})
        assertEquals(2, r.swipes)
        assertEquals("아이폰 15 프로", r.found?.label)
        assertTrue(r.report(), r.report().contains("after 2 swipes"))
        // The first two screens are collected as passed, so the model can still choose from them.
        assertTrue(r.seen.toString(), r.seen.contains("갤럭시 S26"))
    }

    @Test fun stopsWhenTheListEnds() = runTest {
        val same = screen(node("갤럭시 S26", 300))
        var swipes = 0
        val r = ScrollUntil.run(q("아이폰"), "down", 20, read = { same }, swipe = { swipes++; true }, pause = {})
        assertEquals(ScrollUntil.STALL_LIMIT, swipes)
        assertEquals(ScrollUntil.End.ListEnd, r.end)
        assertTrue(r.report(), r.report().startsWith("NOT FOUND"))
        assertTrue(r.report(), r.report().contains("갤럭시 S26"))
    }

    @Test fun stopsAtTheSwipeLimit() = runTest {
        var n = 0
        val r = ScrollUntil.run(
            q("없는 물건"), "down", 5,
            read = { screen(node("항목 ${n}", 300)) },
            swipe = { n++; true },
            pause = {},
        )
        assertEquals(5, r.swipes)
        assertEquals(ScrollUntil.End.SwipeLimit, r.end)
        assertTrue(r.report(), r.report().contains("max_swipes"))
    }

    @Test fun stopsWhenTheScreenWillNotScroll() = runTest {
        val r = ScrollUntil.run(q("아이폰"), "down", 5, read = { screen(node("갤럭시", 300)) }, swipe = { false }, pause = {})
        assertEquals(ScrollUntil.End.CannotScroll, r.end)
        assertEquals(0, r.swipes)
        assertTrue(r.report(), r.report().contains("did not scroll"))
    }

    @Test fun swipeLimitIsClampedToTheMaximum() = runTest {
        var n = 0
        val r = ScrollUntil.run(
            q("없음"), "down", 10_000,
            read = { screen(node("항목 ${n}", 300)) },
            swipe = { n++; true },
            pause = {},
        )
        assertEquals(ScrollUntil.MAX_SWIPES, r.swipes)
        assertEquals(ScrollUntil.End.SwipeLimit, r.end)
    }

    @Test fun emptyQueryIsRefused() {
        val e = runCatching { ScrollUntil.queryOf(emptyList(), "  ", emptyList()) }.exceptionOrNull()
        assertTrue(e is ArgException)
    }

    @Test fun badRegexIsRefused() {
        val e = runCatching { ScrollUntil.queryOf(emptyList(), "([", emptyList()) }.exceptionOrNull()
        assertTrue(e is ArgException)
        assertTrue(e!!.message!!.contains("regex"))
    }

    @Test fun scanKeepsItemsWithoutDuplicates() {
        val s = screen(node("갤럭시 S26", 100), node("갤럭시 S26", 400), node("픽셀 11", 700), node("아이폰 15", 1000))
        val seen = ScrollUntil.scan(s, q("아이폰 15"))
        assertEquals(listOf("갤럭시 S26", "픽셀 11"), seen)
    }

    @Test fun theFastActionCrossesScreensWithoutFingerSwipes() = runTest {
        val screens = listOf(
            screen(node("갤럭시 S26", 300)),
            screen(node("픽셀 11", 300)),
            screen(node("아이폰 15 프로", 900)),
        )
        var i = 0
        var actions = 0
        var swipes = 0
        var slow = 0
        var fast = 0
        val r = ScrollUntil.run(
            q("아이폰 15"), "down", 12,
            read = { screens[i++] },
            swipe = { swipes++; true },
            pause = { slow++ },
            action = { actions++; true },
            fastPause = { fast++ },
        )
        assertEquals(2, r.swipes)
        assertEquals("아이폰 15 프로", r.found?.label)
        assertEquals(2, actions)
        assertEquals(0, swipes)
        assertEquals(0, slow)
        assertEquals(2, fast)
    }

    @Test fun aRefusedActionFallsBackToTheSwipeForTheRestOfTheSearch() = runTest {
        val screens = listOf(
            screen(node("갤럭시 S26", 300)),
            screen(node("픽셀 11", 300)),
            screen(node("아이폰 15 프로", 900)),
        )
        var i = 0
        var actions = 0
        var swipes = 0
        var slow = 0
        var fast = 0
        val r = ScrollUntil.run(
            q("아이폰 15"), "down", 12,
            read = { screens[i++] },
            swipe = { swipes++; true },
            pause = { slow++ },
            action = { actions++; false },
            fastPause = { fast++ },
        )
        assertEquals(2, r.swipes)
        assertEquals("아이폰 15 프로", r.found?.label)
        // The action is tried once; after its refusal the finger swipe carries every remaining step.
        assertEquals(1, actions)
        assertEquals(2, swipes)
        assertEquals(2, slow)
        assertEquals(0, fast)
    }

    @Test fun theActionPathStopsAtTheEndOfTheList() = runTest {
        val same = screen(node("갤럭시 S26", 300))
        var actions = 0
        val r = ScrollUntil.run(
            q("아이폰"), "down", 20,
            read = { same }, swipe = { true }, pause = {},
            action = { actions++; true }, fastPause = {},
        )
        assertEquals(ScrollUntil.STALL_LIMIT, actions)
        assertEquals(ScrollUntil.End.ListEnd, r.end)
    }

    @Test fun theFastPauseIsMuchShorterThanTheSwipePause() {
        assertEquals(70L, ScrollUntil.FAST_SETTLE_MS)
        assertEquals(80L, ScrollUntil.SETTLE_MS)
        assertTrue(ScrollUntil.FAST_SETTLE_MS < ScrollUntil.SETTLE_MS)
    }
}
