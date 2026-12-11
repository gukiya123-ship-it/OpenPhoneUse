package com.phoneuse.agent

import com.phoneuse.i18n.tr

/**
 * What happens to a run when the user puts an urgent task in front of it. The urgent task goes first, and the run
 * that was going is held: its own request and what it had already done are kept here, so it can be picked up again
 * with a continuation once the urgent task has ended.
 *
 * The order is kept apart from the runner so it can be checked without a device:
 *  - [holdUrgent] while a run is going (nothing to hold when none is);
 *  - [takeUrgent] starts the urgent task the moment the held run has ended;
 *  - [takeHeld] then brings the held task back, exactly once;
 *  - [clear] on a Stop, so a stopped urgency never drags the paused task back with it.
 */
class RunHandoff {

    /** An urgent task typed while something else was running. */
    data class Urgent(val text: String, val conversationId: Long?)

    /** The run that was put aside: its own request, and how far it got. */
    data class Held(val conversationId: Long?, val request: String, val summary: String)

    private var urgent: Urgent? = null
    // A stack, not a single slot: a second urgent task given while the first one runs puts the first one aside too,
    // and each is picked back up in the order it was paused (B ends → A carries on → the first task carries on).
    private val held = ArrayList<Held>()

    /** Puts [text] in front of the run that is going and keeps [request] (with [summary]) to come back to. */
    @Synchronized
    fun holdUrgent(text: String, conversationId: Long?, request: String, summary: String): Boolean {
        val said = text.trim()
        if (said.isEmpty()) return false
        urgent = Urgent(said, conversationId)
        held.add(Held(conversationId, request.trim(), summary.trim()))
        return true
    }

    /** The urgent task waiting to start, if any. */
    @Synchronized
    fun urgent(): Urgent? = urgent

    /** The run waiting to be picked up again, if any: the one paused most recently. */
    @Synchronized
    fun peekHeld(): Held? = held.lastOrNull()

    /** Takes the urgent task; the held run stays for after it. */
    @Synchronized
    fun takeUrgent(): Urgent? = urgent.also { urgent = null }

    /** Takes the most recently held run, once, and only when no urgent task is still waiting: the order cannot be
     *  swapped. The task paused before it stays for after it. */
    @Synchronized
    fun takeHeld(): Held? = if (urgent != null || held.isEmpty()) null else held.removeAt(held.lastIndex)

    @Synchronized
    fun hasWork(): Boolean = urgent != null || held.isNotEmpty()

    /** Nothing is owed any more: a Stop, or the user's own next message taking the floor. */
    @Synchronized
    fun clear() {
        urgent = null
        held.clear()
    }

    /** The held run is dropped, but an urgent task already given up to be run still runs. */
    @Synchronized
    fun clearHeld() {
        held.clear()
    }

    companion object {

        /**
         * The words the held run comes back with: its own request, and a note of what it had already done so the
         * new run does not start from the top. [Held.summary] may be empty (the run had not done anything yet).
         */
        fun continuation(task: Held): String {
            val request = task.request.ifBlank { tr("the task you paused", "잠시 멈춘 작업") }
            val done = task.summary.ifBlank { tr("nothing yet", "아직 아무것도 못 했어") }
            return tr(
                "Pick the task I paused back up and finish it: \"$request\"\nWhat was already done: $done\n" +
                    "Don't redo what is done; carry on from where it stopped, all the way to the end.",
                "아까 잠시 멈춘 작업을 이어서 끝까지 해 줘: \"$request\"\n지금까지 한 일: $done\n" +
                    "이미 끝난 부분은 다시 하지 말고 멈춘 데서부터 끝까지 이어서 해.",
            )
        }
    }
}
