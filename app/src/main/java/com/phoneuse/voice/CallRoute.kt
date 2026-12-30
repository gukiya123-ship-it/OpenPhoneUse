package com.phoneuse.voice

import java.util.Locale

/**
 * Which way a sentence spoken during a call should be answered.
 *
 * The full agent carries a ~27 KB instruction set and some thirty tools, and pays for them on every turn: the model
 * reads all of it before it says the first word, so a call that only asked "오늘 어땠어?" waited 2.5-3.5 s for a first
 * token that a bare model call gives in a fraction of that. This decides, on the phone and without a model call, which
 * turns may go the short way ([Way.TALK]: the call prompt, a few earlier turns, no tools) and which need the agent
 * ([Way.AGENT]: the phone's apps and screens, the device's settings, or facts that only a search gives).
 *
 * It errs towards [Way.AGENT]. A plain answer given by the agent costs a couple of seconds; an instruction that the
 * short path cannot carry is simply not done (nothing opens, nothing is searched), so anything that even hints at the
 * phone, an app, or current information takes the full loop.
 *
 * The word lists are matched on the sentence with its spaces removed (Korean particles and spacing vary far more than
 * the words themselves) and in lower case, so "유튜브 좀 열어 줘" and "유튜브좀열어줘" are the same sentence here.
 */
object CallRoute {
    enum class Way { TALK, AGENT }

    /**
     * [busy]: a run is already working (the sentence is an instruction to it, not a new question), and
     * [waitingOnCard]: the run is waiting for an answer to a question card. Both take the agent's path.
     */
    fun way(said: String, busy: Boolean = false, waitingOnCard: Boolean = false, sharing: Boolean = false): Way {
        // A screen-sharing call owns its tools. A detached task could survive Stop.
        if (sharing) return Way.TALK
        if (busy || waitingOnCard) return Way.AGENT
        val text = said.trim()
        if (text.isEmpty()) return Way.AGENT
        val compact = text.replace(" ", "").replace("\u00A0", "").lowercase(Locale.ROOT)
        // A long sentence is rarely small talk, and a long instruction the short path dropped would be worse than slow.
        if (compact.length > LONG_TALK) return Way.AGENT
        if (ACTIONS.any { compact.contains(it) }) return Way.AGENT
        if (APPS.any { compact.contains(it) }) return Way.AGENT
        if (LIVE.any { compact.contains(it) }) return Way.AGENT
        return Way.TALK
    }

    /** Past this many characters a sentence is taken as a task rather than a remark. */
    const val LONG_TALK = 80

    /** Verbs and nouns that mean the phone has to be touched, opened, changed or sent from. */
    private val ACTIONS = listOf(
        "열어", "실행", "켜줘", "켜봐", "켜볼", "꺼줘", "꺼봐", "눌러", "탭해", "스와이프", "검색", "찾아봐",
        "찾아줘", "보내", "전송", "예약", "설정", "화면", "스크린샷", "캡처", "녹화", "녹음", "설치", "삭제",
        "지워", "다운로드", "결제", "주문", "송금", "이체", "전화", "문자", "알람", "알림", "타이머", "번역",
        "와이파이", "블루투스", "밝기", "볼륨", "휴대폰", "폰으로", "앱에서", "대신해", "누가보냈", "매크로",
    )

    /** Apps: a name is enough to tell that the turn works on the phone. */
    private val APPS = listOf(
        "카톡", "카카오톡", "유튜브", "인스타", "인스타그램", "페이스북", "트위터", "스레드", "네이버", "다음",
        "크롬", "사파리", "지도", "배민", "배달의민족", "쿠팡", "토스", "당근", "넷플릭스", "스포티파이",
        "멜론", "지니뮤직", "웨이브", "티빙", "지메일", "슬랙", "노션", "깃허브", "캘린더", "갤러리", "앱",
    )

    /** Facts that are only right if they are read now: the short path has no search and no tools. */
    private val LIVE = listOf(
        "날씨", "기온", "미세먼지", "황사", "뉴스", "속보", "주가", "시세", "환율", "코인", "비트코인",
        "일정", "스케줄", "시간표", "배차", "막차", "첫차", "예매", "잔액", "배송", "택배", "주문내역",
    )
}
