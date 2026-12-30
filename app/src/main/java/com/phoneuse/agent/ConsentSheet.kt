package com.phoneuse.agent

import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.UiNode

/**
 * v0.1.02: the terms / consent sheet a Korean app puts in front of sign-up, booking, payment-agreement or
 * first-run flows — the step where a weak model pushes "전체 동의" (which also ticks the optional marketing boxes),
 * or keeps tapping a disabled "동의하고 계속" button that only turns active after the mandatory boxes are ticked.
 *
 * [analyze] reads the sheet the way the rules require: every checkable row is [Kind.MANDATORY] (필수 / 이용약관 /
 * 개인정보 …) or [Kind.OPTIONAL] (선택 / 마케팅 / 광고 …), the all-agree row is [Kind.ALL], and the bottom button
 * that moves on is [proceed]. [nextTap] is the single immediate click a consent sheet allows — tick an unchecked
 * mandatory box, untick a checked optional one, or press the enabled proceed button once everything required is
 * ticked — so [ToolExecutor] can finish the sheet with no model round trip. Nothing here clicks anything, and a
 * screen that talks about paying, ordering, sending, deleting or cancelling is never touched ([dangerous]).
 */
object ConsentSheet {
    enum class Kind { ALL, MANDATORY, OPTIONAL, PROCEED }

    data class Item(val index: Int, val node: UiNode, val label: String, val kind: Kind)

    /** What one consent sheet holds. [items] are the checkable rows in reading order. */
    data class Analysis(
        val items: List<Item>,
        val proceed: Item?,
        val proceedEnabled: Boolean,
    ) {
        val all: Item? get() = items.firstOrNull { it.kind == Kind.ALL }
        val mandatory: List<Item> get() = items.filter { it.kind == Kind.MANDATORY }
        val optional: List<Item> get() = items.filter { it.kind == Kind.OPTIONAL }
        val uncheckedMandatory: List<Item> get() = mandatory.filter { !it.node.checked }
        val checkedOptional: List<Item> get() = optional.filter { it.node.checked }

        /** Every required box ticked and no optional box left ticked. */
        val ready: Boolean get() = uncheckedMandatory.isEmpty() && checkedOptional.isEmpty()
    }

    /** The single click the sheet allows right now: [node] to tap and which [kind] of row it is. */
    data class Hit(val node: UiNode, val index: Int, val label: String, val kind: Kind)

    // ---- detection ------------------------------------------------------------------------------

    /** Words that make a screen a terms/consent sheet. */
    private val TERMS = listOf(
        "약관", "이용약관", "개인정보", "개인 정보", "privacy", "terms", "만 14", "만14", "본인 확인",
        "고유식별", "동의", "consent", "agree",
    )

    /** The strong half of [TERMS]: a consent sheet almost always names one of these. */
    private val TERMS_STRONG = listOf(
        "약관", "이용약관", "개인정보", "개인 정보", "privacy", "terms", "만 14", "만14", "본인 확인", "고유식별", "consent",
    )

    fun detect(screen: CompressedScreen?): Boolean {
        if (screen == null) return false
        val text = labels(screen)
        val lower = text.lowercase()
        if (TERMS.none { it in lower }) return false
        if (TERMS_STRONG.none { it in lower }) return false
        return checkables(screen).isNotEmpty() || proceedControl(screen) != null
    }

    // ---- reading the sheet ----------------------------------------------------------------------

    fun analyze(screen: CompressedScreen): Analysis {
        val boxes = checkables(screen)
        val proceed = proceedControl(screen)
        return Analysis(boxes, proceed, proceed?.node?.enabled == true)
    }

    /** Checkable rows of [screen], in reading order, each classified by its label. */
    fun checkables(screen: CompressedScreen): List<Item> {
        val out = ArrayList<Item>()
        for ((index, node) in screen.elements.entries.sortedBy { it.key }) {
            if (!node.checkable || node.covered || !node.visibleToUser) continue
            val label = labelOf(screen, index, node)
            if (label.isEmpty()) continue
            out.add(Item(index, node, label, kindOf(label)))
        }
        return out
    }

    /** 필수 vs 선택 vs 전체 동의, from the words of the row itself. */
    fun kindOf(raw: String): Kind {
        val t = normalize(raw)
        if (t.isEmpty()) return Kind.MANDATORY
        if (ALL_WORDS.any { t == it || t.startsWith(it) || t.contains(it) }) return Kind.ALL
        if (OPTIONAL_WORDS.any { it in t }) return Kind.OPTIONAL
        if (MANDATORY_WORDS.any { it in t }) return Kind.MANDATORY
        // A bare "동의합니다" checkbox on a terms sheet is a required one; anything else is left unticked.
        return if ("동의" in t || "agree" in t) Kind.MANDATORY else Kind.OPTIONAL
    }

    private val ALL_WORDS = listOf("전체 동의", "전체동의", "모두 동의", "모두동의", "약관 전체", "전체 선택", "agree to all", "all agree")
    private val OPTIONAL_WORDS = listOf(
        "선택", "마케팅", "광고", "프로모션", "이벤트", "혜택", "정보 수신", "정보수신", "뉴스레터", "알림",
        "optional", "marketing", "promotion",
    )
    private val MANDATORY_WORDS = listOf(
        "필수", "이용약관", "개인정보", "개인 정보", "만 14", "만14", "본인 확인", "고유식별", "서비스 이용",
        "required", "mandatory", "terms of service", "privacy policy",
    )

    /** The bottom control that finishes the sheet: "동의하고 계속", "동의하고 시작", "다음", "계속", "확인" … */
    private val PROCEED_EXACT = setOf(
        "동의하기", "동의", "가입하기", "회원가입", "다음", "계속", "확인", "시작하기", "완료",
        "agree", "accept", "continue", "next", "confirm", "ok",
    )
    private val PROCEED_PREFIX = listOf("동의하고", "동의 후", "모두 동의하고", "전체 동의하고", "agree and", "i agree")

    private fun isProceedLabel(raw: String): Boolean {
        val t = normalize(raw)
        if (t.isEmpty()) return false
        if (t in PROCEED_EXACT) return true
        if (PROCEED_PREFIX.any { t.startsWith(it) }) return true
        if (t.length <= 14 && t.endsWith("계속") ) return true
        return false
    }

    /**
     * The proceed control: the last actionable element on screen whose label reads as a way on. A bottom
     * "동의하고 계속" / "다음" beats a "확인" above it; an earlier one may be a different dialog's button.
     */
    fun proceedControl(screen: CompressedScreen): Item? {
        var found: Item? = null
        for ((index, node) in screen.elements.entries.sortedBy { it.key }) {
            if (!node.isActionable || node.covered || !node.visibleToUser) continue
            if (node.checkable && !node.clickable && !node.editable) continue
            val label = labelOf(screen, index, node)
            if (!isProceedLabel(label)) continue
            found = Item(index, node, label, Kind.PROCEED)
        }
        return found
    }

    // ---- the single immediate click --------------------------------------------------------

    /**
     * The one click a consent sheet allows right now without a model call, or null when the model must look:
     * tick the first unchecked mandatory box, tick the only "전체 동의" box when there is no optional item to
     * protect, untick the first checked optional box, or press the enabled proceed button once everything
     * required is ticked. A disabled button or one below the fold is never clicked.
     */
    fun nextTap(screen: CompressedScreen): Hit? {
        if (!detect(screen) || dangerous(screen)) return null
        val a = analyze(screen)
        a.uncheckedMandatory.firstOrNull()?.let { return Hit(it.node, it.index, it.label, Kind.MANDATORY) }
        val all = a.all
        if (all != null && !all.node.checked && a.mandatory.isEmpty() && a.optional.isEmpty() && all.node.enabled) {
            return Hit(all.node, all.index, all.label, Kind.ALL)
        }
        a.checkedOptional.firstOrNull()?.let { return Hit(it.node, it.index, it.label, Kind.OPTIONAL) }
        val proceed = a.proceed
        if (proceed != null && a.ready && proceed.node.enabled) {
            // A sheet with no checkbox is only auto-clicked when its button itself asks for consent ("동의하고 계속",
            // "동의하기"): a plain 확인/다음 on an update notice is left to the model.
            if (a.items.isNotEmpty() || isConsentProceed(proceed.label)) {
                return Hit(proceed.node, proceed.index, proceed.label, Kind.PROCEED)
            }
        }
        return null
    }

    /** A button that itself agrees: "동의하고 계속", "동의 후 시작", "동의하기". */
    fun isConsentProceed(raw: String): Boolean {
        val t = normalize(raw)
        return t == "동의하기" || t == "동의" || PROCEED_PREFIX.any { t.startsWith(it) }
    }

    // ---- what the model is told ------------------------------------------------------------

    /**
     * A short note the loop adds the first time this sheet is on screen: what each box says (필수/선택), what
     * is still unchecked, and why the proceed button does or does not work. Null when this is not a consent sheet.
     */
    fun note(screen: CompressedScreen): String? {
        if (!detect(screen)) return null
        val a = analyze(screen)
        val sb = StringBuilder("# CONSENT SHEET (terms / agreement, v0.1.02): tick only the [필수] boxes; never tick [선택]/마케팅/광고 ones.")
        if (a.items.isEmpty()) {
            sb.append("\nNo checkbox is readable here — tick only what the screen marks as required, or scroll to see the list.")
        } else {
            for (it in a.items) {
                val tag = when (it.kind) {
                    Kind.ALL -> "전체 동의"
                    Kind.MANDATORY -> "필수"
                    Kind.OPTIONAL -> "선택 — leave unticked"
                    Kind.PROCEED -> "proceed"
                }
                sb.append("\n- [").append(it.index).append("] \"").append(it.label.take(60)).append("\" (")
                    .append(tag).append(") ").append(if (it.node.checked) "checked" else "unchecked")
            }
        }
        val proceed = a.proceed
        when {
            proceed == null -> sb.append("\nThe agree/continue button is not on screen: scroll down once to reveal it, then tap it once.")
            !a.ready -> sb.append("\nBefore tapping [").append(proceed.index).append("] \"").append(proceed.label.take(40))
                .append("\": tick the unchecked [필수] boxes above, and untick any [선택] box that is ticked. ")
                .append("If the button is disabled, do not tap it — it turns active after the required boxes are ticked.")
            proceed.node.enabled -> sb.append("\nAll required boxes are ticked: tap [").append(proceed.index).append("] \"")
                .append(proceed.label.take(40)).append("\" once now.")
            else -> sb.append("\nThe button [").append(proceed.index).append("] \"").append(proceed.label.take(40))
                .append("\" is disabled right now. Do not tap it while disabled: check for a required box still unchecked (scroll the sheet once), wait a moment, then tap it once.")
        }
        return sb.toString()
    }

    // ---- safety ----------------------------------------------------------------------------

    /** A control that spends, sends, deletes or cancels: never clicked by the consent fast path. */
    private val DANGER_CONTROL = listOf(
        "결제하기", "결제 진행", "주문하기", "구매하기", "송금하기", "이체하기", "삭제하기", "탈퇴하기",
        "해지하기", "충전하기", "출금하기", "전송하기", "보내기", "pay now", "place order", "delete", "cancel subscription",
    )

    /** Phrases on a checkout / confirmation screen: the sheet is then the task's business, not an interruption. */
    private val DANGER_TEXT = listOf("결제 금액", "최종 결제", "주문 금액", "결제 수단", "order total", "payment method")

    /**
     * Whether [screen] is a screen that spends, sends, deletes or cancels (or is a checkout): such a screen is
     * never auto-clicked, whatever its labels look like.
     */
    fun dangerous(screen: CompressedScreen): Boolean {
        val lowerText = screen.text.lowercase()
        if (DANGER_TEXT.any { it in lowerText }) return true
        return screen.elements.entries.any { (i, n) ->
            if (!n.isActionable) false
            else {
                val label = labelOf(screen, i, n).lowercase()
                DANGER_CONTROL.any { it in label }
            }
        }
    }

    // ---- helpers ---------------------------------------------------------------------------

    private fun labels(screen: CompressedScreen): String =
        screen.fullLabels.entries.sortedBy { it.key }.joinToString("\n") { it.value }

    private fun labelOf(screen: CompressedScreen, index: Int, node: UiNode): String =
        (screen.fullLabels[index] ?: node.text ?: node.contentDescription ?: "").trim()

    private fun normalize(raw: String): String =
        raw.lowercase().replace(Regex("\\s+"), " ").trim().trim('(', ')', '[', ']', '.', ':', '·', '-', '!', '?', '*')
}
