package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** scroll_until as the model calls it: one step that finds an item down a long list, or reports it is not there. */
class ScrollUntilToolTest {
    private fun item(text: String, top: Int) = UiNode(
        windowId = 0, path = listOf(top), className = "android.widget.TextView", text = text,
        contentDescription = null, hint = null, viewId = null,
        bounds = Bounds(0, top, 1080, top + 180), clickable = true,
    )

    private fun snap(vararg labels: String) = ScreenSnapshot(
        "com.daangn", 1080, 2400, labels.mapIndexed { i, l -> item(l, 200 + i * 300) },
    )

    private fun screenOf(s: ScreenSnapshot): CompressedScreen = TreeCompressor.compress(s)

    private fun call(name: String, args: String) = InputItem.FunctionCall("c1", name, args)

    @Test fun findsTheItemAndReturnsItsElement() = runTest {
        val first = snap("갤럭시 S26", "픽셀 11")
        val found = snap("갤럭시 S26", "아이폰 15 프로 256GB")
        val device = FakeDeviceController(listOf(first, found))
        val ex = ToolExecutor(device, FakeUserGate(), confirmSend = true)
        val r = ex.execute(call("scroll_until", """{"keywords":["아이폰 15"]}"""), screenOf(first))
        assertTrue(r.output, r.output.startsWith("FOUND: [2]"))
        assertTrue(r.output, r.output.contains("아이폰 15 프로"))
        assertTrue(device.calls.toString(), device.calls.contains("scroll(screen,down)"))
        assertNotNull(r.screen)
        assertEquals(2, r.screen!!.elements.size)
    }

    @Test fun aScrollSettlesWithTheShorterScrollWait() {
        // v0.0.70: scroll and scroll_until move the list themselves, so their settle uses SettleKind.SCROLL.
        val ex = ToolExecutor(FakeDeviceController(listOf(snap("갤럭시 S26"))), FakeUserGate(), confirmSend = true)
        assertEquals(SettleKind.SCROLL, ex.settleKind("scroll", null))
        assertEquals(SettleKind.SCROLL, ex.settleKind("scroll_until", null))
        assertEquals(SettleKind.ACTION, ex.settleKind("tap", null))
    }

    @Test fun reportsWhatItPassedWhenTheListEnds() = runTest {
        val same = snap("갤럭시 S26", "픽셀 11")
        val device = FakeDeviceController(listOf(same, same, same))
        val ex = ToolExecutor(device, FakeUserGate(), confirmSend = true)
        val r = ex.execute(call("scroll_until", """{"keywords":["아이폰"],"max_swipes":6}"""), screenOf(same))
        assertTrue(r.output, r.output.startsWith("NOT FOUND"))
        assertTrue(r.output, r.output.contains("갤럭시 S26"))
        assertEquals(2, device.calls.count { it == "scroll(screen,down)" })
    }

    @Test fun anUpwardSearchScrollsUp() = runTest {
        val first = snap("갤럭시 S26")
        val found = snap("아이폰 15")
        val device = FakeDeviceController(listOf(first, found))
        val ex = ToolExecutor(device, FakeUserGate(), confirmSend = true)
        ex.execute(call("scroll_until", """{"keywords":["아이폰 15"],"direction":"up"}"""), screenOf(first))
        assertTrue(device.calls.toString(), device.calls.contains("scroll(screen,up)"))
    }

    @Test fun theExcludedLabelIsSkipped() = runTest {
        val first = snap("아이폰 15 · 판매완료", "갤럭시 S26")
        val found = snap("아이폰 15 케이스", "아이폰 15")
        val device = FakeDeviceController(listOf(first, found))
        val ex = ToolExecutor(device, FakeUserGate(), confirmSend = true)
        val r = ex.execute(
            call("scroll_until", """{"keywords":["아이폰 15"],"exclude_keywords":["판매완료","케이스"]}"""),
            screenOf(first),
        )
        assertTrue(r.output, r.output.contains("\"아이폰 15\""))
    }

    @Test fun aQueryWithoutWordsIsRefusedWithoutScrolling() = runTest {
        val base = snap("갤럭시 S26")
        val device = FakeDeviceController(listOf(base))
        val ex = ToolExecutor(device, FakeUserGate(), confirmSend = true)
        val r = ex.execute(call("scroll_until", """{"max_swipes":3}"""), screenOf(base))
        assertTrue(r.output, r.output.startsWith("ERROR: invalid arguments"))
        assertTrue(r.output, r.output.contains("keywords"))
        assertTrue(device.calls.none { it.startsWith("scroll") })
    }

    @Test fun aBadDirectionIsRefused() = runTest {
        val base = snap("갤럭시 S26")
        val device = FakeDeviceController(listOf(base))
        val ex = ToolExecutor(device, FakeUserGate(), confirmSend = true)
        val r = ex.execute(call("scroll_until", """{"keywords":["x"],"direction":"sideways"}"""), screenOf(base))
        assertTrue(r.output, r.output.contains("direction must be one of"))
    }

    @Test fun aRegexFindsTheItem() = runTest {
        val first = snap("갤럭시 S26")
        val found = snap("맥북 프로 14 M5")
        val device = FakeDeviceController(listOf(first, found))
        val ex = ToolExecutor(device, FakeUserGate(), confirmSend = true)
        val r = ex.execute(call("scroll_until", """{"regex":"맥북.*M5"}"""), screenOf(first))
        assertTrue(r.output, r.output.startsWith("FOUND"))
        assertTrue(r.output, r.output.contains("맥북 프로"))
    }
}
