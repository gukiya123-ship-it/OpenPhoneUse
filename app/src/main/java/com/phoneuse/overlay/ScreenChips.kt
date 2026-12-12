package com.phoneuse.overlay

import com.phoneuse.screen.CompressedScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The screen magnifier: what the floating button offers for the screen that is in front, read from that screen rather
 * than guessed from the app's name.
 *
 * A shop's product page and its order history are the same app and two different intentions; the labels on the page
 * say which ("₩42,900", "장바구니", "배송 조회"). [of] reads them and picks the three actions the labels support, with
 * the app's kind behind as the tie-break. [latest] is the reading the sheet uses, refreshed by the accessibility
 * service when an app comes to the front (a debounced read, never during a run), so the sheet opens with the chips
 * already there instead of waiting for a read behind its own window.
 */
object ScreenChips {
    /** A reading: the app, when it was taken, and the three chips worked out from its labels. */
    data class Reading(val packageName: String, val at: Long, val chips: List<OneTapChip>, val topLabel: String)

    private val _latest = MutableStateFlow<Reading?>(null)
    val latest: StateFlow<Reading?> = _latest.asStateFlow()

    /** A reading older than this is not what the user is looking at any more. */
    const val FRESH_MS = 90_000L

    fun publish(screen: CompressedScreen, now: Long = System.currentTimeMillis()) {
        val pkg = screen.packageName ?: return
        _latest.value = Reading(pkg, now, of(pkg, screen.fullLabels.values, now = now), topLabel(screen))
    }

    fun clear() {
        _latest.value = null
    }

    /** [reading] when it is about [pkg] and still fresh, else null. */
    fun fresh(pkg: String?, reading: Reading?, now: Long = System.currentTimeMillis()): Reading? {
        val r = reading ?: return null
        if (pkg == null || r.packageName != pkg) return null
        if (r.at <= 0 || now - r.at > FRESH_MS) return null
        return r
    }

    /**
     * The three chips a screen supports, strongest first: what its labels point at, then the app kind's own set
     * (see [OneTapChips]). Purely by words — no model call, no read — so it costs nothing to run on every screen.
     */
    fun of(packageName: String?, labels: Collection<String>, now: Long = System.currentTimeMillis()): List<OneTapChip> {
        val text = labels.joinToString(" ").lowercase()
        val scores = LinkedHashMap<ChipKind, Int>()
        for ((pattern, kind, weight) in SIGNALS) {
            if (pattern.containsMatchIn(text)) scores[kind] = (scores[kind] ?: 0) + weight
        }
        // The app's own kind raises what people ask there, below what the screen itself says.
        for (chip in OneTapChips.forPackage(packageName)) scores[chip.kind] = (scores[chip.kind] ?: 0) + 2
        val ordered = scores.entries
            .sortedWith(compareByDescending<Map.Entry<ChipKind, Int>> { it.value }.thenBy { it.key.ordinal })
            .map { it.key }
            .toMutableList()
        for (fallback in listOf(ChipKind.SCREEN_SUMMARY, ChipKind.DO_IT)) {
            if (fallback !in ordered) ordered += fallback
        }
        return ordered.take(LIMIT).map { kind -> OneTapChip(kind, kind.label, kind.prompt) }
    }

    /** The most telling line of the screen, for the sheet's one-line "what this screen is". */
    fun topLabel(screen: CompressedScreen): String =
        screen.fullLabels.values.firstOrNull { it.length in 2..40 && it.any(Char::isLetter) }?.trim().orEmpty()

    private const val LIMIT = 3

    /** What a label points at, and how much it counts. A price is a comparison; a send button is a reply. */
    private val SIGNALS = listOf(
        Triple(Regex("""\d[\d,]*\s*원|₩\s*\d|할인|쿠폰|최저가|무료배송|배송비"""), ChipKind.LOWEST_PRICE, 5),
        Triple(Regex("""답장|보내기|메시지|읽음|채팅|말풍선|전송"""), ChipKind.REPLY_DRAFT, 5),
        Triple(Regex("""예약|일정|날짜|출발|도착|마감|오늘|내일"""), ChipKind.ADD_EVENT, 4),
        Triple(Regex("""주소|길찾기|지도|거리|\d+\s*km|\d+\s*m\b"""), ChipKind.DIRECTIONS, 4),
        Triple(Regex("""배송|운송장|택배|도착 예정"""), ChipKind.SCREEN_SUMMARY, 3),
        Triple(Regex("""리뷰|평점|별점|후기"""), ChipKind.REVIEW_SUMMARY, 3),
        Triple(Regex("""장바구니|구매하기|바로 구매|주문|결제"""), ChipKind.ADD_TO_CART, 3),
        Triple(Regex("""계좌|잔액|입금|출금|송금|이체"""), ChipKind.KEY_POINTS, 3),
        Triple(Regex("""알림|공지|안내"""), ChipKind.SCREEN_SUMMARY, 2),
    )
}
