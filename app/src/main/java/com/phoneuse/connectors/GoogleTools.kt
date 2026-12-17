package com.phoneuse.connectors

import com.phoneuse.i18n.tr
import com.phoneuse.agent.ToolResult
import com.phoneuse.agent.UserGate
import com.phoneuse.cards.DraftCard
import com.phoneuse.mcp.McpClient
import com.phoneuse.mcp.TooLargeException
import com.phoneuse.mcp.callCancellable
import com.phoneuse.mcp.readCapped
import com.phoneuse.mcp.readPrefix
import com.phoneuse.model.ToolSpec
import com.phoneuse.risk.RiskCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64

/**
 * The Google connector's tools: gmail_search, gmail_read, gmail_draft, gmail_send, drive_search, drive_read_text, and
 * the calendar's gcal_list, gcal_create, gcal_update (v0.0.74).
 * gmail_draft only saves a draft (and shows the draft card); gmail_send always asks SEND first and then sends via
 * drafts.send, reusing the draft gmail_draft made for the same mail. The calendar tools work through the API, so
 * nothing opens the Calendar app on the phone.
 */
class GoogleTools(private val api: GoogleApi) {
    /** Drafts this process created, by (to, subject, body), so [send] sends that same draft. */
    private val drafts = LinkedHashMap<Triple<String, String, String>, String>()

    val specs: List<ToolSpec> = listOf(
        spec(
            "gmail_search",
            "Search the user's Gmail (connected Google account). q uses Gmail search syntax, e.g. \"from:kim newer_than:7d\", " +
                "\"is:unread\", \"subject:견적\". Returns up to 10 mails: id, from, subject, date, snippet.",
            "q" to "Gmail search query.",
        ),
        spec("gmail_read", "Read one Gmail message (from gmail_search) as text.", "id" to "Message id."),
        spec(
            "gmail_draft",
            "Save an email draft in the user's Gmail and show it as a draft card. Does not send. " +
                "Use it when the user wants to write or reply to an email.",
            "to" to "Recipient email address(es), comma separated.",
            "subject" to "Subject.",
            "body" to "Plain-text body.",
        ),
        spec(
            "gmail_send",
            "Send an email from the user's Gmail. The app always asks the user to confirm first. Use it when the user " +
                "asks to send (for example after a draft card's 보내기); pass the same to, subject and body as the draft.",
            "to" to "Recipient email address(es), comma separated.",
            "subject" to "Subject.",
            "body" to "Plain-text body.",
        ),
        spec(
            "drive_search",
            "Search the user's Google Drive by file content and name. Returns up to 10 files: id, name, type, modified.",
            "q" to "Words to look for.",
        ),
        spec("drive_read_text", "Read a Google Drive file (from drive_search) as text: Docs, Sheets (CSV), Slides and text files.", "id" to "File id."),
        specWith(
            "gcal_list",
            "Read the connected Google account's calendar (primary) through the API, without opening the Calendar app. " +
                "Returns up to 20 events in time order: id, when, title, place. `from`/`to` are date-times like " +
                "\"2026-12-18 09:00\" or dates like \"2026-12-18\"; left out, the window is now to 7 days ahead.",
            required = emptyList(),
            props = arrayOf(
                "from" to "Window start (optional).",
                "to" to "Window end (optional).",
                "q" to "Words to look for in title, place or note (optional).",
            ),
        ),
        specWith(
            "gcal_create",
            "Add an event to the connected Google account's calendar through the API. `start` is \"2026-12-18 09:00\" " +
                "(a date alone makes a whole-day event). `end` is optional: a timed event defaults to an hour, a whole-day " +
                "event to that day. Use it when the user asks to put something on their calendar.",
            required = listOf("summary", "start"),
            props = arrayOf(
                "summary" to "Event title.",
                "start" to "Start: \"2026-12-18 09:00\" or \"2026-12-18\".",
                "end" to "End (optional).",
                "location" to "Place (optional).",
                "description" to "Note (optional).",
                "all_day" to "\"true\" for a whole-day event (optional).",
            ),
        ),
        specWith(
            "gcal_update",
            "Change an event on the connected account's calendar (from gcal_list) by id: any of title, start, end, " +
                "place, note. Only what you pass changes.",
            required = listOf("id"),
            props = arrayOf(
                "id" to "Event id.",
                "summary" to "New title (optional).",
                "start" to "New start (optional).",
                "end" to "New end (optional).",
                "location" to "New place (optional).",
                "description" to "New note (optional).",
                "all_day" to "\"true\" for a whole-day event (optional).",
            ),
        ),
    )

    val names: Set<String> = specs.mapTo(HashSet()) { it.name }

    suspend fun call(name: String, args: JsonObject, gate: UserGate): ToolResult = try {
        when (name) {
            "gmail_search" -> {
                val found = api.searchMail(args.need("q"))
                ok(if (found.isEmpty()) "메일 없음" else found.joinToString("\n") { "[${it.id}] ${it.date} · ${it.from} · ${it.subject} — ${it.snippet}" })
            }
            "gmail_read" -> {
                val m = api.readMail(args.need("id"))
                ok(GoogleApi.truncateText("From: ${m.from}\nTo: ${m.to}\nDate: ${m.date}\nSubject: ${m.subject}\n\n${m.body}"))
            }
            "gmail_draft" -> draft(args.need("to"), args.str("subject").orEmpty(), args.need("body"))
            "gmail_send" -> send(args.need("to"), args.str("subject").orEmpty(), args.need("body"), gate)
            "drive_search" -> {
                val files = api.searchDrive(args.need("q"))
                ok(if (files.isEmpty()) "파일 없음" else files.joinToString("\n") { "[${it.id}] ${it.name} (${it.mimeType.substringAfterLast('.')}${it.modified?.let { m -> ", $m" }.orEmpty()})" })
            }
            "drive_read_text" -> {
                val (fileName, text) = api.readDriveText(args.need("id")) ?: return fail("텍스트로 읽을 수 없는 파일이에요")
                ok("# $fileName\n$text")
            }
            "gcal_list" -> {
                val from = args.point("from") ?: CalendarTime.now()
                val to = args.point("to") ?: CalendarTime.daysAhead(7)
                val events = api.listEvents(from, to, max = CAL_MAX_EVENTS, q = args.str("q"))
                if (events.isEmpty()) {
                    ok(tr("No events: ${CalendarTime.describe(from, to)}", "일정 없음: ${CalendarTime.describe(from, to)}"))
                } else {
                    ok(events.joinToString("\n") { e ->
                        val whenText = CalendarTime.describe(e.start, e.end)
                        val where = e.location?.let { " · $it" }.orEmpty()
                        "[${e.id}] $whenText · ${e.summary}$where"
                    })
                }
            }
            "gcal_create" -> {
                val summary = args.need("summary").trim()
                val allDay = args.bool("all_day") || args.str("start")?.let { CalendarTime.parse(it) }?.allDay == true
                val start = args.point("start") ?: return fail("start 형식이 올바르지 않아요(\"2026-12-18 09:00\" 또는 \"2026-12-18\")")
                val end = when {
                    allDay -> CalendarTime.allDayEnd(start, args.point("end"))
                    else -> args.point("end") ?: CalendarTime.parse(
                        java.time.OffsetDateTime.parse(start.dateTime).plusHours(1).format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                    )!!
                }
                val created = api.createEvent(summary, start, end, args.str("description"), args.str("location"))
                ok(
                    tr(
                        "OK: added to the calendar — ${CalendarTime.describe(created.start, created.end)} · ${created.summary} (id ${created.id})",
                        "OK: 캘린더에 등록했어요 — ${CalendarTime.describe(created.start, created.end)} · ${created.summary} (id ${created.id})",
                    ),
                )
            }
            "gcal_update" -> {
                val id = args.need("id")
                val allDay = args.bool("all_day")
                val start = args.point("start", optional = true)
                val end = args.point("end", optional = true)
                if (allDay && start != null && !start.allDay) {
                    val day = start.instant(CalendarTime.SEOUL)?.atZone(CalendarTime.SEOUL)?.toLocalDate() ?: return fail("start 형식이 올바르지 않아요")
                    val from = CalendarTime.allDay(day)
                    val updated = api.updateEvent(id, args.str("summary"), from, CalendarTime.allDayEnd(from, end), args.str("description"), args.str("location"))
                    return ok("OK: 일정을 수정했어요 — ${CalendarTime.describe(updated.start, updated.end)} · ${updated.summary} (id ${updated.id})")
                }
                val updated = api.updateEvent(id, args.str("summary"), start, end, args.str("description"), args.str("location"))
                ok("OK: 일정을 수정했어요 — ${CalendarTime.describe(updated.start, updated.end)} · ${updated.summary} (id ${updated.id})")
            }
            else -> fail("unknown tool $name")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalArgumentException) {
        fail("invalid arguments: ${e.message}")
    } catch (e: Exception) {
        fail((e.message ?: e.toString()) + ConnectionHints.google(e))
    }

    private suspend fun draft(to: String, subject: String, body: String): ToolResult {
        val id = api.createDraft(to, subject, body)
        synchronized(drafts) {
            drafts[Triple(to, subject, body)] = id
            while (drafts.size > MAX_DRAFTS) drafts.remove(drafts.keys.first())
        }
        return ToolResult(
            "OK: Gmail에 초안을 저장했어요 (draft_id $id). 초안 카드를 보여줬어요. 보내려면 사용자가 원할 때 gmail_send를 같은 내용으로 호출하세요.",
            null, null, null,
            card = DraftCard("email", to, subject.ifBlank { null }, body)
        )
    }

    private suspend fun send(to: String, subject: String, body: String, gate: UserGate): ToolResult {
        // The whole body: the user approves exactly what is sent (an injected mail could hide a payload past a cut).
        val flat = body.replace(Regex("\\s+"), " ").trim()
        val preview = if (flat.length <= BODY_PREVIEW_CHARS) {
            flat
        } else {
            flat.take(BODY_PREVIEW_CHARS) + tr("… (${flat.length - BODY_PREVIEW_CHARS} more characters)", "… (${flat.length - BODY_PREVIEW_CHARS}자 더 있음)")
        }
        if (!gate.confirm(RiskCategory.SEND, tr("Send mail: $to · \"${subject.take(PREVIEW_CHARS)}\" — \"$preview\"", "메일 보내기: $to · \"${subject.take(PREVIEW_CHARS)}\" — \"$preview\""))) {
            return ToolResult("CANCELLED by user", null, null, null)
        }
        val key = Triple(to, subject, body)
        val draftId = synchronized(drafts) { drafts.remove(key) } ?: api.createDraft(to, subject, body)
        val messageId = api.sendDraft(draftId)
        return ok("OK: 메일을 보냈어요${messageId?.let { " (message_id $it)" }.orEmpty()}")
    }

    private fun ok(output: String) = ToolResult(output, null, null, null)

    private fun fail(reason: String) = ToolResult("ERROR: $reason", null, null, null)

    private fun JsonObject.str(key: String): String? = when (val v = this[key]) {
        null, is JsonNull -> null
        is JsonPrimitive -> v.content
        else -> throw IllegalArgumentException("$key must be a string")
    }

    private fun JsonObject.need(key: String): String = str(key)?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("$key required")

    private fun JsonObject.bool(key: String): Boolean = str(key)?.trim()?.lowercase() in setOf("true", "1", "yes", "y")

    /** [key] as a calendar point; null when absent (or [optional] and unreadable). Throws on a value that cannot be read. */
    private fun JsonObject.point(key: String, optional: Boolean = false): CalendarPoint? {
        val text = str(key)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parsed = CalendarTime.parse(text)
        if (parsed == null && !optional) throw IllegalArgumentException("$key is not a date or date-time: $text")
        return parsed
    }

    private companion object {
        const val MAX_DRAFTS = 20
        const val PREVIEW_CHARS = 60

        /** How many events a gcal_list returns; more than this is a calendar, not an answer. */
        const val CAL_MAX_EVENTS = 20

        /** A mail body longer than this is shown cut, with the count of characters left out. */
        const val BODY_PREVIEW_CHARS = 4_000

        fun spec(name: String, description: String, vararg props: Pair<String, String>) =
            specWith(name, description, props.filter { it.first != "subject" }.map { it.first }, props)

        /** [required] names the props that may not be left out; the rest are optional. */
        fun specWith(name: String, description: String, required: List<String>, props: Array<out Pair<String, String>>) = ToolSpec(
            name,
            "[Google connector] $description",
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    for ((k, d) in props) putJsonObject(k) {
                        put("type", "string")
                        put("description", d)
                    }
                }
                putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
            },
        )
    }
}
