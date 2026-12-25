package com.phoneuse.voice

import com.phoneuse.i18n.tr

import com.phoneuse.app.ChatUserGate

/**
 * What a spoken answer to a pending confirmation means (v0.0.91, from SkyLive's hands-free voice loop).
 */
enum class ApprovalReply { APPROVE, DENY, STOP, UNKNOWN }

/**
 * The hands-free voice approval words for a call (v0.0.91): while a run waits on a confirmation card, the call asks
 * out loud and the user's next words decide it without touching the screen. "응 / 해줘 / 진행해 / 승인 / 오케이"
 * approve, "아니 / 취소 / 안 돼" reject, and "멈춰 / 그만 / 중지" stop the task as well as rejecting.
 *
 * Pure string parsing so it is covered on the JVM without a phone, the same rules SkyLive shipped for its own voice
 * loop. Matching is on the normalised words (spaces and punctuation removed, lower-cased) as whole tokens inside a
 * short utterance: "응 해줘" approves, "아니 취소" denies.
 */
object VoiceApproval {
    val APPROVE_WORDS: List<String> = listOf(
        "응", "어", "예", "네", "넵", "해", "해줘", "해주세요", "진행", "진행해", "진행해줘", "승인",
        "오케이", "오키", "ok", "okay", "그래", "그래해", "좋아", "맞아", "계속", "계속해", "눌러",
        "눌러줘", "실행", "실행해", "허용", "확인", "확인해", "ㅇㅇ", "고고", "yes",
    )

    val DENY_WORDS: List<String> = listOf(
        "아니", "아니야", "아뇨", "노", "no", "취소", "취소해", "취소해줘", "하지마", "하지마줘",
        "거부", "안돼", "안해", "관둬", "중단해", "중지해", "멈춰줘",
    )

    val STOP_WORDS: List<String> = listOf("멈춰", "그만", "그만해", "중지", "중단", "스톱", "stop", "일시정지")

    private val APPROVE_SET = APPROVE_WORDS.map(::normalize).toSet()
    private val DENY_SET = DENY_WORDS.map(::normalize).toSet()
    private val STOP_SET = STOP_WORDS.map(::normalize).toSet()

    /** Lower-case, without spaces or punctuation ("응, 해줘!" → "응해줘"). */
    fun normalize(text: String): String =
        text.lowercase().filter { it.isLetterOrDigit() || it in '\uAC00'..'\uD7A3' }

    /**
     * Parses one spoken reply. STOP is checked first (it wins over the deny words), then deny, then approve;
     * an utterance that contains none of them is [ApprovalReply.UNKNOWN] and is handled as a normal sentence.
     */
    fun parse(text: String): ApprovalReply {
        val t = normalize(text)
        if (t.isEmpty()) return ApprovalReply.UNKNOWN
        if (STOP_SET.any { t == it || t.contains(it) }) return ApprovalReply.STOP
        if (DENY_SET.any { t == it || t.contains(it) }) return ApprovalReply.DENY
        if (t in APPROVE_SET) return ApprovalReply.APPROVE
        // A short phrase made of approval words ("응 해줘", "어 그래 해") approves.
        if (t.length <= 12 && APPROVE_SET.any { it.length > 1 && t.contains(it) }) return ApprovalReply.APPROVE
        if (t.length <= 4 && t.all { it == 'ㅇ' || it == 'ㅋ' || it == 'ㄱ' }) return ApprovalReply.APPROVE
        return ApprovalReply.UNKNOWN
    }

    /** The question read out loud when a confirmation card is waiting. */
    fun question(reason: String): String = tr(
        "$reason Say 'yes' to go ahead, or 'cancel' to stop.",
        "$reason 진행하려면 '응'이라고, 취소하려면 '취소'라고 말해줘.",
    )

    /** The short line spoken when a reply decided the confirmation. */
    fun outcomeLine(reply: ApprovalReply): String = when (reply) {
        ApprovalReply.APPROVE -> tr("Okay, doing it now.", "응, 바로 할게.")
        ApprovalReply.DENY -> tr("Okay, cancelled.", "알겠어, 취소할게.")
        ApprovalReply.STOP -> tr("Stopped.", "멈췄어.")
        ApprovalReply.UNKNOWN -> ""
    }

    /** What a confirmation card is answered with: YES approves, NO (also for STOP) denies; null when unknown. */
    fun gateAnswer(reply: ApprovalReply): String? = when (reply) {
        ApprovalReply.APPROVE -> ChatUserGate.CONFIRM_YES
        ApprovalReply.DENY, ApprovalReply.STOP -> ChatUserGate.CONFIRM_NO
        ApprovalReply.UNKNOWN -> null
    }
}
