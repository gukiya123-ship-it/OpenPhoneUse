package com.phoneuse.memory

import kotlin.math.exp
import kotlin.math.min

/**
 * Splitting Korean/English text into match terms, shared by memory ranking and the FTS queries.
 *
 * Korean particles and verb endings are dropped from the end of a word ("엄마가" -> "엄마"), app names are
 * matched through their usual short forms ("배민" -> "배달의민족"), and [bigrams] gives a character-level view
 * so a word glued to its neighbour ("엄마생신") still matches the two words written apart.
 */
object MemoryText {
    /** Particles and endings dropped from the end of a word, longest first, so "엄마가" matches "엄마". */
    private val SUFFIXES = listOf(
        // Sentence endings the model or the user writes after a fact.
        "했습니다", "합니다", "했어요", "해주세요", "해주었", "해달라", "한다고", "한다는", "했는데", "하지만",
        "하려고", "하므로", "해서는", "해줘요", "해줘", "했어", "하자", "한다", "하는", "하면", "해서", "하고", "한",
        // Particles.
        "에서는", "으로는", "에게서", "이라는", "라고는", "이랑은", "한테는", "이지만", "에서는", "으로서",
        "이랑", "한테", "에게", "께서", "에서", "으로", "까지", "부터", "처럼", "보다", "마다", "밖에", "조차",
        "이나", "이는", "라도", "라고", "라는", "이며", "이든", "든지", "인지", "면서", "니까", "은", "는", "이",
        "가", "을", "를", "에", "의", "와", "과", "도", "로", "랑", "만", "께", "요", "죠", "나", "든",
    )

    /** Words that say nothing about what to look up. */
    private val STOP = setOf(
        "뭐", "뭐가", "뭘", "좀", "그", "저", "나", "내", "제", "어떻게", "무엇", "어디", "언제", "누가", "왜", "있어", "없어",
        "해줘", "알려줘", "어때", "그리고", "근데", "the", "a", "an", "and", "or", "to", "of", "is", "in",
    )

    /**
     * Short forms people use for apps, mapped to the name the app list and the tips use. Matching either side
     * counts, so "배민에서 주문한 거" finds a memory about "배달의민족".
     */
    private val APP_ALIASES: Map<String, String> = mapOf(
        "배민" to "배달의민족", "배달의민족" to "배달의민족",
        "카톡" to "카카오톡", "카카오톡" to "카카오톡", "카톡톡" to "카카오톡",
        "인스타" to "인스타그램", "인스타그램" to "인스타그램", "인별" to "인스타그램",
        "유튜브" to "유튜브", "유툽" to "유튜브",
        "당근" to "당근마켓", "당근마켓" to "당근마켓",
        "네이버지도" to "네이버지도", "네지" to "네이버지도",
        "쿠팡" to "쿠팡",
        "토스" to "토스", "토스증권" to "토스증권",
        "무신사" to "무신사",
        "넷플" to "넷플릭스", "넷플릭스" to "넷플릭스",
        "에브리타임" to "에브리타임", "에타" to "에브리타임",
        "캐시워크" to "캐시워크",
    )

    /** Distinct lowercase stems of [text], in order; one-letter words (except digits) are dropped. */
    private val separator = Regex("[^\\p{L}\\p{N}]+")
    private val aliases = APP_ALIASES.keys.groupBy { APP_ALIASES.getValue(it) }

    fun terms(text: String): List<String> {
        val out = LinkedHashSet<String>()
        for (raw in text.lowercase().split(separator)) {
            if (raw.isEmpty() || raw in STOP) continue
            val stem = stem(raw)
            if (stem in STOP) continue
            if (stem.length < 2 && !stem.all { it.isDigit() }) continue
            out += stem
        }
        return out.toList()
    }

    /** The app name [word] is a short form of, or [word] itself when it is not one (lower-case). */
    fun canonicalApp(word: String): String? {
        val w = word.lowercase().trim()
        if (w.length < 2) return null
        return APP_ALIASES[w] ?: APP_ALIASES.entries.firstOrNull { it.value == w }?.value
    }

    /** The aliases of a canonical app name, so a memory naming any of them matches. */
    fun appNames(word: String): List<String> {
        val canonical = canonicalApp(word) ?: return listOf(word.lowercase().trim())
        return aliases.getValue(canonical)
    }

    private fun stem(word: String): String {
        for (s in SUFFIXES) {
            if (word.length >= s.length + 2 && word.endsWith(s)) return word.dropLast(s.length)
        }
        return word
    }

    /** Two-character pieces of [text] over its letters and digits, without spaces or punctuation. */
    fun bigrams(text: String): Set<String> {
        val chars = text.lowercase().filter { it.isLetterOrDigit() }
        if (chars.length < 2) return emptySet()
        return (0 until chars.length - 1).mapTo(LinkedHashSet()) { chars.substring(it, it + 2) }
    }

    /** How much two strings share, 0..1, by their character bigrams (Dice). Empty when there is nothing to compare. */
    fun similarity(a: String, b: String): Double = similarity(bigrams(a), bigrams(b))

    internal fun similarity(x: Set<String>, y: Set<String>): Double {
        if (x.isEmpty() || y.isEmpty()) return 0.0
        val common = x.count { it in y }
        return 2.0 * common / (x.size + y.size)
    }

    /**
     * An FTS4 MATCH expression: each term as a prefix query, OR-ed. Terms hold only letters and digits and are
     * lowercase, so no quote, bracket or operator (OR, NEAR, NOT) of the user's reaches the parser. Null when
     * there is nothing to look for.
     */
    const val MAX_TERMS = 12

    fun ftsQuery(text: String, maxTerms: Int = MAX_TERMS): String? =
        terms(text).let { words ->
            // Keep original terms first. Fill spare slots with alternate spellings before SQL limits results.
            (words + words.flatMap(::appNames)).distinct().take(maxTerms)
        }.takeIf { it.isNotEmpty() }?.joinToString(" OR ") { "$it*" }
}

/**
 * Whether a new memory is about the same subject as a stored one, so the newer text replaces the older instead of
 * piling up. Same kind and either the same app/package, or most of the words the same (Dice over word terms and
 * character bigrams). Deliberately conservative: two different facts about one person (a birthday and a gift idea)
 * share few words and stay apart.
 */
object MemorySimilarity {
    /** Dice of the word terms (0..1). */
    fun wordOverlap(a: String, b: String): Double {
        val x = MemoryText.terms(a).toSet()
        val y = MemoryText.terms(b).toSet()
        if (x.isEmpty() || y.isEmpty()) return 0.0
        return 2.0 * x.count { it in y } / (x.size + y.size)
    }

    /** How alike two texts are: the better of their word overlap and their character-bigram similarity. */
    fun alike(a: String, b: String): Double = maxOf(wordOverlap(a, b), MemoryText.similarity(a, b))

    /**
     * Whether [incoming] should replace (update) [stored]. [samePackage] when both name the same app; that alone is
     * not enough (an app has many tasks), so a package match needs [PACKAGE_OVERLAP] of the words.
     */
    fun sameSubject(incoming: NewMemory, stored: Memory): Boolean {
        if (stored.pinned) return false
        if (incoming.kind != stored.kind) return false
        val alike = alike(incoming.text, stored.text)
        val samePackage = incoming.packageName != null && incoming.packageName == stored.packageName
        return when {
            incoming.kind == MemoryKind.TASK -> samePackage && alike >= PACKAGE_OVERLAP
            samePackage -> alike >= PACKAGE_OVERLAP
            else -> alike >= SUBJECT
        }
    }

    /** Same subject for most of the words. */
    const val SUBJECT = 0.62

    /** Same app: a lower bar is enough, since the app already narrows the subject. */
    const val PACKAGE_OVERLAP = 0.42
}

/**
 * Picks the memories to put into the prompt for one message: only usable ones (SURE, and LEARNED for reference)
 * whose text matches some of the message's terms - most terms first - within a character budget so the prompt
 * stays small however many memories there are. Nothing unrelated is sent, and a GUESS (which may come from text
 * the agent read rather than from the user) stays out until the user confirms it.
 *
 * Within a step of relevance, a memory ranks higher the more recently it was saved or used, the more often it has
 * been used ([Memory.hits]), the more important it is, and when the user pinned it: long-term shaping, so what
 * keeps proving right surfaces and what was never used fades (see [boost], a time decay).
 */
object MemoryRanker {
    /** [score] is the number of matched terms; [total] orders memories (relevance first, then [boost]). */
    data class Scored(val memory: Memory, val score: Int, val total: Double = score * 10.0)

    /**
     * How many independent matches [memory] has for [terms]: a term found in the text or a stem of it, an app
     * short form for a name in it, and one point for a word that is only a near spelling (bigram similarity over
     * [FUZZY]). A matched term counts once whatever ways it matches.
     */
    fun score(memory: Memory, terms: List<String>): Int {
        if (terms.isEmpty()) return 0
        val hay = memory.text.lowercase()
        val hayTerms = MemoryText.terms(memory.text)
        val packageName = memory.packageName?.lowercase()
        val tags = safeTags(memory).map { it.lowercase() }
        val tokens by lazy(LazyThreadSafetyMode.NONE) { (hayTerms + hay).map(MemoryText::bigrams) }
        var score = 0
        for (t in terms) {
            val names = MemoryText.appNames(t)
            val direct = t in hay || hayTerms.any { it == t } || (packageName != null && t in packageName) ||
                names.any { it in hay || it in tags }
            when {
                direct -> score += 2
                else -> {
                    // Glued or slightly different spelling: one word, not two ("엄마생신" for "엄마 생신").
                    val query = MemoryText.bigrams(t)
                    val near = tokens.any { MemoryText.similarity(query, it) >= FUZZY }
                    if (near) score += 1
                }
            }
        }
        return score
    }

    /** Near-spelling threshold for a single extra point; high enough that unrelated words never match. */
    const val FUZZY = 0.68

    /** Days after which a memory's recency has faded to about a third of its weight. */
    private const val DECAY_DAYS = 30.0
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /**
     * The reinforcement part of a score (0..9, always less than one matched term's 10, so relevance stays the
     * first key): recency with a 30-day fade, use count, importance, a pin, and the kind.
     */
    fun boost(memory: Memory, now: Long = System.currentTimeMillis()): Double {
        val days = ((now - memory.freshAt).coerceAtLeast(0L)).toDouble() / DAY_MS
        val recency = 3.0 * exp(-days / DECAY_DAYS)
        val use = min(memory.hits, 10) * 0.15
        val importance = memory.importance.coerceIn(0, 100) / 100.0 * 1.5
        val pin = if (memory.pinned) 4.0 else 0.0
        val kind = when (memory.kind) {
            MemoryKind.TASK -> 0.2
            MemoryKind.APP_TIP -> 0.1
            else -> 0.0
        }
        val confidence = if (memory.confidence == Confidence.LEARNED) -0.5 else 0.0
        return (recency + use + importance + pin + kind + confidence).coerceIn(-1.0, 9.0)
    }

    fun rank(query: String, memories: List<Memory>, now: Long = System.currentTimeMillis()): List<Scored> {
        val terms = MemoryText.terms(query)
        return memories.map { m ->
            val s = score(m, terms)
            Scored(m, s, s * 10.0 + if (s > 0) boost(m, now) else 0.0)
        }.sortedWith(
            compareByDescending<Scored> { it.total }
                .thenByDescending { it.memory.freshAt }
                .thenByDescending { it.memory.id },
        )
    }

    /**
     * At most [n] matching usable memories whose [block] is at most [budgetChars] long. A line that does not fit
     * is skipped.
     */
    fun top(
        userText: String,
        memories: List<Memory>,
        n: Int = 12,
        budgetChars: Int = 2000,
        now: Long = System.currentTimeMillis(),
    ): List<Scored> {
        val out = ArrayList<Scored>()
        var used = 0
        for (s in rank(userText, memories.filter { it.confidence.usable }, now)) {
            if (out.size >= n || s.score <= 0) break
            val cost = line(s.memory).length + if (out.isEmpty()) 0 else 1
            if (used + cost > budgetChars) continue
            out += s
            used += cost
        }
        return out
    }

    private fun safeTags(memory: Memory): List<String> {
        val raw = memory.tags ?: return emptyList()
        return if (MemorySecrets.refusal(raw) == null) memory.tagList() else emptyList()
    }

    /** One prompt line: id (for forget), kind, text, optional date/due, tags and a confidence marker. */
    fun line(m: Memory): String = buildString {
        append("- [").append(m.id).append("] (").append(m.kind.label).append(") ").append(m.text)
        m.date?.takeIf { it.isNotBlank() }?.let { append(" · 날짜 ").append(it) }
        m.due?.takeIf { it.isNotBlank() }?.let { append(" · 기한 ").append(it) }
        safeTags(m).takeIf { it.isNotEmpty() }?.let { append(" · ").append(it.joinToString(",") { t -> "#$t" }) }
        when (m.confidence) {
            Confidence.GUESS -> append(" (확실하지 않음)")
            Confidence.LEARNED -> append(" (실행 중 학습 · 참고용)")
            Confidence.SURE -> Unit
        }
        if (m.pinned) append(" ★")
    }

    fun block(selected: List<Scored>): String = selected.joinToString("\n") { line(it.memory) }

    /** A compact block for memories tied to one app or situation (see [MemoryStore.related]); null when empty. */
    fun compact(memories: List<Memory>, header: String, budgetChars: Int = 600): String? {
        if (memories.isEmpty()) return null
        val out = StringBuilder(header)
        for (m in memories) {
            val line = "\n- " + m.text.take(160) + safeTags(m).takeIf { it.isNotEmpty() }?.let { " · " + it.joinToString(",") { t -> "#$t" } }.orEmpty()
            if (out.length + line.length > budgetChars) break
            out.append(line)
        }
        return out.toString()
    }
}
