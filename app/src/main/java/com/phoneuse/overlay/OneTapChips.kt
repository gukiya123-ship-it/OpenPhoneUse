package com.phoneuse.overlay

import com.phoneuse.i18n.tr
import com.phoneuse.playbook.KoreaAppGroup
import com.phoneuse.playbook.KoreaApps

/**
 * What the chips over the order box offer, worked out from the app in front alone: no model call, no screen read,
 * so the sheet opens with them already there.
 *
 * The point is the first tap of a request. Instead of "what should I do?" and an empty field, the sheet shows the
 * three things people ask most often in this kind of app ("답장 초안", "최저가 비교", "가는 길 안내"), each one tap
 * from a finished answer. The last chip of the generic set turns the task that just ran into a one-tap routine.
 */
enum class ChipKind {
    REPLY_DRAFT, ADD_EVENT, SUMMARIZE_CHAT,
    LOWEST_PRICE, REVIEW_SUMMARY, ADD_TO_CART,
    DIRECTIONS, NEARBY_FOOD, TIMETABLE,
    KEY_POINTS, SAVE_MEMO, FIND_RELATED,
    SCREEN_SUMMARY, DO_IT, SAVE_ROUTINE,
    MODE_STUDY, MODE_AWAY, MODE_SLEEP,
    ;

    /** The chip's own words. */
    val label: String
        get() = when (this) {
            REPLY_DRAFT -> tr("Draft reply", "답장 초안")
            ADD_EVENT -> tr("Add to calendar", "일정 등록")
            SUMMARIZE_CHAT -> tr("Summarize chat", "대화 요약")
            LOWEST_PRICE -> tr("Compare prices", "최저가 비교")
            REVIEW_SUMMARY -> tr("Summarize reviews", "리뷰 요약")
            ADD_TO_CART -> tr("Add to cart", "장바구니 담기")
            DIRECTIONS -> tr("Directions", "가는 길 안내")
            NEARBY_FOOD -> tr("Food nearby", "주변 맛집")
            TIMETABLE -> tr("Check timetable", "시간표 확인")
            KEY_POINTS -> tr("Key points", "핵심 요약")
            SAVE_MEMO -> tr("Save a note", "저장/메모")
            FIND_RELATED -> tr("Find more", "관련 정보 찾기")
            SCREEN_SUMMARY -> tr("Summarize this", "이 화면 요약")
            DO_IT -> tr("Just do it", "이거 대신 해줘")
            SAVE_ROUTINE -> tr("Save as routine", "방금 작업 루틴 저장")
            MODE_STUDY -> tr("Study mode", "공부 모드")
            MODE_AWAY -> tr("Going out", "외출 모드")
            MODE_SLEEP -> tr("Sleep mode", "취침 모드")
        }

    /**
     * What is sent when the chip is tapped: a whole request, so the agent starts with the same words a person would
     * have typed, and nothing is assumed that the user did not ask for.
     */
    val prompt: String
        get() = when (this) {
            REPLY_DRAFT -> tr(
                "Draft a reply to the conversation on screen, in my tone. Do not send it: show me the draft first.",
                "지금 화면의 대화에 답장 초안을 써 줘. 보내지는 말고 초안만 보여 줘.",
            )
            ADD_EVENT -> tr(
                "Add what is on screen to my calendar: the appointment, date and place there. Show me the event first.",
                "지금 화면에 있는 약속을 내 캘린더에 등록해 줘. 날짜·장소는 화면에서 읽어서, 저장 전에 미리 보여 줘.",
            )
            SUMMARIZE_CHAT -> tr(
                "Summarize this conversation: who asked what, what was decided, and what I have to do.",
                "이 대화를 요약해 줘: 누가 뭘 물었고, 뭘 정했고, 내가 해야 할 일.",
            )
            LOWEST_PRICE -> tr(
                "Compare the price of what is on screen across the other shopping apps I have and tell me the cheapest " +
                    "with the delivery fee included. Do not order.",
                "지금 화면의 상품 가격을 내 다른 쇼핑 앱들과 비교해서 배송비까지 넣은 최저가를 알려 줘. 주문은 하지 마.",
            )
            REVIEW_SUMMARY -> tr(
                "Summarize the reviews of this item: the good, the bad, and who it suits. Give the rating and review " +
                    "count.",
                "이 상품 리뷰를 요약해 줘: 좋은 점, 나쁜 점, 어떤 사람에게 맞는지. 평점과 리뷰 수까지.",
            )
            ADD_TO_CART -> tr(
                "Add this to the cart with the options that fit what you know about me, and stop at the cart. Do not " +
                    "pay.",
                "이 상품을 나한테 맞는 옵션으로 장바구니에 담아 줘. 결제는 하지 말고 장바구니까지만.",
            )
            DIRECTIONS -> tr(
                "Give me the way to the place on screen: the fastest route now by public transport and by car, with " +
                    "how long each takes.",
                "지금 화면의 장소까지 가는 길을 알려 줘: 지금 기준 대중교통과 자동차 최단 경로, 각각 걸리는 시간까지.",
            )
            NEARBY_FOOD -> tr(
                "Find well-rated places to eat around here, with what they are known for and how far they are.",
                "여기 주변에서 평점 좋은 맛집을 찾아 줘. 뭘 잘하는 집인지, 얼마나 가까운지까지.",
            )
            TIMETABLE -> tr(
                "Check the timetable for what is on screen: the next departures today and the last one.",
                "지금 화면 기준 시간표를 확인해 줘: 오늘 다음 출발편들과 막차.",
            )
            KEY_POINTS -> tr(
                "Summarize what is on screen in five lines: the key points and one thing worth acting on.",
                "지금 화면 내용을 다섯 줄로 요약해 줘: 핵심과 지금 할 만한 한 가지.",
            )
            SAVE_MEMO -> tr(
                "Save what matters on this screen as a note I can find again: the title, the key facts and the link " +
                    "if there is one.",
                "지금 화면에서 중요한 내용을 나중에 찾을 수 있게 메모로 저장해 줘: 제목, 핵심, 링크가 있으면 링크까지.",
            )
            FIND_RELATED -> tr(
                "Find more about what is on screen: two or three sources worth reading, and why each one.",
                "지금 화면 내용과 관련된 정보를 더 찾아 줘: 읽어 볼 만한 곳 두세 개와 각각 이유.",
            )
            SCREEN_SUMMARY -> tr(
                "Tell me what this screen is showing me and what I can do on it, in a few lines.",
                "지금 이 화면이 뭘 보여 주는지, 여기서 뭘 할 수 있는지 몇 줄로 알려 줘.",
            )
            DO_IT -> tr(
                "Work out from this screen what I most likely want done next and do it, checking each step on the " +
                    "screen.",
                "지금 화면을 보고 내가 다음에 원할 일을 판단해서 처리해 줘. 단계마다 화면을 확인하면서.",
            )
            SAVE_ROUTINE -> tr(
                "Save what I just had you do as a one-tap routine I can run again from the routine list. Show me the " +
                    "routine card first; nothing is saved until I tap it.",
                "방금 시킨 작업을 루틴 목록에서 다시 실행할 수 있는 원탭 루틴으로 저장해 줘. 먼저 루틴 미리보기 카드를 " +
                    "보여 주고, 내가 카드를 눌러야 저장되게 해.",
            )
            // A mode is one request with a chain in it: every step runs in this one task, then one short report.
            MODE_STUDY -> tr(
                "Turn on study mode in this one task, in order: set the media volume to 30%, turn on Do Not Disturb " +
                    "if you can (otherwise say the system needs the user's tap), set a 50-minute timer, then open the " +
                    "app I study in. Do every step that the phone allows without asking, then tell me in three lines " +
                    "what changed and what is left for me.",
                "공부 모드 켜 줘 — 이 한 번의 작업에서 순서대로: 미디어 볼륨 30%, 방해 금지(시스템이 막으면 사용자 손이 " +
                    "필요하다고 한 줄), 50분 타이머, 마지막으로 내가 공부하는 앱 열기. 폰이 허용하는 단계는 묻지 말고 다 " +
                    "하고, 끝나면 뭐가 바뀌었고 뭐가 내 몫인지 세 줄로 알려 줘.",
            )
            MODE_AWAY -> tr(
                "Turn on going-out mode in this one task, in order: check the weather right now with web search for " +
                    "my area, set the media volume to 60%, turn Wi-Fi off if the phone allows it, then open the " +
                    "navigation app with the route home. Do every step without asking, then tell me the weather in " +
                    "one line and what changed.",
                "외출 모드 켜 줘 — 이 한 번의 작업에서 순서대로: 내 동네 지금 날씨를 웹 검색으로 확인, 미디어 볼륨 60%, " +
                    "폰이 허용하면 와이파이 끄기, 마지막으로 집까지 길찾기를 지도 앱으로 열기. 묻지 말고 다 하고, 끝나면 " +
                    "날씨 한 줄과 뭐가 바뀌었는지 알려 줘.",
            )
            MODE_SLEEP -> tr(
                "Turn on sleep mode in this one task, in order: set the media volume to 10%, set an alarm for 7:00 " +
                    "tomorrow morning, turn on Do Not Disturb if the phone allows it, and open the sleep sound app if " +
                    "one is installed. Do every step without asking, then tell me in two lines what is set.",
                "취침 모드 켜 줘 — 이 한 번의 작업에서 순서대로: 미디어 볼륨 10%, 내일 아침 7시 알람, 폰이 허용하면 방해 " +
                    "금지, 수면 사운드 앱이 있으면 열기. 묻지 말고 다 하고, 끝나면 뭘 맞춰 뒀는지 두 줄로 알려 줘.",
            )
        }
}

/** One chip: the words on it and the request behind it. */
data class OneTapChip(val kind: ChipKind, val label: String, val prompt: String)

/**
 * The chips for the app in front. The mapping is fixed per kind of app (messenger, shopping, maps, content), and
 * [generic] is what a home screen or an app the phone knows nothing about gets.
 */
object OneTapChips {
    /** The three chips of an app kind; the generic set's last chip saves the last task as a routine. */
    fun forGroup(group: KoreaAppGroup?): List<OneTapChip> = when (group) {
        KoreaAppGroup.MESSENGER -> chips(ChipKind.REPLY_DRAFT, ChipKind.ADD_EVENT, ChipKind.SUMMARIZE_CHAT)
        KoreaAppGroup.SHOPPING, KoreaAppGroup.FOOD -> chips(ChipKind.LOWEST_PRICE, ChipKind.REVIEW_SUMMARY, ChipKind.ADD_TO_CART)
        KoreaAppGroup.MAPS -> chips(ChipKind.DIRECTIONS, ChipKind.NEARBY_FOOD, ChipKind.TIMETABLE)
        KoreaAppGroup.SOCIAL -> chips(ChipKind.KEY_POINTS, ChipKind.SAVE_MEMO, ChipKind.FIND_RELATED)
        // A bank or payment app: what people ask is about their money, and every one of these is a question first.
        KoreaAppGroup.FINANCE -> chips(ChipKind.SCREEN_SUMMARY, ChipKind.KEY_POINTS, ChipKind.FIND_RELATED)
        null -> generic()
    }

    /** The chips for [packageName], the app in front (null = a home screen or an unknown app). */
    fun forPackage(packageName: String?): List<OneTapChip> {
        val app = KoreaApps.byPackage(packageName)
        if (app != null) return forGroup(app.group)
        // An app outside the registry: a browser or a video app still reads as content, and everything else is generic.
        if (packageName in CONTENT_APPS) return forGroup(KoreaAppGroup.SOCIAL)
        return generic()
    }

    /** The generic set. **/
    fun generic(): List<OneTapChip> =
        chips(ChipKind.SCREEN_SUMMARY, ChipKind.DO_IT, ChipKind.SAVE_ROUTINE)

    /** The generic set without the routine chip, for a sheet with no finished task to save yet. */
    fun generic(hasLastTask: Boolean): List<OneTapChip> =
        if (hasLastTask) generic() else chips(ChipKind.SCREEN_SUMMARY, ChipKind.DO_IT)

    /**
     * The three modes, on their own row under the chips: each is one request that carries a whole chain, so the phone
     * runs every step of it in one task instead of the user tapping through five switches.
     */
    fun modes(): List<OneTapChip> = chips(ChipKind.MODE_STUDY, ChipKind.MODE_AWAY, ChipKind.MODE_SLEEP)

    private fun chips(vararg kinds: ChipKind): List<OneTapChip> =
        kinds.map { OneTapChip(it, it.label, it.prompt) }

    /** Browsers and video apps that are not in the registry but behave like content. */
    private val CONTENT_APPS = setOf(
        "com.android.chrome", "com.sec.android.app.sbrowser", "org.mozilla.firefox",
        "com.naver.android.whale", "com.google.android.apps.nbu.paisa.user", "com.netflix.mediaclient",
        "com.google.android.apps.photos",
    )
}
