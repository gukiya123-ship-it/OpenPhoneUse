package com.phoneuse.screen

import java.util.Collections
import java.util.IdentityHashMap

class CompressedScreen(
    val text: String,
    val elements: Map<Int, UiNode>,
    /** index -> label shown in that element's line (after truncation). */
    val labels: Map<Int, String>,
    val packageName: String?,
    /** index -> normalized label without truncation; the risk gate classifies these. */
    val fullLabels: Map<Int, String>,
    val displayWidth: Int,
    val displayHeight: Int,
    /** px per dp of the display (ScreenSnapshot.density). */
    val density: Float = ScreenSnapshot.DEFAULT_DENSITY,
    /** A shown vertical list can still scroll down: there is content the model has not seen. */
    val listContinues: Boolean = false,
    /** This observation was redacted after capture failed. Screen actions need a fresh visible observation. */
    val captureBlocked: Boolean = false,
    /** A spinner or loading line is on the screen: a tap right now lands on a page that is still changing. */
    val busy: Boolean = false,
    /**
     * The ad, promo or update popup over the screen, when one was found (see [PopupGuard]): the header names its
     * close control by index, and that element's line is tagged "popup-close".
     */
    val popup: PopupGuard.Popup? = null,
) {
    /** Where to touch element [index]: the centre of its bounds clipped to the display. */
    fun tapPoint(index: Int): Pair<Int, Int> {
        val n = elements.getValue(index)
        val b = (n.uncovered ?: n.bounds).clippedTo(displayWidth, displayHeight)
        return b.centerX to b.centerY
    }

    /**
     * The same observation marked as having no picture (v0.0.69): Android refused the capture (FLAG_SECURE),
     * so the element list is all there is — and enough to act on.
     */
    fun withoutPicture(): CompressedScreen = CompressedScreen(
        text, elements, labels, packageName, fullLabels, displayWidth, displayHeight, density,
        listContinues, captureBlocked = true, busy = busy, popup = popup,
    )
}

object TreeCompressor {
    private const val MAX_LABEL = 80

    /**
     * The most elements one screen sends. A long list repeats its row layout, and the model needs the rows it can act
     * on rather than every label below the fold: past this the lines cost tokens and add nothing (the header already
     * says the list goes on).
     */
    const val MAX_ELEMENTS = 140
    /** In the header when a list goes on below what is shown. */
    const val LIST_CONTINUES = "list continues below (more-below): scroll to see the rest"
    /** In the header when an ad or promo popup covers the screen, with the element that closes it. */
    const val POPUP_AD = "POPUP (ad/promo): not part of the task — tap"
    const val POPUP_INTERSTITIAL = "POPUP (full-screen ad): not part of the task — tap"
    /** In the header when the popup's close control is not in the list (beyond its limit). */
    const val POPUP_CLOSE_WITH_BACK = "close it first with press_key back"
    private const val POPUP_FIRST = "first, then continue your task"

    /** A line that repeats this many times with the same label is a decorative repeat, not information. */
    private const val MAX_REPEATS = 2


    internal class Entry(val node: UiNode, val fullLabel: String) {
        val label = truncate(fullLabel)
    }

    fun compress(s: ScreenSnapshot, maxElements: Int = MAX_ELEMENTS): CompressedScreen {
        val entries = ArrayList<Entry>()
        val absorbed: MutableSet<UiNode> = Collections.newSetFromMap(IdentityHashMap())
        for (root in s.roots) collect(root, s, entries, absorbed)

        // Found before the lines are written, so the close control's line can be tagged and kept.
        val popup = PopupGuard.find(s)
        val shown = select(entries, maxElements, popup?.close)
        val elements = LinkedHashMap<Int, UiNode>()
        val labels = LinkedHashMap<Int, String>()
        val fullLabels = LinkedHashMap<Int, String>()
        val closeIndex = popup?.let { p -> shown.indexOfFirst { it.node === p.close }.takeIf { it >= 0 }?.plus(1) } ?: 0
        val sb = StringBuilder()
        sb.append("app: ").append(s.packageName).append(" | screen ")
            .append(s.displayWidth).append('x').append(s.displayHeight)
        if (s.keyboardVisible) sb.append(" | keyboard open")
        val continues = shown.any { it.node.scrollable && it.node.moreAfter && !it.node.horizontal }
        if (continues) sb.append(" | $LIST_CONTINUES")
        // One line of the header says what the screen is and what to do with it, so the model never spends a
        // step working out that the popup is not the task.
        if (popup != null) {
            val head = if (popup.kind == PopupGuard.Kind.INTERSTITIAL) POPUP_INTERSTITIAL else POPUP_AD
            sb.append(" | ")
            if (closeIndex > 0) {
                sb.append(head).append(" [").append(closeIndex).append("] \"")
                    .append(shown[closeIndex - 1].label).append("\" ").append(POPUP_FIRST)
            } else {
                sb.append(head).append(' ').append(POPUP_CLOSE_WITH_BACK).append(' ').append(POPUP_FIRST)
            }
        }
        shown.forEachIndexed { idx, e ->
            val i = idx + 1
            elements[i] = e.node
            labels[i] = e.label
            fullLabels[i] = e.fullLabel
            sb.append('\n').append(line(i, e, s, popup != null && e.node === popup.close))
        }
        val omitted = entries.size - shown.size
        if (omitted > 0) sb.append("\n... ($omitted more elements omitted)")
        return CompressedScreen(
            sb.toString(), elements, labels, s.packageName, fullLabels, s.displayWidth, s.displayHeight, s.density,
            continues, popup = popup, busy = ScreenBusy.isBusy(s),
        )
    }

    /**
     * The lines one screen sends when it has more elements than [max].
     *
     * A shop or a delivery app can hold thousands of views for one screen (a product grid repeats its card thirty
     * times, each card a dozen containers). Taking the first [max] in tree order spent the whole list on the top bar,
     * and taking every control first sent buttons without the prices they belong to. The list is taken in reading
     * order instead, but a plain text line only while half the room lasts: controls and lines with a number in them
     * (a price, an amount, a rating) always go in, so the rows that are shown are shown whole and the tail of the
     * list is what is left out. A container that merely repeats the line above it is dropped once.
     */
    internal fun select(entries: List<Entry>, max: Int, mustKeep: UiNode? = null): List<Entry> {
        if (entries.size <= max) return entries
        val chosen = ArrayList<Entry>(max)
        // Plain text may take half the list at most: the rest of the room belongs to what can be tapped and to the
        // lines that carry a number (a price, an amount, a rating), because a button without its price reads as a
        // different product. Everything is taken in reading order, so the rows that are kept are kept whole.
        var text = 0
        val textQuota = max / 2
        val seen = HashMap<String, Int>()
        var previous: String? = null
        for (e in entries) {
            if (chosen.size >= max) break
            val must = e.node.isActionable || e.node === mustKeep || NUMERIC.containsMatchIn(e.fullLabel)
            if (!must) {
                if (text >= textQuota) continue
                val key = echoKey(e)
                if (key == previous) continue
                val repeats = seen.getOrDefault(key, 0)
                if (repeats >= MAX_REPEATS) continue
                seen[key] = repeats + 1
                previous = key
                text++
            }
            chosen += e
        }
        return chosen
    }

    private fun echoKey(e: Entry): String = (e.node.className?.substringAfterLast('.') ?: "") + "\u0000" + e.label

    private val NUMERIC = Regex("[0-9]")

    private fun line(i: Int, e: Entry, s: ScreenSnapshot, popupClose: Boolean): String {
        val n = e.node
        val sb = StringBuilder()
        sb.append('[').append(i).append("] ")
            .append(n.className?.substringAfterLast('.')?.ifEmpty { null } ?: "View")
            .append(" \"").append(e.label).append('"')
        if (n.clickable) sb.append(" clickable")
        if (popupClose) sb.append(" popup-close")
        if (n.editable) sb.append(" editable")
        if (n.scrollable) {
            sb.append(" scrollable")
            if (n.moreBefore) sb.append(if (n.horizontal) " more-left" else " more-above")
            if (n.moreAfter) sb.append(if (n.horizontal) " more-right" else " more-below")
        }
        if (n.checkable) sb.append(if (n.checked) " checked" else " unchecked")
        if (!n.enabled) sb.append(" disabled")
        if (n.focused) sb.append(" focused")
        if (n.selected) sb.append(" selected")
        if (n.password) sb.append(" password")
        val c = (n.uncovered ?: n.bounds).clippedTo(s.displayWidth, s.displayHeight)
        sb.append(" (").append(c.centerX).append(',').append(c.centerY).append(')')
        return sb.toString()
    }



    private fun ownText(n: UiNode): String? {
        val raw = n.text?.takeIf { it.isNotBlank() }
        // v0.0.97: a verification-code field filled by fill_otp never sends its digits to the model or into the saved
        // conversation: the screen says •••••• instead.
        if (raw != null && n.editable && isCodeField(n)) return raw.replace(CODE_DIGIT, "•")
        return raw ?: n.contentDescription?.takeIf { it.isNotBlank() }
    }

    private val CODE_DIGIT = Regex("[0-9]")
    private val CODE_FIELD = Regex(
        "(?i)인증\\s*(번호|코드)|확인\\s*번호|보안\\s*코드|일회용|문자\\s*인증|verification|verify\\s*code|one[-\\s]?time|\\botp\\b|passcode|auth(entication)?\\s*code|security\\s*code|sms\\s*code|認証|验证码|驗證碼",
    )
    private val CODE_ID = Regex("(?i)(otp|verif|auth.?code|sms.?code|one.?time|passcode|인증)")

    private fun isCodeField(n: UiNode): Boolean =
        listOfNotNull(n.hint, n.contentDescription, n.viewId).any { CODE_FIELD.containsMatchIn(it) || CODE_ID.containsMatchIn(it) }

    /**
     * Whether a text is worth a line of its own: decoration (a divider, a bullet, a spacer glyph) says nothing about
     * the screen, and a one-character label is a counter or an icon's alt text. Actionable nodes are always kept.
     */
    private fun useful(raw: String): Boolean {
        val t = raw.trim()
        if (t.isEmpty()) return false
        // A divider, a bullet or a spacer glyph says nothing about the screen; a real one-letter label does.
        // v0.0.97: a masked verification code (••••••) is a field value the model may see, never dropped as filler.
        return t.any { it.isLetterOrDigit() } || t.all { it == '•' }
    }

    /** On screen = not under a window above, bounds non-empty and intersecting (0,0,displayWidth,displayHeight). */
    private fun visible(n: UiNode, s: ScreenSnapshot): Boolean {
        if (n.covered) return false
        val b = n.bounds
        if (b.isEmpty) return false
        return b.left < s.displayWidth && b.right > 0 && b.top < s.displayHeight && b.bottom > 0
    }

    private fun collect(
        n: UiNode,
        s: ScreenSnapshot,
        out: MutableList<Entry>,
        absorbed: MutableSet<UiNode>,
    ) {
        if (visible(n, s) && n !in absorbed) {
            val own = ownText(n)?.takeIf { useful(it) }
            if (n.isActionable) {
                var label = own ?: n.hint?.takeIf { it.isNotBlank() }
                if (label == null) {
                    val parts = ArrayList<String>()
                    for (c in n.children) gather(c, s, parts, absorbed)
                    label = parts.joinToString(" ")
                }
                out.add(Entry(n, normalize(label)))
            } else if (own != null) {
                out.add(Entry(n, normalize(own)))
            }
        }
        for (c in n.children) collect(c, s, out, absorbed)
    }

    /** Collects text of non-actionable descendants (not crossing actionable ones) and marks them absorbed. */
    private fun gather(
        n: UiNode,
        s: ScreenSnapshot,
        parts: MutableList<String>,
        absorbed: MutableSet<UiNode>,
    ) {
        if (n.isActionable) return
        if (visible(n, s)) {
            ownText(n)?.let {
                parts.add(it)
                absorbed.add(n)
            }
        }
        for (c in n.children) gather(c, s, parts, absorbed)
    }

    /**
     * A hash of what the screen shows, for deciding whether it changed: app windows only (not the status bar's
     * clock or speed meter), no coordinates (a marker or sheet that moves a few px is not a new screen), digits in
     * short labels as 0 ("0:12", "1.2 KB/s", "350 m" tick on their own), and nothing inside a map, video or other
     * surface view. Equal hashes = the same screen to act on, not byte-equal model text.
     */
    fun stabilityHash(s: ScreenSnapshot): Int {
        var h = 17
        h = 31 * h + (s.packageName?.hashCode() ?: 0)
        h = 31 * h + if (s.keyboardVisible) 1 else 0
        for (root in s.appRoots) h = hashNode(root, s, h)
        return h
    }

    private fun hashNode(n: UiNode, s: ScreenSnapshot, seed: Int): Int {
        if (!visible(n, s) && n.children.isEmpty()) return seed
        var h = seed
        if (visible(n, s)) {
            val own = ownText(n) ?: n.hint
            if (own != null || n.isActionable) {
                h = 31 * h + (n.className?.substringAfterLast('.')?.hashCode() ?: 0)
                h = 31 * h + (own?.let { stableLabel(it) }?.hashCode() ?: 0)
                var flags = 0
                if (n.clickable) flags = flags or 1
                if (n.editable) flags = flags or 2
                if (n.scrollable) flags = flags or 4
                if (n.checked) flags = flags or 8
                if (!n.enabled) flags = flags or 16
                if (n.focused) flags = flags or 32
                if (n.selected) flags = flags or 64
                if (n.moreAfter) flags = flags or 128
                if (n.moreBefore) flags = flags or 256
                h = 31 * h + flags
            }
        }
        if (isSurface(n.className)) return h
        for (c in n.children) h = hashNode(c, s, h)
        return h
    }

    private val DIGIT = Regex("[0-9]")

    /** Short labels change on their own when they hold a clock, a counter or a speed; their digits do not count. */
    private fun stableLabel(raw: String): String {
        val t = normalize(raw)
        return if (t.length <= VOLATILE_LABEL) DIGIT.replace(t, "0") else t
    }

    private const val VOLATILE_LABEL = 16

    /** A view that draws continuously (a map, video or camera surface): what is inside it moves on its own. */
    fun isSurface(className: String?): Boolean {
        val c = className ?: return false
        val simple = c.substringAfterLast('.')
        return SURFACE_SUFFIXES.any { simple.endsWith(it) } || simple.contains("MapView") || c.contains(".maps.")
    }

    private val SURFACE_SUFFIXES = listOf("SurfaceView", "TextureView", "VideoView", "PlayerView")

    private fun normalize(raw: String): String = raw.replace(Regex("\\s+"), " ").trim().replace('"', '\'')

    /** Cuts to [MAX_LABEL] chars ending in "...", never splitting a surrogate pair. */
    private fun truncate(t: String): String {
        if (t.length <= MAX_LABEL) return t
        var cut = MAX_LABEL - 3
        if (t[cut - 1].isHighSurrogate()) cut--
        return t.take(cut) + "..."
    }
}
