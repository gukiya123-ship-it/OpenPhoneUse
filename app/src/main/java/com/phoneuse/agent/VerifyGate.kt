package com.phoneuse.agent

import com.phoneuse.i18n.tr

/**
 * Whether a finished run may say "done" (v0.0.74): after an act that costs the user something — a payment or order, a
 * message sent by hand, a booking, a submission — the run has to have looked at the evidence before reporting, not
 * only at the button it pressed. The report is refused once (twice at most) and the model is sent to the screen that
 * proves it: 주문내역·보낸편지함·예약내역·접수번호·영수증, or the API's own answer for the tools that call one.
 *
 * Kept apart from [FinishCheck] (which reads the screen for an obvious contradiction) because this is about the
 * *kind* of act: an ordinary task finishes on what the screen shows, a payment does not finish on a toast.
 */
class VerifyGate(private val maxPushes: Int = MAX_PUSHES) {
    /** What kind of act is waiting to be confirmed. */
    enum class Kind { PAYMENT, SEND, BOOKING, SUBMIT, CALENDAR }

    private var pending: Kind? = null
    private var pushes = 0

    /** Null when nothing is waiting. */
    val waiting: Kind? get() = pending

    /**
     * What this step was, from the tool and the step's own description (an element's label says 결제·주문·예약·전송).
     * A read never starts one.
     */
    fun act(tool: String, description: String): Kind? = when {
        tool == "gmail_send" || tool == "send_sms" -> Kind.SEND
        tool == "gcal_create" || tool == "gcal_update" -> Kind.CALENDAR
        tool in READ_ONLY -> null
        // v0.0.77: a screen that only *looks* at a list is not the act. Tapping 결제내역, 예약 내역 or 보낸편지함 in a
        // menu used to start a payment/booking wait and cost an extra turn for a proof of something never done.
        description.containsAny(*LOOKUP) -> null
        else -> when {
            // Only the commit itself: 바로구매 or 장바구니 opens the checkout, the payment is the 결제 button after it.
            description.containsAny("결제하기", "결제 완료", "결제완료", "송금", "이체", "주문하기", "주문 완료", "구매하기", "place order", "checkout", "pay now", "pay ") -> Kind.PAYMENT
            description.containsAny("예약하기", "예약 완료", "예약 확정", "예약 신청", "book now", "reserve") -> Kind.BOOKING
            description.containsAny("제출", "submit", "응시", "신청 완료") -> Kind.SUBMIT
            description.containsAny("보내기", "전송", "발송", "send", "답장") -> Kind.SEND
            else -> null
        }
    }

    /**
     * One finished step: an act that costs something starts the wait, and any step whose screen or answer shows the
     * evidence (주문내역, 보낸편지함, 예약번호, the API's own id) ends it. A failed step changes nothing: it either
     * never happened or is exactly what must not be reported as done.
     */
    fun observe(tool: String, description: String, output: String, failed: Boolean) {
        if (failed) return
        val kind = act(tool, description)
        if (kind != null) pending = kind
        if (pending == null) return
        // A tool that calls a service gets that service's own answer back (a message id, the stored event): that is
        // the server confirming it, stronger than any screen.
        if (tool in API_CONFIRMED && output.startsWith("OK")) {
            pending = null
            return
        }
        if (VERIFIABLE.containsAny(output)) pending = null
    }

    /** The instruction to send back instead of finishing, or null when the run may report. */
    fun refusal(ok: Boolean): String? {
        val waiting = pending ?: return null
        if (!ok || pushes >= maxPushes) return null
        pushes++
        return instruction(waiting)
    }

    fun instruction(kind: Kind): String = when (kind) {
        Kind.PAYMENT -> tr(
            "Before you report this: open 주문내역·결제내역 (or the app's receipt) and read the order number, the amount and the state from it. " +
                "If nothing is there, say so and do not call it paid. Then finish with what the history shows.",
            "보고하기 전에 주문내역·결제내역(또는 영수증)을 열어 주문번호·금액·상태를 직접 읽어 확인하세요. " +
                "내역에 없으면 결제됐다고 말하지 말고 그 사실을 알린 뒤, 내역에 보이는 대로 finish 하세요.",
        )
        Kind.SEND -> tr(
            "Before you report this: open 보낸편지함 (or the message thread) and confirm the message is there, with its recipient. " +
                "A toast or an OK is not it. Then finish with what the sent list shows.",
            "보고하기 전에 보낸편지함(또는 대화방)을 열어 받는 사람과 내용이 실제로 남아 있는지 확인하세요. " +
                "토스트나 OK로는 부족해요. 보낸 목록에 보이는 대로 finish 하세요.",
        )
        Kind.BOOKING -> tr(
            "Before you report this: open 예약내역·예약확정 화면 and read the date, time and 예약번호. " +
                "Then finish with what that screen shows.",
            "보고하기 전에 예약내역·예약확정 화면을 열어 날짜·시간·예약번호를 읽어 확인하세요. " +
                "그 화면에 보이는 대로 finish 하세요.",
        )
        Kind.SUBMIT -> tr(
            "Before you report this: check the submission state on the site itself (제출됨, 접수번호, or the assignment's 상태). " +
                "Then finish with what it shows.",
            "보고하기 전에 제출 상태를 사이트에서 직접 확인하세요(제출됨·접수번호·과제 상태). " +
                "그 화면에 보이는 대로 finish 하세요.",
        )
        Kind.CALENDAR -> tr(
            "Before you report this: read the event back (gcal_list for the same day) and confirm the title, date and time. " +
                "Then finish with what it shows.",
            "보고하기 전에 같은 날짜로 gcal_list를 불러 제목·날짜·시간이 맞는지 다시 읽으세요. " +
                "그 내용대로 finish 하세요.",
        )
    }

    companion object {
        const val MAX_PUSHES = 2

        private val READ_ONLY = setOf(
            "get_screen", "screenshot", "gmail_search", "gmail_read", "drive_search", "drive_read_text", "gcal_list",
            "notifications_recent", "recall", "list_schedules", "web_search", "web_read",
        )

        /** Tools whose OK result is the service's own confirmation (an id came back from the API, or the SMS radio). */
        private val API_CONFIRMED = setOf("gmail_send", "gcal_create", "gcal_update", "send_sms")

        /** Words that make a label a list or a lookup, never the act itself (v0.0.77). */
        private val LOOKUP = arrayOf("내역", "조회", "기록", "보낸편지함", "수단", "방법", "정보", "취소", "약관", "안내", "고객센터", "history")

        /** What a history or receipt screen says; a screen with one of these is the evidence. */
        private val VERIFIABLE = listOf(
            "주문내역", "결제내역", "결제 완료", "결제완료", "주문번호", "승인번호", "영수증", "거래내역",
            "보낸편지함", "전송 완료", "전송완료", "발송 완료", "접수번호", "접수 완료", "제출됨", "제출 완료",
            "예약내역", "예약 완료", "예약완료", "예약번호", "예약 확정", "체결내역", "message_id", "order number",
            "confirmation", "receipt",
        )

        private fun String.containsAny(vararg words: String): Boolean = words.any { this.contains(it, ignoreCase = true) }

        private fun List<String>.containsAny(text: String): Boolean = any { text.contains(it, ignoreCase = true) }
    }
}
