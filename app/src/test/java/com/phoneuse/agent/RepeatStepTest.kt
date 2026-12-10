package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** An identical step sent to a screen that never moves is refused instead of run again (see ToolExecutor). */
class RepeatStepTest {
    private fun button(text: String, y: Int) = UiNode(
        windowId = 0, path = listOf(y), className = "android.widget.Button", text = text,
        contentDescription = null, hint = null, viewId = null,
        bounds = Bounds(100, y, 300, y + 60), clickable = true,
    )

    private val stuck = ScreenSnapshot("com.app", 1080, 2400, listOf(button("닫기", 100), button("목록", 200)))

    private fun call(name: String, args: String) = InputItem.FunctionCall("c1", name, args)

    @Test fun theThirdIdenticalStepOnAnUnchangedScreenIsNotRun() = runTest {
        val dev = FakeDeviceController(listOf(stuck))
        val ex = ToolExecutor(dev, FakeUserGate())
        val screen = TreeCompressor.compress(stuck)
        repeat(2) { ex.execute(call("tap", """{"index":2}"""), screen) }
        val third = ex.execute(call("tap", """{"index":2}"""), screen)
        assertTrue(third.output, third.output.startsWith("STOPPED: this same control"))
        assertTrue(third.output, third.output.contains("press_key back"))
        assertEquals(2, dev.calls.count { it.startsWith("tap(") })
    }

    @Test fun aDifferentStepOnTheSameScreenStillRuns() = runTest {
        val dev = FakeDeviceController(listOf(stuck))
        val ex = ToolExecutor(dev, FakeUserGate())
        val screen = TreeCompressor.compress(stuck)
        repeat(2) { ex.execute(call("tap", "{\"index\":1}"), screen) }
        // Two tries are allowed; a different step is a new attempt, not a repetition.
        val other = ex.execute(call("tap", "{\"index\":2}"), screen)
        assertTrue(other.output, other.output.startsWith("OK"))
        assertEquals(3, dev.calls.count { it.startsWith("tap(") })
        val again = ex.execute(call("tap", "{\"index\":1}"), screen)
        assertTrue(again.output, again.output.startsWith("OK"))
    }

    @Test fun theCounterResetsWhenTheScreenChanges() = runTest {
        val after = ScreenSnapshot("com.app", 1080, 2400, listOf(button("다음", 300)))
        val dev = FakeDeviceController(listOf(stuck, after, stuck, after))
        val ex = ToolExecutor(dev, FakeUserGate())
        ex.execute(call("tap", """{"index":1}"""), TreeCompressor.compress(stuck))
        ex.execute(call("tap", """{"index":1}"""), TreeCompressor.compress(stuck))
        // The screen is a different one now, so the same step is a new step and runs.
        val r = ex.execute(call("tap", """{"index":1}"""), TreeCompressor.compress(after))
        assertTrue(r.output, r.output.startsWith("OK"))
    }

    @Test fun theSameControlByAnotherWayOfNamingItCountsAsTheSameStep() = runTest {
        val dev = FakeDeviceController(listOf(stuck))
        val ex = ToolExecutor(dev, FakeUserGate())
        val screen = TreeCompressor.compress(stuck)
        ex.execute(call("tap", """{"index":2}"""), screen)
        ex.execute(call("tap", """{"index":2}"""), screen)
        // The third try names the same control by its label: it is the same control, and it does nothing again.
        val third = ex.execute(call("tap", """{"target":"목록"}"""), screen)
        assertTrue(third.output, third.output.startsWith("STOPPED: this same control"))
        assertEquals(2, dev.calls.count { it.startsWith("tap(") })
    }

    @Test fun anotherControlOnTheSameScreenIsANewAttempt() = runTest {
        val dev = FakeDeviceController(listOf(stuck))
        val ex = ToolExecutor(dev, FakeUserGate())
        repeat(2) { ex.execute(call("tap", """{"index":1}"""), TreeCompressor.compress(stuck)) }
        // "목록" is a different control on a screen that has not moved: it runs.
        val other = ex.execute(call("tap", """{"index":2}"""), TreeCompressor.compress(stuck))
        assertTrue(other.output, other.output.startsWith("OK"))
    }
}
