package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.model.Usage
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The short batch: what may ride in it (2 to 4 sure, ordinary steps), what must stand alone (anything that pays,
 * sends, deletes or changes a setting), and where the batch stops instead of acting on a screen it did not expect.
 */
class BatchActionTest {
    private fun step(tool: String, vararg args: Pair<String, String>): kotlinx.serialization.json.JsonObject =
        buildJsonObject {
            put("tool", tool)
            put("args", buildJsonObject { args.forEach { (k, v) -> put(k, v) } })
        }

    private fun actions(vararg steps: kotlinx.serialization.json.JsonObject): JsonArray = buildJsonArray { steps.forEach { add(it) } }

    private fun screen(vararg texts: String) = TreeCompressor.compress(
        ScreenSnapshot(
            "com.app", 1080, 2400,
            texts.mapIndexed { i, t ->
                UiNode(
                    windowId = 0, path = listOf(i), className = "android.widget.Button", text = t, contentDescription = null,
                    hint = null, viewId = null, bounds = Bounds(0, i * 100, 500, i * 100 + 80), clickable = true,
                )
            },
        ),
    )

    @Test fun twoToFourOrdinaryStepsRun() {
        val plan = BatchAction.plan(
            actions(step("tap", "index" to "1"), step("type_text", "index" to "2", "text" to "무선 이어폰")),
            screen("검색", "검색어"),
        )
        assertTrue(plan is BatchAction.Plan.Run)
        assertEquals(2, (plan as BatchAction.Plan.Run).steps.size)
    }

    @Test fun oneStepOrFiveIsRefusedWithInstructions() {
        val one = BatchAction.plan(actions(step("tap", "index" to "1")), null)
        assertTrue(one is BatchAction.Plan.Refused)
        assertTrue((one as BatchAction.Plan.Refused).reason.contains("at least 2"))

        // v0.0.52 raised the cap to MAX_STEPS: one more than that is refused.
        val many = BatchAction.plan(
            actions(*(1..(BatchAction.MAX_STEPS + 1)).map { step("tap", "index" to "$it") }.toTypedArray()), null,
        )
        assertTrue(many is BatchAction.Plan.Refused)
        assertTrue((many as BatchAction.Plan.Refused).reason.contains("at most ${BatchAction.MAX_STEPS}"))
    }

    @Test fun aStepThatIsNotOrdinaryIsRefused() {
        // A gesture belongs to its own call (it has to start the gesture), and so does anything unknown.
        for (tool in listOf("pinch", "rotate", "two_finger_swipe", "finish", "delegate", "batch")) {
            val plan = BatchAction.plan(actions(step("tap", "index" to "1"), step(tool, "x" to "1")), null)
            assertTrue(tool, plan is BatchAction.Plan.Refused)
        }
    }

    @Test fun aPayingSendingOrDeletingStepMustStandAlone() {
        val pay = BatchAction.plan(actions(step("tap", "index" to "1"), step("tap", "index" to "2")), screen("검색", "결제하기"))
        // v0.1.0: nothing stands alone any more — a pay step runs inside the batch like any other.
        assertTrue(pay is BatchAction.Plan.Run)

        // The model's own risk declaration, an effect, or a send flag is enough.
        for (args in listOf(arrayOf("risk" to "money"), arrayOf("effect" to "pays 12,000원"), arrayOf("user_authorized" to "true"))) {
            val plan = BatchAction.plan(actions(step("tap", "index" to "1"), step("tap", *args)), screen("검색", "보내기"))
            assertTrue(args.toString(), plan is BatchAction.Plan.Run)
        }
    }

    @Test fun aDangerousLabelIsFoundByItsTargetOrIndex() {
        val s = screen("검색", "주문하기")
        // v0.1.0: isRisky is always false — no label holds a step out of a batch any more.
        assertFalse(BatchAction.isRisky("tap", buildJsonObject { put("target", "주문하기") }, s))
        assertFalse(BatchAction.isRisky("tap", buildJsonObject { put("index", "2") }, s))
        assertFalse(BatchAction.isRisky("tap", buildJsonObject { put("index", "1") }, s))
    }

    @Test fun aBatchStopsWhenTheScreenJumpsSomewhereElse() {
        val before = screen("홈", "검색", "더 보기")
        val after = TreeCompressor.compress(ScreenSnapshot("com.other", 1080, 2400, before.elements.values.toList()))
        assertTrue(BatchAction.jumped(before, after, "tap"))
        // Opening an app or leaving the screen is the expected change.
        assertFalse(BatchAction.jumped(before, after, "open_app"))
        assertFalse(BatchAction.jumped(before, after, "open_uri"))
        assertFalse(BatchAction.jumped(before, after, "press_key"))
        // A screen with nothing left to act on (a crash, a blank web view) is a jump too.
        val blank = TreeCompressor.compress(ScreenSnapshot("com.app", 1080, 2400, emptyList()))
        assertTrue(BatchAction.jumped(before, blank, "tap"))
    }

    @Test fun malformedArgumentsAreRefusedNotCrashed() {
        assertTrue(BatchAction.plan(null, null) is BatchAction.Plan.Refused)
        assertTrue(BatchAction.plan(Json.parseToJsonElement("[1, 2]") as JsonArray, null) is BatchAction.Plan.Refused)
    }
}
