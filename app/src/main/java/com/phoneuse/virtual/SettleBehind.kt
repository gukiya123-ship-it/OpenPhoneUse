package com.phoneuse.virtual

/**
 * v0.0.90 (Mika's `SettleBehind`): the tasks moved behind the main screen at the end of a task, waited until they
 * really are out of the user's sight. Pure logic, no system calls, unit-tested directly.
 *
 * After moving to the main screen the system plays a TO_BACK transition during which `TaskInfo.isVisible` is still
 * true, so one reading of "visible" is not a failure. Look every [POLL_MS]: when none is visible any more it is
 * settled; one still visible is sent to the back again every [REORDER_EVERY_MS]; one still visible at [TIMEOUT_MS]
 * must not stay in front of the user and goes to the fallback ([Plan.Done.fallback]): moved back to our display to
 * close with it, or closed directly. A task no longer on the main screen (taken by another task, or closed already)
 * is left alone and does not count as kept.
 */
object SettleBehind {
    const val TIMEOUT_MS = 2_000L
    const val REORDER_EVERY_MS = 750L
    const val POLL_MS = 100L

    /** One moved task as it is now: [onMain] still on the main screen; [visible] seen on the main screen. */
    data class Seen(val id: Int, val onMain: Boolean, val visible: Boolean)

    sealed interface Plan {
        /** Still in transition: [reorder] is sent to the back again this round (may be empty), [gone] is dropped for good. */
        data class Wait(val reorder: Set<Int>, val gone: Set<Int>) : Plan

        /** Settled: [kept] stays behind the main screen; [fallback] is still visible after the timeout; [gone] left main. */
        data class Done(val kept: Set<Int>, val fallback: Set<Int>, val gone: Set<Int>) : Plan
    }

    /**
     * What to do this round. [moved] are the tasks still watched, [seen] is how they look now (not listed = no longer on
     * the main screen), [elapsedMs] since the wait began, [sinceReorderMs] since the last reorder (null if never).
     */
    fun plan(moved: Set<Int>, seen: List<Seen>, elapsedMs: Long, sinceReorderMs: Long?): Plan {
        val byId = seen.associateBy { it.id }
        val gone = moved.filterTo(LinkedHashSet()) { byId[it]?.onMain != true }
        val front = moved.filterTo(LinkedHashSet()) { byId[it]?.let { s -> s.onMain && s.visible } == true }
        val behind = moved - gone - front
        if (front.isEmpty()) return Plan.Done(behind, emptySet(), gone)
        if (elapsedMs >= TIMEOUT_MS) return Plan.Done(behind, front, gone)
        val due = sinceReorderMs == null || sinceReorderMs >= REORDER_EVERY_MS
        return Plan.Wait(if (due) front else emptySet(), gone)
    }

    /**
     * The last decision, back inside the lock: [moved] is all that were moved, [fallback] the ones still visible at
     * the timeout, [seen] how the main screen looks now: not on main no longer counts as kept; the fallback is only
     * the timed-out ones still visible; one that was already behind and is visible now was opened by the user — leave
     * it alone.
     */
    fun closeOut(moved: Set<Int>, fallback: Set<Int>, seen: List<Seen>): Plan.Done {
        val byId = seen.associateBy { it.id }
        val gone = moved.filterTo(LinkedHashSet()) { byId[it]?.onMain != true }
        val front = (fallback intersect moved).filterTo(LinkedHashSet()) { byId[it]?.let { s -> s.onMain && s.visible } == true }
        return Plan.Done(moved - gone - front, front, gone)
    }
}
