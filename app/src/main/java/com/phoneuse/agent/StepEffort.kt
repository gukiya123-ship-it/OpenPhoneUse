package com.phoneuse.agent

/**
 * The reasoning effort of one model call, from the cheapest to the most expensive. The app's own scale has six
 * levels: [NONE] (the reasoning field is left out of the request), [LOW], [MEDIUM], [HIGH], [XHIGH] and [MAX]
 * (Settings "추론 강도" offers exactly these, see `ReasoningEffort`).
 *
 * v0.0.78, measured on the phone's server (CheaperInference `muse-ember-1.1`): a request with no reasoning field
 * answered in **2.46 s**, `reasoning_effort: "low"` took **5.42 s** and `"minimal"` took **8.38 s** — asking a
 * model for a little thought was 2-3.5x SLOWER than asking for none. So the app never sends [MINIMAL] again:
 *
 * - the default setting is [NONE]; an ordinary step runs at exactly what the user chose, with no floor raising it;
 * - a step whose next move is plainly simple ([SimpleStep]) runs at [NONE] as well (never [MINIMAL]), whatever the
 *   setting — except when the user chose [LOW]: then a simple step keeps [LOW] (v0.0.94, so the 낮음 setting the
 *   gpt-6-luna quick tabs rely on is really sent on those steps);
 * - a run that is really blocked ([blocked]: two failures or two unchanged screens in a row) goes one level up from
 *   its setting — [NONE] → [LOW], [LOW] → [MEDIUM], [MEDIUM] → [HIGH] — and drops straight back to its setting on the
 *   next step that moved on (no raise lasts for the rest of the run);
 * - the step after a payment, a send or a deletion goes one level up the same way ([NONE] → [LOW], [LOW] → [MEDIUM]);
 * - a step that has to recover, the first step worth a plan and a long request: at [NONE]/[LOW] they stay at the
 *   setting, higher settings are raised to [MEDIUM] at least as before;
 * - a block raises a setting above [LOW] no further than [HIGH] and never lowers it.
 *
 * The commander's levels are [CommanderEffort]'s: a plan or a verification at the user's level ([MEDIUM] unless they
 * chose higher), getting the worker out of a loop at [HIGH] at least.
 *
 * [clamp] keeps a level inside what the chosen provider accepts ([cap]): a server that knows only three levels still
 * gets the highest one it has instead of a 400 for the fourth. It is the same ladder the app sends settings on
 * ([EffortPolicy.LADDER]).
 */
object StepEffort {
    /** No thinking at all: the provider is asked with no reasoning setting (a scroll or a tap on a plain list). */
    const val NONE = "none"

    /**
     * Kept only so old stored values and tests still read it; v0.0.78 never sends it — it measured 8.38 s on
     * muse-ember-1.1 against 2.46 s with no reasoning field.
     */
    const val MINIMAL = "minimal"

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

    /** Failures in a row that mean the run is blocked, not just taking a step it has not seen before. */
    const val BLOCKED_FAILURES = 2

    /** Steps in a row that changed nothing, from which the run is blocked in the same way. */
    const val BLOCKED_UNCHANGED = 2

    /** Whether the run is really stuck, so even [LOW] is worth raising: two failures or two still screens in a row. */
    fun blocked(failures: Int, unchanged: Int): Boolean =
        failures >= BLOCKED_FAILURES || unchanged >= BLOCKED_UNCHANGED

    /**
     * One level up the ladder as this app sends it: [NONE] → [LOW] → [MEDIUM] → [HIGH] … [MINIMAL] is skipped
     * (v0.0.78: sending `minimal` was slower than sending no reasoning at all).
     */
    fun oneUp(level: String): String {
        val at = rank(level)
        var next = minOf(at + 1, ORDER.lastIndex)
        if (ORDER[next] == MINIMAL) next = minOf(next + 1, ORDER.lastIndex)
        return ORDER[next]
    }

    /**
     * The worker's budget for one step. [setting] is the user's choice and is used as given; a step that needs more
     * goes one level up ([oneUp]) and the next ordinary step drops straight back. [planning] the first step of a
     * request worth a plan, [recovering] a step after one that failed, changed nothing, was stopped or came back to
     * a screen already seen, [complex] a request long enough to need thought, [risky] the step right after a payment,
     * send or deletion, [simple] a step whose next move is obvious (see [SimpleStep]), [blocked] the run really is
     * stuck (two failures or two unchanged screens in a row).
     */
    fun of(
        setting: String,
        planning: Boolean = false,
        recovering: Boolean = false,
        complex: Boolean = false,
        risky: Boolean = false,
        simple: Boolean = false,
        blocked: Boolean = false,
        /** Kept for callers and tests; a simple step is [NONE] either way since v0.0.78. */
        trivial: Boolean = false,
    ): String {
        val base = normalize(setting)
        // Settings below MEDIUM (NONE, MINIMAL, LOW) keep the user's own level for ordinary steps.
        val low = rank(base) <= rank(LOW)
        // One level up from what was chosen, never below it: a MAX run stays MAX. NONE goes to LOW, never MINIMAL.
        fun harder(to: String) = atLeast(base, to)
        return when {
            // v0.0.78: NONE (the default) goes one level up to LOW for the check after a risky step; LOW still goes
            // to MEDIUM; higher settings go to HIGH at least (v0.0.57: not MAX).
            risky -> if (base == NONE || base == MINIMAL) LOW else if (base == LOW) MEDIUM else harder(HIGH)
            // Really stuck (two failures or two unchanged screens in a row): one level up to break through, and the
            // next step that moves drops back to the setting — NONE → LOW, LOW → MEDIUM, MEDIUM+ → HIGH at least.
            blocked -> if (base == NONE || base == MINIMAL) LOW else if (base == LOW) MEDIUM else harder(HIGH)
            // v0.0.78: a plainly simple step thinks NOT AT ALL — NONE leaves reasoning out of the request. It never
            // sends MINIMAL, which measured 8.38 s against 2.46 s for no reasoning on muse-ember-1.1.
            // v0.0.94: 다만 사용자가 '낮음(LOW)'을 골랐으면 간단한 단계에서도 그 단계를 유지한다 — gpt-6-luna를
            // 낮음으로 쓰기로 한 설정(추론 미사용에서 계산기 키를 잘못 눌렀다는 v0.0.93 실기기 관측)이 탭 단계에서
            // 조용히 끄기로 덮이지 않도록. 끄기(기본)와 MEDIUM 이상은 예전처럼 간단한 단계가 NONE이다.
            simple -> if (base == LOW) LOW else NONE
            // The user's fastest settings stay fastest: no recovery/plan floor raises a NONE or LOW run.
            low -> base
            // Recovery, a planned start and a long request: MEDIUM, not HIGH, unless the user already chose higher.
            planning || recovering || complex -> harder(MEDIUM)
            else -> base
        }
    }
}

/**
 * What the supervisor (the commander) is asked with, per kind of call: the user's setting is its floor and its own
 * level is added on top of it.
 * - [plan] and [verify]: the user's own level, [StepEffort.MEDIUM] unless they chose higher (v0.0.57; HIGH at least,
 *   and MAX by default before it — a plan is one call per task, so the deepest level bought latency, not answers);
 * - [escalate]: [StepEffort.HIGH] at least (the worker already failed at its own level: the answer has to be a
 *   different one);
 * - [replan]: [StepEffort.HIGH] at least (the plan itself was wrong, so the strategy is rebuilt from the screen — the
 *   re-plan's prompt is what makes it one, not a deeper level).
 */
object CommanderEffort {
    /** Where the commander starts when the user did not choose: MEDIUM since v0.0.57 (MAX since v0.0.52 before it),
     *  so a plan and a check answer quickly and the deeper levels are the user's own choice. */
    const val DEFAULT = StepEffort.MEDIUM

    /** The levels offered for the commander (Settings "지휘관 추론 수준"). */
    val CHOICES = listOf(StepEffort.MEDIUM, StepEffort.HIGH, StepEffort.XHIGH, StepEffort.MAX)

    /** [setting] as a commander level: one of [CHOICES], [DEFAULT] when it is anything else. */
    fun normalize(setting: String?): String {
        val level = StepEffort.normalize(setting)
        return if (level in CHOICES) level else DEFAULT
    }

    fun plan(setting: String?): String = normalize(setting)

    fun verify(setting: String?): String = normalize(setting)

    /** Getting the worker unstuck: one level up (HIGH), never the top of the ladder for every correction. */
    fun escalate(setting: String?): String = StepEffort.atLeast(normalize(setting), StepEffort.HIGH)

    /** A full re-plan: its prompt is what makes it a re-plan, not a deeper level than [escalate]. */
    fun replan(setting: String?): String = StepEffort.atLeast(normalize(setting), StepEffort.HIGH)
}
