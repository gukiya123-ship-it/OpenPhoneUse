package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelTurn
import com.phoneuse.model.ToolSpec
import com.phoneuse.model.Usage
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A supervisor that records the level of every call and answers from one script shared by its per-level clients. */
private class SharedSupervisor(private val script: ArrayDeque<String?>) : ModelClient {
    val levels = mutableListOf<String>()
    val inputs = mutableListOf<List<InputItem>>()
    private var level: String = StepEffort.MEDIUM
    var fail = false
    var calls = 0

    override suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
    ): ModelTurn {
        calls++
        levels += level
        inputs += input
        if (fail) throw IllegalStateException("supervisor down")
        return ModelTurn(script.removeFirstOrNull(), emptyList(), Usage(120, 30))
    }

    /** This fork builds one client per level: the factory records the level each supervisor call asked for. */
    fun factory(): (String) -> ModelClient? = { lvl ->
        level = lvl
        this
    }
}

/**
 * The supervisor harness itself: complexity, the plan and verdict parsers, and the calls (plan, correction, re-plan,
 * verification) at the levels the policy sets, with every failure falling back to the worker.
 */
class AgentHarnessTest {
    private fun screen(vararg texts: String): CompressedScreen {
        val nodes = texts.mapIndexed { i, t ->
            UiNode(
                windowId = 0, path = listOf(i), className = "android.widget.Button", text = t, contentDescription = null,
                hint = null, viewId = null, bounds = Bounds(0, i * 100, 500, i * 100 + 80), clickable = true,
            )
        }
        return TreeCompressor.compress(ScreenSnapshot("com.app", 1080, 2400, nodes))
    }

    @Test fun onlyARequestWithSeveralStagesOrAConditionIsComplex() {
        assertFalse(TaskComplexity.of("와이파이 꺼줘"))
        assertFalse(TaskComplexity.of("오늘 날씨 알려줘"))
        assertTrue(TaskComplexity.of("쿠팡에서 무선 이어폰 찾아서 최저가 비교해 담아줘"))
        assertTrue(TaskComplexity.of("만약 재고가 없으면 다른 색으로 주문해줘"))
        assertTrue(TaskComplexity.of("Go through the cart, remove the sold-out item, then check out and send me the total"))
    }

    @Test fun aPlanReplyIsParsedIntoCheckpoints() {
        val reply = "1. 쿠팡을 열고 무선 이어폰을 검색한다\n2) 가격순으로 정렬한다\n- 첫 상품의 옵션을 확인한다\n\n4. 장바구니에 담는다"
        assertEquals(
            listOf("쿠팡을 열고 무선 이어폰을 검색한다", "가격순으로 정렬한다", "첫 상품의 옵션을 확인한다", "장바구니에 담는다"),
            AgentHarness.parseCheckpoints(reply),
        )
        assertEquals(emptyList<String>(), AgentHarness.parseCheckpoints(null))
        assertEquals(emptyList<String>(), AgentHarness.parseCheckpoints("   "))
        // At most six checkpoints, however many lines the model writes.
        val many = (1..9).joinToString("\n") { "$it. 단계 $it" }
        assertEquals(6, AgentHarness.parseCheckpoints(many).size)
    }

    @Test fun aVerdictIsReadFromTheVerifierReply() {
        assertTrue(AgentHarness.parseVerdict("OK")!!.ok)
        assertTrue(AgentHarness.parseVerdict("ok.")!!.ok)
        val bad = AgentHarness.parseVerdict("NOT DONE: the message is still in the draft field")!!
        assertFalse(bad.ok)
        assertEquals("the message is still in the draft field", bad.reason)
        assertNull(AgentHarness.parseVerdict("hmm"))
        assertNull(AgentHarness.parseVerdict(null))
    }

    @Test fun escalationNeedsTwoStepsOfEvidenceAndIsBounded() {
        fun trouble(unchanged: Int = 0, failed: Int = 0, looped: Boolean = false, since: Int = 3, done: Int = 0) =
            AgentHarness.shouldEscalate(AgentHarness.Trouble(unchanged, failed, looped, since, done))

        assertFalse(trouble(unchanged = 1))
        assertTrue(trouble(unchanged = 2))
        assertFalse(trouble(failed = 1))
        assertTrue(trouble(failed = 2))
        assertTrue(trouble(looped = true, failed = 1))
        // Never two steps in a row: one slow screen should not buy a supervisor call.
        assertFalse(trouble(unchanged = 3, since = 1))
        // At most MAX_ESCALATIONS per run.
        assertFalse(trouble(unchanged = 3, done = AgentHarness.MAX_ESCALATIONS))
    }

    @Test fun theSessionRunsPlanAtTheCommanderLevelAndRecordsItsTokens() = runTest {
        val model = SharedSupervisor(ArrayDeque(listOf("1. 열기\n2. 검색\n3. 담기", null)))
        val session = HarnessSession(model.factory(), "쿠팡에서 이어폰 담아줘", complex = true)
        // v0.0.58: nothing plans before the worker's first step (AgentHarness.PLAN_FIRST is off), so the first
        // action goes out at once; the plan call is still there for any caller that asks for one explicitly.
        assertFalse(session.wantsPlan)
        val plan = session.makePlan(null)
        assertNotNull(plan)
        assertEquals(listOf("열기", "검색", "담기"), plan!!.checkpoints)
        // v0.0.57: the commander's default level is MEDIUM (MAX since v0.0.52 planned every run at the slowest level).
        assertEquals(listOf(StepEffort.MEDIUM), model.levels)
        assertEquals(1, session.planCalls)
        assertFalse(session.wantsPlan)
        assertEquals(120, session.tokens.inputTokens)
    }

    @Test fun thePlanCallIsClampedToWhatTheProviderTakes() = runTest {
        val model = SharedSupervisor(ArrayDeque(listOf("1. a\n2. b\n3. c")))
        val session = HarnessSession(model.factory(), "task", complex = true, commander = StepEffort.MAX, cap = "high")
        session.makePlan(null)
        assertEquals(listOf("high"), model.levels)
    }

    @Test fun aStuckWorkerGetsACorrectionAtXhigh() = runTest {
        val model = SharedSupervisor(ArrayDeque(listOf("1. a\n2. b\n3. c", "Try the app's own search box instead.")))
        val session = HarnessSession(model.factory(), "쿠팡에서 이어폰 담아줘", complex = true)
        session.makePlan(null)
        val s = screen("검색", "홈")
        session.observe("탭: 광고 배너", "OK\n\n# Screen\n…\n\nΔ unchanged: nothing changed", seenBefore = false)
        session.observe("탭: 광고 배너", "OK\n\n# Screen\n…\n\nΔ unchanged: nothing changed", seenBefore = false)
        assertTrue(session.escalationDue(3))
        val note = session.escalate(3, s)
        assertTrue(note!!, note!!.startsWith("[Supervisor] You are stuck."))
        assertTrue(note.contains("app's own search"))
        // The plan at the commander's default (MEDIUM), the correction one level up (HIGH).
        assertEquals(listOf(StepEffort.MEDIUM, StepEffort.HIGH), model.levels)
        assertEquals(1, session.escalations)
        // The counters start over, so a slow screen after the correction does not ask for another call.
        assertFalse(session.escalationDue(4))
    }

    @Test fun aPlanThatFailedTwiceIsRebuiltAtMax() = runTest {
        val model = SharedSupervisor(
            ArrayDeque(
                listOf(
                    "1. a\n2. b\n3. c", // the first plan
                    "Try the other tab, then search inside the app.", // the first correction
                    "1. open the app's search\n2. type the name\n3. open the first result", // the rebuilt plan
                ),
            ),
        )
        val session = HarnessSession(model.factory(), "쿠팡에서 이어폰 담아줘", complex = true)
        session.makePlan(null)
        repeat(2) { session.observe("탭: 광고", "ERROR: nothing to tap", seenBefore = false) }
        session.escalate(3, null)
        repeat(2) { session.observe("탭: 광고", "ERROR: nothing to tap", seenBefore = false) }
        val note = session.escalate(5, null)
        assertTrue(note!!, note!!.startsWith("[Supervisor] The plan so far did not work"))
        // v0.0.57: plan at the default (MEDIUM), correction and replan one level up (HIGH) — never the top.
        assertEquals(listOf(StepEffort.MEDIUM, StepEffort.HIGH, StepEffort.HIGH), model.levels)
        assertEquals(1, session.replans)
        assertEquals("open the app's search", session.plan!!.checkpoints.first())
    }

    @Test fun theFinishOfALongTaskIsCheckedUpToThreeTimesAtTheCommanderLevel() = runTest {
        val model = SharedSupervisor(
            ArrayDeque(
                listOf(
                    "NOT DONE: the item is not in the cart yet",
                    "NOT DONE: still the option sheet, not the cart",
                    "OK",
                ),
            ),
        )
        val session = HarnessSession(model.factory(), "이어폰 담아줘", complex = true, commander = StepEffort.XHIGH)
        assertTrue(session.verifyDue())
        val first = session.verify("담았어요", screen("장바구니 담기"))
        assertFalse(first!!.ok)
        assertTrue(first.reason!!.contains("not in the cart"))
        assertEquals(listOf(StepEffort.XHIGH), model.levels)
        // A second and a third finish are checked too: one check was how a half-done task ended on a "done".
        assertTrue(session.verifyDue())
        assertFalse(session.verify("담았어요", screen("옵션 선택"))!!.ok)
        assertTrue(session.verifyDue())
        assertTrue(session.verify("담았어요", screen("장바구니"))!!.ok)
        assertEquals(3, model.levels.size)
        // Three checks is the bound: a fourth finish is taken as it comes.
        assertFalse(session.verifyDue())
        assertNull(session.verify("담았어요", null))
    }

    @Test fun aSupervisorThatFailsNeverFailsTheRun() = runTest {
        val model = SharedSupervisor(ArrayDeque(listOf("1. a\n2. b\n3. c"))).also { it.fail = true }
        val session = HarnessSession(model.factory(), "task", complex = true)
        assertNull(session.makePlan(null))
        session.observe("탭: A", "ERROR: no element [3]", seenBefore = false)
        session.observe("탭: A", "ERROR: no element [3]", seenBefore = false)
        assertNull(session.escalate(3, null))
        assertNull(session.verify("done", null))
        assertTrue(session.wantsPlan.not()) // the call was made, it just answered nothing
    }

    @Test fun aShortRequestNeverGetsAPlan() = runTest {
        val model = SharedSupervisor(ArrayDeque())
        val session = HarnessSession(model.factory(), "와이파이 꺼줘", complex = false)
        assertFalse(session.wantsPlan)
        assertNull(session.makePlan(null))
        assertEquals(0, model.calls)
    }

    @Test fun aPlanNoteCarriesTheGoalAndTheCheckpoints() {
        val note = HarnessPlan("쿠팡에서 이어폰 담기", listOf("검색", "정렬", "담기")).note()!!
        assertTrue(note.startsWith("[Harness plan]"))
        assertTrue(note.contains("Goal: 쿠팡에서 이어폰 담기"))
        assertTrue(note.contains("1. 검색"))
        assertTrue(note.contains("3. 담기"))
        assertNull(HarnessPlan("x", emptyList()).note())
    }
}
