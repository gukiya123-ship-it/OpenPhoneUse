package com.phoneuse.overlay

import com.phoneuse.screen.Bounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules of the click-through guide layer (v0.0.73): a mark is a box, a pointer, an underline or a ring; it lives
 * its own few seconds and then goes; a new set replaces the old one so nothing points at a screen that has moved on;
 * a ring joins what is already up, because taps come in a row.
 */
class GuideMarksTest {

    private var clock = 1_000L

    private fun sheet() = GuideSheet { clock }

    @Test fun aBoxKeepsItsNumberLabelAndPlace() {
        val mark = GuideItem.box(Bounds(100, 200, 400, 260), "로그인", number = 3)
        assertEquals(GuideKind.BOX, mark.kind)
        assertEquals(3, mark.number)
        assertEquals("로그인", mark.text)
        assertEquals(250, mark.x)
        assertEquals(230, mark.y)
        assertFalse(mark.expired(1_000L))
    }

    @Test fun aPointSitsOnItsOwnSpot() {
        // A point's bounds are empty (left == right), so x/y must still be the point itself, not the centre of nothing.
        val mark = GuideItem.point(120, 340, "여기")
        assertEquals(120, mark.x)
        assertEquals(340, mark.y)
        assertEquals(GuideItem.DEFAULT_TTL, mark.ttlMs)
    }

    @Test fun marksExpireOnTheirOwnClock() {
        val s = sheet()
        val up = s.show(listOf(GuideItem.box(Bounds(0, 0, 10, 10), "a"), GuideItem.point(5, 5, "b")), at = clock)
        assertEquals(2, up.size)
        clock += GuideItem.DEFAULT_TTL - 1
        assertEquals(2, s.live().size)
        clock += 2
        assertTrue(s.live().isEmpty())
        assertTrue(s.isEmpty())
    }

    @Test fun aRingLivesShorterThanABoxAndJoinsWhatIsUp() {
        val s = sheet()
        s.show(listOf(GuideItem.box(Bounds(0, 0, 10, 10), "a")), at = clock)
        s.show(listOf(GuideItem.ripple(50, 60)), at = clock, replace = false)
        assertEquals(2, s.live(clock).size)
        clock += GuideItem.RIPPLE_TTL + 1
        val after = s.live(clock)
        assertEquals(1, after.size)
        assertEquals(GuideKind.BOX, after.single().kind)
    }

    @Test fun aNewSetReplacesTheOldOne() {
        val s = sheet()
        s.show(listOf(GuideItem.box(Bounds(0, 0, 10, 10), "old")), at = clock)
        s.show(listOf(GuideItem.point(1, 2, "new")), at = clock)
        val live = s.live(clock)
        assertEquals(1, live.size)
        assertEquals("new", live.single().text)
    }

    @Test fun theLongestLabelIsCutAndBlankLabelsAreDropped() {
        assertEquals(null, GuideItem.clean("   "))
        assertEquals("ok", GuideItem.clean("  ok  "))
        val long = "가".repeat(GuideItem.MAX_TEXT + 20)
        val cut = GuideItem.clean(long)!!
        assertTrue(cut.length <= GuideItem.MAX_TEXT + 1)
        assertTrue(cut.endsWith("…"))
    }

    @Test fun noMoreThanTheCapIsShown() {
        val s = sheet()
        val many = (1..GuideItem.MAX_MARKS + 5).map { GuideItem.box(Bounds(it, it, it + 10, it + 10), "n$it") }
        assertEquals(GuideItem.MAX_MARKS, s.show(many, at = clock).size)
    }

    @Test fun theNextExpirySaysWhenToRepaint() {
        val s = sheet()
        assertEquals(-1L, s.nextExpiry(clock))
        s.show(listOf(GuideItem.box(Bounds(0, 0, 1, 1), "a")), at = clock)
        assertEquals(GuideItem.DEFAULT_TTL, s.nextExpiry(clock))
        clock += 1_000
        assertEquals(GuideItem.DEFAULT_TTL - 1_000, s.nextExpiry(clock))
    }

    @Test fun aMarkFadesOverItsOwnLife() {
        val mark = GuideItem.box(Bounds(0, 0, 10, 10), "a", at = 1_000L)
        assertEquals(0f, mark.age(1_000L))
        assertEquals(0.5f, mark.age(1_000L + GuideItem.DEFAULT_TTL / 2))
        assertEquals(1f, mark.age(1_000L + GuideItem.DEFAULT_TTL * 3))
    }
}
