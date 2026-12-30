package com.phoneuse.agent

import com.phoneuse.BuildConfig
import com.phoneuse.chat.HistoryBuilder
import com.phoneuse.i18n.tr
import com.phoneuse.i18n.Lang
import com.phoneuse.cards.CardSpec
import com.phoneuse.chat.ForgottenMemory
import com.phoneuse.chat.MemoryRef
import com.phoneuse.model.Citation
import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelException
import com.phoneuse.model.ModelTurn
import com.phoneuse.model.WebSearch
import com.phoneuse.model.WebSearchCall
import com.phoneuse.screen.CompressedScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

sealed interface AgentEvent {
    data object Thinking : AgentEvent
    data class Acting(val description: String) : AgentEvent
    /**
     * The text of a turn that also made tool calls. That text has already been streamed as [TextDelta]s, so
     * consumers must not render both.
     */
    data class Log(val text: String) : AgentEvent

    /**
     * A streamed fragment of the model's reply text. When a turn has both text and tool calls, the text arrives
     * as deltas AND again as [Log]; consumers must not render both.
     */
    data class TextDelta(val text: String) : AgentEvent

    /**
     * The model call is being retried: discard the [TextDelta]s and [Searching]s received since the last
     * [Thinking] or reset.
     */
    data object TextReset : AgentEvent

    /** Sent once per run, just before the first tool that acts on or reads the phone screen. */
    data object DeviceUse : AgentEvent
    /** A result card from show_card; it belongs to this run's reply. */
    data class Card(val card: CardSpec) : AgentEvent

    /**
     * The model ran one hosted web search; [queries] may be empty (e.g. it opened a page). [id] is the
     * response item id when known; count searches by it.
     */
    data class Searching(val queries: List<String>, val id: String? = null) : AgentEvent

    /** Web sources a turn's text cites, sent right after that turn's text; they belong to this run's reply. */
    data class Sources(val sources: List<Citation>) : AgentEvent

    /** remember saved a memory; the reply shows it with an undo button. */
    data class Remembered(val memory: MemoryRef) : AgentEvent

    /** forget removed a memory; the reply shows it with a button that puts it back. */
    data class Forgot(val memory: ForgottenMemory) : AgentEvent

    /**
     * Sent just before [Finished] when a device task ended with a successful finish, only in runs that keep app
     * tips (an [AgentLoop] with appTips): the app it mostly worked in, the steps taken there (never typed text)
     * and finish's [summary].
     */
    data class DeviceTaskDone(val packageName: String, val actions: List<String>, val summary: String = "") : AgentEvent

    /**
     * The screen a step was shown (JPEG, as the model saw it): the chat shows it as that step's thumbnail while
     * the run goes on, so the user can check each step by eye. Never written to the database.
     */
    data class Shot(val jpeg: ByteArray) : AgentEvent
    data class Usage(val step: Int, val inputTokens: Int, val outputTokens: Int, val millis: Long, val cachedTokens: Int = 0) : AgentEvent
    /**
     * [stayInApp]: the model's finish said the result is the other app on screen (see ReturnPolicy).
     * [loginWall]: the run stopped on a sign-in screen the user has to finish themselves: the app they were looking
     * at keeps the screen instead of the chat coming forward (see ReturnPolicy).
     */
    data class Finished(val summary: String, val stayInApp: Boolean = false, val loginWall: Boolean = false) : AgentEvent
    /**
     * [code]: the model error's code, when a model call is what failed. [reason]: why the run ended short, for the
     * report the user reads instead of the bare [message].
     */
    data class Failed(val message: String, val code: String? = null, val reason: StopReason? = null) : AgentEvent

    /**
     * A progress note for the user while the run works: a milestone of a long task, a sign-in wall it met. It is not
     * part of the answer: the chat shows it as one more step line.
     */
    data class Note(val text: String) : AgentEvent
    data object Cancelled : AgentEvent
}

/** Thread-safe mailbox for mid-task user instructions. */
class SteeringQueue {
    private val queue = ArrayList<String>()
    private var closed = false

    @Synchronized fun post(text: String): Boolean {
        if (closed) return false
        return queue.add(text)
    }

    @Synchronized fun drain(): List<String> = queue.toList().also { queue.clear() }

    /** A finish and an explicit send race here: either the run continues with the text or the sender keeps it. */
    @Synchronized fun closeIfEmpty(): Boolean {
        if (queue.isNotEmpty()) return false
        closed = true
        return true
    }

    @Synchronized fun close() { closed = true }

    /** Whether an instruction is waiting (it stays queued). */
    @Synchronized fun pending(): Boolean = queue.isNotEmpty()
}

/**
 * [instructions] is this run's system prompt (personalization included, see [AgentPrompt.build]); it and the tools
 * stay the same for every step so the prompt cache hits, and per-message context goes in [run]'s note instead.
 * [appTips] returns a note of earlier successful ways to work in an app, or null; it is asked once per app, the
 * first time the run sees that app's screen, and the note is added to the input right after.
 */
class AgentLoop(
    private val model: ModelClient,
    private val executor: ToolExecutor,
    private val steering: SteeringQueue,
    /**
     * How many steps one run may take. There is no cap by default ([Int.MAX_VALUE]): a long task runs until it is
     * finished or the user stops it. The loop still watches for a run that is going in circles (see
     * [STUCK_REPEAT_STEPS]) and tells the model to change its approach or check with the user, so "no limit" never
     * means "no way out". Tests pass a small number to check the stop path.
     */
    private val maxSteps: Int = Int.MAX_VALUE,
    private val instructions: String = AgentPrompt.INSTRUCTIONS,
    private val appTips: (suspend (packageName: String) -> String?)? = null,
    /**
     * The built-in guide of an app (see [com.phoneuse.playbook.KoreaApps]), asked once per app the first time the run
     * sees its screen; null = no guide is injected. It is separate from [appTips] so the knowledge travels with the
     * app rather than with the user's memory setting, and it costs no model call.
     */
    private val appGuide: ((String) -> String?)? = null,
    /** Receives each step's [StepTimings] (logged to logcat by the app); null = not measured. */
    private val onTimings: ((StepTimings) -> Unit)? = null,
    /** The fast helper model behind `delegate`; null = the tool is not offered and the main model does everything. */
    helperModel: ModelClient? = null,
    /**
     * Input size (characters of text and reasoning) above which older parts of the run are cut down (see
     * [compact]); about a third to half of the model's window, so a long task never reaches the limit.
     */
    private val inputBudgetChars: Int = INPUT_BUDGET_CHARS,
    /** Jitter for retry waits (tests pass a seeded one). */
    private val random: kotlin.random.Random = kotlin.random.Random.Default,
    /**
     * Where the run holds while the user takes the phone (the overlay's Pause, or their own touch on the screen);
     * null = no pause. It only ever holds between steps.
     */
    private val pause: PauseGate? = null,
    /** The step failures of this run, kept for its end (see com.phoneuse.memory.PostRunReflector); null = not kept. */
    private val learn: RunLearnings? = null,
    /**
     * What the run did, kept for its end: when it ends without finish, the runner reports how far it got from this
     * instead of a bare "stopped". Null = not tracked.
     */
    private val progress: RunProgress? = null,
    /**
     * Asked when the run fails twice in a row in an app: what earlier runs learned there (a pitfall and how it was
     * got past, related memories), as a note for the next step. Null = no such note.
     */
    private val onStuck: (suspend (packageName: String, error: String) -> String?)? = null,
    /**
     * Asked before a finish is accepted: true when the screen clearly does not show the result, so the run goes on
     * once with a note instead of ending on a wrong answer. Null = every finish is accepted.
     */
    private val finishCheck: (suspend (FinishCheck) -> Boolean)? = null,
    /**
     * The supervisor model at a reasoning level (Settings "지휘 하네스"): it plans a complex task once, is called back
     * when the worker is stuck and checks its finish (see [HarnessSession]). Null = no harness; the worker recovers by
     * itself with the effort raise of [StepEffort].
     */
    private val supervisorFor: ((String) -> ModelClient?)? = null,
    /** Settings "지휘관 추론 수준": what the supervisor's plan, correction and verification calls run at. */
    private val supervisorEffort: String = CommanderEffort.DEFAULT,
    /** The highest reasoning level the chosen provider accepts ([StepEffort.clamp]); null = all five. */
    private val effortCap: String? = null,
    /**
     * The fixed notes of this run that go at the end of its context (a direct route for the request, what to avoid in
     * the app): part of the dynamic tail, so the cached prefix in front of them never moves (see [PromptCacheLayout]).
     */
    private val startNote: String? = null,
    /**
     * The user's reasoning setting (Settings "추론 강도"); each step is raised from it by [StepEffort.of]. The
     * default is [StepEffort.NONE] (v0.0.78): reasoning left out of the request answered 2-3.5x faster than `minimal`
     * or `low` on the phone's server.
     */
    private val effort: String = StepEffort.NONE,
    /**
     * The client for one reasoning level, so an ordinary step can run cheaper than a recovering one; null = the single
     * [model] the run started with (tests and providers that take one effort only).
     */
    private val clientForLevel: ((String) -> ModelClient?)? = null,
) {
    private val helper = helperModel?.let { Helper(it, executor) }

    /**
     * The same step failing twice is not sent a third time (v0.0.74): the run is given the other ways in instead
     * (see [RerouteGuard]). One per run.
     */
    private val reroute = RerouteGuard()

    /**
     * An act that costs the user something (a payment, a booking, a send, a submission) is reported only after its
     * evidence was read (v0.0.74, see [VerifyGate]). One per run.
     */
    private val verify = VerifyGate()

    /** Prompt cache use of this run, logged at its end (see [PromptCacheLayout.CacheTracker]). */
    private val cache = PromptCacheLayout.CacheTracker()

    /** The harness's own line for the run log (its calls and tokens), set once the harness ran. */
    private var harnessLine: String? = null

    /** One client per reasoning level, made once per run (a step must not build a new HTTP client). */
    private val clients = HashMap<String, ModelClient>()

    /** The client of the step about to run ([clientForLevel]); null = [activeModel]. */
    private var stepModel: ModelClient? = null

    /** The client the next call goes to: [model], raised once by [escalate] when the run starts going in circles. */
    private var activeModel: ModelClient = model

    /**
     * The tools offered to the main model: delegate whenever there is a helper. It stays listed after the helper
     * fails (it then answers with an error), so the tool list, and with it the prompt cache, never changes mid-run.
     */
    private val tools = executor.specs.filter { it.name != "delegate" || helper != null }

    /**
     * Runs one user [message] on top of the earlier conversation [history]. With [observeFirst] the current
     * screen is added up front (side-button sheet); otherwise the model starts without one and the screen is
     * only read when a tool needs it. [images] are the photos attached to [message]; they go with the first
     * model call only. [attached] says the message carries attachments (photos or file text): content the user
     * did not write, so the run is marked as having seen third-party text (remember then saves only a guess).
     * [note] is per-message app context (the matching memories), sent as a developer message just before
     * [message] so the instructions stay the same and the prompt cache hits.
     *
     * Events are emitted synchronously: the collector has handled one (e.g. [AgentEvent.DeviceUse]) before the
     * loop moves on. Cancelling the collector cancels any in-flight model call or tool; the flow ends with
     * CancellationException.
     */
    fun run(
        history: List<InputItem>,
        message: String,
        observeFirst: Boolean,
        images: List<InputItem.UserImage> = emptyList(),
        attached: Boolean = images.isNotEmpty(),
        note: String? = null,
    ): Flow<AgentEvent> = flow {
        val failure = try {
            if (attached) executor.markThirdParty()
            // The user's own words, which a send's user_authorized is checked against once the run read other text.
            // A message with attachments may carry file text the user did not write, so it does not count.
            if (!attached) executor.userSaid(message)
            loop(history, message, observeFirst, images, note)
            return@flow
        } catch (e: CancellationException) {
            throw e
        } catch (e: ServiceUnavailableException) {
            // v0.0.78: the real cause, with the one button that opens Settings › 접근성.
            emit(AgentEvent.Card(accessibilityCard()))
            AgentEvent.Failed(tr("Accessibility service was turned off", "접근성 서비스가 꺼졌어요"))
        } catch (e: Fail) {
            AgentEvent.Failed(e.message, e.code, e.reason)
        } catch (e: Exception) {
            AgentEvent.Failed(tr("Error: ${e.message}", "오류: ${e.message}"))
        } finally {
            steering.close()
            cache.line()?.let { TRACE.info(it) }
            harnessLine?.let { TRACE.info(it) }
        }
        emit(failure)
    }

    private class Fail(
        override val message: String,
        val code: String? = null,
        val transient: Boolean = false,
        val reason: StopReason? = null,
        /** The model never started answering (TTFT timeout): allowed one resume, not [MAX_MODEL_RESUMES]. */
        val timeout: Boolean = false,
    ) : Exception(message)

    private suspend fun FlowCollector<AgentEvent>.loop(
        history: List<InputItem>,
        message: String,
        observeFirst: Boolean,
        images: List<InputItem.UserImage>,
        note: String?,
    ) {
        val input = ArrayList<InputItem>(history)
        note?.takeIf { it.isNotBlank() }?.let { input += InputItem.DeveloperText(it) }
        input += InputItem.UserText(message, images)
        // This run's route is kept from its first successful step: a request that finishes becomes one-tap again
        // (see MacroRecorderHub), and a run that does not finish leaves nothing behind.
        com.phoneuse.macro.MacroRecorderHub.cancel()
        // Where the newest full screen tree is in the input and that screen; older ones are cut to a one-line digest.
        // Only results that carry a screen (ToolResult.screen) count, never text that merely looks like one.
        var screenAt = -1
        var shownScreen: CompressedScreen? = null
        fun addOutput(item: InputItem, screen: CompressedScreen?) {
            if (screen != null) {
                shownScreen?.let { if (screenAt >= 0) input[screenAt] = elideScreen(input[screenAt], it) }
                screenAt = input.size
                shownScreen = screen
            }
            input += item
        }
        // Where the run has been: a revisited screen says so (facts for the model to judge, no rules).
        val journal = ScreenJournal()
        // v0.1.02 second brain: loop/oscillation/loading/scroll-end notes and the plan + confirmed-figure ledger.
        val brain = BrainAdvisor()
        // Screens whose consent / installer note was already sent (one note per screen, not every step).
        val brainNoted = HashSet<String>()
        fun annotate(output: String, step: Int, action: String, screen: CompressedScreen?): String {
            val seen = screen?.let { journal.revisit(step, action, it) } ?: return output
            return ScreenJournal.withNote(output, seen)
        }
        // The latest screen the model has seen; null until it has seen one.
        var current: CompressedScreen? = null
        var deviceUsed = false
        // The run changed something on the phone (not only read a screen): then a reply without finish is unfinished.
        var acted = false
        // v0.0.78: how many tool-less refusals were already sent back, and whether the accessibility card was shown.
        var unactedRefusals = 0
        var accessibilityCardShown = false
        // Replies that could not be read and text-only replies after acting: answered by continuing, not by stopping.
        var emptyReplies = 0
        var continues = 0
        // The run worked inside an app, instead of only opening one (see stayHonoured).
        var worked = false
        // Apps whose tips were already looked up, and the device actions taken in each app (for a new tip).
        val tipped = HashSet<String>()
        // Apps whose built-in guide was already added this run (one note per app, never repeated).
        val guided = HashSet<String>()
        val actions = LinkedHashMap<String, MutableList<String>>()
        // Failures in a row, steps that changed nothing and apps already given a note. The reasoning raise is per
        // step only (see StepEffort.of): a blocked step goes one level up and the next ordinary step is back at the
        // user's setting — nothing is pinned for the rest of the run.
        var consecutiveFailures = 0
        var unchanged = 0
        // How many unfinished finishes were sent back: a wrong "done" goes back to work, up to [MAX_FINISH_CHECKS].
        var finishChecks = 0
        val stuckNoted = HashSet<String>()
        // Sign-in walls: noted once per screen to the model (how to get past) and to the user (what the run does about
        // it); two steps later on the same wall it is asked to change the approach or hand over instead of tapping on.
        val wallsNoted = HashSet<Int>()
        var stepsOnWall = 0
        // v0.1.02: an auth prompt (fingerprint / passcode keypad / pattern / secure keyboard) is the user's own step.
        var authActive: AuthGate.Kind? = null
        suspend fun noteWall(screen: CompressedScreen?) {
            val auth = AuthGate.detect(screen)
            if (screen == null) {
                progress?.screen(null)
                stepsOnWall = 0
                authActive = null
                return
            }
            if (auth != null) {
                // The progress line keeps naming a biometric wall as before; a passcode pad has no wall kind.
                progress?.screen(if (auth == AuthGate.Kind.BIOMETRIC) LoginWall.Kind.BIOMETRIC else null)
                val authKey = ScreenJournal.fingerprint(screen) * 17 + auth.ordinal
                if (wallsNoted.add(authKey)) {
                    input += InputItem.UserText(AuthGate.note(auth, AuthGate.alternative(screen)))
                    emit(AgentEvent.Note(AuthGate.line(auth)))
                }
                authActive = auth
                stepsOnWall = 0
                return
            }
            if (authActive != null) {
                // The user passed the auth prompt: carry on from the same step.
                authActive = null
                input += InputItem.UserText(AuthGate.resumeNote())
            }
            val wall = LoginWall.detect(screen)
            progress?.screen(wall)
            if (wall == null) {
                stepsOnWall = 0
                return
            }
            val key = ScreenJournal.fingerprint(screen)
            if (wallsNoted.add(key)) {
                input += InputItem.UserText(LoginWall.note(wall))
                emit(AgentEvent.Note(LoginWall.line(wall)))
                stepsOnWall = 0
            } else if (++stepsOnWall >= STUCK_ON_WALL_STEPS && wallsNoted.add(key * 31 + 7)) {
                input += InputItem.UserText(LoginWall.stuckNote(wall))
            }
        }
        if (observeFirst) {
            emit(AgentEvent.DeviceUse)
            deviceUsed = true
            val observed = executor.observe()
            current = observed.screen ?: throw Fail(tr("Error: couldn't read the screen", "오류: 화면을 읽지 못했어요"), reason = StopReason.ERROR)
            journal.revisit(0, "start", observed.screen)
            addOutput(InputItem.UserText(observed.output), observed.screen)
            observed.screenshot?.let { addImage(input, it) }
            addTips(input, observed.screen, tipped)
            addGuide(input, observed.screen, guided)
            noteWall(current)
            brain.screenSeen(0, current)
        }

        // Where each step's items start in the input (for compaction: the last few steps are kept whole).
        val stepStarts = ArrayList<Int>()

        // The harness (see HarnessSession): one plan for a request worth one, a correction when the worker is stuck,
        // and one check of its finish. Without a supervisor this is null and nothing changes.
        val harness = supervisorFor?.let {
            HarnessSession(it, message, TaskComplexity.of(message), commander = supervisorEffort, cap = effortCap)
        }

        // The run's fixed dynamic notes go last, after the conversation and the first screen, and stay there.
        startNote?.let { PromptCacheLayout.append(input, it) }

        if (harness != null && harness.wantsPlan) {
            emit(AgentEvent.Acting(tr("Making a plan", "계획 세우는 중")))
            harness.makePlan(current)?.note()?.let { PromptCacheLayout.append(input, it) }
            harnessLine = harness.summaryLine()
        }

        /**
         * Cuts down everything before the last [keepSteps] steps: the model's older reasoning is dropped, and older
         * tool results other than screens and the latest plan are cut to their first lines. It runs rarely and in
         * one large cut (only when the input passed the budget, down to well below it), so the cached prompt
         * prefix stays the same between cuts. Returns whether anything changed.
         */
        fun compact(keepSteps: Int): Boolean {
            val keepFrom = stepStarts.getOrNull(stepStarts.size - keepSteps) ?: return false
            val names = input.filterIsInstance<InputItem.FunctionCall>().associate { it.callId to it.name }
            val lastPlan = input.indexOfLast { it is InputItem.FunctionOutput && names[it.callId] == PlanModule.NAME }
            val out = ArrayList<InputItem>(input.size)
            val moved = IntArray(input.size + 1)
            var changed = false
            for ((i, item) in input.withIndex()) {
                moved[i] = out.size
                if (i >= keepFrom || i == lastPlan || i == screenAt) {
                    out += item
                    continue
                }
                when {
                    item is InputItem.Reasoning -> changed = true
                    item is InputItem.FunctionOutput && item.output.length > TRIM_HEAD_CHARS + TRIMMED.length -> {
                        out += item.copy(output = head(item.output, TRIM_HEAD_CHARS) + TRIMMED)
                        changed = true
                    }
                    else -> out += item
                }
            }
            moved[input.size] = out.size
            if (!changed) return false
            if (screenAt >= 0) screenAt = moved[screenAt]
            for (k in stepStarts.indices) stepStarts[k] = moved[stepStarts[k]]
            input.clear()
            input.addAll(out)
            return true
        }

        /** When the input passed the budget: compacts it to well below, keeping as many recent steps as that allows. */
        fun trimToBudget() {
            if (inputSize(input) <= inputBudgetChars) return
            var keep = KEEP_STEPS
            while (keep >= MIN_KEEP_STEPS) {
                compact(keep)
                if (inputSize(input) <= inputBudgetChars * TRIM_TARGET) return
                keep /= 2
            }
        }

        var step = 0
        // The screen of the last step may still change (see Speculation); the next model call watches it.
        var watch: ScreenWatch? = null
        var overflowRetried = false
        // The last step that ran, and its result: what the next decision is judged by (see [SimpleStep]).
        var lastTool: String? = null
        var lastOutput: String? = null
        while (true) {
            // The user took the phone: hold here, then go on from whatever screen they left behind.
            if (pause?.await() == true) {
                // An instruction typed on the paused overlay comes before the screen it is about.
                addSteering(input)
                executor.refreshAfterUser()
                executor.observe().let { observed ->
                    observed.screen?.let { current = it }
                    addOutput(InputItem.UserText(RESUMED + observed.output.removePrefix("# Screen\n")), observed.screen)
                }
            }
            addSteering(input)
            if (step >= maxSteps) throw Fail(tr("Step limit exceeded", "단계 한도 초과"), reason = StopReason.STEP_LIMIT)
            step++
            // The worker is stuck (two steps of evidence): the supervisor gets one call to say what to do instead.
            if (harness != null && harness.escalationDue(step)) {
                val note = harness.escalate(step, current)
                harnessLine = harness.summaryLine()
                if (note != null) {
                    emit(AgentEvent.Acting(tr("Supervisor is stepping in", "상위 모델이 개입")))
                    PromptCacheLayout.append(input, note)
                }
            }
            progress?.step(step)
            emit(AgentEvent.Thinking)
            trimToBudget()

            val started = System.nanoTime()
            var restarts = 0
            var resumes = 0
            var timeoutResumes = 0
            // What this step needs (see StepEffort.of): the user's setting (NONE by default), one level up only when
            // the run is really blocked or just did something risky, back to the setting on the next step; all inside
            // what the provider takes ([StepEffort.clamp]). Nothing is raised for the rest of the run.
            // A mechanical step that came back OK onto a short screen is plainly simple: no reasoning at all
            // (StepEffort.NONE, never MINIMAL — v0.0.78) whatever the setting.
            val simpleStep = consecutiveFailures == 0 && unchanged == 0 && restarts == 0 && resumes == 0 &&
                SimpleStep.of(lastTool, lastOutput, current)
            // A scroll through a plain list, a wait or a key press is the plainest step there is: no thinking at all.
            val trivialStep = SimpleStep.trivial(lastTool) && simpleStep
            val wanted = StepEffort.of(
                effort, planning = step == 1 && harness?.plan != null,
                recovering = consecutiveFailures > 0 || unchanged > 0 || restarts > 0 || resumes > 0,
                complex = message.length >= TaskComplexity.LONG_CHARS, risky = executor.takeRisk() != null,
                blocked = StepEffort.blocked(consecutiveFailures, unchanged),
                simple = simpleStep,
                trivial = trivialStep,
            )
            val stepEffort = StepEffort.clamp(wanted, effortCap)
            stepModel = clientForLevel?.let { factory ->
                clients.getOrPut(stepEffort) {
                    try {
                        factory(stepEffort) ?: activeModel
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        activeModel
                    }
                }
            }
            var turn: ModelTurn
            while (true) {
                val next = try {
                    streamTurn(input, watch.takeIf { restarts < Speculation.MAX_RESTARTS })
                } catch (e: Overflow) {
                    // Too long for the model after all: cut down to the last couple of steps and try once more.
                    if (overflowRetried || !compact(MIN_KEEP_STEPS)) throw Fail(ModelRetry.message(e.error), reason = StopReason.MODEL_ERROR)
                    overflowRetried = true
                    continue
                } catch (e: Fail) {
                    // A call that broke off (network, a stream cut) is sent again instead of ending the task. A server
                    // that never started answering (TTFT timeout, v0.0.78) gets one quick re-send, not ten: a dead
                    // lane must not hold the screen for minutes.
                    val canResume = if (e.timeout) timeoutResumes < MAX_TIMEOUT_RESUMES else resumes < MAX_MODEL_RESUMES
                    if (e.transient && canResume) {
                        if (e.timeout) timeoutResumes++ else resumes++
                        emit(AgentEvent.TextReset)
                        delay(RESUME_DELAY_MS)
                        continue
                    }
                    throw e
                }
                if (next != null) {
                    turn = next
                    break
                }
                // The screen changed after the model was sent it: show the new one and ask again.
                restarts++
                val observed = executor.observe()
                observed.screen?.let { current = it }
                addOutput(InputItem.UserText(SCREEN_CHANGED + observed.output.removePrefix("# Screen\n")), observed.screen)
                watch = executor.takeWatch()
            }
            watch = null
            // Attached photos go with the first model call only; later steps carry the model's own reading of them.
            if (step == 1) dropAttachedImages(input)
            val millis = (System.nanoTime() - started) / 1_000_000
            turn.usage?.let {
                emit(AgentEvent.Usage(step, it.inputTokens, it.outputTokens, millis, it.cachedTokens))
                cache.add(it)
            }
            val timing = StepTimings(
                step, millis, turn.firstByteMs, turn.firstOutputMs, turn.usage?.inputTokens,
                instructions.length + textSize(input), restarts = restarts, effort = stepEffort,
                cachedTokens = turn.usage?.cachedTokens ?: 0,
            )
            executor.clock.reset()
            val toolsStarted = System.nanoTime()
            val toolNames = ArrayList<String>()
            fun reportTimings() {
                val report = onTimings ?: return
                val c = executor.clock
                report(
                    timing.copy(
                        tools = toolNames, toolMs = (System.nanoTime() - toolsStarted) / 1_000_000,
                        settleMs = c.settleMs, settle = c.settle, readMs = c.readMs, shotMs = c.shotMs,
                        screenChars = c.screenChars,
                    ),
                )
            }
            if (turn.citations.isNotEmpty()) {
                executor.markThirdParty()
                emit(AgentEvent.Sources(turn.citations))
            }

            stepStarts += input.size
            if (turn.calls.isEmpty()) {
                reportTimings()
                // An empty reply is a fault (a response we failed to read), never a silent success: ask again.
                val text = turn.text
                if (text == null) {
                    if (emptyReplies < MAX_EMPTY_REPLIES) {
                        emptyReplies++
                        input += turn.reasoning
                        input += InputItem.UserText(EMPTY_REPLY)
                        continue
                    }
                    throw Fail(tr("Error: the model's reply was empty. Please try again", "오류: 모델 답이 비어 있어요. 다시 시도해 주세요"), reason = StopReason.MODEL_ERROR)
                }
                // The user wrote while this answer was being written: it goes on with the new instruction.
                if (!steering.closeIfEmpty()) {
                    input += turn.reasoning
                    emit(AgentEvent.Log(text))
                    input += InputItem.AssistantText(text)
                    continue
                }
                // The run already acted on the phone and now answered in text without finish: the task is not over.
                if (acted && continues < MAX_CONTINUES) {
                    continues++
                    input += turn.reasoning
                    emit(AgentEvent.Log(text))
                    input += InputItem.AssistantText(text)
                    input += InputItem.UserText(KEEP_GOING)
                    continue
                }
                // v0.0.78: a phone task answered with words alone before any device action — "이 환경에서는 조작할
                // 수 없어", "직접 신청하세요" — is not an answer (the model hallucinated exactly that on
                // 카카오방문택배신청 while every phone tool was in its list). Send it back to use the tools; when
                // the accessibility service really is off, tell it the real cause and show the one button that
                // opens Settings › 접근성.
                val ready = executor.deviceReady()
                if (!acted && unactedRefusals < MAX_UNACTED_NUDGES && PhoneTaskGuard.needsToolNudge(message, text)) {
                    unactedRefusals++
                    if (!ready && !accessibilityCardShown) {
                        accessibilityCardShown = true
                        emit(AgentEvent.Card(accessibilityCard()))
                    }
                    input += turn.reasoning
                    emit(AgentEvent.Log(text))
                    // The refusal that streamed must not stay on screen as if it were the answer.
                    if (turn.text != null) emit(AgentEvent.TextReset)
                    input += InputItem.AssistantText(text)
                    input += InputItem.UserText(PhoneTaskGuard.nudge(ready))
                    continue
                }
                // Still a guessed phone limitation after the nudges while the service really is off: show the
                // true state (and the button), never the invented reason.
                val replyText = if (!ready && PhoneTaskGuard.needsToolNudge(message, text)) {
                    if (!accessibilityCardShown) {
                        accessibilityCardShown = true
                        emit(AgentEvent.Card(accessibilityCard()))
                    }
                    PhoneTaskGuard.accessibilityOff()
                } else if (text.isBlank()) {
                    progress?.summary() ?: text
                } else {
                    text
                }
                emit(
                    AgentEvent.Finished(
                        replyText,
                        loginWall = LoginWall.detect(current) != null,
                    ),
                )
                return
            }
            // The model's own reasoning goes back in, so the next step remembers its plan and what it tried.
            input += turn.reasoning
            if (turn.text != null) {
                emit(AgentEvent.Log(turn.text))
                input += InputItem.AssistantText(turn.text)
            }
            val runs = runnable(turn.calls)
            // The calls that never touch this screen (a search, a mailbox or calendar read, the PC) start now, beside
            // the action, and are waited for where their result is needed: a lookup and a tap then cost one trip.
            val beside = CoroutineScope(currentCoroutineContext() + Dispatchers.IO)
            val ahead = HashMap<InputItem.FunctionCall, CompletableDeferred<ToolResult>>()
            for (call in runs) {
                if (!ParallelCalls.safe(call.name) || call.name == "delegate") continue
                // A step already failed twice: it is answered with the other routes, never run.
                if (reroute.block(call, current?.packageName) != null) continue
                val done = CompletableDeferred<ToolResult>()
                ahead[call] = done
                beside.launch {
                    done.complete(runCatching { executor.execute(call, current) }.getOrElse { e ->
                        if (e is CancellationException) throw e
                        ToolResult("ERROR: " + (e.message ?: e.javaClass.simpleName), null, null, null)
                    })
                }
            }
            var ended = false
            for (call in turn.calls) {
                // Parallel calls exist so a plan update or data lookups can ride along with the action; any other
                // screen action after the first is sent back unrun, since it was chosen on a screen that is gone.
                // After a finish that the user's new instruction overrode, the rest of the turn is not run either.
                if (ended || runs.none { it === call }) {
                    input += call
                    addOutput(InputItem.FunctionOutput(call.callId, if (ended) AFTER_FINISH else ONE_ACTION), null)
                    continue
                }
                if (!deviceUsed && (call.name in ToolExecutor.DEVICE_TOOLS || call.name == "delegate")) {
                    // Before the helper's first look as well: the touch blocker and the service check come first.
                    emit(AgentEvent.DeviceUse)
                    deviceUsed = true
                }
                if (call.name in WORK_TOOLS) worked = true
                if (call.name in ToolExecutor.DEVICE_TOOLS && call.name !in READ_ONLY_TOOLS) acted = true
                // finish is reported once, by the Finished event below; a card shows itself.
                val description = describe(call, current)
                val tipDescription = if (Lang.korean) description else describe(call, current, korean = true)
                if (call.name !in QUIET_TOOLS) emit(AgentEvent.Acting(description))

                val screenBefore = current
                val before = current?.packageName
                toolNames += call.name
                if (call.name == "delegate" && helper != null) {
                    input += call
                    if (!helper.available) {
                        addOutput(InputItem.FunctionOutput(call.callId, HELPER_DOWN), null)
                        continue
                    }
                    val r = runHelper(helper, call, step)
                    addOutput(InputItem.FunctionOutput(call.callId, annotate(Helper.output(r), step, description, r.screen)), r.screen)
                    r.screen?.let { current = it }
                    continue
                }
                if (pause?.await() == true) {
                    // The phone was the user's while this call was being decided: it was chosen on a screen that
                    // may be gone, so nothing is run and the model gets the screen the user left behind.
                    executor.refreshAfterUser()
                    val observed = executor.observe()
                    current = observed.screen
                    input += call
                    addOutput(InputItem.FunctionOutput(call.callId, RESUMED + observed.output.removePrefix("# Screen\n")), observed.screen)
                    // What they typed while it held: after the call's output, so the call keeps its own answer.
                    addSteering(input)
                    continue
                }
                val blocked = reroute.block(call, current?.packageName)
                val result = if (blocked != null) {
                    input += call
                    addOutput(InputItem.FunctionOutput(call.callId, blocked), null)
                    continue
                } else {
                    ahead[call]?.await() ?: executor.execute(call, current)
                }
                // Debug builds only: arguments and outputs carry typed text, messages and screen contents.
                if (BuildConfig.DEBUG) {
                    TRACE.info("step=$step call=${call.name} args=${call.argumentsJson.take(300)} -> ${result.output.take(1500).replace('\n', '|')}")
                }
                // The user wrote while the run was finishing: it goes on with the new instruction instead.
                val overridden = result.finishedSummary != null && !steering.closeIfEmpty()
                val output = if (overridden) NOT_FINISHED else result.output
                // What the next decision is judged by: a mechanical step that came back clean can be a simple one.
                lastTool = call.name
                lastOutput = output
                val previousPrint = shownScreen?.let { ScreenJournal.fingerprint(it) }
                input += call
                addOutput(InputItem.FunctionOutput(call.callId, annotate(output, step, description, result.screen)), result.screen)
                result.screenshot?.let {
                    // The screen is the one the model is already looking at: another copy only costs time and tokens.
                    // An explicit screenshot is always added: the model asked to look again (a video, a canvas).
                    val unchanged = !asksForPicture(call) && result.screen != null && previousPrint != null &&
                        ScreenJournal.fingerprint(result.screen) == previousPrint
                    if (!unchanged) addImage(input, it)
                    // What the step saw, for the chat's step thumbnails (memory only, never stored).
                    emit(AgentEvent.Shot(it))
                }
                result.screen?.let { current = it }
                // A scroll that moved the screen far more than a smooth step (a list that reset, a form redrawn): the
                // model is told to check the choice it just made, and the run's report keeps it.
                if (result.screen != null && call.name in SCROLL_TOOLS &&
                    SmoothScroll.jumpDetected(screenBefore, result.screen)
                ) {
                    progress?.jumped()
                    emit(AgentEvent.Note(tr("The screen jumped in one go · checking the earlier choice is still there", "화면이 한 번에 크게 넘어갔어요 · 아까 고른 값이 그대로인지 확인할게요")))
                    input += InputItem.UserText(JUMP_NOTE)
                }
                result.card?.let { emit(AgentEvent.Card(it)) }
                result.remembered?.let { emit(AgentEvent.Remembered(it)) }
                result.forgotten?.let { emit(AgentEvent.Forgot(it)) }
                // What this step taught the run: a failure (and, once something works, how it was got past), and a
                // pitfall note the next time the same app fails twice in a row.
                val stepPackage = result.screen?.packageName ?: current?.packageName ?: before
                val failedStep = result.output.startsWith("ERROR") || result.output.startsWith("CANCELLED")
                // A guide step pointed at the screen instead of acting (v0.0.75): nothing was pressed, so it is not a
                // failure to learn from, not a repeated dead tap, and — above all — not evidence that a payment, a send
                // or a booking happened. [VerifyGate] would otherwise owe the run a receipt for a button nobody pressed.
                val guideStep = ToolExecutor.wasGuide(result.output)
                progress?.let { p ->
                    p.action(description, stepPackage)
                    if (failedStep) p.failed(result.output)
                    if (call.name == PlanModule.NAME) {
                        val args = try {
                            Json.parseToJsonElement(call.argumentsJson) as? JsonObject
                        } catch (e: Exception) {
                            null
                        }
                        PlanModule.progress(args)?.let { (done, total) -> p.plan(done, total, PlanModule.current(args)) }
                    }
                }
                // The same step's second failure ends that route (reroute), and an act that cost something now owes
                // the run its evidence before any "done" (verify).
                reroute.after(call, stepPackage ?: current?.packageName, failedStep)
                if (!guideStep) verify.observe(call.name, description, result.output, failedStep)
                if (result.screen != null) noteWall(result.screen)
                // v0.1.02 second brain: loop / oscillation / loading / scroll-end notes, the consent-sheet and
                // installer notes, and the plan + confirmed-figure ledger. Facts and advice only; nothing acts.
                if (!guideStep && call.name != "finish" && result.finishedSummary == null) {
                    for (note in brain.onStep(step, call.name, result.output, screenBefore, result.screen)) {
                        input += InputItem.UserText(note)
                    }
                    result.screen?.let { screen ->
                        val fp = ScreenJournal.fingerprint(screen)
                        ConsentSheet.note(screen)?.let {
                            if (brainNoted.add("consent|$fp")) input += InputItem.UserText(it)
                        }
                        InstallerGate.detect(screen)?.let { kind ->
                            if (brainNoted.add("installer|${kind.ordinal}|$fp")) input += InputItem.UserText(InstallerGate.note(kind))
                        }
                    }
                    brain.stateNote(step)?.let { input += InputItem.UserText(it) }
                }
                if (call.name == PlanModule.NAME) brain.onPlan(call.argumentsJson)
                if (learn != null && !guideStep) {
                    if (failedStep) learn.fail(stepPackage, description, result.output) else learn.pass(stepPackage, description)
                }
                consecutiveFailures = if (failedStep) consecutiveFailures + 1 else 0
                val sameScreen = result.screen != null && previousPrint != null && ScreenJournal.fingerprint(result.screen) == previousPrint
                unchanged = if (sameScreen && !guideStep) unchanged + 1 else 0
                // v0.0.55 (AntiMisfire rule 1): a touch that left the screen exactly as it was is told out loud right
                // away, not only after a long unchanged streak: the model must not quietly repeat the same dead tap.
                if (sameScreen && !guideStep && call.name in TOUCH_TOOLS && unchanged <= WARNED_UNCHANGED_STEPS) {
                    input += InputItem.UserText(AntiMisfire.unchangedWarning())
                }
                // No step cap: a run that circles on one unchanged screen is the one case that could go on forever.
                // Every [STUCK_REPEAT_STEPS] such steps the model is told plainly and pointed at the user.
                if (unchanged > 0 && unchanged % STUCK_REPEAT_STEPS == 0) {
                    input += InputItem.UserText(
                        "The screen has not changed for $unchanged steps. Stop repeating what is not working: take a " +
                            "different route (another element, the app's search, a deep link, another app) or call " +
                            "ask_user to ask the user what to do now.",
                    )
                }
                // The supervisor is told what the steps did, so its correction fits the worker's actual trouble.
                if (call.name in ToolExecutor.DEVICE_TOOLS && !guideStep) harness?.observe(description, result.output, sameScreen)
                if (failedStep && consecutiveFailures >= EffortPolicy.FAILURES && onStuck != null && stepPackage != null &&
                    stuckNoted.add(stepPackage)
                ) {
                    val note = try {
                        onStuck(stepPackage, result.output)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    note?.takeIf { it.isNotBlank() }?.let { input += InputItem.UserText(it) }
                }
                if (appTips != null && call.name in TIP_ACTIONS &&
                    !result.output.startsWith("ERROR") && !result.output.startsWith("CANCELLED")
                ) {
                    // Opening an app counts for the app it opened; other actions for the app they acted in.
                    val pkg = if (call.name == "open_app" || call.name == "open_uri") current?.packageName else before
                    val stepText = tipStep(call, screenBefore, tipDescription)
                    if (pkg != null && pkg !in NO_TIP_PACKAGES && stepText != null) actions.getOrPut(pkg) { ArrayList() } += stepText
                }
                addTips(input, result.screen, tipped)
                addGuide(input, result.screen, guided)
                if (appTips != null && result.finishedSummary != null && result.finishedOk && !overridden) {
                    // The app with the most actions; the later one on a tie.
                    actions.entries.toList().asReversed().maxWithOrNull(compareBy { it.value.size })
                        ?.let { (pkg, list) -> emit(AgentEvent.DeviceTaskDone(pkg, list.toList(), result.finishedSummary)) }
                }
                if (result.finishedSummary != null) {
                    if (overridden) {
                        ended = true
                        continue
                    }
                    // Before a finish is accepted, asked again and again (only for a run that really acted): does
                    // the screen clearly say it is not done? Then the run goes on with the note instead of ending
                    // wrongly. One check that passed and a second that gave up was how a half-done task ended: it is
                    // refused up to [MAX_FINISH_CHECKS] times, and the bound keeps a screen that never shows the
                    // result from looping for ever.
                    // A payment, a send, a booking or a submission is not reported from the button it pressed: the
                    // run is sent to the history screen that proves it (v0.0.74).
                    val verifyNote = verify.refusal(result.finishedOk)
                    if (verifyNote != null) {
                        input += InputItem.UserText(verifyNote)
                        continue
                    }
                    if (finishChecks < MAX_FINISH_CHECKS && finishCheck != null && acted && result.finishedOk) {
                        finishChecks++
                        val doubt = try {
                            finishCheck(
                                FinishCheck(
                                    result.finishedSummary, result.finishedOk, result.screen ?: current,
                                    result.screenshot, acted = true,
                                ),
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            false
                        }
                        if (doubt) {
                            input += InputItem.UserText(FINISH_DOUBT)
                            continue
                        }
                    }
                    // The supervisor checks the finish of a long device task once: a wrong "done" costs an extra
                    // step here, while a missed verification costs the user a task that was never carried out.
                    if (harness != null && result.finishedOk && worked && harness.verifyDue()) {
                        val verdict = harness.verify(result.finishedSummary, result.screen ?: current)
                        harnessLine = harness.summaryLine()
                        if (verdict != null && !verdict.ok) {
                            emit(AgentEvent.Acting(tr("Supervisor is checking the result", "상위 모델이 결과를 검증")))
                            PromptCacheLayout.append(
                                input,
                                "[Supervisor] The task is NOT finished yet: " + verdict.reason.orEmpty() +
                                    "\nFix that, check the end state on the screen, then call finish again with the real result.",
                            )
                            continue
                        }
                    }
                    reportTimings()
                    // A request that finished on the phone is a route the user can ask for again in one tap.
                    if (result.finishedOk && acted) {
                        val macro = com.phoneuse.macro.MacroRecorderHub.commit(message)
                        if (macro != null && com.phoneuse.macro.MacroStore.current().all().size >= com.phoneuse.macro.MacroStore.MAX_MACROS) {
                            com.phoneuse.macro.MacroStore.current().all().lastOrNull()?.let {
                                com.phoneuse.macro.MacroStore.current().delete(it.id)
                            }
                        }
                        if (macro != null) com.phoneuse.macro.MacroStore.current().save(macro)
                    }
                    // The model's stay_in_app is not taken on its word: a game it finished or a form it filled is
                    // not something the user stays to watch, so after working in an app only live media or a call keeps it.
                    val stayHonoured = result.stayInApp && (!worked || executor.playingOrInCall())
                    // A run that stopped on a sign-in screen leaves it to the user: they finish the sign-in right
                    // there, so the chat does not take the screen from them (see ReturnPolicy).
                    val onLoginWall = LoginWall.detect(result.screen ?: current) != null
                    emit(
                        AgentEvent.Finished(
                            if (result.finishedSummary.isBlank()) progress?.summary() ?: result.finishedSummary else result.finishedSummary,
                            stayHonoured,
                            loginWall = onLoginWall,
                        ),
                    )
                    return
                }
            }
            watch = executor.takeWatch()
            reportTimings()
            // A long task tells the user where it is, in one line, every so often.
            if (progress != null && step % PROGRESS_EVERY_STEPS == 0 && progress.actionCount > 0) {
                emit(AgentEvent.Note(progress.milestone()))
            }
        }
    }

    /**
     * Adds the user's instructions sent while the run works, as user messages; they count as the user's words.
     *
     * Every instruction is also kept for the rest of the run and given back as one list of everything asked so far,
     * so an instruction sent at step 3 still holds at step 90: the run never treats an earlier addition as done just
     * because the next one arrived, and it does not finish while something on the list is still open.
     */
    private fun addSteering(input: MutableList<InputItem>) {
        val added = steering.drain()
        if (added.isEmpty()) return
        for (text in added) {
            allSteering += text
            executor.userSaid(text)
            progress?.steering(text)
            input += InputItem.UserText(STEERING_PREFIX + text)
        }
        if (allSteering.size > 1) {
            input += InputItem.UserText(
                STEERING_ALSO +
                    allSteering.mapIndexed { i, t -> "${i + 1}) $t" }.joinToString(" "),
            )
        }
    }

    /** Every instruction the user sent while this run was working, in the order it came. */
    private val allSteering = ArrayList<String>()

    /** Characters of text and reasoning in [input] (images not counted), for the trim budget. */
    private fun inputSize(input: List<InputItem>): Int = textSize(input) + input.sumOf {
        if (it is InputItem.Reasoning) ((it.raw["encrypted_content"] as? JsonPrimitive)?.content?.length ?: it.raw.toString().length) else 0
    }

    /** The first [max] characters of [s], never ending in half of a surrogate pair. */
    private fun head(s: String, max: Int): String {
        val cut = s.take(max)
        return if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut.dropLast(1) else cut
    }

    /** Whether [call] itself asked to see the picture (the screenshot tool, or get_screen with screenshot/grid). */
    private fun asksForPicture(call: InputItem.FunctionCall): Boolean {
        if (call.name == "screenshot") return true
        if (call.name != "get_screen") return false
        val args = try {
            Json.parseToJsonElement(call.argumentsJson) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return false
        return runCatching { args.bool("screenshot") == true || args.bool("grid") == true }.getOrDefault(false)
    }

    /** Runs [call] (a delegate) on [helper], showing each helper action as a progress line. */
    private suspend fun FlowCollector<AgentEvent>.runHelper(helper: Helper, call: InputItem.FunctionCall, step: Int): Helper.Result {
        val args = try {
            Json.parseToJsonElement(call.argumentsJson) as? JsonObject
        } catch (e: Exception) {
            null
        }
        val task = (args?.get("task") as? JsonPrimitive)?.content
        if (task.isNullOrBlank()) return Helper.Result(false, "ERROR: task required", null, 0, 0)
        val doneWhen = (args["done_when"] as? JsonPrimitive)?.content
        val steps = ((args["max_steps"] as? JsonPrimitive)?.content?.toIntOrNull() ?: Helper.DEFAULT_STEPS)
            .coerceIn(1, Helper.MAX_STEPS)
        emit(AgentEvent.Acting(tr("Quick helper: ${task.take(60)}", "빠른 도우미: ${task.take(60)}")))
        return helper.run(
            task, doneWhen, steps,
            onAction = { c, screen -> emit(AgentEvent.Acting("⚡ " + describe(c, screen))) },
            onUsage = { u -> emit(AgentEvent.Usage(step, u.inputTokens, u.outputTokens, 0)) },
            interrupted = { steering.pending() },
            random = random,
        )
    }

    /** The text of an item that can carry a screen tree (a tool result or the first observation). */
    private fun screenText(item: InputItem): String? = when (item) {
        is InputItem.FunctionOutput -> item.output
        is InputItem.UserText -> item.text
        else -> null
    }

    /** [item] with [screen]'s tree replaced by its one-line digest; the result line before it stays. */
    private fun elideScreen(item: InputItem, screen: CompressedScreen): InputItem {
        val text = screenText(item) ?: return item
        // The step's Δ line at the end goes with the tree: it described that action, not this screen.
        val at = text.lastIndexOf("\n\n" + ScreenJournal.DELTA_MARK)
        val body = if (at >= 0) text.substring(0, at) else text
        val tree = screen.text
        if (tree.isEmpty() || !body.endsWith(tree)) return item
        val cut = body.dropLast(tree.length).replace(CANDIDATE_BLOCK, "") + ScreenJournal.digest(screen)
        return when (item) {
            is InputItem.FunctionOutput -> item.copy(output = cut)
            is InputItem.UserText -> item.copy(text = cut)
            else -> item
        }
    }

    /** Characters of text in [input] (images not counted), for the timing log. */
    private fun textSize(input: List<InputItem>): Int = input.sumOf {
        when (it) {
            is InputItem.UserText -> it.text.length
            is InputItem.AssistantText -> it.text.length
            is InputItem.DeveloperText -> it.text.length
            is InputItem.FunctionCall -> it.argumentsJson.length
            is InputItem.FunctionOutput -> it.output.length
            is InputItem.UserImage -> 0
            is InputItem.Reasoning -> 0
        }
    }

    /**
     * Calls the model while forwarding its text deltas as [AgentEvent.TextDelta]. The callback may run on another
     * thread and cannot emit, so deltas (and [AgentEvent.Searching]) go through a channel that this coroutine
     * drains; all of a turn's deltas are emitted before the turn is returned. A retry after deltas were sent
     * emits [AgentEvent.TextReset], in order.
     */
    /**
     * One model call, streaming its text and searches as events. With [watch], the live screen is compared with the
     * one the model was sent for [ScreenWatch.windowMs]; if it changes within that time, the call is cancelled and this
     * returns null (the caller shows the new screen and asks again).
     */
    private suspend fun FlowCollector<AgentEvent>.streamTurn(input: List<InputItem>, watch: ScreenWatch?): ModelTurn? = coroutineScope {
        val events = Channel<AgentEvent>(Channel.UNLIMITED)
        val streamed = AtomicBoolean(false)
        val changed = AtomicBoolean(false)
        val watching = AtomicBoolean(watch != null)
        val turn = async {
            try {
                callModel(
                    input,
                    onTextDelta = {
                        streamed.set(true)
                        events.trySend(AgentEvent.TextDelta(it))
                    },
                    onSearch = {
                        // Search results are text the user did not write (see ToolExecutor.markThirdParty).
                        executor.markThirdParty()
                        streamed.set(true)
                        events.trySend(AgentEvent.Searching(it.queries, it.id))
                    },
                    onRetry = { if (streamed.getAndSet(false)) events.trySend(AgentEvent.TextReset) },
                )
            } finally {
                events.close()
            }
        }
        // The live text's hash last found to match the shown screen apart from digits (a ticking clock).
        var same = watch?.hash
        /** Whether the live screen differs from the one shown, digits aside; null when it cannot be read. */
        suspend fun differs(w: ScreenWatch): Boolean? {
            val live = executor.liveScreenHash() ?: return null
            if (live == w.hash || live == same) return false
            val print = w.print ?: return true
            if (executor.liveFingerprint() != print) return true
            same = live
            return false
        }
        val watcher = watch?.let { w ->
            launch {
                withTimeoutOrNull(w.windowMs) {
                    // Check at growing intervals (v0.0.78: 50 ms → 120 ms, not 15 → 45: a tree read every 15 ms
                    // hammered the operated app's accessibility binder and made it stutter). A change must be seen
                    // on [Speculation.CONFIRM_POLLS] consecutive checks, so a single transient frame cannot cancel
                    // the call; and once the model has started streaming its answer it is never cancelled.
                    var iteration = 0
                    var streak = 0
                    while (true) {
                        val wait = Speculation.pollDelay(iteration++)
                        if (wait > 0) delay(wait)
                        if (streamed.get()) break
                        val d = differs(w) ?: break
                        if (d) {
                            streak++
                            if (streak >= Speculation.CONFIRM_POLLS) {
                                changed.set(true)
                                turn.cancel()
                                break
                            }
                        } else {
                            streak = 0
                        }
                    }
                }
                watching.set(false)
            }
        }
        for (event in events) emit(event)
        val result = try {
            turn.await()
        } catch (e: CancellationException) {
            // Only the watcher's own cancel is absorbed; a Stop that lands at the same moment still stops the run.
            if (!changed.get() || !isActive) throw e
            null
        } finally {
            watcher?.cancel()
        }
        // Still inside the window: one last look before acting on what the model decided.
        if (result != null && watch != null && watching.get()) {
            if (differs(watch) == true) changed.set(true)
        }
        if (changed.get()) {
            if (streamed.get()) emit(AgentEvent.TextReset)
            null
        } else {
            result
        }
    }


    private suspend fun callModel(
        input: List<InputItem>,
        onTextDelta: (String) -> Unit,
        onSearch: (WebSearchCall) -> Unit,
        onRetry: () -> Unit,
    ): ModelTurn = try {
        ModelRetry.call(onRetry, random) { (stepModel ?: activeModel).next(instructions, input, tools, onTextDelta, onSearch) }
    } catch (e: ModelException) {
        val status = e.status
        when {
            status == 401 || status == 403 -> throw Fail(e.message ?: tr("Authentication failed", "인증에 실패했어요"), e.code, reason = StopReason.MODEL_ERROR)
            ModelRetry.contextOverflow(e) -> throw Overflow(e)
            // The connection or the stream broke: the same request can be sent again. A model that never started
            // answering (TTFT timeout, v0.0.78) is transient too, with its own smaller resume budget.
            !ModelRetry.usageLimit(e) && (e.failure == com.phoneuse.model.ModelFailure.NETWORK ||
                e.failure == com.phoneuse.model.ModelFailure.STREAM_ENDED ||
                e.failure == com.phoneuse.model.ModelFailure.TIMEOUT) ->
                throw Fail(
                    ModelRetry.message(e), e.code, transient = true,
                    timeout = e.failure == com.phoneuse.model.ModelFailure.TIMEOUT,
                )
            else -> throw Fail(ModelRetry.message(e), e.code, reason = StopReason.MODEL_ERROR)
        }
    }

    /** v0.0.78: the permission card whose button opens Settings › 접근성 for the off accessibility service. */
    private fun accessibilityCard() = com.phoneuse.cards.PermissionCard(
        tr("Accessibility", "접근성"), emptyList(), com.phoneuse.cards.PermissionCard.SETTINGS_ACCESSIBILITY,
    )

    /** The input no longer fits the model's window; the loop compacts it and tries once more. */
    private class Overflow(val error: ModelException) : Exception(error.message)

    /** Adds the tip note for [screen]'s app the first time the run sees that app. */
    private suspend fun addTips(input: MutableList<InputItem>, screen: CompressedScreen?, tipped: MutableSet<String>) {
        val lookup = appTips ?: return
        val pkg = screen?.packageName ?: return
        if (pkg in NO_TIP_PACKAGES || !tipped.add(pkg)) return
        val note = try {
            lookup(pkg)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return
        input += InputItem.UserText(note)
    }

    /**
     * Adds the built-in guide of [screen]'s app the first time the run reaches it: one note per app, in the dynamic
     * tail of the input like a tip, so the cached prefix never moves. A guide that cannot be read is simply absent.
     */
    private fun addGuide(input: MutableList<InputItem>, screen: CompressedScreen?, guided: MutableSet<String>) {
        val lookup = appGuide ?: return
        val pkg = screen?.packageName ?: return
        if (pkg in NO_TIP_PACKAGES || !guided.add(pkg)) return
        val note = try {
            lookup(pkg)
        } catch (e: Exception) {
            null
        } ?: return
        input += InputItem.UserText(note)
    }

    /** Replaces the image parts of user messages with one "[photo]" mark each, keeping the text. */
    private fun dropAttachedImages(input: MutableList<InputItem>) {
        for (i in input.indices) {
            val item = input[i]
            if (item is InputItem.UserText && item.images.isNotEmpty()) {
                val marks = List(item.images.size) { PHOTO_MARK }.joinToString(" ")
                input[i] = InputItem.UserText(if (item.text.isEmpty()) marks else "$marks ${item.text}")
            }
        }
    }

    private fun addImage(input: MutableList<InputItem>, bytes: ByteArray) {
        for (i in input.indices) {
            if (input[i] is InputItem.UserImage) input[i] = InputItem.UserText(OMITTED_SCREENSHOT)
        }
        input += InputItem.UserImage(Base64.getEncoder().encodeToString(bytes), "image/jpeg")
    }

    /**
     * How an action is kept in an app tip. Typed text never is: type_text becomes "입력" plus the field's hint or
     * name, and a field that looks like a code or secret (OTP, PIN, 인증번호, ...) is left out. A link keeps only
     * its scheme and host. Null = leave the step out.
     */
    private fun tipStep(call: InputItem.FunctionCall, screen: CompressedScreen?, description: String): String? {
        val args = try {
            Json.parseToJsonElement(call.argumentsJson) as? JsonObject
        } catch (e: Exception) {
            null
        }
        return when (call.name) {
            "type_text" -> {
                val node = (args?.get("index") as? JsonPrimitive)?.intOrNull?.let { screen?.elements?.get(it) }
                val hay = listOfNotNull(node?.hint, node?.contentDescription, node?.viewId).joinToString(" ")
                if (node?.password == true || SECRET_FIELD.containsMatchIn(hay)) return null
                val label = listOfNotNull(node?.hint, node?.contentDescription).firstOrNull { it.isNotBlank() }
                    ?: node?.viewId?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                if (label != null) "입력: ${label.trim().take(30)}" else "입력"
            }
            "open_uri" -> {
                val uri = (args?.get("uri") as? JsonPrimitive)?.content.orEmpty()
                val head = Regex("^[A-Za-z][A-Za-z0-9+.-]*:(//[^/?#]*)?").find(uri)?.value
                if (head != null) "링크 열기: $head" else "링크 열기"
            }
            // The numbers a route was replayed with: the same distance and speed next time (see GestureChain).
            "scroll" -> executor.lastScroll()?.let { move ->
                val word = when (move.direction) {
                    "down" -> "아래"
                    "up" -> "위"
                    "right" -> "오른쪽"
                    else -> "왼쪽"
                }
                "스크롤 $word ${(move.fraction * 100).toInt()}% · ${move.ms}ms"
            } ?: description
            // A batch may type; keep only that it was one.
            "batch" -> VERBS["batch"]?.second
            else -> description
        }
    }

    private fun describe(call: InputItem.FunctionCall, current: CompressedScreen?, korean: Boolean = Lang.korean): String {
        val verb = VERBS[call.name]?.let { if (korean) it.second else it.first } ?: call.name
        val args = try {
            Json.parseToJsonElement(call.argumentsJson) as? JsonObject
        } catch (e: Exception) {
            null
        }
        val target = args?.let { a ->
            (a["index"] as? JsonPrimitive)?.intOrNull?.let { current?.labels?.get(it) }
                ?: TARGET_KEYS.firstNotNullOfOrNull { k -> (a[k] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } }
                ?: (a["keywords"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.content }
        }
        if (call.name == "update_plan") return PlanModule.current(args)?.let { "$verb: $it" } ?: verb
        // A link is logged by the site it opens, not by its whole address (a deep link can be hundreds of chars).
        if (call.name == "open_uri") {
            val uri = (args?.get("uri") as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            return uri?.let { "$verb: ${WebSearch.linkLabel(it)}" } ?: verb
        }
        return if (target != null) "$verb: ${target.removePrefix("/storage/emulated/0/")}" else verb
    }

    private companion object {
        const val ONE_ACTION = "NOT RUN: one phone action per turn (update_plan and data tools may go along with it). Call it again if it is still needed on the screen above."
        const val AFTER_FINISH = "NOT RUN: the user sent a new instruction before the task finished."
        const val NOT_FINISHED = "NOT FINISHED: the user sent a new instruction (below) while you were finishing. Follow it, then finish again."
        const val HELPER_DOWN = "ERROR: the helper is unavailable for the rest of this task; do this yourself."

        /**
         * Calls that act on the phone or end the turn's work: only the first of them in a turn runs, since the
         * others were chosen on a screen it may change (or after a question not yet answered).
         */
        private val SINGLE: Set<String> = ToolExecutor.DEVICE_TOOLS + setOf("delegate", "ask_user", "hand_to_user", "finish")

        /**
         * The calls of a turn that run: every update_plan and data tool (in order), and the first call that acts on
         * the phone or ends the task ([SINGLE]).
         */
        fun runnable(calls: List<InputItem.FunctionCall>): List<InputItem.FunctionCall> {
            val action = calls.firstOrNull { it.name in SINGLE }
            return calls.filter { it.name !in SINGLE || it === action }
        }

        /** Default [inputBudgetChars]. */
        const val INPUT_BUDGET_CHARS = 300_000

        /** A trim goes down to this share of the budget, so the next one is many steps away. */
        const val TRIM_TARGET = 0.6

        /** Steps kept whole by a trim (halved while the input is still too big), and the least kept. */
        const val KEEP_STEPS = 10
        const val MIN_KEEP_STEPS = 2

        /** How much of an older tool result a trim keeps. */
        const val TRIM_HEAD_CHARS = 400
        const val TRIMMED = "\n[…trimmed]"

        /** Sent when the user paused the run and resumed it: what the agent was about to do may not apply any more. */
        const val RESUMED = "# The user took the phone and gave it back (see the screen below): check it again before acting\n"

        /** The candidate-box block of a screen whose tree is too poor to say what to tap (see [com.phoneuse.screen.CandidateBoxes]). */
        val CANDIDATE_BLOCK = Regex("\\[Candidate boxes][\\s\\S]*?\\n\\n")

        /** Starts the note sent when the screen changed while the model was deciding (see [Speculation]). */
        const val SCREEN_CHANGED = "# Screen changed while you were deciding (act on this one)\n"

        val QUIET_TOOLS = setOf("finish", "show_card", "remember", "forget", "delegate")

        /** Device tools that only look at the screen; the rest act on the phone. */
        private val READ_ONLY_TOOLS = setOf("get_screen", "screenshot", "wait")

        /** Tools whose result is a scrolled screen: a much bigger move than asked for is a jump worth a note. */
        private val SCROLL_TOOLS = setOf("scroll", "swipe")

        /** Steps that touch the screen: an unchanged screen after one of them is a misfire (see [AntiMisfire]). */
        private val TOUCH_TOOLS = setOf("tap", "long_press", "type_text", "batch", "batch_actions", "press_key")

        /** How many unchanged steps in a row carry the blunt warning; after these the streak note below takes over. */
        private const val WARNED_UNCHANGED_STEPS = 2

        /** Sent to the model when a scroll jumped far more than it asked for. */
        const val JUMP_NOTE =
            "The screen moved far more than one scroll step (a list reset or the form was redrawn). Check that the " +
                "option or time you picked before is still selected; if it is not, pick it again and scroll more gently " +
                "(shorter swipes, or scroll on a part of the screen away from the selected control)."

        /** A model call that broke off is sent again this many times before the step fails. */
        private const val MAX_MODEL_RESUMES = 10

        /** Tool-less refusals of a phone task sent back to the model before its text is taken as the reply. */
        private const val MAX_UNACTED_NUDGES = 2

        /** A model that did not start answering (TTFT timeout) is sent once more, then the step fails plainly. */
        private const val MAX_TIMEOUT_RESUMES = 1

        /** The pause before that resend: a stream that was cut is ready to be asked again at once; a second is dead air. */
        private const val RESUME_DELAY_MS = 400L

        /**
         * Empty replies re-asked before the run gives up, and text-only endings answered by carrying on. A long task
         * runs over many steps, so a hiccup at the twentieth step must not end one: these limits are generous, and a
         * run ends only by finishing, by the user stopping it, or by the unchanged-screen guard above.
         */
        private const val MAX_EMPTY_REPLIES = 12
        private const val MAX_CONTINUES = 60

        /** How many times a finish the screen does not back up is sent back before it is taken as it is. */
        private const val MAX_FINISH_CHECKS = 6

        /** Steps spent on the same sign-in screen before the model is told to change the approach or hand over. */
        private const val STUCK_ON_WALL_STEPS = 2

        /**
         * Steps in a row on an unchanged screen before the model is told again that nothing moves. The run has no
         * step cap, so this is its guard against circling for ever (and the nudge to ask the user).
         */
        private const val STUCK_REPEAT_STEPS = 30

        /** A long task's progress line is sent to the user every this many steps. */
        private const val PROGRESS_EVERY_STEPS = 8

        /** Sent instead of stopping when the model's reply could not be read. */
        const val EMPTY_REPLY =
            "Your last reply came back empty, so nothing happened. Continue the task now: send the next step, or call " +
                "finish with the result."

        /** Sent when the model answered in text after acting without calling finish. */
        const val KEEP_GOING =
            "No finish was called, so the task is not done yet. Keep going on your own: take the next step now, " +
                "recovering from anything that failed, and call finish only when the result is on the screen. Do not ask " +
                "whether to continue."

        /** Actions that make up an app tip: the ones that change the screen. */
        val TIP_ACTIONS = setOf("tap", "long_press", "type_text", "scroll", "swipe", "pinch", "rotate", "two_finger_swipe", "press_key", "open_app", "open_uri", "batch", "batch_actions")

        /** Actions that work inside an app, as opposed to only opening one. */
        val WORK_TOOLS = TIP_ACTIONS - setOf("open_app", "open_uri") + "delegate"

        /** Fields whose input must never be kept, even as a label. */
        val SECRET_FIELD = Regex("(?i)(?<![a-z])(otp|pin|passcode|password|passwd|cvc|cvv|code)(?![a-z])|인증|비밀번호|보안|코드")

        /** Never tipped: this app and the system UI. */
        val NO_TIP_PACKAGES = setOf("com.phoneuse", "com.android.systemui")
        const val STEERING_PREFIX = "User instruction: "
        /** Sent with a new instruction: the whole list the run must still finish. */
        const val STEERING_ALSO =
            "All instructions of this task so far, every one of them still to be done before you finish: "
        const val OMITTED_SCREENSHOT = "[earlier screenshot omitted]"

        /** Added instead of an accepted finish when the screen does not show the result (see the finish check). */
        const val FINISH_DOUBT = "The screen does not show that the task is finished. Check what is on the screen, finish the remaining steps, then call finish again with what really happened. If it really is done from another view, say where the result is."
        const val PHOTO_MARK = HistoryBuilder.PHOTO_MARK
        val TARGET_KEYS = listOf("package", "name", "uri", "key", "text", "path", "to_dir", "from")
        /** English and Korean verb for each tool; the Korean one is also what app tips store. */
        /** Tool calls and results in logcat (tag PU_TRACE), for debugging runs; debug builds only. */
        private val TRACE: java.util.logging.Logger = java.util.logging.Logger.getLogger("PU_TRACE")

        val VERBS: Map<String, Pair<String, String>> = mapOf(
            "update_plan" to ("Plan" to "계획"),
            "tap" to ("Tap" to "탭"), "long_press" to ("Long press" to "길게 누르기"), "type_text" to ("Type" to "입력"),
            "scroll" to ("Scroll" to "스크롤"), "scroll_until" to ("Find while scrolling" to "찾을 때까지 스크롤"), "swipe" to ("Swipe" to "스와이프"), "pinch" to ("Zoom" to "확대/축소"),
            "rotate" to ("Rotate" to "회전"), "two_finger_swipe" to ("Two-finger swipe" to "두 손가락 스와이프"), "press_key" to ("Key" to "키"),
            "open_app" to ("Open app" to "앱 열기"), "open_uri" to ("Open link" to "링크 열기"),
            "list_apps" to ("App list" to "앱 목록"), "screenshot" to ("Screenshot" to "스크린샷"), "wait" to ("Wait" to "대기"),
            // v0.0.91: the background virtual display's tools read as the same steps as the main-screen ones, so a
            // call's progress briefing (CallProgress) says "앱 열기: 카카오톡" instead of a raw tool name.
            "background_open_app" to ("Open app" to "앱 열기"), "background_tap" to ("Tap" to "탭"),
            "background_long_press" to ("Long press" to "길게 누르기"), "background_swipe" to ("Swipe" to "스와이프"),
            "background_text" to ("Type" to "입력"), "background_key" to ("Key" to "키"),
            "background_screenshot" to ("Screenshot" to "스크린샷"), "background_mode" to ("Background screen" to "백그라운드 화면"),
            "background_status" to ("Background status" to "백그라운드 상태"), "background_displays" to ("Displays" to "화면 목록"),
            "batch" to ("Action sequence" to "연속 동작"), "ask_user" to ("Question" to "질문"),
            "hand_to_user" to ("Hand over to you" to "사용자에게 넘김"), "finish" to ("Done" to "완료"),
            "remember" to ("Remember" to "기억"), "forget" to ("Forget" to "기억 지우기"), "recall" to ("Recall" to "기억 찾기"),
            "search_conversations" to ("Search past chats" to "지난 대화 찾기"),
            "get_location" to ("Check my location" to "내 위치 확인"), "geocode" to ("Find place" to "장소 찾기"),
            "open_route" to ("Open directions" to "길찾기 열기"), "remind_at" to ("Schedule reminder" to "알림 예약"),
            "make_routine" to ("Create routine" to "루틴 만들기"),
            "list_dir" to ("Look in folder" to "폴더 보기"), "search_files" to ("Find files" to "파일 찾기"),
            "file_info" to ("File details" to "파일 정보"), "mkdir" to ("Make folder" to "폴더 만들기"),
            "move_file" to ("Move file" to "파일 옮기기"), "move_files" to ("Move files" to "파일 여러 개 옮기기"),
            "copy_file" to ("Copy file" to "파일 복사"), "rename_file" to ("Rename file" to "이름 바꾸기"),
            "trash_files" to ("Move to trash" to "휴지통으로 옮기기"),
        )
    }
}
