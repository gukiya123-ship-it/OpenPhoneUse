package com.phoneuse.service

import com.phoneuse.screen.Bounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which view an unnamed accessibility scroll moves (v0.0.70): the largest visible scrollable in the window tree. */
class ScrollPickTest {
    private fun c(
        b: Bounds,
        depth: Int = 1,
        order: Int = 0,
        scrollable: Boolean = true,
        visible: Boolean = true,
    ) = ScrollPick.Candidate(b, depth, order, scrollable, visible)

    @Test fun theLargestVisibleScrollableWins() {
        val root = c(Bounds(0, 0, 1080, 2400), depth = 0, order = 0, scrollable = false)
        val small = c(Bounds(0, 400, 1080, 700), depth = 3, order = 1)
        val list = c(Bounds(0, 200, 1080, 2300), depth = 2, order = 2)
        assertEquals(2, ScrollPick.choose(listOf(root, small, list), "down"))
    }

    @Test fun hiddenUnscrollableAndEmptyNodesAreIgnored() {
        val hidden = c(Bounds(0, 0, 1080, 2400), order = 0, visible = false)
        val fixed = c(Bounds(0, 0, 1080, 2400), order = 1, scrollable = false)
        val empty = c(Bounds(0, 0, 0, 0), order = 2)
        assertNull(ScrollPick.choose(listOf(hidden, fixed, empty), "down"))
        val visible = c(Bounds(0, 100, 1080, 900), order = 3)
        assertEquals(3, ScrollPick.choose(listOf(hidden, fixed, empty, visible), "down"))
    }

    @Test fun aVerticalScrollPrefersATallListOverAWiderCarousel() {
        // The carousel has the larger area but is wider than tall; the list is taller than wide.
        val carousel = c(Bounds(0, 200, 1080, 1100), order = 0) // 1080 x 900 = 972,000
        val list = c(Bounds(90, 200, 990, 1200), order = 1) // 900 x 1000 = 900,000
        assertEquals(1, ScrollPick.choose(listOf(carousel, list), "down"))
        assertEquals(1, ScrollPick.choose(listOf(carousel, list), "up"))
        assertEquals(0, ScrollPick.choose(listOf(carousel, list), "right"))
        assertEquals(0, ScrollPick.choose(listOf(carousel, list), "left"))
    }

    @Test fun withoutAMatchingOrientationTheLargestScrollableIsStillUsed() {
        val wide = c(Bounds(0, 0, 1080, 400), order = 0)
        assertEquals(0, ScrollPick.choose(listOf(wide), "down"))
        val narrowSmall = c(Bounds(100, 0, 300, 1000), order = 1)
        // A vertical candidate exists, so a down scroll takes it even though the wide one is larger...
        assertEquals(1, ScrollPick.choose(listOf(wide, narrowSmall), "down"))
        // ...while a sideways scroll takes the wide one.
        assertEquals(0, ScrollPick.choose(listOf(wide, narrowSmall), "right"))
    }

    @Test fun equalSizesPreferTheEarlierOuterNodeAndAreaCountsOnlyRealBounds() {
        val outer = c(Bounds(0, 0, 1080, 2400), depth = 1, order = 0)
        val inner = c(Bounds(0, 0, 1080, 2400), depth = 2, order = 1)
        assertEquals(0, ScrollPick.choose(listOf(outer, inner), "down"))
        assertEquals(0L, ScrollPick.area(Bounds(10, 10, 10, 500)))
        assertEquals(2_592_000L, ScrollPick.area(Bounds(0, 0, 1080, 2400)))
    }
}
