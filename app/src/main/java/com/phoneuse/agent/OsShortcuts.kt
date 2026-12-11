package com.phoneuse.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import kotlinx.serialization.json.JsonObject
import java.util.Calendar
import java.util.TimeZone

/**
 * One system intent, ready to send: the whole of a task that would otherwise be four or five taps through an app's
 * menus (open Contacts, search, open the person, tap the phone number…).
 *
 * It is plain data (action, data URI, extras), so it can be built and checked on the JVM without an Android
 * runtime; [SystemShortcutModule] turns it into an `Intent` and sends it.
 *
 * What it never does: it composes, it does not send. A text opens with the words in it, a call opens the dialer,
 * a calendar event opens the calendar's editor, a map route opens the map. The one thing a person must do — press
 * send, call or save — stays theirs.
 */
data class ShortcutIntent(
    val action: String,
    /** The intent's data URI, or null for an intent that only carries extras. */
    val data: String? = null,
    /** The app the intent is addressed to, when only one app can take it. */
    val packageName: String? = null,
    /** String, Int, Long or Boolean extras. */
    val extras: Map<String, Any> = emptyMap(),
    /** Human-readable one-liner for the result the model reads. */
    val label: String,
)

/**
 * The tools behind "0.5 seconds, no screens": the actions whose whole point is that the phone can be told to do
 * them, instead of the agent walking an app's UI.
 *
 * Everyday examples: text 엄마 saying I'll be late (the message opens in the SMS app, unsent), show 엄마's contact
 * card, open the map with the route to a place already planned, start a 10-minute timer, add an event at 3 pm,
 * open an app's Play Store page or its notification settings.
 *
 * Money, sending and deleting are not here: those go through the app's own tools, whose confirmation cards name
 * exactly what will happen.
 */
object OsShortcuts {
    const val TOOL = "system_shortcut"

    /** The actions, as the tool's description and schema offer them. */
    val ACTIONS = listOf(
        "dial", "compose_sms", "contact", "web", "search", "map", "navigate",
        "alarm", "timer", "calendar", "share", "app_page", "app_notifications",
    )

    /**
     * The intent for [action] with [args], or a failure that says what is missing. Throws [ArgException] (an
     * IllegalArgumentException) for a malformed argument, like every tool's arguments.
     */
    fun build(action: String, args: JsonObject, now: Long = System.currentTimeMillis()): Result<ShortcutIntent> = runCatching {
        when (action) {
            "dial" -> {
                val number = phone(args.requireStr("number"))
                ShortcutIntent(Intent.ACTION_DIAL, "tel:$number", label = "Dialer with $number")
            }
            "compose_sms" -> {
                val number = phone(args.requireStr("to"))
                val body = args.str("body")?.trim().orEmpty()
                val extras = if (body.isEmpty()) emptyMap() else mapOf(EXTRA_SMS_BODY to body)
                // smsto: is what every SMS app answers; the message is there, the send button is not pressed.
                ShortcutIntent(Intent.ACTION_VIEW, "smsto:$number", extras = extras, label = "New text to $number")
            }
            "contact" -> {
                val query = args.requireStr("name").trim()
                ShortcutIntent(
                    Intent.ACTION_VIEW,
                    CONTACTS_FILTER + encode(query),
                    label = "Contacts for \"$query\"",
                )
            }
            "web" -> {
                val url = url(args.requireStr("url"))
                ShortcutIntent(Intent.ACTION_VIEW, url, label = "Browser at $url")
            }
            "search" -> {
                val query = args.requireStr("query").trim()
                ShortcutIntent(
                    Intent.ACTION_WEB_SEARCH,
                    extras = mapOf("query" to query),
                    label = "Web search \"$query\"",
                )
            }
            "map" -> {
                val (lat, lng) = latLng(args)
                val name = args.str("name")?.trim()
                val q = if (name.isNullOrEmpty()) "$lat,$lng" else "$lat,$lng(${name})"
                ShortcutIntent(Intent.ACTION_VIEW, "geo:$lat,$lng?q=${encode(q)}", label = "Map at ${name ?: "$lat,$lng"}")
            }
            "navigate" -> {
                val (lat, lng) = latLng(args)
                val name = args.str("name")?.trim()
                val q = if (name.isNullOrEmpty()) "$lat,$lng" else "$lat,$lng(${encode(name)})"
                // The navigation intent: turn-by-turn in the default map app, no menu walking.
                ShortcutIntent(Intent.ACTION_VIEW, "google.navigation:q=$q", label = "Directions to ${name ?: "$lat,$lng"}")
            }
            "alarm" -> {
                val hour = args.requireInt("hour")
                val minute = args.requireInt("minute")
                if (hour !in 0..23 || minute !in 0..59) throw ArgException("hour 0-23, minute 0-59")
                val message = args.str("label")?.trim().orEmpty()
                ShortcutIntent(
                    ACTION_SET_ALARM,
                    extras = buildMap {
                        put(EXTRA_ALARM_HOUR, hour)
                        put(EXTRA_ALARM_MINUTES, minute)
                        put(EXTRA_ALARM_SKIP_UI, true)
                        if (message.isNotEmpty()) put(EXTRA_ALARM_MESSAGE, message)
                    },
                    label = "Alarm %02d:%02d".format(hour, minute) + if (message.isEmpty()) "" else " ($message)",
                )
            }
            "timer" -> {
                val seconds = args.requireInt("seconds")
                if (seconds !in 1..86_400) throw ArgException("seconds 1-86400")
                val message = args.str("label")?.trim().orEmpty()
                ShortcutIntent(
                    ACTION_SET_TIMER,
                    extras = buildMap {
                        put(EXTRA_ALARM_LENGTH, seconds)
                        put(EXTRA_ALARM_SKIP_UI, true)
                        if (message.isNotEmpty()) put(EXTRA_ALARM_MESSAGE, message)
                    },
                    label = "Timer ${seconds}s" + if (message.isEmpty()) "" else " ($message)",
                )
            }
            "calendar" -> {
                val title = args.requireStr("title").trim()
                val begin = args.str("start")?.let { parseTime(it) ?: throw ArgException("start must be an ISO 8601 local time, e.g. 2026-12-11T15:00") }
                    ?: throw ArgException("start required")
                val end = args.str("end")?.let { parseTime(it) ?: throw ArgException("end must be an ISO 8601 local time") }
                    ?: (begin + DEFAULT_EVENT_MS)
                if (end <= begin) throw ArgException("end must be after start")
                val extras = buildMap<String, Any> {
                    put(EXTRA_CAL_TITLE, title)
                    put(EXTRA_CAL_BEGIN, begin)
                    put(EXTRA_CAL_END, end)
                    args.str("location")?.trim()?.takeIf { it.isNotEmpty() }?.let { put(EXTRA_CAL_LOCATION, it) }
                    args.str("description")?.trim()?.takeIf { it.isNotEmpty() }?.let { put(EXTRA_CAL_DESCRIPTION, it) }
                }
                ShortcutIntent(Intent.ACTION_INSERT, CALENDAR_EVENTS, extras = extras, label = "Calendar editor for \"$title\"")
            }
            "share" -> {
                val text = args.requireStr("text").trim()
                val extras = buildMap<String, Any> {
                    put(Intent.EXTRA_TEXT, text)
                    args.str("subject")?.trim()?.takeIf { it.isNotEmpty() }?.let { put(Intent.EXTRA_SUBJECT, it) }
                }
                ShortcutIntent(Intent.ACTION_SEND, extras = extras, label = "Share sheet with ${text.take(30)}")
            }
            "app_page" -> {
                val pkg = packageName(args.requireStr("package"))
                ShortcutIntent(Intent.ACTION_VIEW, "market://details?id=$pkg", label = "Store page of $pkg")
            }
            "app_notifications" -> {
                val pkg = packageName(args.requireStr("package"))
                ShortcutIntent(
                    ACTION_APP_NOTIFICATION_SETTINGS,
                    extras = mapOf(EXTRA_APP_PACKAGE to pkg),
                    label = "Notification settings of $pkg",
                )
            }
            else -> throw ArgException("unknown action \"$action\"; one of ${ACTIONS.joinToString(", ")}")
        }
    }

    /** Digits, a leading + and the separators people write; a number the dialer can use. */
    fun phone(raw: String): String {
        val trimmed = raw.trim()
        val digits = buildString {
            trimmed.forEachIndexed { i, c ->
                when {
                    c.isDigit() || c == '*' || c == '#' -> append(c)
                    c == '+' && i == 0 -> append(c)
                    c in " -.()" -> Unit
                    else -> Unit
                }
            }
        }
        if (digits.count(Char::isDigit) < 3) throw ArgException("\"$raw\" is not a phone number")
        return digits
    }

    /** A URL with a scheme, adding https:// when the request gave none. */
    fun url(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) throw ArgException("url required")
        val hasScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*://").containsMatchIn(text) ||
            text.startsWith("tel:") || text.startsWith("sms:") || text.startsWith("mailto:")
        val withScheme = if (hasScheme) text else "https://$text"
        if (withScheme.none { it == '.' } && !withScheme.contains("://localhost")) {
            throw ArgException("\"$raw\" is not an address")
        }
        return withScheme
    }

    /** An ISO 8601 local date-time ("2026-12-11T15:00", seconds optional) as epoch ms in the phone's zone. */
    fun parseTime(raw: String): Long? {
        val text = raw.trim().replace(' ', 'T')
        val match = ISO.find(text) ?: return null
        val (y, mo, d, h, mi) = match.destructured
        val calendar = Calendar.getInstance(TimeZone.getDefault()).apply {
            clear()
            set(y.toInt(), mo.toInt() - 1, d.toInt(), h.toInt(), mi.toInt(), 0)
        }
        return calendar.timeInMillis
    }

    private fun latLng(args: JsonObject): Pair<String, String> {
        val lat = args.requireNum("lat")
        val lng = args.requireNum("lng")
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) throw ArgException("lat/lng out of range")
        return trim(lat) to trim(lng)
    }

    private fun trim(v: Double): String = if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()

    private fun encode(value: String): String = buildString {
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val c = (byte.toInt() and 0xFF).toChar()
            val plain = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '.' || c == '_' || c == '~'
            if (plain) append(c) else append('%').append("%02X".format(byte.toInt() and 0xFF))
        }
    }

    private fun packageName(raw: String): String {
        val pkg = raw.trim()
        if (!PACKAGE.matches(pkg)) throw ArgException("\"$raw\" is not a package name")
        return pkg
    }

    private val ISO = Regex("""(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})""")
    private val PACKAGE = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$""")

    /** An event's default length when the request gave only a start. */
    const val DEFAULT_EVENT_MS = 60 * 60 * 1000L

    // The intent contract's own names (android.provider.AlarmClock / CalendarContract / Settings).
    const val ACTION_SET_ALARM = "android.intent.action.SET_ALARM"
    const val ACTION_SET_TIMER = "android.intent.action.SET_TIMER"
    const val ACTION_APP_NOTIFICATION_SETTINGS = "android.settings.APP_NOTIFICATION_SETTINGS"
    const val CALENDAR_EVENTS = "content://com.android.calendar/events"
    const val CONTACTS_FILTER = "content://com.android.contacts/data/phones/filter/"
    const val EXTRA_ALARM_HOUR = "android.intent.extra.alarm.HOUR"
    const val EXTRA_ALARM_MINUTES = "android.intent.extra.alarm.MINUTES"
    const val EXTRA_ALARM_LENGTH = "android.intent.extra.alarm.LENGTH"
    const val EXTRA_ALARM_MESSAGE = "android.intent.extra.alarm.MESSAGE"
    const val EXTRA_ALARM_SKIP_UI = "android.intent.extra.alarm.SKIP_UI"
    const val EXTRA_SMS_BODY = "sms_body"
    const val EXTRA_CAL_TITLE = "title"
    const val EXTRA_CAL_BEGIN = "beginTime"
    const val EXTRA_CAL_END = "endTime"
    const val EXTRA_CAL_LOCATION = "eventLocation"
    const val EXTRA_CAL_DESCRIPTION = "description"
    const val EXTRA_APP_PACKAGE = "android.provider.extra.APP_PACKAGE"
}

/**
 * `system_shortcut`: sends one [ShortcutIntent]. It is a device action (it changes the screen), so the run's touch
 * blocking is up before it, and the result carries the screen it landed on, so the model sees the filled dialer or
 * the unsent message and carries on from there.
 */
internal class SystemShortcutModule(
    /** Sends the intent; false when nothing on the phone takes it. */
    private val open: suspend (ShortcutIntent) -> Boolean,
) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            OsShortcuts.TOOL,
            "Do one small thing through the system directly, in under a second and with no screens to walk: " +
                "dial(A number) opens the dialer filled in, compose_sms(To, body?) opens a new text with the words " +
                "in it unsent, contact(name) shows that person's contact card, web(url), search(query), " +
                "map(lat, lng, name?) and navigate(lat, lng, name?) open the map, alarm(hour, minute), " +
                "timer(seconds), calendar(title, start, end?) opens the calendar's editor on a new event, " +
                "share(text) opens the share sheet, app_page(package) and app_notifications(package). " +
                "It never sends, calls, saves or pays: whatever needs a person's press opens ready for it. " +
                "Prefer this over opening an app and tapping through it for exactly these; for anything else use " +
                "open_uri, open_app or the app's own tools.",
            schema(
                required = listOf("action"),
                props = mapOf(
                    "action" to enumProp("What to do.", OsShortcuts.ACTIONS),
                    "number" to prop("string", "dial: the number, as written (010-1234-5678)."),
                    "to" to prop("string", "compose_sms: the number to text."),
                    "body" to prop("string", "compose_sms: the message, in the user's words."),
                    "name" to prop("string", "contact: the name to search; map/navigate: what the place is called."),
                    "url" to prop("string", "web: the address (https is added when left out)."),
                    "query" to prop("string", "search: what to search the web for."),
                    "lat" to prop("number", "map/navigate: latitude."),
                    "lng" to prop("number", "map/navigate: longitude."),
                    "hour" to prop("integer", "alarm: 0-23."),
                    "minute" to prop("integer", "alarm: 0-59."),
                    "seconds" to prop("integer", "timer: 1-86400."),
                    "label" to prop("string", "alarm/timer: its name (optional)."),
                    "title" to prop("string", "calendar: the event title."),
                    "start" to prop("string", "calendar: ISO 8601 local time, e.g. 2026-12-11T15:00."),
                    "end" to prop("string", "calendar: ISO 8601 local time (an hour after start when left out)."),
                    "location" to prop("string", "calendar: place (optional)."),
                    "description" to prop("string", "calendar: note (optional)."),
                    "text" to prop("string", "share: the words to hand to the share sheet."),
                    "subject" to prop("string", "share: subject (optional)."),
                    "package" to prop("string", "app_page/app_notifications: the app's package name."),
                ),
            ),
        ),
    )

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult {
        if (name != OsShortcuts.TOOL) return ToolResult("ERROR: unknown tool $name", null, null, null)
        val action = args.str("action")?.trim()?.lowercase()
            ?: return ToolResult("ERROR: invalid arguments: action required", null, null, null)
        val built = OsShortcuts.build(action, args).getOrElse { e ->
            return ToolResult("ERROR: invalid arguments: ${e.message}", null, null, null)
        }
        if (!open(built)) {
            return ToolResult(
                tr(
                    "ERROR: no app on this phone takes that (${built.label}). Open the app itself and do it there.",
                    "ERROR: 이 폰에서 그 동작을 받을 앱이 없어요(${built.label}). 앱을 직접 열어서 처리하세요.",
                ),
                null, null, null,
            )
        }
        val head = tr("OK: ${built.label}", "OK: ${built.label} 열었어요")
        return context.settled(head, afterTool = "open_uri")
    }
}

/** Turns a [ShortcutIntent] into a real `Intent` and sends it (a tool call's own launch; nothing here is automatic). */
object ShortcutLauncher {
    /**
     * Sends [spec]: the accessibility service when it is connected, since a service may open an activity from the
     * background and the app's own context may not (Android 10+), and [context] otherwise. Without any context (a
     * unit test) the URI-only intents go through [fallback].
     */
    suspend fun open(context: Context?, fallback: suspend (String) -> Boolean, spec: ShortcutIntent): Boolean {
        val starter: Context? = com.phoneuse.service.PhoneUseAccessibilityService.instance ?: context
        if (starter == null) return spec.data?.let { fallback(it) } ?: false
        val intent = Intent(spec.action).apply {
            spec.data?.let { data = Uri.parse(it) }
            spec.packageName?.let { setPackage(it) }
            for ((key, value) in spec.extras) {
                when (value) {
                    is String -> putExtra(key, value)
                    is Int -> putExtra(key, value)
                    is Long -> putExtra(key, value)
                    is Boolean -> putExtra(key, value)
                }
            }
            if (Intent.ACTION_SEND == spec.action) type = "text/plain"
        }
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            starter.startActivity(intent)
            true
        } catch (e: RuntimeException) {
            // Nothing takes it, or the platform refused a background start: the model is told and uses the app.
            false
        }
    }
}
