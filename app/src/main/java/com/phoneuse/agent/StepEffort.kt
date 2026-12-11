package com.phoneuse.agent

/**
 * The reasoning effort of one model call, from the cheapest to the most expensive. The app's own scale has five
 * levels, the same names the provider API takes (`reasoning.effort`): [LOW], [MEDIUM], [HIGH], [XHIGH] and [MAX]
 * (Settings "추론 강도" offers exactly these five, see `ReasoningEffort`).
 *
 * The setting is the user's own budget for a step that has to think. On top of it this object decides, per step, what
 * the task at hand needs:
 *
 * - an ordinary step (moving through a screen, typing, tapping an obvious button, a batch of sure steps) runs at
 *   the level the user chose: a user who picked [LOW] gets a real [LOW] for the fastest run, with no floor raising
 *   it back to [MEDIUM];
 * - a step whose next move is plainly simple ([SimpleStep]: a mechanical step came back OK and the screen it left
 *   has only a handful of controls) runs at [LOW], the fastest level, so the step a user is watching answers sooner;
 *   a user who chose [HIGH] or more never comes down to it, and the step after it goes back up;
 * - a step that has to recover (the step before failed, changed nothing, was stopped or came back to a known screen),
 *   the first step of a request worth a plan, and any choice between similar candidates run at [HIGH];
 * - the step after a payment, a send, a deletion or a security change runs at [MAX]: it is the step that checks that
 *   the risky thing did what it should and not more.
 *
 * The commander's levels are [CommanderEffort]'s: a plan or a verification at [HIGH], getting the worker out of a
 * loop at [XHIGH], a full re-plan at [MAX].
 *
 * [clamp] keeps a level inside what the chosen provider accepts ([cap]): a server that knows only three levels still
 * gets the highest one it has instead of a 400 for the fourth. It is the same ladder the app sends settings on
 * ([EffortPolicy.LADDER]).
 */
object StepEffort {
    const val LOW = "low"
    const val MEDIUM = "medium"
    const val HIGH = "high"
    const val XHIGH = "xhigh"
    const val MAX = "max"

    /** From cheapest to most expensive; a level outside it is read as [MEDIUM]. */
    val ORDER = EffortPolicy.LADDER

    /** The number of [level] on the scale (0 = [LOW]), [MEDIUM]'s for an unknown or blank one. */
    fun rank(level: String?): Int {
        val at = ORDER.indexOf(level?.trim()?.lowercase())
        return if (at < 0) ORDER.indexOf(MEDIUM) else at
    }

    /** [level], or the nearest level [cap] allows; [cap] null = no ceiling (the provider takes them all). */
    fun clamp(level: String, cap: String?): String {
        if (cap == null) return level
        return ORDER[minOf(rank(level), rank(cap))]
    }

    /** The higher of [level] and [floor]. */
    fun atLeast(level: String, floor: String): String = ORDER[maxOf(rank(level), rank(floor))]

    /** [setting] as one of the five names. */
    fun normalize(setting: String?): String = ORDER[rank(setting)]

    /**
     * The worker's budget for one step. [setting] is the user's choice and is used as given: [LOW] runs ordinary
     * steps at low; the harder levels are raised only where a step needs them and then drop back. [planning] the
     * first step of a request worth a plan, [recovering] a step after one that failed, changed nothing, was stopped or
     * came back to a screen already seen, [complex] a request long enough to need thought, [risky] the step right
     * after a payment, send or deletion, [simple] a step whose next move is obvious (see [SimpleStep]).
     */
    fun of(
        setting: String,
        planning: Boolean = false,
        recovering: Boolean = false,
        complex: Boolean = false,
        risky: Boolean = false,
        simple: Boolean = false,
    ): String {
        val base = normalize(setting)
        return when {
            risky -> MAX
            rank(base) >= rank(HIGH) -> base
            planning || recovering || complex -> HIGH
            // Only a step the user's own budget already puts below HIGH comes down to LOW.
            simple && rank(base) < rank(HIGH) -> LOW
            else -> base
        }
    }
}

/**
 * What the supervisor (the commander) is asked with, per kind of call: the user's setting is its floor and its own
 * level is added on top of it.
 * - [plan] and [verify]: [StepEffort.HIGH] at least, or the user's higher choice (a plan is one call for a whole task,
 *   and a wrong finish is the most expensive mistake a run can make);
 * - [escalate]: [StepEffort.XHIGH] at least (the worker already failed at its own level: the answer has to be a
 *   different one);
 * - [replan]: [StepEffort.MAX] (the plan itself was wrong, so the whole strategy is rebuilt from the screen).
 */
object CommanderEffort {
    /** Where the commander starts when the user did not choose: the same five-level scale. */
    const val DEFAULT = StepEffort.HIGH

    /** The three levels offered for the commander (Settings "지휘관 추론 수준"). */
    val CHOICES = listOf(StepEffort.HIGH, StepEffort.XHIGH, StepEffort.MAX)

    /** [setting] as a commander level: one of [CHOICES], [DEFAULT] when it is anything else. */
    fun normalize(setting: String?): String {
        val level = StepEffort.normalize(setting)
        return if (level in CHOICES) level else DEFAULT
    }

    fun plan(setting: String?): String = normalize(setting)

    fun verify(setting: String?): String = normalize(setting)

    fun escalate(setting: String?): String = StepEffort.atLeast(normalize(setting), StepEffort.XHIGH)

    fun replan(setting: String?): String = StepEffort.MAX
}
