package com.phoneuse.voice

import com.phoneuse.i18n.tr

/**
 * Progress briefings while a call's task works (v0.0.91, SkyLive's "진행 상황 실시간 음성 브리핑"): the step lines
 * the agent publishes while it works ([com.phoneuse.app.AgentRunner.liveSteps]) are turned into one short spoken
 * sentence, at most once every [MIN_GAP_MS] and at most [MAX_PER_RUN] times a task.
 *
 * What is never read out: the words typed into a field (a password, a card number or a private message would be
 * spoken into the room) — only "지금 입력하는 중" is said; and the steps that are not an action (완료, 대기,
 * 스크린샷, 키, 계획, 질문) stay quiet.
 *
 * Pure so every rule is checked on the JVM without a phone.
 */
object CallProgress {
    /** Spoken at most once every this many ms: often enough to feel live, quiet enough to hear the answer. */
    const val MIN_GAP_MS = 7_000L

    /** A task longer than this is still briefed, just not forever. */
    const val MAX_PER_RUN = 8

    /** Whether a new step at [now] may be spoken, given the last briefing at [lastAt] (0 = none) and [spoken] so far. */
    fun due(now: Long, lastAt: Long, spoken: Int): Boolean =
        spoken < MAX_PER_RUN && (lastAt <= 0L || now - lastAt >= MIN_GAP_MS)

    /**
     * One short spoken line for the agent's step text ("앱 열기: 카카오톡" → "지금 카카오톡 여는 중이야"), or null when
     * the step is not worth saying aloud. The agent's description is "동사: 대상" or just "동사".
     */
    fun brief(step: String): String? {
        val line = step.trim()
        if (line.isEmpty()) return null
        val verb = line.substringBefore(':').trim()
        val target = line.substringAfter(':', "").trim().take(24)
        val phrase = when (verb) {
            "앱 열기", "링크 열기" -> if (target.isEmpty()) "앱 여는 중" else "$target 여는 중"
            "탭" -> if (target.isEmpty()) "누르는 중" else "$target 누르는 중"
            "길게 누르기" -> if (target.isEmpty()) "길게 누르는 중" else "$target 길게 누르는 중"
            "입력" -> "글자 입력하는 중"
            "스크롤", "찾을 때까지 스크롤", "스와이프" -> "화면 넘기는 중"
            "두 손가락 스와이프", "확대/축소", "회전" -> "화면 움직이는 중"
            "내 위치 확인", "장소 찾기", "길찾기 열기" -> "길 찾는 중"
            "알림 예약", "루틴 만들기" -> "예약하는 중"
            else -> null
        }
        if (phrase != null) return tr("Now $phrase.", "지금 ${phrase}이야.")
        // A step with no verb we know: only a Korean description is worth reading, never a raw tool name.
        if (verb.any { it in '\uAC00'..'\uD7A3' } && verb !in QUIET) {
            return tr("Now $verb.", "지금 ${verb}하는 중이야.")
        }
        return null
    }

    /** Steps that say nothing to a listener: the ones that are bookkeeping rather than an action on the phone. */
    private val QUIET: Set<String> = setOf(
        "완료", "대기", "스크린샷", "키", "계획", "질문", "기억", "기억 지우기", "지난 대화 찾기", "앱 목록",
        // The user's own line is written into the steps too ("나: …"): never read back.
        "나", "Me",
    )
}
