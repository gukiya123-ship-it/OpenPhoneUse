package com.phoneuse.agent

import com.phoneuse.memory.AppRoute
import com.phoneuse.memory.AppRouteStore
import com.phoneuse.memory.AppRoutes
import com.phoneuse.model.InputItem
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Learning a route from a run, replaying it in one call, and the store's ranking and failure rules. */
class AppRoutesTest {
    private fun button(text: String, y: Int, editable: Boolean = false) = UiNode(
        windowId = 0, path = listOf(y), className = if (editable) "android.widget.EditText" else "android.widget.Button",
        text = if (editable) null else text, contentDescription = null, hint = if (editable) text else null,
        viewId = null, bounds = Bounds(100, y, 300, y + 60), clickable = !editable, editable = editable,
    )

    private val snap = ScreenSnapshot(
        "com.app", 1080, 2400,
        listOf(button("검색", 100), button("장바구니", 200), button("검색어", 300, editable = true)),
    )
    private val screen = TreeCompressor.compress(snap)

    private fun call(name: String, args: String) = InputItem.FunctionCall("c1", name, args)

    private fun indexOf(label: String) = screen.fullLabels.entries.first { it.value == label }.key

    @Test fun aRunOfPlainStepsBecomesALabelledRouteWithTextSlots() {
        val recorder = RouteRecorder()
        val search = indexOf("검색")
        val field = indexOf("검색어")
        recorder.step(call("open_app", """{"package":"com.app"}"""), null, "OK")
        recorder.step(call("tap", """{"index":$search}"""), screen, "OK")
        recorder.step(call("type_text", """{"index":$field,"text":"무선 이어폰","submit":true}"""), screen, "OK")
        val route = recorder.route()!!
        val steps = route.actions
        assertEquals(3, steps.size)
        assertEquals("open_app", steps[0].jsonObject["tool"]!!.jsonPrimitive.content)
        // Elements are named by their label, never by an index from the screen it was recorded on.
        assertEquals("검색", steps[1].jsonObject["args"]!!.jsonObject["target"]!!.jsonPrimitive.content)
        // Typed text is a slot, so the next run fills in its own words instead of sending the user's.
        assertEquals("{{1}}", steps[2].jsonObject["args"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(1, route.slots)
        assertTrue(route.outline, route.outline.contains("tap 검색"))
    }

    @Test fun theRouteOpensItsAppEvenWhenTheRunDidNot() {
        val recorder = RouteRecorder()
        recorder.step(call("tap", """{"index":${indexOf("검색")}}"""), screen, "OK")
        recorder.step(call("tap", """{"index":${indexOf("장바구니")}}"""), screen, "OK")
        val route = recorder.route()!!
        assertEquals("open_app", route.actions[0].jsonObject["tool"]!!.jsonPrimitive.content)
        assertEquals("com.app", route.actions[0].jsonObject["args"]!!.jsonObject["package"]!!.jsonPrimitive.content)
    }

    @Test fun aRunThatPaidSentOrStoppedTeachesNothing() {
        val risky = RouteRecorder()
        risky.step(call("tap", """{"index":${indexOf("검색")}}"""), screen, "OK")
        risky.step(call("tap", """{"index":${indexOf("장바구니")},"risk":"money"}"""), screen, "OK")
        assertNull(risky.route())

        val stopped = RouteRecorder()
        stopped.step(call("tap", """{"index":${indexOf("검색")}}"""), screen, "STOPPED: the screen changed")
        stopped.step(call("tap", """{"index":${indexOf("장바구니")}}"""), screen, "OK")
        assertNull(stopped.route())

        val oneStep = RouteRecorder()
        oneStep.step(call("tap", """{"index":${indexOf("검색")}}"""), screen, "OK")
        assertNull(oneStep.route())
    }

    @Test fun anElementWithNoLabelOrADigitInItBreaksTheRoute() {
        // A price or a count changes between runs: the label would never be found again.
        val priced = ScreenSnapshot("com.app", 1080, 2400, listOf(button("9,900원", 100), button("장바구니", 200)))
        val pricedScreen = TreeCompressor.compress(priced)
        val recorder = RouteRecorder()
        recorder.step(call("tap", """{"index":1}"""), pricedScreen, "OK")
        recorder.step(call("tap", """{"index":2}"""), pricedScreen, "OK")
        assertNull(recorder.route())
    }

    @Test fun fillPutsTheTextsIntoTheirSlots() {
        val template = Json.parseToJsonElement(
            """[{"tool":"type_text","args":{"text":"{{2}}"}},{"tool":"open_app","args":{"package":"{{1}}-{{2}}"}}]""",
        ).jsonArray
        val filled = RouteRecorder.fill(template, listOf("쿠팡", "무선 이어폰"))!!
        assertEquals("무선 이어폰", filled[0].jsonObject["args"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("쿠팡-무선 이어폰", filled[1].jsonObject["args"]!!.jsonObject["package"]!!.jsonPrimitive.content)
        // A slot with no text is a route that cannot run.
        assertNull(RouteRecorder.fill(template, listOf("쿠팡")))
    }

    @Test fun routesThatShareWordsComeFirstAndSharingNoneStaysOut() {
        val a = AppRoute(1, "무선 이어폰 검색", "[]", 1, "open_app → tap 검색 → type_text", 0, 0, 100)
        val b = AppRoute(2, "쿠팡에서 무선 이어폰 사기", "[]", 0, "open_app → tap 검색", 5, 0, 50)
        val c = AppRoute(3, "택배 조회", "[]", 0, "open_app → tap 조회", 0, 0, 90)
        val ranked = AppRoutes.rank("무선 이어폰 가격", listOf(a, b, c), 3)
        // Both share the trend words; among equals the one that already worked more often comes first.
        assertEquals(listOf(2L, 1L), ranked.map { it.id })
        assertEquals(null, AppRoutes.rank("날씨", listOf(a, b, c), 3).firstOrNull())
        val note = AppRoutes.note(ranked)!!
        assertTrue(note, note.contains("id 1: 무선 이어폰 검색 (1 text)"))
        assertTrue(note, note.contains("run_route"))
    }

    @Test fun aSavedRouteIsReplayedAsOneBatch() = runTest {
        val store = FakeRouteStore(
            AppRoute(
                id = 7, task = "검색", slots = 0,
                actions = """[{"tool":"tap","args":{"target":"검색"}},{"tool":"tap","args":{"target":"장바구니"}}]""",
                outline = "tap 검색 → tap 장바구니", uses = 0, fails = 0, createdAt = 0,
            ),
        )
        val dev = FakeDeviceController(listOf(snap))
        val ex = ToolExecutor(dev, FakeUserGate(), routes = store)
        val result = ex.execute(call("run_route", """{"id":7}"""), screen)
        // Both taps ran on the live screen, by the labels the route stored.
        assertEquals(2, dev.calls.count { it.startsWith("tap(") })
        assertTrue(result.output, result.output.contains("Route 7 done."))
        assertEquals(listOf(7L to true), store.results)
    }

    @Test fun aRunRouteWithNoStoreIsNotOfferedAndRefused() = runTest {
        val ex = ToolExecutor(FakeDeviceController(listOf(snap)), FakeUserGate())
        assertTrue(ex.specs.none { it.name == "run_route" })
        val result = ex.execute(call("run_route", """{"id":1}"""), screen)
        assertTrue(result.output, result.output.startsWith("ERROR"))
    }

    private class FakeRouteStore(var route: AppRoute?) : AppRouteStore {
        val results = mutableListOf<Pair<Long, Boolean>>()

        override suspend fun addRoute(task: String, actions: String, slots: Int, outline: String): Long = 1
        override suspend fun topRoutes(query: String, n: Int): List<AppRoute> = listOfNotNull(route)
        override suspend fun route(id: Long): AppRoute? = route?.takeIf { it.id == id }
        override suspend fun routeResult(id: Long, ok: Boolean) {
            results += id to ok
        }

        override suspend fun deleteAllRoutes() = Unit
        override suspend fun countRoutes(): Int = listOfNotNull(route).size
    }
}
