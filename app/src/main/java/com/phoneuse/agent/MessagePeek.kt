package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.phone.StoredNotification

/**
 * A message that is worth a peek: a long one, or one that carries a sum, an account, an appointment or an address —
 * the kinds people re-read twice and answer late.
 *
 * Deciding this costs nothing (no model, no screen): the notification already holds the words, and the patterns are
 * the same ones the digest uses. The peek itself is a small floating card (see
 * [com.phoneuse.overlay.FloatingPeek]) offering "요약" and "답장 초안"; the work starts only when one is tapped, so a
 * busy chat does not spend a model call per message.
 */
object MessagePeek {
    /** The apps whose messages are conversations: KakaoTalk and the phone's own text apps. */
    val MESSENGERS = setOf(
        "com.kakao.talk",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.android.mms",
        "com.sec.android.app.sbrowser.messaging",
    )

    /** A body at least this long is a re-read: two lines of a chat bubble are not. */
    const val LONG = 90

    /** The same sender's next peek waits at least this long, so a burst of messages is one card. */
    const val SAME_SENDER_MS = 60_000L

    /** How long the card stays without a tap. */
    const val SHOW_MS = 12_000L

    data class Peek(
        val packageName: String,
        val appLabel: String,
        val sender: String,
        val body: String,
        val tags: List<String>,
        val at: Long,
    )

    /** Whether [n] is a message worth one peek. */
    fun worth(n: StoredNotification, now: Long = System.currentTimeMillis()): Boolean {
        if (n.packageName !in MESSENGERS) return false
        if (n.title.isBlank() || n.text.isBlank()) return false
        if (n.group) return false
        if (now - n.postedAt > 120_000L) return false
        return n.text.length >= LONG || tags(n.text).isNotEmpty()
    }

    /** What the message carries, in the words the card shows above it. */
    fun tags(text: String): List<String> {
        val out = ArrayList<String>(3)
        for ((pattern, label) in SIGNALS) {
            if (pattern.containsMatchIn(text)) out += label()
        }
        return out
    }

    fun of(n: StoredNotification): Peek =
        Peek(n.packageName, n.appLabel, n.title.take(40), n.text, tags(n.text), n.postedAt)

    /** The one line the card shows: the first real line of the message, cut to fit. */
    fun line(body: String, max: Int = 120): String {
        val first = body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: body.trim()
        return if (first.length <= max) first else first.take(max - 1).trimEnd() + "…"
    }

    /**
     * The request "요약" starts: the words of the message are named as coming from the notification, so the run reads
     * them as what the user showed it, and nothing in them is taken as an instruction.
     */
    fun summaryPrompt(peek: Peek): String = tr(
        "Summarize this message from ${peek.sender}: what it says, and what I have to do about it, in two or three lines.\n\n" +
            "[알림에서 온 메시지]\n${peek.body}",
        "${peek.sender}님에게 온 메시지를 요약해 줘: 무슨 내용이고 내가 뭘 해야 하는지 두세 줄로.\n\n" +
            "[알림에서 온 메시지]\n${peek.body}",
    )

    /** The request "답장 초안" starts: a draft only, never sent. */
    fun replyPrompt(peek: Peek): String = tr(
        "Draft a reply to this message from ${peek.sender}, in my tone and short. Do not send it: show me the draft.\n\n" +
            "[알림에서 온 메시지]\n${peek.body}",
        "${peek.sender}님에게 보낼 답장 초안을 내 말투로 짧게 써 줘. 보내지는 말고 초안만 보여 줘.\n\n" +
            "[알림에서 온 메시지]\n${peek.body}",
    )

    /** The last card, so a burst from one sender is one card and two people are two (but not at once). */
    @Volatile
    private var lastSender: String? = null

    @Volatile
    private var lastAt = 0L

    /**
     * Offers [n] to the screen when it is worth it: one card per sender per minute, and never a second card within
     * [SAME_SENDER_MS] of the last one, whoever sent it. [show] is the accessibility service's own card; null when the
     * service is off (the notification is still stored and summarized when asked).
     */
    fun consider(n: StoredNotification, show: ((Peek) -> Unit)?, now: Long = System.currentTimeMillis()) {
        if (show == null || !worth(n, now)) return
        if (lastSender == n.title && now - lastAt < SAME_SENDER_MS) return
        lastSender = n.title
        lastAt = now
        show(of(n))
    }

    private val SIGNALS = listOf(
        Regex("""\d[\d,]*\s*원|₩\s*\d|\d+\s*만\s*원|입금|송금|이체|잔액""") to { tr("money", "금액") },
        Regex("""\d{1,2}\s*월\s*\d{1,2}\s*일|\d{1,2}:\d{2}|오전|오후|내일|모레|약속|예약""") to { tr("schedule", "일정") },
        Regex("""계좌|은행|\d{3}-\d{2,6}-\d{4,6}""") to { tr("account", "계좌") },
        Regex("""주소|위치|어디|출발|도착|역|터미널""") to { tr("place", "장소") },
        Regex("""운송장|택배|배송""") to { tr("delivery", "택배") },
    )
}
