package com.phoneuse.ui

/**
 * Which of the four bottom tabs a screen is: the chat, things to explore, what the chat and the phone kept, or me.
 * The order here is the order of the bar, of back handling and of the tests.
 */
enum class MainTab {
    CHAT,
    EXPLORE,
    ARCHIVE,
    MINE,
}

/**
 * The screens the app shows, and which bottom tab each belongs to. A screen with a tab is a tab's root: the
 * bottom bar sits under it. A screen with no tab (settings, the vault, the routines list, …) is pushed over a tab
 * and covers the bar until back returns to that tab.
 */
internal enum class Screen(val tab: MainTab?) {
    CHAT(MainTab.CHAT),
    EXPLORE(MainTab.EXPLORE),
    ARCHIVE(MainTab.ARCHIVE),
    MINE(MainTab.MINE),
    SETTINGS(null),
    USAGE(null),
    TOKENS(null),
    VAULT(null),
    MEMORY(null),
    CONNECTORS(null),
    DIGEST(null),
    ROUTINES(null),
    SCHEDULES(null),
    NUDGES(null),
}

/**
 * The bottom navigation: the four places the app is entered from, kept in one order for the bar, the back
 * handling and the tests. Chat is home, so tapping a tab always lands on its root; tapping the tab already open
 * leaves the screen where it is (the bar only shows on roots, so there is nowhere else to go).
 */
internal object DaisyTabs {
    val order: List<MainTab> = listOf(MainTab.CHAT, MainTab.EXPLORE, MainTab.ARCHIVE, MainTab.MINE)

    fun label(tab: MainTab): String = when (tab) {
        MainTab.CHAT -> com.phoneuse.i18n.tr("Chat", "채팅")
        MainTab.EXPLORE -> com.phoneuse.i18n.tr("Explore", "둘러보기")
        MainTab.ARCHIVE -> com.phoneuse.i18n.tr("Archive", "보관함")
        MainTab.MINE -> com.phoneuse.i18n.tr("Me", "마이")
    }

    /** The screen a tab opens. */
    fun root(tab: MainTab): Screen = when (tab) {
        MainTab.CHAT -> Screen.CHAT
        MainTab.EXPLORE -> Screen.EXPLORE
        MainTab.ARCHIVE -> Screen.ARCHIVE
        MainTab.MINE -> Screen.MINE
    }

    /** The tab a screen belongs to; null for a pushed screen, which shows no bar. */
    fun tabOf(screen: Screen): MainTab? = screen.tab

    /** Whether the bottom bar belongs under this screen. */
    fun showsBar(screen: Screen): Boolean = screen.tab != null

    /** What the bar highlights: the screen's own tab, or the one the user came from. */
    fun selected(screen: Screen, current: MainTab): MainTab = screen.tab ?: current

    /** Tapping the tab that is already open: nothing to change, the screen stays. */
    fun reselects(current: MainTab, tapped: MainTab): Boolean = current == tapped

    /**
     * Where back goes from a tab root: every other tab returns to the chat, and the chat is the app's home (back
     * there leaves the app, as before).
     */
    fun backTarget(screen: Screen): Screen? = when (screen) {
        Screen.EXPLORE, Screen.ARCHIVE, Screen.MINE -> Screen.CHAT
        else -> null
    }
}
