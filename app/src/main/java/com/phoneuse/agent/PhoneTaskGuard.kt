package com.phoneuse.agent

import com.phoneuse.i18n.tr

/**
 * v0.0.78: a phone task must not end as a text-only refusal.
 *
 * The owner typed 카카오방문택배신청 on v0.0.77 (추론 보통) and the model answered, without calling a single tool,
 * "지금 이 환경에서는 주인님 폰의 카카오톡·카카오페이 화면을 직접 조작해 방문택배를 대신 접수할 수 없어(외부 브리지 도구
 * 실행 불가; 구글 드라이브·시트·워크스페이스 연동 역시 Google 계정에서 Gemini Apps Activity가 꺼져 있어 …) 직접 신청하려면
 * 아래 경로로 …". Every phone tool (open_app, get_screen, tap, …) was in that run's tool list and the accessibility
 * service was not at fault — the model simply skipped the tools and invented a limitation.
 *
 * [AgentLoop] asks this object when a text-only answer arrives before any device action ran:
 * - [isRefusal]: the text claims it cannot operate the phone / this environment / an account setting, or hands the
 *   job back ("직접 신청/진행", "아래 경로");
 * - [asksPhoneTask]: the user's message asks for something on the phone (an app or action word, even with no space
 *   like 카카오방문택배신청), so a text that tells the user to do it themselves is not an answer;
 * - [nudge]: the correction sent back to the model, telling it which tools exist and — when the accessibility service
 *   really is off — to say exactly that and nothing invented.
 *
 * Kept pure text analysis so the guard is unit-tested without a model.
 */
object PhoneTaskGuard {
    /** Actions that ask the phone do do something (spaces removed before matching). */
    private val ACTIONS = listOf(
        "신청", "접수", "예약", "주문", "결제", "송금", "이체", "충전", "취소", "해지", "가입", "로그인",
        "설치", "삭제", "지워", "보내", "전송", "열어", "켜", "꺼", "실행", "검색", "예매", "등록",
        "제출", "다운로드", "업로드", "캡처", "스크린샷", "체크인", "재생", "전화", "문자", "카톡",
        "바꿔", "눌러", "클릭", "입력", "스크롤", "새로고침", "인증", "열기", "보여", "확인해",
        "찾아", "담아", "추가", "공유", "저장", "오픈", "참여", "응모", "후기", "리뷰", "차단",
        "팔로우", "좋아요", "댓글", "와이파이", "블루투스", "밝기", "벨소리", "잠금", "비밀번호",
    )

    /** App names: a message that is just one of these ("쿠팡", "카카오톡") means "open it". */
    private val APPS = listOf(
        "카카오톡", "카톡", "카카오페이", "카카오뱅크", "카카오", "쿠팡", "배달의민족", "배민", "요기요",
        "토스", "네이버", "유튜브", "인스타그램", "인스타", "페이스북", "틱톡", "당근", "중고나라",
        "에브리타임", "에타", "eclass", "인터파크", "예스24", "멜론", "지니", "스포티파이", "넷플릭스",
        "지메일", "gmail", "구글", "카카오맵", "네이버지도", "위챗", "텔레그램", "갤러리", "카메라",
        "설정", "전화", "메시지", "문자", "시계", "캘린더", "알람", "계산기",
    )

    private val REQUEST = listOf("해줘", "해줘요", "해라", "해놔", "해놓", "주세요", "줘", "할래", "바래", "부탁", "좀")

    private val QUESTION = listOf("뭐야", "뭐지", "무슨", "어떻게", "어째", "왜", "언제", "어디", "누가", "몇", "얼마", "인가요", "나요", "을까", "ㄹ까", "할까")

    /** English action words (a message in English is judged by the same rule). */
    private val EN_ACTIONS = Regex(
        "(?i)\\b(open|launch|install|uninstall|send|text|call|book|order|buy|cancel|pay|transfer|search|find|check|read|" +
            "turn (on|off)|enable|disable|set|change|download|upload|submit|save|share|scroll|tap|click|type|fill|delete|" +
            "remove|play|capture|screenshot)\\b",
    )

    private val EN_QUESTION = Regex("(?i)\\b(what|how|why|when|where|who|which)\\b")

    /** Words of a reply that claims the phone cannot be operated here (spaces removed before matching). */
    private val REFUSAL = listOf(
        "할수없", "조작할수없", "실행할수없", "실행불가", "이환경에서는", "이환경에선", "외부브리지",
        "브리지도구", "연동이꺼져", "연동이되어있지", "연동이안", "접근할수없", "조작이불가",
        "지원하지않", "대신접수할수없", "도와드릴수없", "도와줄수없", "불가능", "사용할수없",
        "이용할수없", "제가직접", "제가대신", "화면을직접조작", "앱을직접조작", "권한이없어서",
        "권한이없습니다", "액세스할수없", "접근권한이없", "기능을사용할수없", "연결되어있지않",
    )

    /** A reply that hands the job back to the user (spaces removed before matching). */
    private val HANDBACK = listOf(
        "직접신청", "직접진행", "직접해", "직접하", "직접눌러", "직접입력", "직접방문", "아래경로",
        "아래방법", "아래단계", "다음경로", "앱에서신청", "앱에서진행", "설치한뒤", "설치후", "직접접수",
    )

    private val REFUSAL_EN = Regex(
        "(?i)(can'?t|cannot|unable to|not able to) (operate|control|access|use|do)|" +
            "external bridge|not available in this environment|is (turned )?off in your (google )?account|" +
            "do it (yourself|directly)|directly (on|in) the app",
    )

    private fun squash(text: String): String = text.replace(Regex("\\s+"), "").lowercase()

    /** Whether [message] asks for something on the phone (an app named, or an action word), not a question. */
    fun asksPhoneTask(message: String): Boolean {
        val raw = message.trim()
        if (raw.isEmpty()) return false
        val t = squash(raw)
        val hasAction = ACTIONS.any { it in t } || EN_ACTIONS.containsMatchIn(raw)
        val bareApp = APPS.any { t == it || t == it + "열어" || t == it + "켜" || t == it + "실행" }
        if (bareApp) return true
        if (!hasAction) return false
        // "카톡 보내는 법 어떻게 해?" is a question about the phone, not a request to work it; a request marker
        // ("해줘", "줘", "주세요") makes a question mark a task ("카톡 보내줘?").
        val question = raw.contains("?") || QUESTION.any { it in t } || EN_QUESTION.containsMatchIn(raw)
        val request = REQUEST.any { it in t }
        return !question || request
    }

    /** Whether [reply] claims the phone work cannot be done here or invents a limitation. */
    fun isRefusal(reply: String): Boolean {
        val t = squash(reply)
        if (t.isEmpty()) return false
        if (REFUSAL.any { it in t }) return true
        return REFUSAL_EN.containsMatchIn(reply)
    }

    /** Whether [reply] tells the user to do it themselves ("직접 신청", "아래 경로로 …"). */
    fun isHandback(reply: String): Boolean = HANDBACK.any { it in squash(reply) }

    /**
     * Whether a text-only answer (no device action ran yet) must be sent back to the model instead of being shown
     * as the reply: a refusal, or a hand-back to a user who just asked for a phone task.
     */
    fun needsToolNudge(message: String, reply: String): Boolean = isRefusal(reply) || (asksPhoneTask(message) && isHandback(reply))

    /** Whether the reply mentions a phone-control limitation that is not the real cause. */
    fun looksInventedLimitation(reply: String): Boolean = isRefusal(reply)

    /**
     * The correction sent back after a tool-less refusal (v0.0.78). [deviceReady] false: the accessibility service
     * really is off — the model must name only that cause and the Settings page that turns it on, never an invented
     * one. True: every phone tool is in this run's list, so the model has to use them.
     */
    fun nudge(deviceReady: Boolean): String = if (!deviceReady) {
        "[System] No phone tool has run yet. The accessibility service (접근성 서비스 · 데이지) is OFF right now, so " +
            "screen tools cannot run. Do not guess or invent another reason (an external bridge, an account setting, " +
            "Gemini Apps Activity, a connector). Tell the user in one short sentence that the accessibility service " +
            "is off and that the [접근성] card below opens Settings › 접근성, where turning Daisy on lets you do it at once."
    } else {
        "[System] No tool has been called for this request. Every phone tool is available in this run: open_app, " +
            "open_uri, get_screen, tap, type_text, scroll, wait_for, batch, batch_actions, web_search, show_card, " +
            "ask_user, finish and the rest of the tool list, and you have full access to the user's own phone. " +
            "Never say you cannot operate the phone, never invent a limitation (an external bridge, an account " +
            "setting, Gemini Apps Activity, connectors), and never tell the user to do it themselves. If the user " +
            "asked for something on the phone, call open_app or get_screen now and carry it out to the end. If you " +
            "need one detail from the user, call ask_user with 2-4 options. Answer in plain text only when the " +
            "message is a question that needs no phone action at all."
    }

    /** The accurate reply when the accessibility service is off and the model still refused after the nudges. */
    val ACCESSIBILITY_OFF_KO: String =
        "접근성 서비스가 꺼져 있어서 화면을 읽거나 누를 수 없어요. 아래 [접근성] 버튼으로 설정 › 접근성에서 데이지를 켠 뒤 다시 말해 주세요."

    val ACCESSIBILITY_OFF_EN: String =
        "The accessibility service is off, so I can't read or tap the screen. Turn Daisy on in Settings › Accessibility with the [Accessibility] button below, then say continue."

    fun accessibilityOff(): String = tr(ACCESSIBILITY_OFF_EN, ACCESSIBILITY_OFF_KO)
}
