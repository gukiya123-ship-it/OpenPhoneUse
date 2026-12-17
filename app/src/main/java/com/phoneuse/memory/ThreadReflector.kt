package com.phoneuse.memory

/**
 * Finds, in a finished run, the jobs that are still in the air, without another model call: an order on its way, a
 * mail waiting for an answer, a booking made, a deadline not yet reached. It only reads what the run's own request and
 * reply say, and only picks up clear signs ("배송 중", "답변 기다리는", "예약 완료", "마감"), so an ordinary chat
 * leaves no thread behind. Everything it writes passes [MemorySecrets] first.
 *
 * This is the safety net under `track_thread`: the model is told to use the tool, and when it does not, a real
 * waiting state in its own summary still reaches the "진행 중" list.
 */
object ThreadReflector {
    /** At most this many threads from one run: a run is one job more often than three. */
    const val MAX_PER_RUN = 2

    private data class Sign(val kind: ThreadKind, val strong: List<String>, val weak: List<String> = emptyList())

    private val SIGNS = listOf(
        Sign(
            ThreadKind.DELIVERY,
            strong = listOf("배송 중", "배송중", "배송 예정", "도착 예정", "발송했", "출고", "집화", "배송 시작", "on its way", "shipped"),
            weak = listOf("주문 완료", "주문했", "결제했", "order placed"),
        ),
        Sign(
            ThreadKind.REPLY,
            strong = listOf("답변 기다", "회신 기다", "답장 기다", "답변 대기", "회신 대기", "응답 대기", "답을 기다", "waiting for a reply", "awaiting"),
            weak = listOf("접수했", "지원했", "신청했", "보냈어요", "sent"),
        ),
        Sign(
            ThreadKind.BOOKING,
            strong = listOf("예약 완료", "예약했", "예약됨", "예약 확정", "예약을 잡", "booked", "reserved"),
        ),
        Sign(
            ThreadKind.DEADLINE,
            strong = listOf("마감", "제출 기한", "기한이", "까지 제출", "마감일", "deadline"),
        ),
        Sign(
            ThreadKind.PAYMENT,
            strong = listOf("입금 기다", "입금 예정", "결제 예정", "환불 예정", "청구 예정", "payment due", "refund pending"),
        ),
    )

    /** The sentence of [text] that contains [needle]. */
    private fun sentenceAround(text: String, needle: String): String? =
        text.split(Regex("(?<=[.!?。])\\s+")).firstOrNull { it.contains(needle, ignoreCase = true) }
            ?.replace(Regex("\\s+"), " ")?.trim()

    private val DATE = Regex("(\\d{4}-\\d{1,2}-\\d{1,2})|(\\d{1,2}\\s*월\\s*\\d{1,2}\\s*일)|(\\d{1,2}/\\d{1,2})")

    /**
     * The threads [summary] (and [request] as a fallback) leave open. A run that failed to finish opens nothing: its
     * own failure is not a waiting job. [ok] false still keeps a booking or an order the run did complete before
     * stopping — the state exists whatever the rest of the run did — but only from a strong sign.
     */
    fun reflect(request: String, summary: String?, ok: Boolean): List<NewThread> {
        val text = listOfNotNull(summary?.takeIf { it.isNotBlank() }, request.takeIf { it.isNotBlank() })
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (text.isEmpty()) return emptyList()
        val due = DATE.find(text)?.value
        return SIGNS.mapNotNull { sign ->
            val hit = sign.strong.firstOrNull { text.contains(it, ignoreCase = true) }
                ?: sign.weak.firstOrNull { ok && text.contains(it, ignoreCase = true) }
                ?: return@mapNotNull null
            // The sentence that says it, not just the summary's first: "주문했어요. 배송 중이고 12/19 도착 예정이에요."
            val sentence = sentenceAround(text, hit) ?: PostRunReflector.firstSentence(text)
            val kept = sentence.take(ThreadStore.MAX_TEXT).trim()
            if (kept.isEmpty() || MemorySecrets.refusal(kept) != null || MemorySecrets.hasAccountNumber(kept)) return@mapNotNull null
            NewThread(text = kept, kind = sign.kind, due = DATE.find(kept)?.value ?: due)
        }.take(MAX_PER_RUN)
    }
}
