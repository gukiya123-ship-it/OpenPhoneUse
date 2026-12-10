package com.phoneuse.agent

/**
 * The reasoning effort of one model call. The setting (Settings "추론 강도") is the budget for a step that has to
 * think — the first step of a run, and any step after one that did not go as planned; an ordinary step (look at the
 * screen, tap, type, scroll) gets the cheap one. On a long task most steps are ordinary, so this is where most of
 * the waiting goes: the same budget on every step made a scroll cost as much as the plan.
 */
object StepEffort {
    const val LOW = "low"
    const val MEDIUM = "medium"
    const val HIGH = "high"

    /**
     * [setting] is the user's own choice and HIGH is kept everywhere. [planning] is the run's first step,
     * [recovering] a step that follows one that failed, changed nothing, was stopped or came back to a screen
     * already seen, [complex] a request long enough to be worth a plan. Both raise the budget to MEDIUM at least;
     * with the setting at LOW both stay at LOW, since the user asked for the cheap setting on purpose.
     */
    fun of(setting: String, planning: Boolean = false, recovering: Boolean = false, complex: Boolean = false): String =
        when {
            setting.equals(HIGH, ignoreCase = true) -> HIGH
            setting.equals(LOW, ignoreCase = true) -> LOW
            planning || recovering || complex -> MEDIUM
            else -> LOW
        }
}
