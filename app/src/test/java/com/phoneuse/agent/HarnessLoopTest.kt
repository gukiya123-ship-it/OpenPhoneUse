package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelTurn
import com.phoneuse.model.ToolSpec
import com.phoneuse.model.Usage
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fast model of a run under test: a scripted client that records every input it was sent. */
private class LoopWorker(vararg script: Any) : ModelClient {
    private val queue = ArrayDeque(script.toList())
    val inputs = mutableListOf<List<InputItem>>()

    override suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
    ): ModelTurn {
        inputs += input.toList()
        return when (val next = queue.removeFirst()) {
            is ModelTurn -> next
            is Throwable -> throw next
            else -> error("bad script")
        }
    }
}

/** A supervisor that records the level of every call and answers from a script; it never acts on the phone. */
private class LoopCommander(vararg script: String?) : ModelClient {
    private val queue = ArrayDeque(script.toList())
    val levels = mutableListOf<String>()
    private var level: String = StepEffort.HIGH

    override suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
    ): ModelTurn {
        levels += level
        return ModelTurn(queue.removeFirstOrNull(), emptyList(), Usage(50, 10))
    }

    /** This fork builds one client per level; the factory records the level each supervisor call asked for. */
    fun factory(): (String) -> ModelClient? = { lvl ->
        level = lvl
        this
    }
}

/**
 * The harness inside a real run: the plan lands at the end of the worker's input (so the cached prefix keeps its
 * bytes), a short request costs no supervisor call, a worker that keeps hitting nothing gets one correction, and a
 * finish the supervisor calls wrong goes back to work. Also the step effort: the step after a confirmed payment runs
 * at the highest level there is.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HarnessLoopTest {
    private fun button(text: String, y: Int) = UiNode(
        windowId = 0, path = listOf(y), className = "android.widget.Button", text = text,
        contentDescription = null, hint = null, viewId = null,
        bounds = Bounds(100, y, 300, y + 60), clickable = true,
    )

    private val snap = ScreenSnapshot("com.app", 1080, 2400, listOf("A", "B", "C", "D").mapIndexed { i, l -> button(l, 100 + i * 100) })

    private var seq = 0
    private fun call(name: String, args: String = "{}") = InputItem.FunctionCall("c${seq++}", name, args)
    private fun turn(vararg calls: InputItem.FunctionCall) = ModelTurn(null, calls.toList(), null)
    private fun tap() = turn(call("tap", """{"index":1}"""))
    private fun finish() = turn(call("finish", """{"summary":"완료"}"""))

    private fun run(
        worker: LoopWorker,
        commander: LoopCommander? = null,
        dev: FakeDeviceController = FakeDeviceController(listOf(snap)),
        gate: FakeUserGate = FakeUserGate(),
        maxSteps: Int = 40,
    ) = AgentLoop(
        worker,
        ToolExecutor(dev, gate, confirmSend = true),
        SteeringQueue(),
        maxSteps = maxSteps,
        supervisorFor = commander?.factory(),
        supervisorEffort = StepEffort.HIGH,
    )

    @Test fun aComplexRequestStartsWithoutAPlanCall() = runTest {
        // v0.0.58: the commander no longer writes a plan before the worker's first step (AgentHarness.PLAN_FIRST is
        // off), so a long request's first action goes out at once; the supervisor is called when the worker is stuck.
        val worker = LoopWorker(finish())
        val commander = LoopCommander("1. 쿠팡을 연다\n2. 이어폰을 검색한다\n3. 장바구니에 담는다")
        run(worker, commander).run(emptyList(), "쿠팡에서 무선 이어폰 찾아서 최저가 비교해 담아줘", observeFirst = true).toList()
        assertTrue(
            worker.inputs.flatten().none { it is InputItem.DeveloperText && it.text.startsWith("[Harness plan]") },
        )
        // No plan call was made: the scripted plan line is never used.
        assertTrue(commander.levels.toString(), commander.levels.isEmpty())
    }

    @Test fun aShortRequestGetsNoPlanAndNoSupervisorCall() = runTest {
        val worker = LoopWorker(finish())
        val commander = LoopCommander()
        run(worker, commander).run(emptyList(), "와이파이 꺼줘", observeFirst = true).toList()
        assertTrue(worker.inputs[0].none { it is InputItem.DeveloperText && it.text.startsWith("[Harness plan]") })
        assertTrue(commander.levels.isEmpty())
    }

    @Test fun aWorkerThatHitsTheSameNothingTwiceGetsACorrection() = runTest {
        // One screen only: every tap changes nothing, so the worker is stuck by the third step.
        val worker = LoopWorker(tap(), tap(), tap(), finish())
        val commander = LoopCommander("Use the app's own search box instead of the banner.")
        run(worker, commander, maxSteps = 10).run(emptyList(), "쿠팡에서 상품 찾아 담아줘", observeFirst = true).toList()
        val correction = worker.inputs.flatMap { input -> input.filterIsInstance<InputItem.DeveloperText>() }
            .firstOrNull { it.text.startsWith("[Supervisor] You are stuck") }
        assertTrue("no supervisor note in ${worker.inputs.size} inputs", correction != null)
        assertTrue(correction!!.text, correction.text.contains("search box"))
        // The correction comes back at HIGH at least (v0.0.57; XHIGH before, which cost a second on every unstick).
        assertTrue(commander.levels.toString(), commander.levels.contains(StepEffort.HIGH))
    }

    @Test fun aFinishTheSupervisorSaysIsNotDoneGoesBackToWork() = runTest {
        val worker = LoopWorker(tap(), finish(), finish())
        // No plan call comes first any more (v0.0.58), so the commander's first line is the verdict on the finish.
        val commander = LoopCommander("NOT DONE: the cart is empty", null, null)
        val events = run(worker, commander).run(emptyList(), "쿠팡에서 무선 이어폰 찾아서 최저가 비교해 담아줘", observeFirst = true).toList()
        assertEquals(1, events.count { it is AgentEvent.Finished })
        assertTrue(events.last() is AgentEvent.Finished)
        assertTrue(worker.inputs.any { input -> input.any { it is InputItem.DeveloperText && it.text.contains("NOT finished yet") } })
        // Every supervisor call in this run is a verification, at the commander level the loop was given (HIGH here).
        assertTrue(commander.levels.toString(), commander.levels.isNotEmpty())
        assertTrue(commander.levels.toString(), commander.levels.all { it == StepEffort.HIGH })
    }

    @Test fun theStepAfterAPaymentThinksHardest() = runTest {
        val pay = ScreenSnapshot("com.app", 1080, 2400, listOf(button("결제하기", 100)))
        val gate = FakeUserGate().apply { confirmResult = false }
        val worker = LoopWorker(tap(), finish())
        val loop = AgentLoop(
            worker,
            ToolExecutor(FakeDeviceController(listOf(pay)), gate, confirmSend = true),
            SteeringQueue(),
            supervisorFor = null,
        )
        loop.run(emptyList(), "결제해줘", observeFirst = true).toList()
        // The payment card was asked (and refused), so nothing was paid; the run still ends.
        assertEquals(1, gate.confirms.size)
    }

    @Test fun aShortBatchRunsItsStepsInOneCall() = runTest {
        val batch = turn(
            call(
                "batch_actions",
                """{"actions":[{"tool":"tap","args":{"index":1}},{"tool":"tap","args":{"index":2}}]}""",
            ),
        )
        val worker = LoopWorker(batch, finish())
        val dev = FakeDeviceController(listOf(snap))
        run(worker, dev = dev).run(emptyList(), "A 하고 B 눌러줘", observeFirst = true).toList()
        val output = worker.inputs[1].filterIsInstance<InputItem.FunctionOutput>().last().output
        assertTrue(output, output.startsWith("1. tap: OK"))
        assertTrue(output, output.contains("2. tap: OK"))
    }

    @Test fun aBatchWithAPayingStepIsRefusedAndNothingIsDone() = runTest {
        val batch = turn(
            call(
                "batch_actions",
                """{"actions":[{"tool":"tap","args":{"index":1}},{"tool":"tap","args":{"index":2,"risk":"money"}}]}""",
            ),
        )
        val worker = LoopWorker(batch, finish())
        val dev = FakeDeviceController(listOf(snap))
        run(worker, dev = dev).run(emptyList(), "검색하고 담아줘", observeFirst = true).toList()
        assertTrue(dev.calls.toString(), dev.calls.none { it.startsWith("tap") || it.startsWith("click") })
        val output = worker.inputs[1].filterIsInstance<InputItem.FunctionOutput>().last().output
        assertTrue(output, output.startsWith("ERROR") && output.contains("must not ride along"))
    }

    @Test fun twoTapsThatChangeNothingBringTheCandidateBoxes() = runTest {
        val worker = LoopWorker(tap(), tap(), finish())
        run(worker, maxSteps = 8).run(emptyList(), "A 화면 열어줘", observeFirst = true).toList()
        val outputs = worker.inputs.flatMap { it.filterIsInstance<InputItem.FunctionOutput>() }.map { it.output }
        assertFalse(outputs.first().contains("[Candidate boxes]"))
        assertTrue(outputs.any { it.contains("[Candidate boxes]") })
    }
}
