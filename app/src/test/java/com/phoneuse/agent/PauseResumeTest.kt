package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelTurn
import com.phoneuse.model.ToolSpec
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The user takes the phone mid-run: the run holds and goes on from the screen they left (see [PauseGate]). */
@OptIn(ExperimentalCoroutinesApi::class)
class PauseResumeTest {
    private fun button(text: String, y: Int) = UiNode(
        windowId = 0, path = listOf(y), className = "android.widget.Button", text = text,
        contentDescription = null, hint = null, viewId = null,
        bounds = Bounds(100, y, 300, y + 60), clickable = true,
    )

    private val snap = ScreenSnapshot(
        "com.app", 1080, 2400,
        listOf("A", "B", "검색").mapIndexed { i, l -> button(l, 100 + i * 100) },
    )

    private class FakeModel(private val script: List<ModelTurn>) : ModelClient {
        private val queue = ArrayDeque(script)
        var calls = 0
        override suspend fun next(
            instructions: String,
            input: List<InputItem>,
            tools: List<ToolSpec>,
            onTextDelta: (String) -> Unit,
        ): ModelTurn {
            calls++
            return queue.removeFirst()
        }
    }

    private fun call(name: String, args: String) = InputItem.FunctionCall("c", name, args)

    @Test fun theGateHoldsUntilResume() = runTest {
        val gate = PauseGate()
        gate.pause()
        var passed = false
        val job = launch { gate.await(); passed = true }
        runCurrent()
        assertTrue(gate.paused)
        assertFalse(passed)
        gate.resume()
        job.join()
        assertTrue(passed)
        // Nothing to hold when not paused.
        assertFalse(gate.await())
    }

    @Test fun aPausedRunDoesNotCallTheModelUntilResumed() = runTest {
        val gate = PauseGate().also { it.pause() }
        val model = FakeModel(
            listOf(
                ModelTurn(null, listOf(call("tap", """{"index":3}""")), null),
                ModelTurn(null, listOf(call("finish", """{"summary":"완료"}""")), null),
            ),
        )
        val dev = FakeDeviceController(listOf(snap))
        val loop = AgentLoop(model, ToolExecutor(dev, FakeUserGate()), SteeringQueue(), 20, pause = gate)
        val events = mutableListOf<AgentEvent>()
        val job = launch { loop.run(emptyList(), "t", observeFirst = true).toList(events) }
        runCurrent()
        assertEquals(0, model.calls)
        assertTrue(dev.calls.none { it.startsWith("tap(") })
        gate.resume()
        job.join()
        assertEquals(AgentEvent.Finished("완료"), events.last())
        assertTrue(dev.calls.any { it.startsWith("tap(") })
    }

    @Test fun theModelIsShownTheScreenTheUserLeftBehind() = runTest {
        val gate = PauseGate()
        val model = FakeModel(listOf(ModelTurn(null, listOf(call("finish", """{"summary":"완료"}""")), null)))
        val loop = AgentLoop(model, ToolExecutor(FakeDeviceController(listOf(snap)), FakeUserGate()), SteeringQueue(), 20, pause = gate)
        val events = mutableListOf<AgentEvent>()
        gate.pause()
        val job = launch { loop.run(emptyList(), "t", observeFirst = true).toList(events) }
        runCurrent()
        gate.resume()
        job.join()
        assertTrue(events.last() is AgentEvent.Finished)
    }
}
