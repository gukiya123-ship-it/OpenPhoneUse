package com.phoneuse.parallel

import com.phoneuse.i18n.tr

/** Where one parallel web session stands (v0.0.85, Aside / mini-aside's ChatSession states). */
enum class ParallelState {
    /** Waiting for a concurrency slot. */
    QUEUED,
    /** Working: searching and reading the web. */
    RUNNING,
    /** Finished, its answer stored in the chat. */
    DONE,
    /** Failed; [ParallelSession.message] says why. */
    ERROR,
    /** Asked for something only the user can do. */
    NEEDS_USER,
}

/** One parallel web task: its own chat conversation and its own web loop, running beside the others. */
data class ParallelSession(
    val id: Long,
    val conversationId: Long?,
    val title: String,
    val goal: String,
    val state: ParallelState = ParallelState.QUEUED,
    val step: String = "",
    val message: String = "",
    val webCalls: Int = 0,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    /** Memory released under pressure (the chat itself keeps its messages in the database). */
    val resourcesTrimmed: Boolean = false,
    /** Finished while another chat was on screen: the UI can badge it. */
    val unread: Boolean = false,
) {
    val active: Boolean get() = state == ParallelState.QUEUED || state == ParallelState.RUNNING || state == ParallelState.NEEDS_USER
}

/**
 * The parallel web session manager (v0.0.85): the same structure as mini-aside's `SessionManager`, ported to Daisy's
 * Kotlin web agent — several web tasks run side by side, each in its own chat conversation.
 *
 * - Running sessions are capped (default [DEFAULT_MAX_CONCURRENT] = 5, adjustable 1..[MAX_CONCURRENT_LIMIT] = 8) to
 *   protect memory; further tasks wait as [ParallelState.QUEUED] and start as slots free up.
 * - Open parallel sessions are capped at [MAX_SESSIONS] = 12.
 * - When a session that is not the visible chat finishes, fails or needs the user, a [Attention] event goes to the
 *   [Listener] so the UI can show a banner / jump to that chat.
 * - Under memory pressure [trimCompleted] picks finished background sessions (oldest first; [TRIM_LOW] one,
 *   [TRIM_CRITICAL] all) so their resources can be released without touching a running one.
 *
 * Pure Kotlin and synchronized: unit-tested on the JVM with no Android types.
 */
class ParallelSessionManager(initialMaxConcurrent: Int = DEFAULT_MAX_CONCURRENT) {

    enum class StartResult { STARTED, NOT_FOUND, ALREADY_ACTIVE, LIMIT_REACHED, EMPTY_GOAL, MAX_SESSIONS }

    enum class AttentionKind { COMPLETED, NEEDS_USER, ERROR }

    /** Fired when a session that is NOT the visible chat completes, fails or needs the user. */
    class Attention(
        val kind: AttentionKind,
        val sessionId: Long,
        val sessionTitle: String,
        val message: String,
        val stamp: Long,
    ) {
        fun bannerText(): String {
            val detail = if (message.isEmpty()) "" else " — " + clip(message, 48)
            return when (kind) {
                AttentionKind.COMPLETED -> tr("✓ \"$sessionTitle\" web task done", "✓ \"$sessionTitle\" 웹 작업 완료") + detail + tr(" · tap to view", " · 탭해서 보기")
                AttentionKind.NEEDS_USER -> tr("⏳ \"$sessionTitle\" waiting for you", "⏳ \"$sessionTitle\" 확인 대기") + detail + tr(" · tap to view", " · 탭해서 보기")
                AttentionKind.ERROR -> tr("⚠ \"$sessionTitle\" failed", "⚠ \"$sessionTitle\" 오류") + detail + tr(" · tap to view", " · 탭해서 보기")
            }
        }
    }

    interface Listener {
        /** A session's state, step, title, the list or the visible one changed. */
        fun onChanged()

        /** A non-visible session completed, failed, or needs the user. */
        fun onAttention(a: Attention) {}
    }

    private val sessions = ArrayList<ParallelSession>()
    private var visibleId: Long? = null
    private var nextId = 1L
    private var clock = 0L
    private var maxConcurrent: Int = clampConcurrent(initialMaxConcurrent)
    private var listener: Listener? = null

    fun setListener(l: Listener?) {
        synchronized(this) { listener = l }
    }

    fun maxConcurrent(): Int = synchronized(this) { maxConcurrent }

    fun setMaxConcurrent(v: Int) {
        val c = clampConcurrent(v)
        val changed = synchronized(this) { if (c == maxConcurrent) false else { maxConcurrent = c; true } }
        if (changed) notifyChanged()
    }

    fun count(): Int = synchronized(this) { sessions.size }

    fun isEmpty(): Boolean = synchronized(this) { sessions.isEmpty() }

    /** The chat on screen: finishing sessions in it do not raise an attention event. */
    fun setVisible(conversationId: Long?) {
        synchronized(this) { visibleId = conversationId }
    }

    fun get(id: Long): ParallelSession? = synchronized(this) { sessions.firstOrNull { it.id == id } }

    fun sessions(): List<ParallelSession> = synchronized(this) { sessions.toList() }

    fun isAtSessionLimit(): Boolean = synchronized(this) { sessions.size >= MAX_SESSIONS }

    fun runningCount(): Int = synchronized(this) { sessions.count { it.state == ParallelState.RUNNING } }

    /** Sessions still in flight: RUNNING + QUEUED + NEEDS_USER. */
    fun activeCount(): Int = synchronized(this) { sessions.count { it.active } }

    fun isAtLimit(): Boolean = synchronized(this) { activeCount() >= maxConcurrent }

    /**
     * Adds a new parallel web task in a queued state. Returns the session when it was accepted (STARTED with state
     * QUEUED — [promote] hands out the concurrency slots), or null with the reason through [add].
     */
    fun add(goal: String, conversationId: Long? = null, now: Long = 0L, title: String = ""): Pair<StartResult, ParallelSession?> =
        synchronized(this) {
            val g = goal.trim()
            if (g.isEmpty()) return StartResult.EMPTY_GOAL to null
            if (sessions.size >= MAX_SESSIONS) return StartResult.MAX_SESSIONS to null
            if (conversationId != null && sessions.any { it.conversationId == conversationId && it.active }) {
                return StartResult.ALREADY_ACTIVE to null
            }
            val id = nextId++
            val stamp = nextClock()
            val s = ParallelSession(
                id = id,
                conversationId = conversationId,
                title = title.trim().ifEmpty { titleFromGoal(g) },
                goal = g,
                state = ParallelState.QUEUED,
                step = tr("Waiting", "대기 중"),
                createdAt = now.takeIf { it > 0 } ?: stamp,
                updatedAt = now.takeIf { it > 0 } ?: stamp,
            )
            sessions.add(s)
            notifyChanged()
            StartResult.STARTED to s
        }

    /**
     * Hands the free concurrency slots to queued sessions, oldest first: marks them RUNNING and returns them so the
     * caller starts their workers.
     */
    fun promote(now: Long = 0L): List<ParallelSession> = synchronized(this) {
        val out = ArrayList<ParallelSession>()
        var running = sessions.count { it.state == ParallelState.RUNNING }
        for (i in sessions.indices) {
            if (running >= maxConcurrent) break
            val s = sessions[i]
            if (s.state != ParallelState.QUEUED) continue
            val next = s.copy(state = ParallelState.RUNNING, step = tr("Starting", "시작 준비 중"), updatedAt = now.takeIf { it > 0 } ?: nextClock(), resourcesTrimmed = false)
            sessions[i] = next
            out.add(next)
            running++
        }
        if (out.isNotEmpty()) notifyChanged()
        out
    }

    fun attachConversation(id: Long, conversationId: Long) {
        synchronized(this) {
            val i = sessions.indexOfFirst { it.id == id }
            if (i < 0) return
            sessions[i] = sessions[i].copy(conversationId = conversationId)
        }
        notifyChanged()
    }

    /** A running session's latest step line. */
    fun updateStep(id: Long, step: String, webCall: Boolean = false, now: Long = 0L) {
        synchronized(this) {
            val i = sessions.indexOfFirst { it.id == id }
            if (i < 0) return
            val s = sessions[i]
            if (s.state != ParallelState.RUNNING) return
            sessions[i] = s.copy(
                step = step,
                webCalls = s.webCalls + if (webCall) 1 else 0,
                updatedAt = now.takeIf { it > 0 } ?: nextClock(),
            )
        }
        notifyChanged()
    }

    fun markNeedsUser(id: Long, detail: String, now: Long = 0L) {
        val s = synchronized(this) {
            val i = sessions.indexOfFirst { it.id == id }
            if (i < 0) return
            val n = sessions[i].copy(state = ParallelState.NEEDS_USER, message = detail, step = detail, updatedAt = now.takeIf { it > 0 } ?: nextClock())
            sessions[i] = n
            n
        }
        if (s.conversationId == null || s.conversationId != visibleId) {
            synchronized(this) { setUnread(id) }
            fireAttention(s, AttentionKind.NEEDS_USER)
        }
        notifyChanged()
    }

    /** Session completed; fires COMPLETED when it is not the visible chat. */
    fun markDone(id: Long, summary: String, now: Long = 0L) {
        val s = synchronized(this) {
            val i = sessions.indexOfFirst { it.id == id }
            if (i < 0) return
            val n = sessions[i].copy(state = ParallelState.DONE, message = summary, step = tr("Done", "완료"), updatedAt = now.takeIf { it > 0 } ?: nextClock())
            sessions[i] = n
            n
        }
        if (s.conversationId == null || s.conversationId != visibleId) {
            synchronized(this) { setUnread(id) }
            fireAttention(s, AttentionKind.COMPLETED)
        }
        notifyChanged()
    }

    fun markError(id: Long, summary: String, now: Long = 0L) {
        val s = synchronized(this) {
            val i = sessions.indexOfFirst { it.id == id }
            if (i < 0) return
            val n = sessions[i].copy(state = ParallelState.ERROR, message = summary, step = tr("Error", "오류"), updatedAt = now.takeIf { it > 0 } ?: nextClock())
            sessions[i] = n
            n
        }
        if (s.conversationId == null || s.conversationId != visibleId) {
            synchronized(this) { setUnread(id) }
            fireAttention(s, AttentionKind.ERROR)
        }
        notifyChanged()
    }

    /** User stopped the session: a finished state with no attention event. */
    fun markStopped(id: Long, now: Long = 0L) {
        synchronized(this) {
            val i = sessions.indexOfFirst { it.id == id }
            if (i < 0) return
            sessions[i] = sessions[i].copy(state = ParallelState.ERROR, message = tr("Stopped", "중지됨"), step = tr("Stopped", "중지됨"), updatedAt = now.takeIf { it > 0 } ?: nextClock())
        }
        notifyChanged()
    }

    fun remove(id: Long): ParallelSession? {
        val removed = synchronized(this) {
            val i = sessions.indexOfFirst { it.id == id }
            if (i < 0) return null
            sessions.removeAt(i)
        }
        notifyChanged()
        return removed
    }

    fun clear() {
        val wasEmpty = synchronized(this) { if (sessions.isEmpty()) true else { sessions.clear(); visibleId = null; false } }
        if (!wasEmpty) notifyChanged()
    }

    fun clearFinished() {
        val any = synchronized(this) { sessions.removeAll { !it.active } }
        if (any) notifyChanged()
    }

    /**
     * Picks finished background sessions whose resources may be released under memory pressure (OOM guard).
     * Only DONE/ERROR sessions that are NOT the visible chat and were not already trimmed qualify; RUNNING, QUEUED
     * and NEEDS_USER sessions are never returned. [TRIM_LOW]: only the single oldest such session. [TRIM_CRITICAL]:
     * every one, oldest first. Any other level returns empty.
     */
    fun trimCompleted(trimLevel: Int): List<ParallelSession> {
        if (trimLevel != TRIM_LOW && trimLevel != TRIM_CRITICAL) return emptyList()
        val out = synchronized(this) {
            val done = sessions.filter {
                it.conversationId != visibleId && (it.state == ParallelState.DONE || it.state == ParallelState.ERROR) && !it.resourcesTrimmed
            }.sortedBy { it.updatedAt }.toMutableList()
            if (trimLevel == TRIM_LOW && done.size > 1) {
                val first = done.subList(0, 1).toList()
                done.clear()
                done.addAll(first)
            }
            for (s in done) {
                val i = sessions.indexOfFirst { it.id == s.id }
                if (i >= 0) sessions[i] = sessions[i].copy(resourcesTrimmed = true)
            }
            done
        }
        if (out.isNotEmpty()) notifyChanged()
        return out
    }

    fun trimmedCount(): Int = synchronized(this) { sessions.count { it.resourcesTrimmed } }

    private fun setUnread(id: Long) {
        val i = sessions.indexOfFirst { it.id == id }
        if (i >= 0) sessions[i] = sessions[i].copy(unread = true)
    }

    private fun fireAttention(s: ParallelSession, kind: AttentionKind) {
        val l = synchronized(this) { listener } ?: return
        runCatching { l.onAttention(Attention(kind, s.id, s.title, s.message, s.updatedAt)) }
    }

    private fun notifyChanged() {
        val l = synchronized(this) { listener } ?: return
        runCatching { l.onChanged() }
    }

    private fun nextClock(): Long = ++clock

    companion object {
        const val DEFAULT_MAX_CONCURRENT = 5
        const val MIN_CONCURRENT = 1
        const val MAX_CONCURRENT_LIMIT = 8
        /** Hard cap on open parallel sessions. */
        const val MAX_SESSIONS = 12
        const val TITLE_MAX_CHARS = 24

        /** Activity.onTrimMemory(TRIM_MEMORY_RUNNING_LOW). */
        const val TRIM_LOW = 10

        /** Activity.onTrimMemory(TRIM_MEMORY_RUNNING_CRITICAL). */
        const val TRIM_CRITICAL = 15

        fun clampConcurrent(v: Int): Int = v.coerceIn(MIN_CONCURRENT, MAX_CONCURRENT_LIMIT)

        /** Title for a new session from its goal: first non-empty line, collapsed whitespace, clipped to 24 chars. */
        fun titleFromGoal(goal: String): String {
            val first = goal.lineSequence().firstOrNull { it.isNotBlank() } ?: return tr("Web task", "웹 작업")
            val t = first.replace(Regex("\\s+"), " ").trim()
            if (t.isEmpty()) return tr("Web task", "웹 작업")
            return clip(t, TITLE_MAX_CHARS)
        }

        fun clip(s: String, max: Int): String = if (s.length > max) s.substring(0, max - 1) + "…" else s
    }
}
