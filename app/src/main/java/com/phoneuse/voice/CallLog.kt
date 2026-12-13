package com.phoneuse.voice

import android.content.Context
import com.phoneuse.i18n.tr
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** One finished call: when it started, how long it lasted, and whether it ran over the live model. */
@Serializable
data class CallEntry(val startedAt: Long, val seconds: Int, val live: Boolean = false)

/**
 * The last calls, kept on the phone so the menu can say when the last one was and how long it went. The history is a
 * small JSON file in the app's own folder; a call that never reached the listening state is not written.
 */
object CallLog {
    const val FILE = "call_log.json"
    const val KEEP = 20

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(CallEntry.serializer())

    fun read(context: Context): List<CallEntry> {
        val file = File(context.filesDir, FILE)
        if (!file.isFile) return emptyList()
        return runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())
            .sortedByDescending { it.startedAt }
            .take(KEEP)
    }

    /** Adds [entry] at the front and keeps the newest [KEEP]; returns the new list. */
    fun add(context: Context, entry: CallEntry): List<CallEntry> {
        val next = (listOf(entry) + read(context).filterNot { it.startedAt == entry.startedAt && it.seconds == entry.seconds })
            .take(KEEP)
        runCatching {
            val file = File(context.filesDir, FILE)
            val tmp = File(context.filesDir, "$FILE.tmp")
            tmp.writeText(json.encodeToString(serializer, next))
            if (!tmp.renameTo(file)) {
                file.writeText(json.encodeToString(serializer, next))
                tmp.delete()
            }
        }
        return next
    }

    /** The menu's one line: "방금 · 1분 20초", "오늘 15:12 · 40초", "12월 9일 · 2분", or nothing yet. */
    fun line(entries: List<CallEntry>, now: Long, zone: ZoneId, korean: Boolean, longest: Int = 2): String {
        val last = entries.firstOrNull() ?: return tr("No calls yet", "아직 통화가 없어요")
        return label(last, now, zone, korean) + " · " + duration(last.seconds, korean, longest)
    }

    fun label(entry: CallEntry, now: Long, zone: ZoneId, korean: Boolean): String {
        val at = Instant.ofEpochMilli(entry.startedAt).atZone(zone)
        val day = at.toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when {
            ChronoUnit.MINUTES.between(at.toInstant(), Instant.ofEpochMilli(now)) < 2 ->
                tr("Just now", "방금")
            day == today -> (if (korean) {
                val h = at.hour
                val ampm = if (h < 12) "오전" else "오후"
                val h12 = if (h % 12 == 0) 12 else h % 12
                "오늘 $ampm $h12:${at.minute.toString().padStart(2, '0')}"
            } else {
                "Today " + at.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))
            })
            day == today.minusDays(1) -> tr("Yesterday", "어제")
            korean -> "${day.monthValue}월 ${day.dayOfMonth}일"
            else -> day.format(java.time.format.DateTimeFormatter.ofPattern("MMM d"))
        }
    }

    /** "1분 20초" under a minute: "40초"; the longest form names minutes and seconds only. */
    fun duration(seconds: Int, korean: Boolean, longest: Int = 2): String {
        val s = seconds.coerceAtLeast(0)
        val m = s / 60
        val rest = s % 60
        if (longest <= 0) return ""
        return when {
            m <= 0 -> tr("${s}s", "${s}초")
            rest == 0 -> tr("${m}m", "${m}분")
            else -> tr("${m}m ${rest}s", "${m}분 ${rest}초")
        }
    }
}
