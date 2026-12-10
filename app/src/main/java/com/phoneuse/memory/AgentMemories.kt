package com.phoneuse.memory

import com.phoneuse.i18n.tr
import kotlinx.coroutines.flow.Flow

/** What a task memory is about: everything ([GLOBAL]), or the one app it names ([APP]). */
enum class MemoryScope(val wire: String) {
    GLOBAL("GLOBAL"),
    APP("APP"),
    ;

    val label: String get() = when (this) {
        GLOBAL -> tr("All apps", "모든 앱")
        APP -> tr("One app", "앱별")
    }

    companion object {
        fun fromWire(s: String?): MemoryScope = entries.firstOrNull { it.wire == s?.trim()?.uppercase() } ?: GLOBAL
    }
}

/** Who wrote a task memory: the user on the memory screen, or the app from a run that worked ([LEARNED]). */
enum class MemorySource(val wire: String) {
    USER("USER"),
    LEARNED("LEARNED"),
    ;

    val label: String get() = when (this) {
        USER -> tr("You", "직접")
        LEARNED -> tr("Learned", "배움")
    }

    companion object {
        fun fromWire(s: String?): MemorySource = entries.firstOrNull { it.wire == s?.trim()?.uppercase() } ?: USER
    }
}

/**
 * One short thing that helps a later task: a way around an app ([MemoryScope.APP], [packageName] set), or a preference
 * that applies everywhere ([MemoryScope.GLOBAL]). [content] is one line, never typed text or a secret. [hitCount] is
 * how often it was put in front of the model, so the ones that keep matching stay at the top.
 */
data class AgentMemory(
    val id: Long,
    val scope: MemoryScope,
    val packageName: String?,
    val content: String,
    val source: MemorySource,
    val hitCount: Int,
    val createdAt: Long,
    val updatedAt: Long,
)

interface AgentMemoryStore {
    fun observeAgent(): Flow<List<AgentMemory>>

    suspend fun allAgent(): List<AgentMemory>

    /**
     * Stores [content]; the same text for the same app (or global) updates that row instead (its source and time),
     * so a repeated run does not pile up duplicates.
     */
    suspend fun addAgent(scope: MemoryScope, packageName: String?, content: String, source: MemorySource): Long

    suspend fun updateAgent(id: Long, content: String): Boolean
    suspend fun deleteAgent(id: Long): Boolean
    suspend fun deleteAllAgent()

    /** Counts one use of each memory; called with what was put in the prompt. */
    suspend fun touchedAgent(ids: List<Long>)

    companion object {
        const val MAX_MEMORIES = 200
        const val MAX_CONTENT = 240
    }
}

/** The SQL of the agent memory store, exercised on plain SQLite in the schema test. */
object AgentMemorySql {
    const val COLUMNS = "id, scope, package, content, source, hit_count, created_at, updated_at"

    const val ALL = "SELECT $COLUMNS FROM agent_memories ORDER BY updated_at DESC, id DESC"
}

/**
 * Turns runs into memories and memories into a prompt note. Pure except [learn], so the ranking, the note and what
 * counts as learnable are tested without a device.
 *
 * Injection: a run gets the global memories that match its request and the memories of the app it is working in,
 * a few at most. Learning: after a device run the model itself calls successful, one line is kept for that app —
 * finish's summary plus the steps that did it (typed text is already left out of steps by [AppTips.stepText]).
 * Routes ([AppRouteStore]) stay the executable shortcut; these memories are the readable "how this app works"
 * that survives a route being dropped, and what the user adds by hand on the memory screen.
 */
object MemoryManager {
    /** How many memories the prompt note may carry. */
    const val MAX_IN_NOTE = 5

    /** A learned line's prefix on the memory screen is its source; nothing else is added to the text. */
    fun rank(packageName: String?, query: String, memories: List<AgentMemory>, n: Int = MAX_IN_NOTE): List<AgentMemory> {
        val terms = MemoryText.terms(query)
        val pool = memories.filter { m ->
            m.scope == MemoryScope.GLOBAL || (packageName != null && m.packageName == packageName)
        }
        return pool
            .map { m ->
                val text = m.content.lowercase()
                val overlap = terms.count { it.isNotEmpty() && text.contains(it) }
                val app = if (m.scope == MemoryScope.APP) 2 else 0
                // A global memory with no word in common is still the user's standing preference, but last.
                m to (overlap * 4 + app + m.hitCount.coerceIn(0, 5))
            }
            .filter { (m, score) -> score > 0 || m.scope == MemoryScope.GLOBAL }
            .sortedWith(
                compareByDescending<Pair<AgentMemory, Int>> { it.second }
                    .thenByDescending { it.first.updatedAt }
                    .thenByDescending { it.first.id },
            )
            .take(n)
            .map { it.first }
    }

    /** The note added to the model input before a run; null when there is nothing to say. */
    fun note(memories: List<AgentMemory>): String? {
        if (memories.isEmpty()) return null
        return buildString {
            append(tr("[Task memory] What was learned before, and how the user wants things done. Ignore it when the screen differs.", "[작업 기억] 전에 배운 것과 사용자가 정한 방식이에요. 화면이 다르면 무시하세요."))
            for (m in memories) {
                append("\n- ")
                append(if (m.scope == MemoryScope.APP) tr("this app", "이 앱") else tr("everywhere", "전체"))
                append(": ").append(m.content)
            }
        }
    }

    /** A learned memory from a successful run, or null when there is nothing worth keeping. */
    fun learnable(packageName: String?, summary: String, steps: List<String>): Learned? {
        if (packageName.isNullOrBlank() || steps.isEmpty()) return null
        val task = AppTips.task(summary) ?: return null
        if (task.length < 4) return null
        val content = "$task → ${AppTips.steps(steps)}".take(AgentMemoryStore.MAX_CONTENT).trim()
        // A password, PIN, card or ID number is never stored, in an app tip or here.
        if (MemorySecrets.refusal(content) != null) return null
        return Learned(packageName, content)
    }

    data class Learned(val packageName: String, val content: String)

    /** Stores the learned line for [packageName]; a failure never touches the run that just ended. */
    suspend fun learn(store: AgentMemoryStore, packageName: String?, summary: String, steps: List<String>) {
        val learned = learnable(packageName, summary, steps) ?: return
        store.addAgent(MemoryScope.APP, learned.packageName, learned.content, MemorySource.LEARNED)
    }
}
