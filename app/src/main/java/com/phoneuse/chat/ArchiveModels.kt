package com.phoneuse.chat

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * One thing the chat kept: an attachment that went in or came back, with the conversation it belongs to and when.
 * Built for 보관함 (the archive tab), which lists what the conversations hold without opening each one.
 */
data class ArchivedAttachment(
    /** `messageId:attachmentId`: unique across the archive, and stable when the list is redrawn. */
    val id: String,
    val conversationId: Long,
    val conversationTitle: String,
    val at: Long,
    val kind: AttachmentKind,
    /** The file's name; null for a photo taken or sent without one. */
    val name: String?,
    /** The stored image file's name inside `files/attachments`, for a thumbnail. */
    val file: String?,
    /** The extracted text of a document, for the row's one-line preview. */
    val preview: String? = null,
) {
    val isMedia: Boolean get() = kind == AttachmentKind.IMAGE

    /** What the row calls it: the file's name, or \"사진\" for an unnamed photo. */
    fun label(photo: String, file: String): String = name?.takeIf { it.isNotBlank() } ?: if (isMedia) photo else file
}

/** One day of the archive: a heading and what was kept on it, newest first. */
data class ArchiveDay(val at: Long, val items: List<ArchivedAttachment>)

/**
 * 보관함's grouping, kept out of the composables so the labels can be checked without a phone: today, yesterday and
 * then the date itself, newest day first, newest item first inside each day.
 */
object ArchiveGrouping {
    fun groups(items: List<ArchivedAttachment>, now: Long, zone: ZoneId): List<ArchiveDay> {
        val dayOf = { at: Long -> Instant.ofEpochMilli(at).atZone(zone).toLocalDate() }
        return items
            .sortedByDescending { it.at }
            .groupBy { dayOf(it.at) }
            .entries
            .sortedByDescending { it.key }
            .map { (_, list) -> ArchiveDay(list.first().at, list) }
    }

    /** "오늘", "어제", then "12월 9일" (or "12/9" outside Korean, which the caller decides by passing [korean]). */
    fun dayLabel(at: Long, now: Long, zone: ZoneId, korean: Boolean, todayText: String, yesterdayText: String): String {
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when {
            day == today -> todayText
            day == today.minusDays(1) -> yesterdayText
            korean -> "${day.monthValue}월 ${day.dayOfMonth}일"
            else -> day.format(DateTimeFormatter.ofPattern("MMM d"))
        }
    }

    /** "오후 3:12" for a row: the clock time the attachment was kept. */
    fun timeLabel(at: Long, zone: ZoneId, korean: Boolean): String {
        val t = Instant.ofEpochMilli(at).atZone(zone).toLocalTime()
        return if (korean) {
            val hour = if (t.hour < 12) "오전" else "오후"
            val h12 = when (val h = t.hour % 12) { 0 -> 12; else -> h }
            "$hour $h12:${t.minute.toString().padStart(2, '0')}"
        } else {
            t.format(DateTimeFormatter.ofPattern("h:mm a"))
        }
    }
}
