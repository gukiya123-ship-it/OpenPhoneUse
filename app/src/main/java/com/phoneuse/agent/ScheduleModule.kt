package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import com.phoneuse.schedule.NewSchedule
import com.phoneuse.schedule.Schedule
import com.phoneuse.schedule.ScheduleAccess
import com.phoneuse.schedule.SchedulePlan
import com.phoneuse.schedule.ScheduleRepeat
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.ZoneId

/**
 * schedule_task / list_schedules / cancel_schedule (v0.0.74): the user's own scheduled tasks, run by the phone's
 * alarm at the asked time with no screen involved. The schedule starts the agent itself at that moment, so these
 * tools only write down what to do — they never do the work now.
 *
 * [access] null (a test without a schedule store, or a build that has none) leaves all three tools out.
 */
internal class ScheduleModule(private val access: ScheduleAccess?) : ToolModule {
    override val specs: List<ToolSpec> get() = SPECS

    override val offered: Set<String> = if (access != null) SPECS.mapTo(HashSet()) { it.name } else emptySet()

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult {
        val a = access ?: return fail("$name is not available")
        return try {
            when (name) {
                "schedule_task" -> add(a, args)
                "list_schedules" -> {
                    val all = a.list()
                    if (all.isEmpty()) {
                        ok(tr("No scheduled tasks yet.", "예약된 작업이 없어요."))
                    } else {
                        ok(all.joinToString("\n") { line(it) })
                    }
                }
                "cancel_schedule" -> {
                    val id = args.long("id") ?: throw IllegalArgumentException("id required")
                    if (!a.cancel(id)) return fail(tr("No schedule [$id]", "예약 [$id]이 없어요"))
                    ok(tr("OK: cancelled schedule [$id].", "OK: 예약 [$id]을 취소했어요."))
                }
                else -> fail("unknown tool $name")
            }
        } catch (e: IllegalArgumentException) {
            fail("invalid arguments: ${e.message}")
        } catch (e: Exception) {
            fail(e.message ?: e.toString())
        }
    }

    private fun add(a: ScheduleAccess, args: JsonObject): ToolResult {
        val prompt = args.text("prompt")?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("prompt required")
        val repeat = when (val wire = args.text("repeat")?.trim()?.lowercase()?.ifEmpty { null } ?: "daily") {
            "once", "한번", "한 번" -> ScheduleRepeat.ONCE
            "daily", "매일" -> ScheduleRepeat.DAILY
            "weekly", "매주" -> ScheduleRepeat.WEEKLY
            "interval", "every", "n분마다" -> ScheduleRepeat.INTERVAL
            else -> throw IllegalArgumentException("repeat must be once, daily, weekly or interval, not $wire")
        }
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        var atMillis = 0L
        var hour = 8
        var minute = 0
        when (repeat) {
            ScheduleRepeat.ONCE -> {
                val at = args.text("at")?.takeIf { it.isNotBlank() }
                val inMinutes = args.long("in_minutes")
                atMillis = when {
                    at != null -> SchedulePlan.parseAt(at) ?: throw IllegalArgumentException(tr("`at` must be like \\\"2026-12-18 09:00\\\"", "`at`은 \\\"2026-12-18 09:00\\\" 형식이어야 해요"))
                    inMinutes != null -> now + maxOf(inMinutes, 1) * 60_000L
                    else -> throw IllegalArgumentException(tr("A once schedule needs `at` or `in_minutes`", "한 번 예약은 `at` 또는 `in_minutes`가 필요해요"))
                }
                if (atMillis <= now) throw IllegalArgumentException(tr("That time has already passed", "그 시각은 이미 지났어요"))
            }
            ScheduleRepeat.DAILY, ScheduleRepeat.WEEKLY -> {
                val clock = args.text("at_time")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: throw IllegalArgumentException(tr("`at_time` is needed, like \\\"08:00\\\"", "`at_time`(\\\"08:00\\\")이 필요해요"))
                val parsed = clock.split(':')
                hour = parsed.getOrNull(0)?.toIntOrNull() ?: throw IllegalArgumentException("at_time must be HH:mm")
                minute = parsed.getOrNull(1)?.toIntOrNull() ?: 0
                if (hour !in 0..23 || minute !in 0..59) throw IllegalArgumentException("at_time must be HH:mm")
            }
            ScheduleRepeat.INTERVAL -> Unit
        }
        val days = when (repeat) {
            ScheduleRepeat.WEEKLY -> (args["days"] as? kotlinx.serialization.json.JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let { d -> dayNumber(d) } }
                .distinct()
            else -> emptyList()
        }
        if (repeat == ScheduleRepeat.WEEKLY && days.isEmpty()) {
            throw IllegalArgumentException(tr("A weekly schedule needs `days`, like [\\\"mon\\\",\\\"wed\\\"]", "매주 예약은 `days`([\\\"mon\\\",\\\"wed\\\"])가 필요해요"))
        }
        val every = args.long("every_minutes")?.toInt() ?: 0
        if (repeat == ScheduleRepeat.INTERVAL && every < SchedulePlan.MIN_INTERVAL_MIN) {
            throw IllegalArgumentException(tr("`every_minutes` must be at least ${SchedulePlan.MIN_INTERVAL_MIN}", "`every_minutes`는 ${SchedulePlan.MIN_INTERVAL_MIN}분 이상이어야 해요"))
        }
        val title = args.text("title")?.trim()?.takeIf { it.isNotEmpty() } ?: SchedulePlan.titleFrom(prompt)
        val saved = a.add(
            NewSchedule(
                title = title.take(SchedulePlan.MAX_TITLE),
                prompt = prompt.take(SchedulePlan.MAX_PROMPT),
                repeat = repeat,
                atMillis = atMillis,
                hour = hour,
                minute = minute,
                days = days,
                everyMinutes = every,
            ),
        )
        val whenText = SchedulePlan.describe(saved, zone)
        val nextText = saved.nextAt.takeIf { it > 0 }?.let { " " + tr("next ${SchedulePlan.stamp(it, zone)}", "다음 실행 ${SchedulePlan.stamp(it, zone)}") }.orEmpty()
        return ok(
            tr(
                "OK: saved schedule [${saved.id}] '${saved.title}' ($whenText). It runs by itself — no need to do the work now. Tell the user in one line.",
                "OK: 예약 [${saved.id}] '${saved.title}' 저장했어요 ($whenText).$nextText 때 알아서 실행해요. 지금 일을 하지는 말고 짧게 알려 주세요.",
            ),
        )
    }

    private fun line(s: Schedule): String {
        val whenText = SchedulePlan.describe(s)
        val next = s.nextAt.takeIf { it > 0 }?.let { SchedulePlan.stamp(it) } ?: tr("off", "꺼짐")
        val last = s.lastResult?.takeIf { it.isNotBlank() }?.let { " · " + tr("last: ", "최근: ") + it } ?: ""
        return "[${s.id}] ${if (s.enabled) "ON" else "OFF"} · $whenText · ${s.title} · ${tr("next ", "다음 ")}${next}$last"
    }

    private fun dayNumber(text: String): Int? = when (text.trim().lowercase()) {
        "1", "mon", "월", "월요일" -> 1
        "2", "tue", "화", "화요일" -> 2
        "3", "wed", "수", "수요일" -> 3
        "4", "thu", "목", "목요일" -> 4
        "5", "fri", "금", "금요일" -> 5
        "6", "sat", "토", "토요일" -> 6
        "7", "sun", "일", "일요일" -> 7
        else -> null
    }

    private fun JsonObject.text(key: String): String? = when (val v = this[key]) {
        null, is JsonNull -> null
        is JsonPrimitive -> v.contentOrNull
        else -> null
    }

    private fun JsonObject.long(key: String): Long? = when (val v = this[key]) {
        null, is JsonNull -> null
        is JsonPrimitive -> v.longOrNull ?: v.contentOrNull?.trim()?.toLongOrNull()
            ?: throw IllegalArgumentException("$key must be a number")
        else -> throw IllegalArgumentException("$key must be a number")
    }

    private fun ok(output: String) = ToolResult(output, null, null, null)

    private fun fail(reason: String) = ToolResult("ERROR: $reason", null, null, null)

    companion object {
        val SPECS: List<ToolSpec> = listOf(
            ToolSpec(
                "schedule_task",
                "Have the phone run a task by itself later or repeatedly: \"매일 아침 8시에 날씨랑 오늘 일정 알려 줘\", " +
                    "\"10분 뒤에 이 페이지 다시 확인해 줘\". It is a real alarm on this phone, so it works with the app " +
                    "closed. Nothing runs now: say the time once and call finish.",
                buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("prompt") {
                            put("type", "string")
                            put("description", "What to do at that moment, as an instruction to yourself (${AgentPrompt.IN_USER_LANGUAGE}).")
                        }
                        putJsonObject("title") {
                            put("type", "string")
                            put("description", "One short line for the list and the notification (optional).")
                        }
                        putJsonObject("repeat") {
                            put("type", "string")
                            put("description", "once | daily | weekly | interval.")
                        }
                        putJsonObject("at") {
                            put("type", "string")
                            put("description", "For once: \\\"2026-12-18 09:00\\\" (or a date).")
                        }
                        putJsonObject("in_minutes") {
                            put("type", "integer")
                            put("description", "For once: minutes from now, e.g. 10.")
                        }
                        putJsonObject("at_time") {
                            put("type", "string")
                            put("description", "For daily/weekly: \\\"08:00\\\".")
                        }
                        putJsonObject("days") {
                            put("type", "array")
                            put("description", "For weekly: mon,tue,wed,thu,fri,sat,sun.")
                            putJsonObject("items") { put("type", "string") }
                        }
                        putJsonObject("every_minutes") {
                            put("type", "integer")
                            put("description", "For interval: minutes between runs, at least ${SchedulePlan.MIN_INTERVAL_MIN}.")
                        }
                    }
                    putJsonArray("required") { add(JsonPrimitive("prompt")) }
                },
            ),
            ToolSpec(
                "list_schedules",
                "The user's scheduled tasks, with their next run and last result.",
                buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {}
                },
            ),
            ToolSpec(
                "cancel_schedule",
                "Cancel a scheduled task by its number [n] (from list_schedules), when the user asks to stop or remove it.",
                buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("id") {
                            put("type", "integer")
                            put("description", "The schedule's number [n].")
                        }
                    }
                    putJsonArray("required") { add(JsonPrimitive("id")) }
                },
            ),
        )
    }
}
