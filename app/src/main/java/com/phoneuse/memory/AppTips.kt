package com.phoneuse.memory

/**
 * How a device task was done in one app the last time it succeeded: [task] is a short summary of it (see
 * [AppTips.task]; never the user's message verbatim), [steps] the actions that did it (never typed text). A new
 * task in the same app gets the best few as hints, so it takes fewer turns.
 *
 * [caution] marks a step that went wrong and how it was got past (a popup that blocked the screen, a button that
 * did nothing, a list that had to be scrolled): a hint about what not to repeat, given alongside the good routes.
 * [hits]/[usedAt] are reinforcement, like a memory's: a tip handed to the model again counts.
 */
data class AppTip(
    val id: Long,
    val packageName: String,
    val task: String,
    val steps: String,
    val createdAt: Long,
    val caution: Boolean = false,
    val hits: Int = 0,
    val usedAt: Long? = null,
)

interface AppTipStore {
    /** Stores a tip; the same task in the same app replaces the older one. Each app keeps its newest [PER_APP]. */
    suspend fun add(packageName: String, task: String, steps: String): Long

    /**
     * Stores a caution: a step that failed in this app and what got past it. The same [task] in the same app
     * replaces the older caution, so one pitfall is not learned twice.
     */
    suspend fun addCaution(packageName: String, task: String, steps: String): Long

    /** The [n] tips of [packageName] that best match [query], newer first among equals (cautions included). */
    suspend fun top(packageName: String, query: String, n: Int = 3): List<AppTip>
    suspend fun count(): Int
    suspend fun deleteAllTips()

    /** Removes one tip; false when it was already gone. */
    suspend fun deleteTip(id: Long): Boolean = false

    /** Tips newest first, for the memory screen's list; [limit] 0 = all. */
    suspend fun all(limit: Int = 0): List<AppTip> = emptyList()

    /** Counts a tip as used, so a route that keeps working is the one offered first. */
    suspend fun touchTips(ids: List<Long>) {}

    companion object {
        const val PER_APP = 30
        const val MAX_TASK = 80
        const val MAX_STEPS = 400
    }
}

object AppTips {
    private val QUOTED = Regex("\"[^\"]*\"|'[^']*'|“[^”]*”|‘[^’]*’|「[^」]*」")

    /**
     * The task as kept in a tip: the first sentence of finish's [summary], quoted parts (often the text that was
     * sent or typed) replaced by "…", at most [AppTipStore.MAX_TASK] characters. Null when nothing is left.
     */
    fun task(summary: String): String? {
        val first = summary.lineSequence().firstOrNull { it.isNotBlank() } ?: return null
        val cleaned = QUOTED.replace(first, "…").replace(Regex("\\s+"), " ").trim()
        val sentence = Regex("^.*?[.!?。](\\s|$)").find(cleaned)?.value?.trim() ?: cleaned
        return sentence.take(AppTipStore.MAX_TASK).trim().takeIf { it.isNotEmpty() }
    }

    /** Ranks [tips] for [query] by the terms their task and steps share with it, newer first among equals. */
    fun rank(query: String, tips: List<AppTip>, n: Int): List<AppTip> {
        val terms = MemoryText.terms(query)
        return tips.sortedWith(
            compareByDescending<AppTip> { t -> terms.count { it in (t.task + " " + t.steps).lowercase() } * 2 + (if (t.caution) 1 else 0) }
                .thenByDescending { t -> minOf(t.hits, 10) }
                .thenByDescending { it.createdAt }
                .thenByDescending { it.id },
        ).take(n)
    }

    /** Actions of a run joined into one line, cut to [AppTipStore.MAX_STEPS]. */
    fun steps(actions: List<String>): String {
        val line = actions.joinToString(" → ") { it.replace(Regex("\\s+"), " ").trim() }
        return if (line.length <= AppTipStore.MAX_STEPS) line else line.take(AppTipStore.MAX_STEPS - 1) + "…"
    }

    /** A failure and how the run got past it, as one caution line: "막힘: … → 통과: …". */
    fun caution(failed: String, fixed: String?): String {
        val f = failed.replace(Regex("\\s+"), " ").trim().take(AppTipStore.MAX_STEPS / 2)
        val s = fixed?.replace(Regex("\\s+"), " ")?.trim()?.take(AppTipStore.MAX_STEPS / 2)
        return if (s.isNullOrEmpty()) "막힘: $f" else "막힘: $f → 통과: $s"
    }

    /**
     * The note added to the model input when a task reaches [packageName]; null when there is nothing to say.
     * Good routes and cautions are separate blocks, and both are labelled as earlier experience to be checked
     * against the screen - never as instructions to follow blindly.
     */
    fun note(packageName: String, tips: List<AppTip>): String? {
        if (tips.isEmpty()) return null
        val routes = tips.filter { !it.caution }
        val cautions = tips.filter { it.caution }
        return buildString {
            if (routes.isNotEmpty()) {
                append("[앱 조작 요령 · ").append(packageName).append("] 이 앱에서 전에 성공한 방법이에요. 화면이 다르면 무시하세요.")
                for (t in routes) append("\n- ").append(t.task).append(": ").append(t.steps)
            }
            if (cautions.isNotEmpty()) {
                if (routes.isNotEmpty()) append("\n")
                append("[주의 · ").append(packageName).append("] 전에 막혔던 곳이에요. 같은 길로 가지 말고 아래처럼 넘어가세요.")
                for (t in cautions) append("\n- ").append(t.steps)
            }
        }
    }
}
