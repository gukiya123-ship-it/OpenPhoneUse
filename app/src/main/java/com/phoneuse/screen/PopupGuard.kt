package com.phoneuse.screen

/**
 * The interruption on a screen: an ad, a promo or event popup, a rating or update prompt, a full-screen
 * interstitial, or a popup window the app floated over its own screen. [TreeCompressor] names its close control
 * in the screen header, so the model closes it with one tap instead of spending steps working out that the
 * screen is not the task's.
 *
 * It is a hint, never an action: nothing is tapped here. A dialog the task itself opened (a payment sheet, a
 * permission prompt, a confirm) is not reported, so the note cannot talk the model into closing what it needs.
 * Detection is deliberately narrow — a close control alone is not enough, since almost every dialog has one:
 * - an ad or promotion is marked in the popup's own text ("(광고)", "AD", "이벤트", "쿠폰", "지금 설치", …), or
 * - the close control is a skip-style one that only an interruption uses ("건너뛰기", "나중에", "오늘 그만 보기",
 *   "No thanks", …), together with an offer, or
 * - a small window sits over the app's own screen while the app keeps running underneath.
 */
object PopupGuard {
    enum class Kind {
        /** Ad or promotion content in the popup, or a popup window over the app with an offer in it. */
        AD,

        /** A full-screen interstitial that covers the app and asks to be skipped or closed. */
        INTERSTITIAL,
    }

    /** [close] is the element to tap (an actionable one: the control itself or its nearest clickable parent). */
    data class Popup(val kind: Kind, val close: UiNode, val label: String)

    /**
     * The screen's interruption, or null. Windows are judged from largest to smallest, so a full-screen ad is
     * found before the small dialog an app may float on top of it.
     *
     * A checkout is never an interruption, whatever it offers: its amounts and payment wording rule the screen
     * out before anything is reported, so the note can never talk the model out of a payment it is making.
     */
    fun find(s: ScreenSnapshot): Popup? {
        if (CHECKOUT.any { it in textOfAll(s) }) return null
        return scan(s)
    }

    private fun scan(s: ScreenSnapshot): Popup? {
        val roots = s.appRoots
        if (roots.isEmpty()) return null
        val w = s.displayWidth
        val h = s.displayHeight
        val screenArea = w.toLong() * h
        if (screenArea <= 0) return null
        val areas = roots.map { area(it.bounds, w, h) }
        val biggest = areas.max()
        val base = roots[areas.indexOf(biggest)]
        // A window over the app's own screen: a dialog, an interstitial view, an ad window the app floated.
        if (roots.size > 1) {
            for (i in roots.indices) {
                val root = roots[i]
                if (areas[i] >= biggest) continue
                val ratio = areas[i].toDouble() / screenArea
                // A split-screen app is not an interruption: it sits beside the other window, not over it.
                if (ratio > OVER_WINDOW_MAX || !root.bounds.intersects(base.bounds)) continue
                val dismiss = dismissals(root, s).firstOrNull() ?: continue
                val text = textOf(root, s)
                if (!promo(text) && !skipLabel(dismiss.label)) continue
                return Popup(if (ratio >= FULL_SCREEN) Kind.INTERSTITIAL else Kind.AD, dismiss.node, dismiss.label)
            }
        }
        // An overlay drawn inside the app's own window (a WebView or Compose modal, a scrim over the page): the
        // close control sits in a panel that covers a large part of the screen and carries the offer.
        for (root in roots) {
            for (dismiss in dismissals(root, s)) {
                val panel = panel(root, dismiss.node, s)
                if (panel === root) continue
                if (!promo(textOf(panel, s))) continue
                return Popup(Kind.AD, dismiss.node, dismiss.label)
            }
        }
        // A full-screen page that is not the app's own screen: only a skip-style control or an ad mark proves it.
        val ratio = biggest.toDouble() / screenArea
        if (ratio >= FULL_SCREEN) {
            val all = dismissals(base, s)
            val skip = all.firstOrNull { skipLabel(it.label) }
            val ad = all.firstOrNull()
            if (skip != null) return Popup(Kind.INTERSTITIAL, skip.node, skip.label)
            if (ad != null && (AD_MARKS.any { it in textOf(base, s) } || promoTitle(textOf(base, s)))) {
                return Popup(Kind.AD, ad.node, ad.label)
            }
        }
        return null
    }

    // ---- close controls -------------------------------------------------------------------------

    /** A close control found in a window: [node] takes the tap, [label] is what it says. */
    class CloseControl(val node: UiNode, val label: String, val depth: Int)

    /**
     * The visible close controls of [root]'s subtree, best first: a skip-style control beats a plain close, a
     * labelled one beats an "X" icon, and a deeper (more specific) element beats its container. The node kept is
     * the one to tap: the control itself when it takes taps, else its nearest clickable ancestor (a row that
     * holds an "X" label).
     */
    fun dismissals(root: UiNode, s: ScreenSnapshot): List<CloseControl> {
        val found = ArrayList<CloseControl>()
        walk(root, s, 0, ArrayList()) { node, ancestors ->
            val label = ownLabel(node) ?: return@walk
            if (!isDismissLabel(label)) return@walk
            val target = if (node.isActionable) node else ancestors.lastOrNull { it.isActionable } ?: return@walk
            if (!shown(target, s)) return@walk
            found.add(CloseControl(target, label, ancestors.size))
        }
        return found.sortedWith(
            compareByDescending<CloseControl> { skipLabel(it.label) }.thenByDescending { it.depth },
        )
    }

    private fun walk(
        node: UiNode,
        s: ScreenSnapshot,
        depth: Int,
        ancestors: MutableList<UiNode>,
        visit: (UiNode, List<UiNode>) -> Unit,
    ) {
        if (!shown(node, s) && node.children.isEmpty()) return
        if (shown(node, s)) visit(node, ancestors)
        ancestors.add(node)
        for (c in node.children) walk(c, s, depth + 1, ancestors, visit)
        ancestors.removeAt(ancestors.lastIndex)
    }

    /** Shown to the user: on screen, in an app window, with a name to tap (a hidden pre-laid-out page is not). */
    private fun shown(node: UiNode, s: ScreenSnapshot): Boolean {
        if (node.covered || !node.visibleToUser) return false
        val b = node.bounds
        if (b.isEmpty) return false
        return b.right > 0 && b.bottom > 0 && b.left < s.displayWidth && b.top < s.displayHeight
    }

    /** Labels that close a popup and nothing else. "취소"/"cancel" is left out: it may abandon the user's task. */
    private val DISMISS_LABELS = setOf(
        "닫기", "닫기 버튼", "닫기버튼", "광고 닫기", "광고닫기", "팝업 닫기", "창 닫기", "닫음", "닫아요",
        "x", "×", "✕", "✖", "✗", "╳",
        "건너뛰기", "건너 뛰기", "건너뜀", "스킵", "skip", "skip ad", "skip this ad",
        "나중에", "나중에 하기", "나중에요", "다음에", "다음에 하기", "다음에 할게요", "나중에 할게요",
        "오늘 그만 보기", "오늘 하루 보지 않기", "오늘 하루 그만 보기", "오늘 하루 보지않기",
        "하루 동안 보지 않기", "하루동안 보지 않기", "일주일 동안 보지 않기", "다시 보지 않기", "그만 보기",
        "다시보지않기", "오늘하루보지않기",
        "괜찮아요", "관심 없음", "관심없음", "광고 관심 없음",
        "close", "close ad", "close popup", "close the ad", "dismiss", "no thanks", "no, thanks",
        "not now", "maybe later", "later", "no interest", "hide ad",
    )

    /** Skip-style controls: only an interruption asks to be skipped, postponed or hidden for a day. */
    private val SKIP_LABELS = setOf(
        "건너뛰기", "건너 뛰기", "건너뜀", "스킵", "skip", "skip ad", "skip this ad",
        "나중에", "나중에 하기", "나중에요", "다음에", "다음에 하기", "다음에 할게요", "나중에 할게요",
        "오늘 그만 보기", "오늘 하루 보지 않기", "오늘 하루 그만 보기", "오늘 하루 보지않기",
        "하루 동안 보지 않기", "하루동안 보지 않기", "일주일 동안 보지 않기", "다시 보지 않기", "그만 보기",
        "다시보지않기", "오늘하루보지않기",
        "not now", "maybe later", "later", "no thanks", "no, thanks",
    )

    /** A label is a close control when it is one of [DISMISS_LABELS] (spaces and punctuation aside). */
    fun isDismissLabel(raw: String): Boolean {
        val t = normalize(raw)
        if (t.isEmpty() || t.length > MAX_LABEL) return false
        if (t in DISMISS_LABELS || t in SKIP_LABELS) return true
        // "닫기 (광고)", "닫기버튼" — a close labelled with the thing it closes.
        return t.startsWith("닫기 ") || t == "닫기" || (t.startsWith("close ") && t.length <= 24)
    }

    /** A control that only an interruption offers ("건너뛰기", "오늘 그만 보기", "No thanks"). */
    fun skipLabel(raw: String): Boolean {
        val t = normalize(raw)
        return t in SKIP_LABELS
    }

    // ---- what the popup says --------------------------------------------------------------------

    /** Ad and promotion marks: a popup carrying one of these is selling something. */
    private val AD_MARKS = listOf(
        "(광고)", "[광고]", "광고)", "sponsored", " advertisement",
        "프로모션", "promotion", "쿠폰", "coupon", "이벤트", "event", "경품", "giveaway", "당첨",
        "특가", "할인", "discount", "% off", "무료", "free trial", "리워드", "reward", "적립", "포인트",
        "지금 설치", "설치하기", "다운로드", "install now", "download now", "앱에서 열기", "open in app",
        "지금 구매", "구매하기", "buy now", "shop now", "자세히 보기", "learn more", "참여하기", "join now",
        "광고",
    )

    /** A checkout's own wording: the task's business, never an interruption. */
    private val CHECKOUT = listOf(
        "주문 금액", "결제 금액", "결제하기", "주문하기", "최종 결제", "결제 수단", "배송지", "받는 사람",
        "order total", "payment method", "place order", "checkout", "shipping address",
    )

    /** Review and update prompts: not selling, but still an interruption the task does not need. */
    private val NUDGE_MARKS = listOf(
        "리뷰", "review us", "rate us", "평가해", "별점", "만족하셨나요", "어떠셨나요",
        "업데이트", "update available", "새 버전", "new version", "업그레이드", "새로운 기능",
        "알림 받기", "알림을 허용", "enable notifications", "push 알림", "구독", "subscribe",
        "로그인", "회원가입",
    )

    private fun promo(text: String): Boolean = AD_MARKS.any { it in text } || nudge(text)

    private fun nudge(text: String): Boolean = NUDGE_MARKS.any { it in text }

    /** An ad title is short; a long page that mentions an event is the app's own content, not a popup. */
    private fun promoTitle(text: String): Boolean = text.length <= AD_TITLE_MAX && (promo(text) || nudge(text))

    // ---- text -----------------------------------------------------------------------------------

    /** What every app window on the screen says, lower-cased and single-spaced (see [textOf]). */
    private fun textOfAll(s: ScreenSnapshot): String {
        val sb = StringBuilder()
        for (root in s.appRoots) {
            appendText(root, s, sb)
            if (sb.length >= TEXT_MAX) break
        }
        return sb.toString().lowercase().replace(Regex("[\\s\\u00A0]+"), " ").trim()
    }

    /** Everything the visible part of [node] says, lower-cased and single-spaced, up to [TEXT_MAX] chars. */
    fun textOf(node: UiNode, s: ScreenSnapshot): String {
        val sb = StringBuilder()
        appendText(node, s, sb)
        return sb.toString().lowercase().replace(Regex("[\\s\\u00A0]+"), " ").trim()
    }

    private fun appendText(node: UiNode, s: ScreenSnapshot, out: StringBuilder) {
        if (out.length >= TEXT_MAX) return
        if (!node.covered) {
            val own = ownLabel(node)
            if (own != null) out.append(' ').append(own)
        }
        for (c in node.children) {
            appendText(c, s, out)
            if (out.length >= TEXT_MAX) return
        }
    }

    private fun ownLabel(node: UiNode): String? =
        node.text?.takeIf { it.isNotBlank() } ?: node.contentDescription?.takeIf { it.isNotBlank() }

    // ---- geometry -------------------------------------------------------------------------------

    /** The nearest ancestor of [node] covering at least [PANEL_SHARE] of the display, or [root]. */
    private fun panel(root: UiNode, node: UiNode, s: ScreenSnapshot): UiNode {
        val screenArea = s.displayWidth.toLong() * s.displayHeight
        var found: UiNode? = null
        fun walk(n: UiNode): Boolean {
            if (n === node) return true
            for (c in n.children) {
                if (walk(c)) {
                    if (n !== root && area(n.bounds, s.displayWidth, s.displayHeight).toDouble() / screenArea >= PANEL_SHARE) {
                        found = n
                    }
                    return true
                }
            }
            return false
        }
        walk(root)
        return found ?: root
    }

    private fun area(b: Bounds, w: Int, h: Int): Long {
        val c = b.clippedTo(w, h)
        return (c.right - c.left).toLong() * (c.bottom - c.top)
    }

    private fun normalize(raw: String): String =
        raw.lowercase().replace(Regex("[\\s\\u00A0]+"), " ").trim().trim('(', ')', '[', ']', '.', ':', '·', '-', '!', '?')

    /** The share of the display a window may cover and still be a popup over the app's own screen. */
    private const val OVER_WINDOW_MAX = 0.85

    /** At or above this share a window is the screen the user is looking at, not a small dialog. */
    private const val FULL_SCREEN = 0.9

    /** An overlay panel inside a window covers at least this much of the display. */
    private const val PANEL_SHARE = 0.45

    private const val MAX_LABEL = 40
    private const val TEXT_MAX = 600
    private const val AD_TITLE_MAX = 300
}
