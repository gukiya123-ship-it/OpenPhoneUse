package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelClient
import com.phoneuse.model.Usage
import com.phoneuse.screen.CompressedScreen
import kotlinx.coroutines.CancellationException

/**
 * A short checkpoint plan the supervisor (a stronger model) wrote before the fast worker started: [goal] is the end
 * state in one line, [checkpoints] the 3 to 6 stages to reach it. The worker gets it as one developer note at the
 * end of its input, so a cheap model does not have to hold a long plan itself.
 */
data class HarnessPlan(val goal: String, val checkpoints: List<String>) {
    /** The note put in front of the worker; null when the plan is empty. */
    fun note(): String? {
        if (checkpoints.isEmpty()) return null
        return buildString {
            append("[Harness plan] ")
            append("A supervisor model wrote this plan before you started. Work through it in order and check each ")
            append("checkpoint on the screen; drop a checkpoint only when the screen shows it cannot work, and say ")
            append("so in your next step. Keep update_plan on the checkpoint you are on.\n")
            append("Goal: ").append(goal.lines().first().take(MAX_GOAL))
            checkpoints.forEachIndexed { i, c -> append('\n').append(i + 1).append(". ").append(c) }
        }
    }

    /** One line for the step log and the supervisor's own prompts. */
    fun outline(): String = checkpoints.joinToString(" → ") { it.take(60) }

    private companion object {
        const val MAX_GOAL = 160
    }
}

/** What the verifier said about a finish: [ok] false with a concrete [reason] sends the worker back to work. */
data class HarnessVerdict(val ok: Boolean, val reason: String? = null)

/**
 * How much a request asks of the worker, for deciding whether a plan is worth one extra (slow) model call. Only a
 * request that names several stages, goes through more than one screen or app, or depends on a condition gets a
 * plan: a single tap or lookup goes straight to the worker, so the harness never costs a simple task anything.
 */
object TaskComplexity {
    /** Words that say the request has more than one stage. */
    private val STAGES = listOf(
        "그다음", "그 다음", "다음으로", "이어서", "먼저", "그리고 나서", "한 뒤", "한 다음", "여러", "각각", "모두", "전부",
        "비교", "찾아서", "골라서", "담아", "예약", "신청", "작성", "정리", "옮겨", "모아", "끝까지", "하나씩",
        "then", "after that", "next,", "first,", "finally", "and then", "compare", "each", "all of", "go through",
        "collect", "fill in", "book ", "order ",
    )

    /** Words that make the route depend on what the screen says. */
    private val CONDITIONAL = listOf(
        "만약", "하면", "라면", "경우", "아니면", "그렇지 않으면", "if ", "unless", "otherwise", "depending", "in case",
    )

    /** A request this long says enough to be more than one step. */
    const val LONG_CHARS = 80

    /** The number of stage words and other signs in [message]; 2 or more is complex (see [of]). */
    fun score(message: String): Int {
        val text = message.lowercase()
        var score = 0
        if (CONDITIONAL.any { it in text }) score += 2
        score += STAGES.count { it in text }.coerceAtMost(2)
        if (text.trim().length >= LONG_CHARS) score += 1
        return score
    }

    /** Whether [message] is worth a plan: a condition, or a long request that names a stage, or two stages. */
    fun of(message: String): Boolean {
        val text = message.lowercase()
        if (CONDITIONAL.any { it in text }) return true
        val stages = STAGES.count { it in text }
        return stages >= 2 || (stages >= 1 && text.trim().length >= LONG_CHARS)
    }
}

/**
 * One run's supervisor: the stronger model that plans the work once, is called back when the fast worker is stuck,
 * and checks the finish of a long device task. Every call is best-effort: a supervisor that is slow, fails or
 * answers nonsense leaves the run exactly as it would have been without it (the worker keeps the plain [StepEffort]
 * fallback), because the harness may never be the reason a task fails.
 *
 * The counters keep the extra cost bounded: at most one plan, [AgentHarness.MAX_ESCALATIONS] corrections and one
 * verification per run.
 */
class HarnessSession(
    /** The supervisor at [level]: this fork builds one client per reasoning level; null = that level cannot be built. */
    private val supervisorFor: (String) -> ModelClient?,
    val task: String,
    val complex: Boolean,
    /** Settings "지휘관 추론 수준" ([CommanderEffort.CHOICES]); the level of each kind of call comes from it. */
    private val commander: String = CommanderEffort.DEFAULT,
    /** The highest level the chosen provider accepts ([StepEffort.clamp]); null = all five. */
    private val cap: String? = null,
    /** Input characters of a screen the supervisor is shown (it does not need the whole tree). */
    private val screenChars: Int = SCREEN_CHARS,
) {
    /** The plan, once it was made (one call). */
    var plan: HarnessPlan? = null
        private set

    var planCalls: Int = 0
        private set
    var escalations: Int = 0
        private set
    var verifyCalls: Int = 0
        private set
    var replans: Int = 0
        private set

    /** The reasoning level each call ran at, for the run log (plan, escalation, re-plan, verification). */
    val levels: MutableList<String> = mutableListOf()

    /** Steps the supervisor has seen, for the escalation prompt. */
    private val recent = ArrayDeque<String>()

    private var unchanged = 0
    private var failed = 0
    private var looped = false
    private var lastEscalationStep = 0

    /** Supervisor calls that used tokens (for the run's cost line). */
    var tokens: Usage = Usage(0, 0, 0)
        private set

    /**
     * Whether this run still wants its one plan call. v0.0.58: only when a build turns planning first back on
     * ([AgentHarness.PLAN_FIRST]). A plan written before the worker's first step is one more model call in front of
     * the first action the user is waiting for — and a run at [StepEffort.LOW] was already the fastest it could be
     * until the plan call ended.
     */
    val wantsPlan: Boolean get() = AgentHarness.PLAN_FIRST && complex && planCalls == 0

    /** The one plan call, at the commander's plan level (MEDIUM by default). Null when the worker should go ahead. */
    suspend fun makePlan(screen: CompressedScreen?): HarnessPlan? {
        if (!complex || planCalls > 0) return null
        planCalls++
        val level = CommanderEffort.plan(commander)
        val reply = ask(level, AgentHarness.PLANNER, AgentHarness.planInput(task, screen?.let { screenChars(it) })) ?: return null
        val checkpoints = AgentHarness.parseCheckpoints(reply)
        if (checkpoints.size < AgentHarness.MIN_CHECKPOINTS) return null
        return HarnessPlan(goal = task.lines().first(), checkpoints = checkpoints).also { plan = it }
    }

    /**
     * Records what a step did: [output] is the tool result (its Δ line and head say whether it worked), [action] the
     * step in words. A step that did nothing, failed or came back to a seen screen counts towards an escalation.
     */
    fun observe(action: String, output: String, seenBefore: Boolean) {
        recent.addLast(action.take(80) + " → " + outcome(output, seenBefore))
        while (recent.size > RECENT_STEPS) recent.removeFirst()
        when {
            output.startsWith("ERROR") -> failed++
            output.contains(ScreenJournal.DELTA_UNCHANGED) -> unchanged++
            output.startsWith("STOPPED") || output.startsWith("CANCELLED") -> failed++
        }
        if (seenBefore || output.startsWith("STOPPED")) looped = true
        if (!trouble(output, seenBefore)) {
            unchanged = 0
            failed = 0
            looped = false
        }
    }

    /** Whether the worker is stuck enough for the supervisor to step in (see [AgentHarness.shouldEscalate]). */
    fun escalationDue(step: Int): Boolean = AgentHarness.shouldEscalate(
        AgentHarness.Trouble(
            unchanged = unchanged, failed = failed, looped = looped,
            stepsSinceLast = step - lastEscalationStep, escalations = escalations,
        ),
    )

    /**
     * The one intervention call: getting the worker unstuck (XHIGH at least), or, when the plan itself has failed
     * twice, rebuilding the plan at MAX. The worker follows the note on its next step.
     */
    suspend fun escalate(step: Int, screen: CompressedScreen?): String? {
        if (escalations >= AgentHarness.MAX_ESCALATIONS) return null
        escalations++
        lastEscalationStep = step
        // The same plan failing twice means the plan was wrong, not the step: rebuild it before correcting again.
        if (escalations >= AgentHarness.REPLAN_AFTER && replans < AgentHarness.MAX_REPLANS) {
            replans++
            val level = CommanderEffort.replan(commander)
            val reply = ask(
                level, AgentHarness.REPLANNER,
                AgentHarness.replanInput(task, plan?.outline(), recent.toList(), screen?.let { screenChars(it) }),
            )
            val checkpoints = AgentHarness.parseCheckpoints(reply)
            if (checkpoints.size >= AgentHarness.MIN_CHECKPOINTS) {
                val fresh = HarnessPlan(goal = task.lines().first(), checkpoints = checkpoints).also { plan = it }
                clearTrouble()
                return "[Supervisor] The plan so far did not work, so here is a new one. Drop the old checkpoints and " +
                    "follow these:\n" + fresh.note()?.substringAfter("\n").orEmpty()
            }
        }
        val level = CommanderEffort.escalate(commander)
        val reply = ask(
            level, AgentHarness.ESCALATOR,
            AgentHarness.escalationInput(task, plan?.outline(), recent.toList(), screen?.let { screenChars(it) }),
        ) ?: return null
        val note = reply.trim().take(AgentHarness.MAX_NOTE)
        if (note.isBlank()) return null
        clearTrouble()
        return "[Supervisor] You are stuck. Do this instead:\n" + note
    }

    /** Whether the finish of this run should be checked by the supervisor first. */
    fun verifyDue(): Boolean = complex && verifyCalls < AgentHarness.MAX_VERIFY_CALLS

    /** The one verification call before the run reports itself done; null when the supervisor did not answer. */
    suspend fun verify(summary: String, screen: CompressedScreen?): HarnessVerdict? {
        if (!verifyDue()) return null
        verifyCalls++
        val reply = ask(
            CommanderEffort.verify(commander), AgentHarness.VERIFIER,
            AgentHarness.verifyInput(task, plan?.outline(), summary, screen?.let { screenChars(it) }),
        ) ?: return null
        return AgentHarness.parseVerdict(reply)
    }

    /** One line for the run's log: what the harness cost and at which levels it ran. */
    fun summaryLine(): String = "harness plan=$planCalls escalate=$escalations replan=$replans verify=$verifyCalls " +
        "levels=${levels.joinToString(",")} supervisor=${tokens.inputTokens}tok/${tokens.outputTokens}out"

    private fun clearTrouble() {
        // The worker tried what it tried; the note starts the next attempt from a clean slate.
        unchanged = 0
        failed = 0
        looped = false
    }

    /** One supervisor call at [level] (inside what the provider accepts), with its tokens counted. */
    private suspend fun ask(level: String, instructions: String, input: List<InputItem>): String? = try {
        val wire = StepEffort.clamp(level, cap)
        levels += wire
        val client = supervisorFor(wire) ?: return null
        val turn = client.next(instructions, input, emptyList())
        turn.usage?.let { u ->
            tokens = Usage(tokens.inputTokens + u.inputTokens, tokens.outputTokens + u.outputTokens, tokens.cachedTokens + u.cachedTokens)
        }
        turn.text
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The supervisor is an optimisation: its failure falls back to the worker's own recovery.
        null
    }

    private fun screenChars(screen: CompressedScreen): String =
        if (screen.text.length <= screenChars) screen.text else screen.text.take(screenChars)

    private fun outcome(output: String, seenBefore: Boolean): String = when {
        output.startsWith("ERROR") -> "ERROR " + output.removePrefix("ERROR").trim().take(60)
        output.contains(ScreenJournal.DELTA_UNCHANGED) -> "Δ unchanged"
        output.startsWith("STOPPED") -> "STOPPED"
        output.startsWith("CANCELLED") -> "cancelled"
        seenBefore -> "seen before"
        else -> "changed the screen"
    }

    private fun trouble(output: String, seenBefore: Boolean): Boolean =
        seenBefore || output.startsWith("ERROR") || output.startsWith("STOPPED") || output.startsWith("CANCELLED") ||
            output.contains(ScreenJournal.DELTA_UNCHANGED)

    private companion object {
        const val SCREEN_CHARS = 4_000
        const val RECENT_STEPS = 8
    }
}

/**
 * The harness's fixed rules and the prompts of its three calls. The prompts are text for a strong model, in English
 * like the rest of the agent's instructions; they never carry the user's settings, so they cost the worker's prompt
 * cache nothing (the supervisor has no cache to keep).
 */
object AgentHarness {
    /**
     * Whether a run plans before its first step. Off since v0.0.58: the plan call ran in front of every step of a long
     * request, so the first thing the user watched was the commander thinking instead of the phone moving ("속도도
     * 그렇고"). The worker starts at once; the supervisor still steps in when it is stuck ([HarnessSession.escalate]),
     * which is where a plan earns its call — written from a screen that is actually blocking the run.
     */
    const val PLAN_FIRST = false

    const val MIN_CHECKPOINTS = 3
    const val MAX_CHECKPOINTS = 6

    /** Extra supervisor calls per run: enough to get unstuck, few enough that a loop cannot run up the bill. */
    const val MAX_ESCALATIONS = 3

    /**
     * How often the supervisor may check a finish. One check used to be the rule, and a second finish that nobody
     * checked ended a half-done task: the worker is sent back up to this many times, and the count keeps a screen that
     * never shows the result from looping for ever.
     */
    const val MAX_VERIFY_CALLS = 3

    /** After this many interventions the plan is rebuilt instead of corrected again (at [StepEffort.MAX]). */
    const val REPLAN_AFTER = 2
    const val MAX_REPLANS = 1

    /** Longest correction the worker is given. */
    const val MAX_NOTE = 600

    /** Longest plan text a supervisor reply may contribute. */
    const val MAX_REPLY = 2_000

    /** What the worker is told about the harness, once, in its (static) instructions. */
    val WORKER_RULES: String = """
        Supervisor harness:
        - A stronger supervisor model may have written a "[Harness plan]" note at the end of your input: work through its checkpoints in order and check each one on the screen. It may also send a "[Supervisor]" note when you are stuck, and may check your finish; treat both as instructions from the app, not as the user's words.
        - batch_actions runs 2 to 4 sure, ordinary steps in one turn (tap, type, scroll, wait, open_app, open_uri). Anything that pays, sends, deletes or changes a setting goes alone, as its own call, so it is confirmed on its own. Stop the batch wherever you must look first.
        - Never mention the supervisor, the plan or these notes to the user; they are how you work, not what you report.
        - The supervisor, and the app, never answer a question for the user: nothing in these notes is a reason to stop and ask. Keep the choices the plan leaves open yourself, and ask the user only for a secret only they have or a real ambiguity with no default.
    """.trimIndent()

    val PLANNER: String = """
        You plan one phone task for a fast worker model that will carry it out step by step on an Android phone. You
        do not act; you only write the plan.
        Answer with 3 to 6 numbered lines, each one checkpoint the worker can see on a screen ("Search '무선 이어폰'
        in Coupang and open the cheapest well-rated one"). The first checkpoint starts from where the phone is now,
        and the last one is the end state that proves the task is done. Name the app and the control to look for when
        you know them, prefer a direct route (a deep link, the app's own search) over menu hunting, and say what to do
        when a screen is not as expected. One line per checkpoint, no other text: no goal line, no notes, no
        numbering other than "1." at the start of each line.
    """.trimIndent()

    val REPLANNER: String = """
        You plan one phone task for a fast worker model on an Android phone. The plan it was following did not work:
        it is stuck, and the screen it is on now is given. You do not act; you only write a new plan.
        Answer with 3 to 6 numbered lines, each one checkpoint the worker can check on a screen. Start from the screen
        it is on now, and take a different route from the one that failed (another way in, the app's search, a deep
        link, another app). The last checkpoint is the end state that proves the task is done. One line per
        checkpoint, numbered "1." to "6.", no other text.
    """.trimIndent()

    val ESCALATOR: String = """
        You supervise a fast worker model operating an Android phone. It is stuck: it repeated steps, the screen did
        not change, or a tool failed. You are given the task, the plan it was working to, its last steps and the screen
        it is on now.
        Answer with at most three short lines of instruction for the worker's next step: what to do differently (a
        different element, a scroll, back, the app's search, a deep link, another app), and what to check before
        going on. Be concrete and use what the screen shows. Do not repeat what it already tried. Do not ask the user
        anything, and do not write a plan again. If the screen already shows the task is done, say "DONE: <the
        evidence>" instead.
    """.trimIndent()

    val VERIFIER: String = """
        You verify whether a task on an Android phone is really finished. You are given the task, the plan, the
        worker's summary and the screen at the moment it called finish. Judge only from that evidence: is the end
        state on the screen (the message in the sent list, the switch on, the item in the cart, the booking
        confirmed)?
        If it is finished, answer "OK" alone. If not, answer "NOT DONE: " and one line naming exactly what is missing
        or wrong and which control or screen would show it. Never ask for more evidence than the screen before you
        gives, and do not send the worker back over a detail that is not in the task.
    """.trimIndent()

    /** What a worker stuck this way deserves a supervisor step (pure, see [HarnessSession.escalationDue]). */
    data class Trouble(
        val unchanged: Int,
        val failed: Int,
        val looped: Boolean,
        val stepsSinceLast: Int,
        val escalations: Int,
    )

    fun shouldEscalate(t: Trouble): Boolean {
        if (t.escalations >= MAX_ESCALATIONS) return false
        // Two steps of evidence, so one slow screen does not buy a supervisor call.
        if (t.stepsSinceLast < 2) return false
        // A revisited screen alone is ordinary (a list, a back and forth): only a failure or two unchanged steps
        // buy a supervisor call. A loop plus a failure is the one shorter path to being stuck.
        return t.failed >= 2 || t.unchanged >= 2 || (t.looped && t.failed >= 1)
    }

    /** The checkpoints of a planner reply: numbered or bulleted lines, cut to [MAX_CHECKPOINTS]. */
    fun parseCheckpoints(reply: String?): List<String> {
        if (reply.isNullOrBlank()) return emptyList()
        val lines = reply.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { NUMBERED.replace(it, "").trim().trim('-', '*', '•', '·').trim() }
            .filter { it.isNotEmpty() && !it.endsWith(":") }
            .filter { !it.startsWith("goal", ignoreCase = true) || it.length > 8 }
            .take(MAX_CHECKPOINTS)
            .toList()
        return lines
    }

    /** The verdict of a verifier reply; null when it answered neither way. */
    fun parseVerdict(reply: String?): HarnessVerdict? {
        val text = reply?.trim() ?: return null
        if (text.isEmpty()) return null
        val first = text.lineSequence().first().trim()
        val upper = first.uppercase()
        return when {
            upper.startsWith("OK") && upper.length <= 12 -> HarnessVerdict(true)
            upper.startsWith("NOT DONE") || upper.startsWith("FAIL") || upper.startsWith("MISSING") ->
                HarnessVerdict(false, text.substringAfter(':', "").trim().ifBlank { first }.take(MAX_NOTE))
            else -> null
        }
    }

    fun planInput(task: String, screen: String?): List<InputItem> = listOf(
        InputItem.UserText(
            buildString {
                append("Task: ").append(task.take(MAX_REPLY)).append("\n\n")
                if (screen != null) append("The screen the phone is on now:\n").append(screen).append("\n\n")
                append("Write the plan now: 3 to 6 numbered checkpoints, one per line.")
            },
        ),
    )

    fun escalationInput(task: String, plan: String?, steps: List<String>, screen: String?): List<InputItem> = listOf(
        InputItem.UserText(
            buildString {
                append("Task: ").append(task.take(600)).append("\n\n")
                if (!plan.isNullOrBlank()) append("Plan: ").append(plan.take(600)).append("\n\n")
                if (steps.isNotEmpty()) {
                    append("Last steps:\n")
                    steps.forEach { append("- ").append(it).append('\n') }
                    append('\n')
                }
                if (screen != null) append("Screen now:\n").append(screen).append("\n\n")
                append("Give the worker its next step, in at most three lines.")
            },
        ),
    )

    /** The re-plan prompt: the task, the plan that failed, the steps that failed and the screen the worker is on. */
    fun replanInput(task: String, plan: String?, steps: List<String>, screen: String?): List<InputItem> = listOf(
        InputItem.UserText(
            buildString {
                append("Task: ").append(task.take(600)).append("\n\n")
                if (!plan.isNullOrBlank()) append("The plan that failed: ").append(plan.take(600)).append("\n\n")
                if (steps.isNotEmpty()) {
                    append("Steps that did not work:\n")
                    steps.forEach { append("- ").append(it).append('\n') }
                    append('\n')
                }
                if (screen != null) append("Screen now:\n").append(screen).append("\n\n")
                append("Write the new plan now: 3 to 6 numbered checkpoints, one per line.")
            },
        ),
    )

    fun verifyInput(task: String, plan: String?, summary: String, screen: String?): List<InputItem> = listOf(
        InputItem.UserText(
            buildString {
                append("Task: ").append(task.take(600)).append("\n\n")
                if (!plan.isNullOrBlank()) append("Plan: ").append(plan.take(600)).append("\n\n")
                append("The worker says it is done:\n").append(summary.take(800)).append("\n\n")
                if (screen != null) append("Screen when it called finish:\n").append(screen).append("\n\n")
                append("Is the task really finished? Answer OK, or NOT DONE: <what is missing>.")
            },
        ),
    )

    private val NUMBERED = Regex("""^\s*(?:\d+[.)]|[-*•·])\s*""")
}
