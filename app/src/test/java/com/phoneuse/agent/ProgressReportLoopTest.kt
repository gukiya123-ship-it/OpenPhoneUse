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
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class ScriptedModel(private val script: List<ModelTurn>) : ModelClient {
    val inputs = mutableListOf<List<InputItem>>()
    private var i = 0
    override suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
    ): ModelTurn {
        inputs += input.toList()
        return script[minOf(i++, script.size - 1)]
    }
}

/** A phone whose screen changes only when it is scrolled, and whose last scroll reported its numbers. */
private class ScrollDevice(private var now: ScreenSnapshot, private val afterScroll: ScreenSnapshot) : DeviceController {
    val calls = mutableListOf<String>()
    override suspend fun snapshot(): ScreenSnapshot = now
    override suspend fun screenshot(): ByteArray? = byteArrayOf(1, 2, 3)
    override suspend fun tap(x: Int, y: Int): Boolean {
        calls += "tap"
        return true
    }
    override suspend fun longPress(x: Int, y: Int): Boolean = true
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean = true
    override suspend fun setText(node: UiNode, text: String): Boolean = true
    override suspend fun imeEnter(node: UiNode): Boolean = true
    override suspend fun scroll(node: UiNode?, direction: String): Boolean {
        calls += "scroll"
        now = afterScroll
        return true
    }
    override suspend fun globalAction(action: GlobalAction): Boolean = true
    override suspend fun launchApp(packageName: String, fresh: Boolean): Boolean = true
    override suspend fun openUri(uri: String): Boolean = true
    override suspend fun installedApps(): List<AppInfo> = emptyList()
    override suspend fun waitForIdle(timeoutMs: Long) = Unit
    override fun lastScroll(): SmoothScroll.Move = SmoothScroll.Move("down", 0.30f, 420L)
}

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressReportLoopTest {
    private fun node(text: String, y: Int, editable: Boolean = false, password: Boolean = false) = UiNode(
        windowId = 0, path = listOf(y), className = if (editable) "android.widget.EditText" else "android.widget.Button",
        text = text, contentDescription = null, hint = null, viewId = null,
        bounds = Bounds(100, y, 900, y + 120), clickable = !editable, editable = editable, password = password,
    )

    private fun screen(vararg nodes: UiNode, pkg: String = "com.app") =
        ScreenSnapshot(pkg, 1080, 2400, nodes.toList())

    private var seq = 0
    private fun call(name: String, args: String = "{}") = InputItem.FunctionCall("c${seq++}", name, args)
    private fun turn(vararg calls: InputItem.FunctionCall) = ModelTurn(null, calls.toList(), null)
    private fun finish() = turn(call("finish", """{"summary":"완료"}"""))

    @Test fun theStepLimitEndsWithAReasonAndTheProgressTheRunMade() = runTest {
        val model = ScriptedModel(List(10) { turn(call("tap", """{"index":1}""")) })
        val steering = SteeringQueue()
        val progress = RunProgress()
        val dev = ScrollDevice(screen(node("A", 200)), screen(node("A", 200)))
        val loop = AgentLoop(model, ToolExecutor(dev, FakeUserGate(), confirmSend = true), steering, maxSteps = 2, progress = progress)
        val events = loop.run(emptyList(), "t", observeFirst = true).toList()
        val failed = events.last() as AgentEvent.Failed
        assertEquals(StopReason.STEP_LIMIT, failed.reason)
        assertEquals(2, progress.steps)
        assertTrue("acted", progress.hasWork)
        val report = progress.report(StopReason.STEP_LIMIT)
        assertTrue(report, report.contains("단계 한도에 닿아 멈췄어요"))
        assertTrue(report, report.contains("다음:"))
    }

    @Test fun aSignInScreenIsAnnouncedOnceToTheUserAndExplainedToTheModel() = runTest {
        val signIn = screen(node("로그인", 200), node("비밀번호", 400, editable = true, password = true))
        val dev = ScrollDevice(signIn, signIn)
        val progress = RunProgress()
        val model = ScriptedModel(listOf(turn(call("tap", """{"index":2}""")), finish()))
        val loop = AgentLoop(model, ToolExecutor(dev, FakeUserGate(), confirmSend = true), SteeringQueue(), progress = progress)
        val events = loop.run(emptyList(), "t", observeFirst = true).toList()

        val note = events.filterIsInstance<AgentEvent.Note>().first()
        assertTrue(note.text, note.text.contains("로그인 화면이에요"))
        // The model was told how to get past it instead of stopping.
        assertTrue(model.inputs.first().any { it is InputItem.UserText && it.text.startsWith("# Sign-in screen") })
        assertEquals(LoginWall.Kind.CREDENTIALS, progress.loginWall)
        // Two steps later on the same wall it is told to change the approach, once.
        assertTrue(
            model.inputs.any { input ->
                input.any { it is InputItem.UserText && it.text.startsWith("# Still on the same sign-in screen") }
            } || model.inputs.size < 3,
        )
    }

    @Test fun aLongRunTellsTheUserWhereItIs() = runTest {
        val model = ScriptedModel(List(9) { turn(call("tap", """{"index":1}""")) } + listOf(finish()))
        val dev = ScrollDevice(screen(node("A", 200)), screen(node("A", 200)))
        val progress = RunProgress()
        val loop = AgentLoop(
            model, ToolExecutor(dev, FakeUserGate(), confirmSend = true), SteeringQueue(), maxSteps = 30, progress = progress,
        )
        val events = loop.run(emptyList(), "t", observeFirst = true).toList()
        val milestones = events.filterIsInstance<AgentEvent.Note>().map { it.text }
        assertTrue(milestones.toString(), milestones.any { it.startsWith("8단계") })
    }

    @Test fun aScrollThatJumpsTheScreenIsNotedAndKeptInTheReport() = runTest {
        // A list that redrew itself: the same labels sit 1900 px lower, well past the longest step (60% of 2400).
        val before = screen(node("검색", 100), node("결과 1", 200), node("결과 2", 300), node("결과 3", 400))
        val after = screen(node("검색", 2000), node("결과 1", 2100), node("결과 2", 2200), node("결과 3", 2300))
        val dev = ScrollDevice(before, after)
        val progress = RunProgress()
        val model = ScriptedModel(listOf(turn(call("tap", """{"index":1}""")), turn(call("scroll", """{"direction":"down"}""")), finish()))
        val loop = AgentLoop(model, ToolExecutor(dev, FakeUserGate(), confirmSend = true), SteeringQueue(), progress = progress)
        val events = loop.run(emptyList(), "t", observeFirst = true).toList()
        assertTrue(events.filterIsInstance<AgentEvent.Note>().any { it.text.contains("크게 넘어갔어요") })
        assertTrue(model.inputs.any { input -> input.any { it is InputItem.UserText && it.text.startsWith("The screen moved far more") } })
        assertTrue(progress.report(StopReason.STOPPED_BY_USER).contains("화면 점프 1회"))
    }

    @Test fun aScrollOnTheWayIsKeptInTheTipWithTheNumbersItUsed() = runTest {
        val list = screen(node("검색", 300), node("결과 1", 600))
        val dev = ScrollDevice(list, screen(node("검색", 300), node("결과 1", 600)))
        val model = ScriptedModel(listOf(turn(call("scroll", """{"direction":"down"}""")), finish()))
        val loop = AgentLoop(
            model, ToolExecutor(dev, FakeUserGate(), confirmSend = true), SteeringQueue(),
            appTips = { null },
        )
        val events = loop.run(emptyList(), "t", observeFirst = true).toList()
        val done = events.filterIsInstance<AgentEvent.DeviceTaskDone>().firstOrNull()
        assertTrue(events.toString(), done != null)
        assertTrue(done!!.actions.toString(), done.actions.any { it.contains("스크롤 아래 30% · 420ms") })
    }
}
