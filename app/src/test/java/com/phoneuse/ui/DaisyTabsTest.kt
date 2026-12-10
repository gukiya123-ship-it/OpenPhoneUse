package com.phoneuse.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bottom bar's three tabs: their order, their screens, and when the bar is on screen at all. */
class DaisyTabsTest {

    @Test fun theBarHasExactlyThreeTabsInOrder() {
        assertEquals(3, DaisyTabs.order.size)
        assertEquals(listOf(MainTab.CHAT, MainTab.EXPLORE, MainTab.MINE), DaisyTabs.order)
        // Chat is home, so it is the first tab.
        assertEquals(MainTab.CHAT, DaisyTabs.order.first())
    }

    @Test fun eachTabOpensItsOwnScreen() {
        assertEquals(Screen.CHAT, DaisyTabs.root(MainTab.CHAT))
        assertEquals(Screen.EXPLORE, DaisyTabs.root(MainTab.EXPLORE))
        assertEquals(Screen.MINE, DaisyTabs.root(MainTab.MINE))
        for (tab in DaisyTabs.order) assertEquals(tab, DaisyTabs.tabOf(DaisyTabs.root(tab)))
    }

    @Test fun theBarShowsOnTabRootsOnly() {
        assertTrue(DaisyTabs.showsBar(Screen.CHAT))
        assertTrue(DaisyTabs.showsBar(Screen.EXPLORE))
        assertTrue(DaisyTabs.showsBar(Screen.MINE))
        // A pushed screen covers the bar, so the settings and every other list keep their whole height.
        for (screen in listOf(
            Screen.SETTINGS, Screen.USAGE, Screen.MEMORY, Screen.CONNECTORS, Screen.DIGEST,
            Screen.ROUTINES, Screen.NUDGES,
        )) {
            assertFalse("bar shown on $screen", DaisyTabs.showsBar(screen))
            assertNull(DaisyTabs.tabOf(screen))
        }
    }

    @Test fun theBarKeepsTheTabAPushedScreenWasOpenedFrom() {
        // Settings opened from the hub comes back to the hub, so the bar still highlights it.
        assertEquals(MainTab.MINE, DaisyTabs.selected(Screen.ROUTINES, MainTab.MINE))
        assertEquals(MainTab.EXPLORE, DaisyTabs.selected(Screen.ROUTINES, MainTab.EXPLORE))
        // On a root the screen itself decides.
        assertEquals(MainTab.CHAT, DaisyTabs.selected(Screen.CHAT, MainTab.MINE))
        assertEquals(MainTab.MINE, DaisyTabs.selected(Screen.MINE, MainTab.CHAT))
    }

    @Test fun tappingTheOpenTabChangesNothing() {
        assertTrue(DaisyTabs.reselects(MainTab.EXPLORE, MainTab.EXPLORE))
        assertFalse(DaisyTabs.reselects(MainTab.CHAT, MainTab.MINE))
    }

    @Test fun backFromExploreAndTheHubReturnsToTheChat() {
        assertEquals(Screen.CHAT, DaisyTabs.backTarget(Screen.EXPLORE))
        assertEquals(Screen.CHAT, DaisyTabs.backTarget(Screen.MINE))
        // The chat is home: back there leaves the app, as it did before the bar existed.
        assertNull(DaisyTabs.backTarget(Screen.CHAT))
    }

    @Test fun theLabelsAreTheProductNames() {
        // Tests run in Korean (app/build.gradle.kts pins user.language=ko).
        assertEquals("채팅", DaisyTabs.label(MainTab.CHAT))
        assertEquals("둘러보기", DaisyTabs.label(MainTab.EXPLORE))
        assertEquals("나의 데이지", DaisyTabs.label(MainTab.MINE))
    }
}
