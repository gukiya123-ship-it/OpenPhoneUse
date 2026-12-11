package com.phoneuse.macro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroFormatTest {

    private fun macro() = Macro(
        id = "m1",
        title = "쿠팡에서 무선 이어폰 검색 | 20초",
        packageName = "com.coupang.mobile",
        appLabel = "쿠팡",
        screen = listOf("홈", "검색", "장바구니"),
        steps = listOf(
            MacroStep("open", packageName = "com.coupang.mobile"),
            MacroStep("tap", label = "검색", x = 0.5f, y = 0.12f),
            MacroStep("type", label = "검색어를 입력하세요", text = "무선 이어폰", key = "submit"),
        ),
        createdAt = 1_700_000_000_000,
        runs = 2,
        recordedMs = 900,
    )

    @Test fun aRouteSurvivesTheFile() {
        val read = MacroFormat.parse(MacroFormat.render(macro())).getOrThrow()
        assertEquals(macro().copy(id = read.id), read)
    }

    @Test fun separatorsAndNewlinesCannotBreakTheFile() {
        val weird = macro().copy(title = "a|b,c\nd", steps = listOf(MacroStep("tap", label = "x|y,z")))
        val read = MacroFormat.parse(MacroFormat.render(weird)).getOrThrow()
        assertEquals("a|b,c d", read.title)
        assertEquals("x|y,z", read.steps.single().label)
        assertEquals(1, read.steps.size)
    }

    @Test fun aBrokenFileIsRefusedNotGuessed() {
        assertTrue(MacroFormat.parse("").isFailure)
        assertTrue(MacroFormat.parse("hello").isFailure)
        assertTrue(MacroFormat.parse("M|1|id|title|pkg|app|0|0|0|0|").isFailure)
    }
}

class MacroRecorderTest {

    private fun button(text: String, y: Int) = com.phoneuse.screen.UiNode(
        windowId = 0, path = listOf(y), className = "android.widget.Button", text = text,
        contentDescription = null, hint = null, viewId = null,
        bounds = com.phoneuse.screen.Bounds(100, y, 300, y + 60), clickable = true,
    )

    private fun screen(vararg labels: String) = com.phoneuse.screen.ScreenSnapshot(
        "com.coupang.mobile", 1080, 2400,
        labels.mapIndexed { i, l -> button(l, 100 + i * 100) },
    )

    private fun clear() {
        MacroRecorderHub.cancel()
    }

    @Test fun aFinishedRouteWithTwoStepsBecomesAMacro() {
        clear()
        val pre = com.phoneuse.screen.TreeCompressor.compress(screen("홈", "검색"))
        MacroRecorderHub.note("tap", 2, null, null, null, null, null, null, pre, null)
        MacroRecorderHub.note("type_text", 1, "무선 이어폰", null, null, null, null, null, pre, null)
        org.junit.Assert.assertEquals(2, MacroRecorderHub.stepCount())
        val macro = MacroRecorderHub.commit("쿠팡에서 무선 이어폰 검색")
        assertNotNull(macro)
        assertEquals("com.coupang.mobile", macro!!.packageName)
        assertEquals(2, macro.steps.size)
        assertEquals("검색", macro.steps[0].label)
        assertEquals("무선 이어폰", macro.steps[1].text)
        assertTrue(macro.screen.contains("홈"))
    }

    @Test fun oneTapIsNotWorthAButton() {
        clear()
        val pre = com.phoneuse.screen.TreeCompressor.compress(screen("홈", "검색"))
        MacroRecorderHub.note("tap", 2, null, null, null, null, null, null, pre, null)
        assertNull(MacroRecorderHub.commit("쿠팡 검색"))
    }

    @Test fun theRecordingIsDroppedAfterACommit() {
        clear()
        val pre = com.phoneuse.screen.TreeCompressor.compress(screen("홈", "검색"))
        MacroRecorderHub.note("tap", 2, null, null, null, null, null, null, pre, null)
        MacroRecorderHub.note("scroll", null, null, "down", null, null, null, null, pre, null)
        assertNotNull(MacroRecorderHub.commit("스크롤"))
        assertNull(MacroRecorderHub.commit("한 번 더"))
    }
}

class MacroPlayerTest {

    private fun button(text: String, y: Int) = com.phoneuse.screen.UiNode(
        windowId = 0, path = listOf(y), className = "android.widget.Button", text = text,
        contentDescription = null, hint = null, viewId = null,
        bounds = com.phoneuse.screen.Bounds(100, y, 300, y + 60), clickable = true,
    )

    private fun screen(pkg: String, vararg labels: String) = com.phoneuse.screen.ScreenSnapshot(
        pkg, 1080, 2400, labels.mapIndexed { i, l -> button(l, 100 + i * 100) },
    )

    private fun macro(screen: List<String>) = Macro(
        id = "m1", title = "쿠팡 검색", packageName = "com.coupang.mobile", appLabel = "쿠팡",
        screen = screen,
        steps = listOf(MacroStep("open", packageName = "com.coupang.mobile"), MacroStep("tap", label = "검색")),
        createdAt = 1,
    )

    @Test fun theSameScreenMayRun() {
        val live = com.phoneuse.screen.TreeCompressor.compress(screen("com.coupang.mobile", "홈", "검색", "장바구니"))
        assertTrue(MacroPlayer.matches(macro(listOf("홈", "검색")), live))
    }

    @Test fun anotherAppOrAScreenWithoutItsLabelsMayNot() {
        val other = com.phoneuse.screen.TreeCompressor.compress(screen("com.other", "홈", "검색"))
        assertFalse(MacroPlayer.matches(macro(listOf("홈", "검색")), other))
        val changed = com.phoneuse.screen.TreeCompressor.compress(screen("com.coupang.mobile", "로그인", "비밀번호"))
        assertFalse(MacroPlayer.matches(macro(listOf("홈", "검색")), changed))
    }

    @Test fun aRouteStartsByOpeningItsApp() {
        val device = com.phoneuse.agent.FakeDeviceController(listOf(screen("com.coupang.mobile", "홈", "검색")))
        val result = kotlinx.coroutines.runBlocking { MacroPlayer.play(device, macro(emptyList())) }
        assertTrue(result.reason, result.ok)
        assertTrue(device.calls.any { it.startsWith("launchApp(com.coupang.mobile") })
        assertTrue(device.calls.any { it.startsWith("tap(") || it.startsWith("click(") })
    }

    @Test fun aChangedScreenIsGivenToTheModelInsteadOfGuessed() {
        val device = com.phoneuse.agent.FakeDeviceController(listOf(screen("com.other", "로그인", "비밀번호")))
        val result = kotlinx.coroutines.runBlocking { MacroPlayer.play(device, macro(listOf("홈", "검색"))) }
        assertFalse(result.ok)
        assertTrue(device.calls.none { it.startsWith("tap(") })
    }
}
