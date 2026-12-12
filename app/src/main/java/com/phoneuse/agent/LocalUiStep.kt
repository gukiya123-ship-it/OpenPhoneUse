package com.phoneuse.agent

import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.UiNode

/**
 * A step the app can take on the phone itself, with no model call: the screen says what it is beyond doubt, so a
 * server round trip (a second or two on a fast model) would only confirm it.
 *
 * What qualifies is deliberately narrow, because nobody is looking over this click:
 * - an interruption the app already recognised ([CompressedScreen.popup]) whose close control is a skip, a plain
 *   close or a "today" control — the same choice the model's own instructions make;
 * - a permission dialog over the app being operated, where one control grants the permission while the app is in
 *   use: the run is in that app because the user asked for it;
 * - a screen with one obvious "next" control (다음, 계속, 시작하기) and nothing else to act on, which is a tutorial
 *   or intro page standing between the run and its task.
 *
 * What never qualifies, whatever it looks like: a screen that mentions paying, buying, ordering, sending, deleting,
 * transferring, unsubscribing or logging out ([DANGER]); a "취소"/"cancel" control (it may abandon the task's own
 * dialog); an element whose label the app cannot read (an unlabelled icon may be anything); a choice between two
 * similar controls. The model decides in all of those.
 */
object LocalUiStep {
    /** A click the app may make by itself: [node] is the element to tap, [label] what it says. */
    data class Hit(val node: UiNode, val label: String, val kind: Kind) {
        enum class Kind {
            /** A skip/close control of an ad, promo or update popup. */
            POPUP,

            /** The grant control of a permission dialog over the operated app. */
            PERMISSION,

            /** The only "next" control of an intro or tutorial page. */
            CONTINUE,
        }
    }

    /** The click [screen] allows by itself, or null when the model must decide. */
    fun find(screen: CompressedScreen): Hit? {
        if (dangerous(screen.text)) return null
        popup(screen)?.let { return it }
        permission(screen)?.let { return it }
        return continuePage(screen)
    }

    /** The interruption's close control, when the app has already identified the popup. */
    private fun popup(screen: CompressedScreen): Hit? {
        val found = screen.popup ?: return null
        val label = found.label
        if (!closeLabel(label)) return null
        return Hit(found.close, label, Hit.Kind.POPUP)
    }

    /**
     * A permission dialog's grant control: the dialog says aloud that it is about permission or access, and one of
     * its controls grants it. "허용 안 함"/"Don't allow" is not one of them.
     */
    private fun permission(screen: CompressedScreen): Hit? {
        val text = screen.text.lowercase()
        if (!PERMISSION_TEXT.any { it in text }) return null
        val candidates = actionable(screen).filter { (_, label) -> grantLabel(label) }
        if (candidates.size != 1) return null
        val (node, label) = candidates.single()
        return Hit(node, label, Hit.Kind.PERMISSION)
    }

    /** An intro/tutorial page: one, or at most two, things to act on and one of them is "next". */
    private fun continuePage(screen: CompressedScreen): Hit? {
        val actionable = actionable(screen)
        if (actionable.isEmpty() || actionable.size > MAX_LONE_ACTIONS) return null
        val next = actionable.filter { (_, label) -> nextLabel(label) }
        if (next.size != 1) return null
        // Two controls where the other one leaves the page (건너뛰기/닫기) is still a page whose way on is clear.
        val others = actionable - next.toSet()
        if (others.any { (_, label) -> !closeLabel(label) }) return null
        val (node, label) = next.single()
        return Hit(node, label, Hit.Kind.CONTINUE)
    }

    /** The labelled, actionable elements of [screen], in reading order, with their labels. */
    private fun actionable(screen: CompressedScreen): List<Pair<UiNode, String>> =
        screen.elements.entries
            .sortedBy { it.key }
            .mapNotNull { (index, node) ->
                if (!node.isActionable) return@mapNotNull null
                val label = screen.fullLabels[index]?.trim().orEmpty()
                if (label.isEmpty()) return@mapNotNull null
                node to label
            }

    /** Whether tapping [label] only dismisses an interruption (not "취소", which may abandon the task). */
    fun closeLabel(raw: String): Boolean {
        val t = normalize(raw)
        if (t.isEmpty()) return false
        if (t in CANCEL_LIKE) return false
        return t in CLOSE_LABELS || t.startsWith("닫기")
    }

    /** Whether [label] grants a permission (never the deny option). */
    fun grantLabel(raw: String): Boolean {
        val t = normalize(raw)
        if (t.isEmpty()) return false
        if (DENY_LABELS.any { t == it || t.startsWith("$it ") }) return false
        return GRANT_LABELS.any { t == it || t.startsWith("$it ") }
    }

    /** Whether [label] is a page's way on: 다음, 계속, 시작하기. */
    fun nextLabel(raw: String): Boolean {
        val t = normalize(raw)
        return t.isNotEmpty() && t in NEXT_LABELS
    }

    /**
     * Whether [text] says the screen is about money, a send, a deletion or a security change. Such a screen never
     * gets a click from the app, even on a control that only closes something.
     */
    fun dangerous(text: String): Boolean = DANGER.containsMatchIn(text.lowercase())

    private fun normalize(raw: String): String =
        raw.lowercase().replace(Regex("[\\s\\u00A0]+"), " ").trim().trim('(', ')', '[', ']', '.', ':', '·', '-', '!', '?')

    /** At most this many actionable controls make a screen an intro page rather than a real app screen. */
    private const val MAX_LONE_ACTIONS = 2

    /** Words of a screen that means money, a send, a deletion or a security change. */
    private val DANGER = Regex(
        "결제|결재|구매|주문|송금|이체|전송|보내기|삭제|탈퇴|로그아웃|구독|해지|충전|출금|입금|" +
            "(?<![a-z])(pay|buy|purchase|order|send|delete|remove|transfer|subscribe|unsubscribe|logout|sign out)(?![a-z])",
    )

    /** A control that abandons whatever dialog it is in. Never tapped by the app: the task may be inside it. */
    private val CANCEL_LIKE = setOf("취소", "cancel", "아니요", "아니오", "no", "not now", "나중에")

    /** Skip and close controls: the words [com.phoneuse.screen.PopupGuard] treats as dismissals. */
    private val CLOSE_LABELS = setOf(
        "닫기", "닫기 버튼", "광고 닫기", "팝업 닫기", "창 닫기", "닫음", "닫아요", "팝업창 닫기", "이벤트 닫기", "공지 닫기",
        "x", "×", "✕", "✖", "✗", "╳",
        "건너뛰기", "건너 뛰기", "건너뜀", "스킵", "skip", "skip ad",
        "오늘 그만 보기", "오늘 하루 보지 않기", "오늘 하루 그만 보기", "하루 동안 보지 않기",
        "다시 보지 않기", "그만 보기", "다시보지않기", "오늘하루보지않기",
        "괜찮아요", "관심 없음", "관심없음", "close", "dismiss", "no thanks", "hide ad",
        // A popup the app already recognised as an interruption, whose single way on is an acknowledgement: it says
        // nothing and does nothing else (an ad, an update note, a rate prompt), so the model is not spent on it.
        "확인", "확인하기", "알겠습니다", "나중에 하기", "다음에 하기",
        "ok", "okay", "got it", "later", "not now",
    )

    /** What a permission dialog says when it asks for a permission. */
    private val PERMISSION_TEXT = listOf(
        "권한", "액세스", "허용하시겠", "허용해 주세요", "permission", "access to", "allow", "사진 및 동영상", "알림을 보내",
    )

    /** Grant controls, the in-use variant first; the deny option is checked separately. */
    private val GRANT_LABELS = listOf(
        "허용", "앱 사용 중에만 허용", "앱 사용 중 허용", "한 번만 허용", "이번만 허용", "허용하기",
        "allow", "while using the app", "only this time", "allow all",
    )

    private val DENY_LABELS = listOf("허용 안 함", "허용안함", "차단", "거부", "don't allow", "dont allow", "deny", "block")

    private val NEXT_LABELS = setOf(
        "다음", "다음으로", "계속", "계속하기", "시작하기", "시작",
        "next", "continue", "get started", "start",
    )
}
