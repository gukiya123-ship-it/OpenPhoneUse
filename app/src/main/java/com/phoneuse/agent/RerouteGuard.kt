package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.model.InputItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * The same attempt twice is enough (v0.0.74): when one call — the same tool on the same element, package or address —
 * fails twice in a row, a third identical call is refused before it runs and the model is given the other ways in for
 * that kind of step. Nothing is remembered across runs; this is this run's own dead end.
 *
 * "Fails" means what the tool said: `ERROR`/`CANCELLED`, or a step that ran and was answered with an error. A call
 * that succeeds clears its own count, so a retry after a real second is not blocked.
 */
class RerouteGuard(private val limit: Int = LIMIT) {
    private val failures = HashMap<String, Int>()

    /** The step this call repeats: tool and target, so two different taps on one screen are two steps. */
    fun key(call: InputItem.FunctionCall, packageName: String?): String {
        val target = target(call)
        return call.name + "|" + (packageName ?: "") + "|" + target
    }

    private fun target(call: InputItem.FunctionCall): String {
        val args = runCatching { Json.parseToJsonElement(call.argumentsJson).jsonObject }.getOrNull()
        val picked = args?.let { a ->
            // The fields that name where a step goes; anything else (a timeout, a label) is not the target.
            listOf("index", "x", "y", "package", "uri", "text", "key", "direction", "query", "id", "name")
                .firstNotNullOfOrNull { k -> (a[k] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }?.let { "$k=$it" } }
        }
        return picked ?: call.argumentsJson.take(120)
    }

    /** The number of identical failures so far. */
    fun count(key: String): Int = synchronized(failures) { failures[key] ?: 0 }

    /**
     * What the model is told instead of running [call], or null when it may run. From the [limit]-th identical failure
     * on, the same call is not sent: the step is going nowhere, and the next one must be a different route.
     */
    fun block(call: InputItem.FunctionCall, packageName: String?): String? {
        // A finish, a question or a data read is never a "route" to change: those still run.
        if (call.name in NEVER_BLOCKED) return null
        val key = key(call, packageName)
        val failed = count(key)
        if (failed < limit) return null
        return "ERROR: this is the same step that already failed $failed times (" + call.name + "). It is not sent again. " +
            "Change the route now: " + routes(call.name)
    }

    /** Records the step's end: a failure counts against its key, a success clears it. */
    fun after(call: InputItem.FunctionCall, packageName: String?, failed: Boolean) {
        val key = key(call, packageName)
        synchronized(failures) {
            if (failed) {
                failures[key] = (failures[key] ?: 0) + 1
            } else {
                failures.remove(key)
            }
            // One run cannot fail forever in new places: keep the map small.
            if (failures.size > MAX_KEYS) failures.keys.firstOrNull()?.let { failures.remove(it) }
        }
    }

    /** The other ways into this kind of step, in the model's language. */
    fun routes(tool: String): String = when (tool) {
        "tap", "long_press", "press_key", "swipe", "scroll", "scroll_until" ->
            tr(
                "find the control by its name, scroll half a page, go back and take another tab, menu or link, " +
                    "open the app's own search, or reach the same place with open_uri (a deep link).",
                "같은 화면에서 이름으로 요소를 다시 찾고, 반 페이지 스크롤하고, 뒤로 가서 다른 탭·메뉴·링크로, " +
                    "앱 자체 검색으로, 또는 open_uri 딥링크로 같은 곳에 도달하세요.",
            )
        "type_text", "press_key" ->
            tr(
                "focus the field again (or the one under it), clear it and retype, use paste or the keyboard's enter, " +
                    "or reach the screen with a search URL instead of typing.",
                "칸을 다시 눌러 포커스하고 지운 뒤 다시 입력하거나, 붙여넣기·키보드의 엔터를 쓰거나, " +
                    "입력 대신 검색 URL로 그 화면에 가세요.",
            )
        "open_app", "open_uri" ->
            tr(
                "open the app fresh, reach the same place with another app (web instead of app), or a deep link.",
                "앱을 fresh로 다시 열거나, 같은 일을 다른 앱(웹)으로 하거나, 딥링크로 가세요.",
            )
        "batch", "batch_actions" ->
            tr(
                "send the steps one at a time so the screen can be read between them, or start the batch at the " +
                    "element that actually changed.",
                "한 단계씩 보내 화면을 읽으며 진행하거나, 실제로 바뀐 요소부터 배치를 다시 짜세요.",
            )
        else ->
            tr(
                "try a different tool for the same job, another app, a screenshot, or a web search.",
                "같은 일을 다른 도구·다른 앱·스크린샷·웹 검색으로 해 보세요.",
            )
    }

    companion object {
        /** Identical failures in a row after which the same call is refused. */
        const val LIMIT = 2

        private const val MAX_KEYS = 40

        /** finish and asking are never a route; a data read can be repeated safely when the data is what changed. */
        private val NEVER_BLOCKED = setOf("finish", "ask_user", "hand_to_user", "update_plan", "delegate", "schedule_task")
    }
}
