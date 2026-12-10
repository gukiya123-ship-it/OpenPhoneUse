package com.phoneuse.memory

import com.phoneuse.i18n.tr
import kotlinx.coroutines.flow.Flow

/** What a memory is about; [wire] is the name the model uses, [label] the memory screen's tab. */
enum class MemoryKind(val wire: String, private val en: String, private val ko: String) {
    ME("me", "Me", "나"),
    PERSON("person", "Person", "사람"),
    PLACE("place", "Place", "장소"),
    HABIT("habit", "Habit", "습관"),
    TODO("todo", "To-do", "할 일"),
    APP_TIP("app_tip", "App tip", "앱 요령"),

    /** What a finished task was about and how it ended (see [PostRunReflector]); the next similar task uses it. */
    TASK("task", "Task", "작업"),
    ;

    val label: String get() = tr(en, ko)

    companion object {
        fun fromWire(s: String?): MemoryKind? = entries.firstOrNull { it.wire == s?.trim()?.lowercase() }
    }
}

/**
 * How much a memory can be trusted. GUESS shows as "맞나요?" on the memory screen and is never put into a prompt
 * or returned by recall until the user confirms it. LEARNED is what the agent itself inferred while working (a
 * screen it read, a route that worked): the user did not confirm it, but it is a fact about how this phone works
 * rather than an instruction, so it is used - clearly marked as learned and for reference only.
 */
enum class Confidence(val wire: String) {
    SURE("sure"),
    LEARNED("learned"),
    GUESS("guess"),
    ;

    /** Whether a prompt or recall may use it (everything the user confirmed, and what the agent learned). */
    val usable: Boolean get() = this != GUESS

    companion object {
        fun fromWire(s: String?): Confidence? = entries.firstOrNull { it.wire == s?.trim()?.lowercase() }
    }
}

/**
 * One thing the app remembers about the user. [conversationId]/[origin] (that conversation's title) say where
 * it came from; both null means the user added it on the memory screen. [date] is an optional date the fact is
 * about (e.g. a birthday, "11월 20일"); [due] an optional due date of a TODO. Both are free text from the model.
 *
 * Reinforcement and long-term shaping: [hits] counts how often the memory was put in front of the model or
 * returned by recall and [usedAt] is when that last happened; [importance] (0-100) is how much it matters, set by
 * the user's pin or the agent's own judgment; [pinned] memories the user wants kept; [tags] are lower-case words
 * that tie related memories together and [packageName] is the app a tip or task is about.
 */
data class Memory(
    val id: Long,
    val text: String,
    val kind: MemoryKind,
    val confidence: Confidence,
    val createdAt: Long,
    val updatedAt: Long,
    val conversationId: Long? = null,
    val origin: String? = null,
    val date: String? = null,
    val due: String? = null,
    val hits: Int = 0,
    val usedAt: Long? = null,
    val importance: Int = 0,
    val pinned: Boolean = false,
    val tags: String? = null,
    val packageName: String? = null,
) {
    /** The moment it was last reinforced: used, or saved/edited. Recency decay counts from here. */
    val freshAt: Long get() = maxOf(updatedAt, usedAt ?: 0L)

    /** Lower-case tag words. */
    fun tagList(): List<String> = tags?.split(' ')?.filter { it.isNotBlank() } ?: emptyList()
}

data class NewMemory(
    val text: String,
    val kind: MemoryKind,
    val confidence: Confidence = Confidence.SURE,
    val conversationId: Long? = null,
    val origin: String? = null,
    val date: String? = null,
    val due: String? = null,
    val importance: Int = 0,
    val tags: String? = null,
    val packageName: String? = null,
)

/** What [MemoryStore.add] did: [created] false means it was stored as [id] (same text, or merged into it). */
data class AddResult(val id: Long, val created: Boolean)

/** Stored user memories. [observe] is newest-updated first and re-emits after every write. */
interface MemoryStore {
    fun observe(): Flow<List<Memory>>

    /**
     * Stores [memory]. The same text (ignoring spacing and case) as a stored memory does not add a row: that
     * one keeps its kind (the user may have chosen it), gets missing dates filled and its recency bumped, and a
     * stronger confidence upgrades a weaker one; the result then has created = false. A memory about the same
     * subject as a stored one (same kind, most of the same words - see [MemorySimilarity]) is merged into it: the
     * newer text replaces the older one, so a fact that changed is updated instead of piling up.
     */
    suspend fun add(memory: NewMemory): AddResult
    suspend fun get(id: Long): Memory?

    /**
     * The user edited a memory: new text and kind, and it counts as confirmed (SURE). When the new text equals
     * another stored memory's, the two merge: this one is removed and the other kept. False if [id] is gone.
     */
    suspend fun update(id: Long, text: String, kind: MemoryKind): Boolean
    /** A GUESS the user said is right becomes SURE. */
    suspend fun confirm(id: Long): Boolean
    suspend fun delete(id: Long): Boolean
    suspend fun deleteAll()

    /**
     * At most [limit] memories that match [query], best first: full-text matches plus, for Korean words inside
     * compounds, substring matches, ranked before the limit is applied. A blank query lists the most recent.
     */
    suspend fun candidates(query: String, limit: Int = CANDIDATES): List<Memory>

    /** The best [limit] matches for [query]; a blank query lists the most recent memories. */
    suspend fun search(query: String, limit: Int = 10): List<Memory> {
        if (MemoryText.terms(query).isEmpty()) return observeOnce().take(limit)
        return MemoryRanker.rank(query, candidates(query)).filter { it.score > 0 }.take(limit).map { it.memory }
    }

    /** Puts back a memory that was forgotten or deleted (same text, kind, confidence, dates and origin). */
    suspend fun restore(memory: Memory): AddResult =
        add(
            NewMemory(
                memory.text, memory.kind, memory.confidence, memory.conversationId, memory.origin, memory.date,
                memory.due, memory.importance, memory.tags, memory.packageName,
            ),
        )

    /** All memories, newest first, read once. */
    suspend fun observeOnce(): List<Memory>

    /**
     * Marks [ids] as used now (the memories were put in the prompt or returned by recall): their [Memory.hits]
     * grows and [Memory.usedAt] moves, so a memory that keeps proving useful ranks higher and decays slower.
     */
    suspend fun touch(ids: List<Long>) {
        // Stores that persist the counters override this; the default keeps small stores unchanged.
    }

    /** The user's pin: a pinned memory is kept and ranks first among equally relevant ones. */
    suspend fun setPinned(id: Long, pinned: Boolean): Boolean = false

    /** The [limit] memories linked to [memory] by a shared tag or app package, best first (not itself). */
    suspend fun related(memory: Memory, limit: Int = 3): List<Memory> {
        val tags = memory.tagList().toSet()
        if (tags.isEmpty() && memory.packageName == null) return emptyList()
        return observeOnce()
            .filter { it.id != memory.id && it.confidence.usable }
            .filter { m -> m.packageName != null && m.packageName == memory.packageName || m.tagList().any { it in tags } }
            .sortedByDescending { it.freshAt }
            .take(limit)
    }

    companion object {
        const val CANDIDATES = 200

        /** Longest memory text kept; the model writes one short fact per memory. */
        const val MAX_TEXT = 300

        /** Most tags one memory carries. */
        const val MAX_TAGS = 6

        fun clean(text: String): String = text.replace(Regex("\\s+"), " ").trim().take(MAX_TEXT)

        fun sameText(a: String, b: String): Boolean = clean(a).equals(clean(b), ignoreCase = true)

        /** Tags as stored: lower case, no duplicates, at most [MAX_TAGS], space separated. */
        fun cleanTags(tags: String?): String? =
            tags?.split(',', ' ', '#')?.map { it.trim().lowercase() }?.filter { it.length >= 2 }
                ?.distinct()?.take(MAX_TAGS)?.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }
}
