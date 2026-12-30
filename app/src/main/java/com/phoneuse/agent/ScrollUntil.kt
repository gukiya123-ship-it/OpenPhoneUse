package com.phoneuse.agent

import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.delay

/**
 * Scrolling a long list until the wanted item shows up, the way a person flicks through a marketplace feed.
 *
 * The model pays 2-4 seconds for every scroll it sends: one round trip per step. An item ten screens down then
 * costs half a minute and shows a stuttering list. Here the phone does the flicking itself: one screen at a time
 * with the accessibility action when 빠른 스크롤 is on (v0.0.70 — no finger, no fling, just a short pause and a local
 * read), or a quick 110-150 ms smooth swipe when it is off or the screen refuses the action. The element tree is
 * matched against the words asked for. The moment the item is there the scrolling stops and its element is returned, so
 * the model's next call can tap it. Reaching a screen that does not move (two reads in a row) means the list has
 * ended, and the items passed are reported so the model can choose from them or change the query.
 *
 * Nothing here touches Android: [match], [scan] and [run] work on an already compressed screen and on the two
 * callbacks the controller supplies, so the whole search is unit-tested without a phone.
 */
object ScrollUntil {
    /**
     * How long the list gets to finish gliding after one finger swipe before it is read again. v0.1.02 cut it from
     * 80 ms to 45 ms: the flick itself is 80-110 ms, so the list is read as soon as it would have moved, and a list
     * still gliding when read gets one more lookup before it is called stalled (see [run]).
     */
    const val SETTLE_MS = 45L

    /**
     * The pause after one accessibility-action step (v0.0.70): the view moves itself one screen at once, so only a
     * moment is given for the new rows to be laid out before the tree is read. v0.1.02: 32 ms.
     */
    const val FAST_SETTLE_MS = 32L

    /** Swipes a search may take before it gives the screen back. */
    const val DEFAULT_MAX_SWIPES = 40
    const val MAX_SWIPES = 200

    /** Two reads in a row with the same text: the list cannot move any further. */
    const val STALL_LIMIT = 2

    /** Items kept from the screens passed, for the summary a search without a hit returns. */
    const val SEEN_LIMIT = 30

    /** The words an item must have, and the labels that disqualify it (an ad, a sold-out card). */
    data class Query(
        val keywords: List<String> = emptyList(),
        val pattern: Regex? = null,
        val exclude: List<String> = emptyList(),
    ) {
        val isEmpty: Boolean get() = keywords.isEmpty() && pattern == null

        fun allowed(label: String): Boolean = exclude.none { contains(label, it) }

        fun hits(label: String): Boolean =
            keywords.any { contains(label, it) } || (pattern?.containsMatchIn(label) == true)

        companion object {
            /** The query of a tool call; an empty one is refused by the caller. */
            fun of(keywords: List<String>, regex: String?, exclude: List<String>): Query = Query(
                keywords = keywords.map { it.trim() }.filter { it.isNotEmpty() },
                pattern = regex?.takeIf { it.isNotBlank() }?.let {
                    try {
                        Regex(it, RegexOption.IGNORE_CASE)
                    } catch (e: IllegalArgumentException) {
                        throw ArgException("regex is not valid: ${e.message}")
                    }
                },
                exclude = exclude.map { it.trim() }.filter { it.isNotEmpty() },
            )
        }
    }

    /** The element a search stopped on: its screen number, label, touch point and whether it can be tapped. */
    data class Hit(val index: Int, val label: String, val x: Int, val y: Int, val actionable: Boolean)

    sealed interface End {
        data class Found(val hit: Hit) : End
        /** The screen stopped moving: the end of the list. */
        data object ListEnd : End
        /** The swipe budget ran out with the list still moving. */
        data object SwipeLimit : End
        /** The screen would not scroll at all (a page that does not take the gesture). */
        data object CannotScroll : End
    }

    data class Result(
        val end: End,
        val swipes: Int,
        /** Labels of the items passed on the way, in order and without duplicates. */
        val seen: List<String>,
        val screen: CompressedScreen,
    ) {
        val found: Hit? get() = (end as? End.Found)?.hit

        /** The one-paragraph result the model reads: where the item is, or that it is not there and what was passed. */
        fun report(): String {
            val head = when (val e = end) {
                is End.Found -> buildString {
                    append("FOUND: [").append(e.hit.index).append("] \"").append(e.hit.label.take(80)).append("\"")
                    append(" at (").append(e.hit.x).append(", ").append(e.hit.y).append(")")
                    if (!e.hit.actionable) append(" (not tappable itself; tap its card)")
                    append(" · after ").append(swipes).append(if (swipes == 1) " swipe" else " swipes")
                }
                End.ListEnd -> notFound(
                    "reached the end of the list after $swipes ${if (swipes == 1) "swipe" else "swipes"}: " +
                        "two reads in a row showed the same screen",
                )
                End.SwipeLimit -> notFound(
                    "stopped after $swipes swipes (the max_swipes limit); the list may go on below, " +
                        "or search again with other words",
                )
                End.CannotScroll -> notFound("this screen did not scroll at all")
            }
            return head
        }

        private fun notFound(why: String): String = buildString {
            append("NOT FOUND: ").append(why).append('.')
            if (seen.isNotEmpty()) {
                append("\nItems passed on the way: ").append(seen.joinToString(" · ") { it.take(40) })
            }
        }
    }

    /**
     * The first element of [screen] that matches [query], skipping excluded labels. An exact label beats one that
     * only contains the words, a tappable element beats plain text, and higher on the screen beats lower: the item
     * the model means is the card it would tap, not the caption under it.
     */
    fun match(screen: CompressedScreen, query: Query): Hit? {
        if (query.isEmpty) return null
        val candidates = ArrayList<Pair<Int, UiNode>>()
        for ((index, node) in screen.elements) {
            if (!node.visibleToUser) continue
            val label = labelOf(screen, index, node) ?: continue
            if (!query.allowed(label) || !query.hits(label)) continue
            candidates.add(index to node)
        }
        if (candidates.isEmpty()) return null
        val best = candidates.minWithOrNull(
            compareBy<Pair<Int, UiNode>>(
                { rank(screen, it.first, query) },
                { if (it.second.isActionable) 0 else 1 },
                { it.second.bounds.top },
                { it.first },
            ),
        ) ?: return null
        val (index, node) = best
        val label = labelOf(screen, index, node).orEmpty()
        val point = screen.tapPoint(index)
        return Hit(index, label, point.first, point.second, node.isActionable)
    }

    /**
     * Labels of the items a source list shows, in reading order: the text lines and card titles the model would
     * read, without excluded or repeated ones. Used for the summary of a search that found nothing.
     */
    fun scan(screen: CompressedScreen, query: Query, limit: Int = SEEN_LIMIT): List<String> {
        val out = ArrayList<String>()
        for ((index, node) in screen.elements) {
            if (out.size >= limit) break
            if (!node.visibleToUser) continue
            val label = labelOf(screen, index, node)?.trim() ?: continue
            if (label.length < 2 || query.hits(label) || !query.allowed(label)) continue
            if (out.any { it.equals(label, ignoreCase = true) }) continue
            out.add(label.take(60))
        }
        return out
    }

    /**
     * Flicks through the list until [query] matches, the list stops moving, or [maxSwipes] is used.
     *
     * [read] returns the compressed live screen, [swipe] performs one smooth swipe and reports whether it went,
     * and [pause] is the short wait for the list to settle (tests pass one that does nothing). The first screen is
     * read before any swipe: an item already on screen costs no swipe at all.
     *
     * [action] (v0.0.70) is the accessibility-action step used instead of the finger when 빠른 스크롤 is on: one
     * screen at once, then [fastPause]. It is tried first; if the screen refuses it (false) the finger swipe takes
     * over from that step on, so a view that only listens to touches still scrolls. A null [action] is the old
     * swipe-only search.
     */
    suspend fun run(
        query: Query,
        direction: String,
        maxSwipes: Int,
        read: suspend () -> CompressedScreen,
        swipe: suspend () -> Boolean,
        pause: suspend () -> Unit = { delay(SETTLE_MS) },
        action: (suspend () -> Boolean)? = null,
        fastPause: suspend () -> Unit = { delay(FAST_SETTLE_MS) },
    ): Result {
        val limit = maxSwipes.coerceIn(1, MAX_SWIPES)
        val seen = LinkedHashSet<String>()
        var screen = read()
        match(screen, query)?.let { return Result(End.Found(it), 0, emptyList(), screen) }
        seen += scan(screen, query)
        var previous = screen.text
        var stalled = 0
        var swipes = 0
        var useAction = action != null
        while (swipes < limit) {
            if (useAction) {
                if (action!!.invoke()) {
                    fastPause()
                } else {
                    useAction = false
                    if (!swipe()) return Result(End.CannotScroll, swipes, seen.toList(), screen)
                    pause()
                }
            } else {
                if (!swipe()) return Result(End.CannotScroll, swipes, seen.toList(), screen)
                pause()
            }
            swipes++
            screen = read()
            match(screen, query)?.let { return Result(End.Found(it), swipes, seen.toList(), screen) }
            if (screen.text == previous) {
                // v0.1.02: a short pause can catch a list that is still gliding. Give it one more moment and one more
                // lookup before calling it the end, so a slow list is never cut short while a fast one costs nothing.
                pause()
                screen = read()
                match(screen, query)?.let { return Result(End.Found(it), swipes, seen.toList(), screen) }
            }
            if (screen.text == previous) stalled++ else stalled = 0
            previous = screen.text
            seen += scan(screen, query)
            if (stalled >= STALL_LIMIT) return Result(End.ListEnd, swipes, seen.toList(), screen)
        }
        return Result(End.SwipeLimit, swipes, seen.toList(), screen)
    }

    /** The label an element is searched by: its full label, else its own text or description. */
    private fun labelOf(screen: CompressedScreen, index: Int, node: UiNode): String? =
        screen.fullLabels[index]?.takeIf { it.isNotBlank() }
            ?: node.text?.takeIf { it.isNotBlank() }
            ?: node.contentDescription?.takeIf { it.isNotBlank() }

    /** 0 for a label that is exactly the words asked for, 1 for one that starts with them, 2 for one that has them. */
    private fun rank(screen: CompressedScreen, index: Int, query: Query): Int {
        val node = screen.elements[index] ?: return 2
        val label = squash(labelOf(screen, index, node).orEmpty())
        val words = query.keywords.map { squash(it) }
        return when {
            words.any { it == label } -> 0
            words.any { label.startsWith(it) } -> 1
            else -> 2
        }
    }

    /** Case and spacing dropped, so "아이폰 15" matches "아이폰15" and "Iphone 15 PRO". */
    internal fun squash(text: String): String = buildString(text.length) {
        for (ch in text) if (!ch.isWhitespace()) append(ch.lowercaseChar())
    }

    private fun contains(label: String, words: String): Boolean =
        squash(label).contains(squash(words))

    /** A query of these words, or a clear complaint when it names nothing to look for. */
    internal fun queryOf(keywords: List<String>, regex: String?, exclude: List<String>): Query {
        val query = Query.of(keywords, regex, exclude)
        if (query.isEmpty) throw ArgException("give keywords or regex: the item to scroll to")
        return query
    }
}
