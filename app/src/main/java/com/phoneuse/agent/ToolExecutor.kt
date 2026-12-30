package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.cards.CardSpec
import com.phoneuse.chat.ForgottenMemory
import com.phoneuse.chat.MemoryRef
import com.phoneuse.files.FileTools
import com.phoneuse.model.InputItem
import com.phoneuse.model.LenientJson
import com.phoneuse.model.ToolSpec
import com.phoneuse.phone.ContactAdder
import com.phoneuse.phone.SmsTool
import com.phoneuse.jev.JevAssist
import com.phoneuse.risk.RiskCategory
import com.phoneuse.risk.RiskGuard
import com.phoneuse.risk.RiskMatch
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CandidateBoxes
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.GridLines
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.math.hypot

data class ToolResult(
    val output: String,
    val screen: CompressedScreen?,
    val screenshot: ByteArray?,
    val finishedSummary: String?,
    /** True when the tool acted on or read the phone screen (not a file, ask_user, finish or list_apps call). */
    val deviceTool: Boolean = false,
    /** A valid card from show_card, to be shown with this run's reply. */
    val card: CardSpec? = null,
    /** finish's stay_in_app: the result is the other app on screen, so the run does not return to the chat. */
    val stayInApp: Boolean = false,
    /** finish's success (default true); false when the model reported the task could not be done. */
    val finishedOk: Boolean = true,
    /** A memory remember saved; the reply shows "기억했어요 · <text> [취소]" for it. */
    val remembered: MemoryRef? = null,
    /** A memory forget removed; the reply shows "잊었어요 · <text> [되돌리기]" for it. */
    val forgotten: ForgottenMemory? = null,
)

/** Malformed or missing arguments; reported as "ERROR: invalid arguments: ...". */

/** A step that could not be carried out; reported as "ERROR: ...". */
private class StepFail(message: String) : Exception(message)

/** The element the model chose is no longer on the live screen [fresh]; nothing was done. */
private class StaleTarget(val fresh: CompressedScreen) : Exception("screen changed")

/**
 * [trustUserAuthorized] false (a run started from a card button, whose text the user did not write) makes
 * every SEND ask for confirmation even when the model sets user_authorized.
 */
class ToolExecutor(
    private val device: DeviceController,
    private val gate: UserGate,    files: FileTools? = null,
    private val trustUserAuthorized: Boolean = true,
    memory: MemoryAccess? = null,
    phone: PhoneAccess? = null,
    /** Tools of connected MCP servers and Google for this run (see [ConnectorTools]); null = none. */
    private val connectors: ConnectorTools? = null,
    /** Notification and text-message tools (see [MessagingAccess]); null = none. */
    messaging: MessagingAccess? = null,
    /** make_routine; null leaves it out. */
    routines: RoutineAccess? = null,
    /**
     * Settings "메시지 보내기 전 확인" (see [ConfirmPolicy]): off by default, and off means no card asks for anything —
     * a payment, a transfer, a password, a deletion, a send — whatever the run read or however it started (v0.0.77,
     * the owner: "비번 결제 송금 다 풀어놔"). Only a user who turns the switch on gets the cards back (then the
     * older rules decide per category: a send the model wrote asks, and a deletion asks unless the user named it).
     */
    confirmSend: Boolean = false,
    /**
     * Settings "모델에 보내는 화면 내용" (see [ScreenshotMode]): [ScreenshotMode.ALWAYS] attaches the picture to every
     * step, [ScreenshotMode.AUTO] only where the element list cannot carry the screen, [ScreenshotMode.OFF] never.
     */
    private val screenshotMode: ScreenshotMode = ScreenshotMode.ALWAYS,
    /**
     * An earlier run of this conversation read third-party text (ChatRepository.thirdPartySeen): its
     * history may carry that text, so remember only guesses, user_authorized is ignored, the confirm setting
     * does not skip cards and a typed confirmed write is refused. The card's own button still saves.
     */
    private val historyTainted: Boolean = false,
    /** A routine run's saved message: user_authorized then skips SEND only for exactly it (see [FixedSend]). */
    val fixedSend: FixedSend? = null,
    /** The app context, for modules that read the phone themselves (see [ToolDeps.context]); null in unit tests. */
    appContext: android.content.Context? = null,
    /** Settings "AI 안전 검사": the acting model's inline risk declaration counts (see [RiskJudge]); false = keywords only. */
    private val inlineRisk: Boolean = false,
    /**
     * The assistant model (TypeSafe Jev) when "Jev 보조 판단" is on and a key is saved: a second opinion on a
     * step the keywords already suspect or whose label says nothing (see [allowed]); null = exactly the run it
     * was without it.
     */
    private val jev: JevJudge? = null,
    /** Settings "실행 중 배운 내용 바로 활용" (see MemoryModule): learned facts are used without waiting for approval. */
    private val learnLive: Boolean = true,
    /** The user's PC remote agent (Settings › PC 원격제어); null = not set up, so its tools are not offered. */
    private val pc: com.phoneuse.pc.PcRemote? = null,
    /** Settings › 금고 (the sealed vault on this phone); null in unit tests, so its tools are not offered there. */
    private val vault: com.phoneuse.vault.VaultStore? = null,
    /** Builds the run's tool modules; tests may add one (see [ToolRegistry] for adding a module for real). */
    registry: (ToolDeps) -> List<ToolModule> = ToolRegistry::modules,
    /**
     * Where a step that did nothing or failed in an app is kept as a hint for the next run there (see
     * [NegativeMemory]); null = not kept.
     */
    private val onAvoid: (suspend (NegativeMemory.Lesson) -> Unit)? = null,
    /**
     * v0.0.89 (strict BACKGROUND-ONLY): the screen rule at this moment. While the background display is the run's
     * screen, every user's-screen tool is refused here instead of being run ([BackgroundOnly]); null/OFF = as before.
     */
    private val backgroundOnly: () -> BackgroundOnly.Mode = { BackgroundOnly.Mode.OFF },
    /**
     * v0.0.97 ("자동복구도 같이"): one automatic recovery of the Shizuku connection / background display; true when it came
     * back up, false when it failed and the run fell back to the user's own screen. Null in unit tests / no runner.
     */
    private val recoverBackground: (suspend () -> Boolean)? = null,
) {
    /**
     * The gate for every confirmation the setting may skip; send_sms keeps [gate] (it always asks). Decided at each
     * confirmation: a card is skipped only while the switch is off, the user wrote the request, the history is clean
     * and this run has not read third-party text so far (a screen, a notification, a mail). A routine run ignores the
     * switch (its only skip is its own [fixedSend] match; the runner also passes confirmSend for every routine).
     */
    // v0.0.77: only the user's own switch can bring cards back. A routine run, a card-button run, a tainted history
    // or third-party text no longer force a confirmation while the switch is off — the owner asked for no gate at all.
    private val confirming: UserGate = ConfirmPolicyGate(gate) { confirmSend }
    /** Third-party text entered this run itself (history aside). */
    @Volatile private var runThirdParty = false

    /** True once text the user did not write entered the run, here or in an earlier run (see [markThirdParty]). */
    val thirdPartySeen: Boolean get() = historyTainted || runThirdParty

    /**
     * Records that text the user did not write entered the run (e.g. a hosted web search, reported by the loop);
     * from then on remember only stores guesses. Tool outputs and screens mark it by themselves.
     */
    fun markThirdParty() {
        runThirdParty = true
    }

    /** How the last smooth scroll moved (22%-45% of the viewport, 300-600 ms), for a saved route's numbers. */
    fun lastScroll(): SmoothScroll.Move? = device.lastScroll()

    /** Brings [node] into view smoothly before it is acted on (see [DeviceController.reveal]). */
    suspend fun reveal(node: UiNode): Boolean = device.reveal(node)

    /** What the user wrote in this run (the message and any instruction sent while it works), normalized. */
    private val userWords = StringBuilder()

    /**
     * Records [text] as the user's own words for this run. Once the run has read third-party text, user_authorized
     * only counts for a send whose text appears in them verbatim (see [userAuthorized]).
     */
    fun userSaid(text: String) {
        userWords.append(' ').append(norm(text))
    }

    /**
     * Whether the user's own words in this run fix both [to] and exactly [body]: the text appears verbatim and the
     * recipient's number or name does too, as a number or a word of its own ([saysNumber], [saysName]). Such a send
     * was decided by the user, so it needs no card whatever the run read since. Never in a routine or card-started
     * run, and never for the helper.
     */
    fun userFixedSend(to: String, body: String): Boolean {
        if (!trustUserAuthorized || helperCall || fixedSend != null) return false
        val words = userWords.toString()
        val text = norm(body)
        if (text.isEmpty() || !words.contains(text)) return false
        return if (to.none(Char::isLetter)) saysNumber(words, to) else saysName(words, to)
    }

    /**
     * Whether the user's own words in this run ask for a deletion (a delete verb in [userWords]). Deterministic: what
     * the run read on screens never counts. Never in a routine or card-started run, and never for the helper.
     */
    fun userAskedDelete(): Boolean {
        if (!trustUserAuthorized || helperCall || fixedSend != null) return false
        val words = userWords.toString()
        return DELETE_VERBS_CJK.any { it in words } || DELETE_VERBS_EN.containsMatchIn(words)
    }

    /**
     * Whether the user's own words in this run ask to call this recipient: a call word, and either [number] as a
     * number of its own or one of [names] as a word of its own ([saysNumber], [saysName]). Asking about a phone
     * number or the call log, or not to call, is not asking to call. Deterministic like [userAskedDelete].
     */
    fun userAskedCall(names: List<String>, number: String): Boolean {
        if (!trustUserAuthorized || helperCall || fixedSend != null) return false
        var words = userWords.toString()
        NOT_A_CALL.forEach { words = words.replace(it, " ") }
        words = NOT_A_CALL_EN.replace(words, " ")
        if (CALL_WORDS_CJK.none { it in words } && !CALL_WORDS_EN.containsMatchIn(words)) return false
        return saysNumber(words, number) || names.any { saysName(words, it) }
    }

    /**
     * Whether the user's own words in this run ask for a new alarm; asking to stop, remove or look at one does not
     * count. The time and the label are the model's, so this holds only while the run has read nothing third-party
     * that could have chosen them. Deterministic like [userAskedDelete].
     */
    fun userAskedAlarm(): Boolean {
        if (!trustUserAuthorized || helperCall || fixedSend != null || runThirdParty) return false
        val words = NOT_AN_ALARM.fold(userWords.toString()) { left, phrase -> phrase.replace(left, " ") }
        return ALARM_WORDS_CJK.any { it in words } || ALARM_WORDS_EN.containsMatchIn(words)
    }

    /** Whether the user's own words in this run ask to start a timer; as [userAskedAlarm]. */
    fun userAskedTimer(): Boolean {
        if (!trustUserAuthorized || helperCall || fixedSend != null || runThirdParty) return false
        val words = NOT_A_TIMER.fold(userWords.toString()) { left, phrase -> phrase.replace(left, " ") }
        return TIMER_WORDS_CJK.any { it in words } || TIMER_WORDS_EN.containsMatchIn(words)
    }

    /**
     * Whether the user's own words in this run give this contact: [number] (6+ digits) as a number of its own, the
     * [name], and the [email] when there is one. A name or an address the model chose still gets the card.
     */
    fun userGaveContact(name: String, number: String, email: String?): Boolean {
        if (!trustUserAuthorized || helperCall || fixedSend != null) return false
        val words = userWords.toString()
        return number.count(Char::isDigit) >= 6 && saysNumber(words, number) && saysName(words, name) &&
            (email == null || norm(email).let { it.isNotEmpty() && it in words })
    }

    /**
     * A DELETE that may go without a card: the user asked for a deletion ([userAskedDelete]) and the model declares
     * this one is what they named, a single item (or exactly those named) and recoverable, and no permanent or bulk
     * word ([RiskGuard.irreversible]) is on the control or its dialog. No judgment (off, slow, failed): the card.
     */
    private fun deleteSkips(judgment: RiskJudge.Judgment?, vararg texts: String?): Boolean =
        judgment != null && judgment.category == RiskCategory.DELETE && judgment.requested && !judgment.bulk &&
            !judgment.irreversible && userAskedDelete() && !userAskedBulkDelete() &&
            !RiskGuard.irreversible(*texts, judgment.effect)

    /**
     * Whether the user's words ask to delete everything or many items ("전부 삭제", "delete all"). Such a request is
     * carried out one item at a time, and each single delete may look requested and not bulk to the model, so it keeps
     * the card on every step.
     */
    private fun userAskedBulkDelete(): Boolean {
        val words = norm(userWords.toString())
        return BULK_WORDS_CJK.any { it in words } || BULK_WORDS_EN.containsMatchIn(words)
    }

    /** True while the delegate helper's call runs: the helper never saw the user's words (see [userAuthorized]). */
    private var helperCall = false

    /** This run's tool modules, from [ToolRegistry] unless a test passes its own list. */
    private val modules: List<ToolModule> = registry(
        ToolDeps(
            device, gate, confirming, files, memory, phone, messaging, routines, connectors,
            runTainted = { runThirdParty }, historyTainted = historyTainted, screen = ScreenModule(), context = appContext,
            userFixedSend = ::userFixedSend, userAskedDelete = ::userAskedDelete,
            userAskedCall = ::userAskedCall, userAskedAlarm = ::userAskedAlarm, userAskedTimer = ::userAskedTimer,
            userGaveContact = ::userGaveContact,
            jev = jev,
            learnLive = learnLive,
            pc = pc,
            vault = vault,
        ),
    )

    /** Tools whose output is the user's own words or data (see [ToolModule.userText]). */
    private val userText: Set<String> = modules.flatMapTo(HashSet()) { it.userText }

    /** Every module's offered tools, in registry order (the model prompt; see ToolSpecsPinTest). */
    val specs: List<ToolSpec> = modules.flatMap { m -> m.offered.let { offered -> m.specs.filter { it.name in offered } } }

    /** [DeviceController.interruptions] when the screen was last read; a newer count makes indices stale. */
    private var seenInterruptions: Int? = null

    /** The app the last open_app / open_route opened; its settle is short when that app was already in front. */
    private var launchedPackage: String? = null

    /** Settle and screen-read time of the calls since the loop last reset it (step timing log). */
    val clock = ToolClock()

    /** Set by a quick settle (see [Speculation]); the loop takes it after each step. */
    private var watch: ScreenWatch? = null

    private class ScreenRead(val tree: ScreenSnapshot, val session: Int?) {
        val screen = TreeCompressor.compress(tree)
        var captureSucceeded = false
    }

    private var lastRead: ScreenRead? = null

    /**
     * Steps the app took by itself on a screen that left no doubt (see [LocalUiStep]): a permission grant over the
     * operated app, an intro page's one way on. Bounded per run, and paced, so a screen the app reads wrongly cannot
     * be clicked over and over; past the limit the model decides.
     */
    private var localSteps = 0
    private var lastLocalAt = 0L

    /** Ad pages closed by the app itself in this run (see [AdTab]); past [MAX_AD_TABS] the model handles them. */
    private var adTabs = 0

    /** Consent-sheet steps taken by the app itself in this run (see [ConsentSheet]); bounded per run. */
    private var consentSteps = 0

    /** Whether another [LocalUiStep] click may be taken now. */
    private fun localStepAllowed(now: Long): Boolean =
        localSteps < MAX_LOCAL_STEPS && (localSteps == 0 || now - lastLocalAt >= LOCAL_STEP_COOLDOWN_MS)

    /** The pending [ScreenWatch] of the last screen read, if that read ended early; clears it. */
    fun takeWatch(): ScreenWatch? = watch.also { watch = null }

    /**
     * The risk category of the last confirmation this run asked for (payment, send, delete, security). The loop spends
     * its most reasoning on the step right after [takeRisk] returns one: that step checks the risky action did what it
     * should and no more (see [StepEffort.of]).
     */
    @Volatile private var lastRisk: RiskCategory? = null

    /** The last confirmation's category, cleared (the loop reads it once per step). */
    fun takeRisk(): RiskCategory? = lastRisk.also { lastRisk = null }

    fun playingOrInCall(): Boolean = device.playingOrInCall()

    /** Whether the accessibility service is connected now (see [DeviceController.deviceReady]). */
    fun deviceReady(): Boolean = device.deviceReady()

    /** The live screen's hash (see [DeviceController.screenHash]). */
    suspend fun liveScreenHash(): Int? = device.screenHash()

    /**
     * The user had the phone: nothing read or tried before may stand in for the screen now, and the loop detector
     * starts over on it.
     */
    fun refreshAfterUser() {
        lastRead = null
        actedOn = null
        lastTriedStep = null
        lastTriedScreen = null
        sameTried = 0
        unchangedStreak = 0
        lastFingerprint = null
        deadTaps.reset()
        tapTarget = null
    }

    suspend fun observe(grid: Boolean = false, asked: Boolean = false): ToolResult {
        markThirdParty()
        return screenResult("", refresh(), grid = grid, asked = asked)
    }

    /**
     * Taps in a row that changed nothing on the same app; drives the candidate-box fallback ([CandidateBoxes]).
     */
    private var unchangedStreak = 0

    /** Places on this screen that did nothing when tapped (see [DeadTargets]); the tap guard's list. */
    private val deadTaps = DeadTargets()

    /** The target of the tap the running step is making; the screen read that follows records what it did. */
    private var tapTarget: String? = null

    /** The screen of the last step, for the change counts of the candidate-box fallback. */
    private var lastFingerprint: Int? = null

    /**
     * [current] may be null; a tool that needs the screen then observes first. [fromHelper]: the delegate helper
     * made the call; its user_authorized never counts (it did not see what the user wrote).
     */
    /** How many times each exact call (name + arguments) has run in this task, for [RepeatGuard]. */
    private val repeats = HashMap<String, Int>()

    suspend fun execute(call: InputItem.FunctionCall, current: CompressedScreen?, fromHelper: Boolean = false): ToolResult {
        helperCall = fromHelper
        // v0.0.89 (the owner: "데이지에 치는 모든 입력은 다 가상화면 작동에만 쓰이게 할거야"): strict BACKGROUND-ONLY.
        // While the background display is the screen of this run, a user's-screen tool (open_app, tap, swipe, type,
        // press_key, get_screen, screenshot, batch …) is refused before anything touches the phone, with the error
        // telling the model to use the background_* tools only. If the display is gone (Shizuku disconnected), the
        // same refusal tells the model to say so to the user instead of quietly using the user's own screen.
        val bgMode = backgroundOnly()
        if (BackgroundOnly.blocked(bgMode, call.name, call.argumentsJson)) {
            // v0.0.97: the display went away mid-run — try one automatic recovery before refusing anything. Recovered:
            // only the user's-screen tools stay refused (ACTIVE); failed: the run falls back to the user's own screen
            // (OFF) instead of being stuck behind the strict guard.
            var fallback = false
            if (bgMode == BackgroundOnly.Mode.UNAVAILABLE && recoverBackground != null) {
                val back = try {
                    recoverBackground()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                if (!back) fallback = true
                else if (call.name in BackgroundOnly.MAIN_SCREEN_TOOLS) {
                    return ToolResult(BackgroundOnly.refusal(BackgroundOnly.Mode.ACTIVE), null, null, null)
                }
            }
            if (!fallback) return ToolResult(BackgroundOnly.refusal(bgMode), null, null, null)
        }
        // The same step chosen again and again is a run going round in a circle: say so instead of doing it a fourth
        // time, and after a few tries turn repeated risk decisions (`tap` the same button) into a plain refusal too.
        // Only a step that touches the phone is judged: finish, a plan update or a memory write may legitimately repeat.
        if (call.name in INTERACTION_TOOLS) {
            val key = call.name + "\u0000" + call.argumentsJson
            val times = (repeats[key] ?: 0) + 1
            repeats[key] = times
            if (RepeatGuard.blocked(call.name, times)) return ToolResult(RepeatGuard.refusal(call.name, times), null, null, null)
        }
        return try {
            var result = executeInner(call, current)
            // v0.0.97: a background step that failed because the display or its Shizuku link went away gets ONE
            // automatic recovery and one retry; when that fails too the run goes on with the user's own screen tools.
            if (recoverBackground != null && call.name.startsWith("background_") && call.name != "background_mode" &&
                com.phoneuse.virtual.BackgroundRecovery.isDisconnect(result.output)
            ) {
                val back = try {
                    recoverBackground()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                result = if (back) {
                    try {
                        executeInner(call, current)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error(e.message ?: "failed")
                    }
                } else {
                    result.copy(output = com.phoneuse.virtual.BackgroundRecovery.fallbackNote(result.output, "Shizuku·무선 디버깅 연결"))
                }
            }
            result.let {
                // Any output but the user's own answer, a memory tool's echo or the user's own contacts and alarms is text the user did not write.
                if (call.name !in userText) markThirdParty()
                // A step that did nothing or failed is what the next run in this app should not repeat.
                if (onAvoid != null && call.name in INTERACTION_TOOLS && it.finishedSummary == null) recordAvoid(call, it)
                recordMacroStep(call, current, it)
                it.copy(deviceTool = call.name in DEVICE_TOOLS)
            }
        } finally {
            helperCall = false
        }
    }

    /**
     * Keeps a successful step for the one-tap route of this run (see [com.phoneuse.macro.MacroRecorderHub]). Only a
     * step the phone really carried out counts: an error, a STOPPED or a read says nothing about the route, and a
     * step of the delegate helper is not the user's own route.
     */
    private fun recordMacroStep(call: InputItem.FunctionCall, before: CompressedScreen?, result: ToolResult) {
        if (helperCall) return
        if (call.name !in MACRO_TOOLS) return
        if (result.finishedSummary != null) return
        val head = result.output.trimStart()
        if (head.startsWith("ERROR") || head.startsWith("STOPPED") || head.startsWith("CANCELLED")) return
        val args = runCatching { parseArgs(call.argumentsJson) }.getOrNull() ?: return
        com.phoneuse.macro.MacroRecorderHub.note(
            tool = call.name,
            index = args.int("index"),
            text = args.str("text"),
            direction = args.str("direction"),
            argsX = args.int("x"),
            argsY = args.int("y"),
            key = args.str("key"),
            // open_app's "name" is a label or a package; the screen it opened names the package for certain.
            packageName = if (call.name == "open_app") result.screen?.packageName ?: args.str("name") else null,
            pre = before ?: actedOn,
            lastScroll = device.lastScroll(),
        )
    }

    private suspend fun executeInner(call: InputItem.FunctionCall, current: CompressedScreen?): ToolResult =
        try {
            if (current != null && call.name in SCREEN_TOOLS && interruptedSinceRead()) return interrupted()
            val args = parseArgs(call.argumentsJson)
            if (call.name in TWO_FINGER_TOOLS) checkGestureTarget(args)
            if (current == null && call.name in SCREEN_TOOLS) markThirdParty()
            if (current == null && call.name in SCREEN_TOOLS && namesSpot(call.name, args)) {
                // An element number or point chosen before any screen was seen (a guess, or one remembered from an
                // earlier run) would hit whatever is there now: show the screen instead.
                return screenResult("STOPPED: $UNSEEN Nothing was done.", refresh())
            }
            val screen = current ?: if (call.name in SCREEN_TOOLS) refresh() else null
            if (screen != null && call.name in REPEAT_WATCHED) {
                repeatNote(call.name, call.argumentsJson, screen)?.let { return screenResult(it, screen) }
            }
            dispatch(call, args, screen)
        } catch (e: ScreenInterruptedException) {
            interrupted()
        } catch (e: StaleTarget) {
            screenResult("STOPPED: $STALE Nothing was done.", e.fresh)
        } catch (e: ServiceUnavailableException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: ArgException) {
            error("invalid arguments: ${e.message}")
        } catch (e: StepFail) {
            error(e.message ?: "failed")
        } catch (e: Exception) {
            error(e.message ?: e.toString())
        }

    /** Routes the call to the first module that takes it (a module refuses a tool this run does not offer). */
    private suspend fun dispatch(call: InputItem.FunctionCall, args: JsonObject, current: CompressedScreen?): ToolResult {
        val module = modules.firstOrNull { it.handles(call.name) } ?: return error("unknown tool ${call.name}")
        return module.run(call.name, args, CallContext(current))
    }

    private inner class CallContext(override val screen: CompressedScreen?) : ToolContext {
        override suspend fun settled(head: String, afterTool: String?, launched: String?): ToolResult {
            if (afterTool != null) launchedPackage = launched
            val result = this@ToolExecutor.settled(head, afterTool)
            // The same one-line verdict the screen tools get: did this step move the screen at all?
            val delta = result.screen?.let { ScreenJournal.delta(screen, it) } ?: return result
            return result.copy(output = result.output + "\n\n" + delta)
        }
    }

    /**
     * The screen tools. They stay in the executor because they share its screen state: the last read and its
     * interruption count, the element a step acted on, the app last launched and the settle after each step.
     */
    private inner class ScreenModule : ToolModule {
        override val specs: List<ToolSpec> get() = ScreenToolSpecs.all

        override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult {
            val current = context.screen
            return when (name) {
                "list_apps" -> listApps(args.str("query"))
                "screenshot" -> screenshotTool(args.bool("grid") == true)
                // screenshot=true (or a grid) is the model asking for the picture at this step (Auto mode honours it).
                "get_screen" -> observe(args.bool("grid") == true, asked = args.bool("screenshot") == true)
                "wait_for" -> waitFor(args)
                "batch" -> batch(args, current ?: return error("no screen"))
                // The short batch: checked against the safety rules first, then run as a batch with the stop-on-jump guard.
                "batch_actions" -> batchActions(args, current ?: return error("no screen"))
                in BATCH_TOOLS -> {
                    // The settle compares against the live screen the step acted on, when it read one.
                    val result = runStep(name, args, current) ?: return cancelled()
                    settled(result, name, actedOn ?: current)
                }
                // delegate is AgentLoop's (its helper model); it never reaches the executor while offered.
                else -> error("unknown tool $name")
            }
        }
    }

    // ---- single steps -------------------------------------------------------------------------

    /**
     * The live screen the last step acted on (read just before it), or null when it read none; the settle after
     * the step compares against it.
     */
    private var actedOn: CompressedScreen? = null

    /** The last step that changed the screen (tool + arguments) and the screen it was aimed at. */
    private var lastTriedStep: String? = null
    private var lastTriedScreen: Int? = null

    /** How many times in a row that same step was tried on that same, unchanged screen. */
    private var sameTried = 0

    /**
     * Stops a step that keeps being sent to a screen that does not move: the same tool with the same arguments,
     * on the same screen three times. A fourth try cannot work, so the model is told to leave instead (back,
     * scroll, another route) and the step is not run. Null while the step may run.
     */
    private fun repeatNote(name: String, argsJson: String, screen: CompressedScreen): String? {
        val signature = name + '\u0000' + argsJson
        val hash = screen.text.hashCode()
        sameTried = if (signature == lastTriedStep && hash == lastTriedScreen) sameTried + 1 else 1
        lastTriedStep = signature
        lastTriedScreen = hash
        return if (sameTried >= REPEAT_LIMIT) REPEAT_STOPPED else null
    }

    /** The live screen: [live] when the caller just read it (batch steps after the first), else read now. */
    private suspend fun liveScreen(live: CompressedScreen?): CompressedScreen =
        (live ?: requireVisible(readNow())).also { actedOn = it }

    /**
     * A screen that is still loading is waited out before any step acts on it: a tap during the spinner lands on the
     * page that is leaving or on nothing at all, which reads as a miss and costs the run a step.
     */
    private suspend fun awaitStable(screen: CompressedScreen): CompressedScreen {
        if (!screen.busy) return screen
        @Suppress("SwallowedException") // a failed re-read keeps the screen already in hand
        val fresh = try {
            device.waitForIdle(BUSY_WAIT_MS)
            requireVisible(readNow())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            screen
        }
        return fresh
    }

    /** A tap point off the display would be dispatched at the edge and hit something else: refused instead. */
    private fun checkInside(t: Target, screen: CompressedScreen) {
        if (t.x < 0 || t.y < 0 || t.x >= screen.displayWidth || t.y >= screen.displayHeight) {
            throw StepFail("the point (${t.x},${t.y}) is outside the screen")
        }
    }

    /**
     * Runs one screen-changing tool. Returns its result line, or null when the user declined. [live] is a screen read
     * just now (batch steps after the first); without it a step that names an element reads the live screen
     * first and acts on the same element there (see [liveIndex]), so every check judges what is there now.
     */
    private suspend fun runStep(
        tool: String,
        args: JsonObject,
        screenOrNull: CompressedScreen?,
        live: CompressedScreen? = null,
    ): String? {
        // Guide mode (v0.0.73): a press becomes a mark on the screen — the control boxed, numbered and labelled, and
        // the ring where the finger would land — and nothing is pressed. The step answers with what it pointed at, so
        // the model says what to press instead of pressing it for the user.
        if (GuideMode.intercepts(tool)) return guideInstead(tool, args, screenOrNull, live)
        // A screen move points too (v0.0.75): the mode that leaves the button to the user cannot scroll his list, open
        // another app or press back for him.
        if (GuideMode.redirects(tool, args.str("key"))) return guideMoveInstead(tool, args, screenOrNull, live)
        actedOn = null
        tapTarget = null
        // Said after the step went through, never instead of it (v0.0.56, see [AntiMisfire.blindTapNote]).
        var note: String? = null
        when (tool) {
            "tap", "long_press" -> {
                val seen = need(screenOrNull)
                val now = liveScreen(live)
                val t = liveTarget(args, seen, now)
                checkInside(t, now)
                // A point on a page that never stops loading is a guess at a moving target (the tap is refused).
                if (now.busy && t.index == null) throw StepFail("the screen is still loading; wait a moment")
                val long = tool == "long_press"
                // v0.1.02: a disabled control does nothing until the fields or boxes it depends on are filled.
                // Tapping it anyway was a dead tap the model then repeated: refuse it here with what to do first.
                val tapIndex = t.index
                val tappedNode = tapIndex?.let { now.elements[it] }
                if (tapIndex != null && tappedNode != null && !tappedNode.enabled) {
                    val name = now.fullLabels[tapIndex]?.take(40).orEmpty().ifEmpty { "element [$tapIndex]" }
                    return "STOPPED: \"$name\" is disabled right now, so it was not tapped. A disabled button turns active " +
                        "only after its required fields or boxes are filled — do that first (scroll the screen once if a " +
                        "required box may be below the fold), wait a moment if the screen is still loading, then tap it " +
                        "exactly once."
                }
                // The tap guard (v0.0.55, see [AntiMisfire]): a place this screen already ignored twice is refused
                // before anything is touched, and a screen the tree cannot name is not tapped by a guessed point.
                val label = t.index?.let { now.fullLabels[it] }?.takeIf { it.isNotBlank() }
                deadTaps.onScreen(ScreenJournal.fingerprint(now))
                val key = deadTaps.key(if (long) "long_press" else "tap", label, t.x, t.y)
                if (deadTaps.isDead(key)) return AntiMisfire.deadRefusal(label, t.x, t.y)
                // A point, or an element with no label, is also judged by what is around it.
                val judgeAround = args.int("index") == null || t.index?.let { now.fullLabels[it] }.isNullOrBlank()
                val gated = allowed(tool, t.index, now, args, if (judgeAround) t.x to t.y else null)
                if (gated == Gate.DENIED) return null
                // A screen the tree cannot name (v0.0.55, softened in v0.0.56): the tap goes through — a web view, an
                // input and a small button are still things the model must be able to press — and the answer adds a
                // line naming the surer way to aim. v0.0.55 refused the tap outright here, which left Daisy unable to
                // press anything on such a screen and cost a whole model turn per attempt.
                if (t.index == null && gated == Gate.PASSED && CandidateBoxes.labelled(now) <= CandidateBoxes.POOR_LABELS) {
                    val boxes = CandidateBoxes.of(now)
                    if (boxes.isNotEmpty() && boxes.none { it.contains(t.x, t.y) }) note = AntiMisfire.blindTapNote()
                }
                // An element is clicked as itself first (works under the touch blocker); a point, or an element
                // that cannot be clicked that way, gets a real touch.
                tapTarget = key
                val clicked = t.index?.let { now.elements[it] }?.let { device.click(it, long) } == true
                val ok = clicked || if (long) device.longPress(t.x, t.y) else device.tap(t.x, t.y)
                if (!ok) throw StepFail("$tool failed")
            }
            "type_text" -> {
                val seen = need(screenOrNull)
                val asked = args.requireInt("index")
                val now = liveScreen(live)
                val index = liveIndex(asked, seen, now)
                val node = element(index, now)
                // v0.0.52: a password, PIN, card or ID field is typed like any other. The user asked for his own
                // passwords and payment details to be entered without stopping ("비번 입력 송금 결제 다 풀어"); a
                // value he gave in the chat or saved in the vault is the value typed here.
                if (!node.editable) throw StepFail("element [$asked] is not editable")
                val text = args.requireStr("text")
                // A field whose label reads as a send ("Send a message") asks with the text on the card, so the user
                // never approves a send without seeing what goes.
                val gated = allowed(tool, index, now, args, typed = text)
                if (gated == Gate.DENIED) return null
                if (args.bool("submit") == true && !userAuthorized(args, now, index, text) &&
                    gated != Gate.CONFIRMED_SEND && !isSearchField(node) &&
                    !confirmOnScreen(now, RiskCategory.SEND, tr("Type and send: \"${preview(text, SEND_PREVIEW_CHARS)}\"", "입력 후 전송: \"${preview(text, SEND_PREVIEW_CHARS)}\""))
                ) {
                    return null
                }
                if (!device.setText(node, text)) throw StepFail("$tool failed")
                if (args.bool("submit") == true && !device.imeEnter(node)) throw StepFail("$tool failed")
            }
            "scroll" -> {
                val direction = args.requireStr("direction")
                if (direction !in DIRECTIONS) throw ArgException("direction must be one of $DIRECTIONS")
                val now = liveScreen(live)
                val node = args.int("index")?.let { asked ->
                    val seen = need(screenOrNull)
                    element(liveIndex(asked, seen, now), now)
                }
                if (!device.scroll(node, direction)) throw StepFail("$tool failed")
            }
            // A long list searched on the phone: the swipes and the reads happen inside the controller, so the
            // model pays one call for the whole descent and gets the element it asked for (see ScrollUntil).
            "scroll_until" -> {
                val query = ScrollUntil.queryOf(
                    keywords = if (args["keywords"] == null) emptyList() else args.strings("keywords"),
                    regex = args.str("regex"),
                    exclude = if (args["exclude_keywords"] == null) emptyList() else args.strings("exclude_keywords"),
                )
                val direction = (args.str("direction") ?: "down").lowercase()
                if (direction !in DIRECTIONS) throw ArgException("direction must be one of $DIRECTIONS")
                val max = args.int("max_swipes") ?: ScrollUntil.DEFAULT_MAX_SWIPES
                if (max !in 1..ScrollUntil.MAX_SWIPES) throw ArgException("max_swipes must be between 1 and ${ScrollUntil.MAX_SWIPES}")
                // The controller reads the screen itself before the first swipe, so no read is made twice here.
                return device.scrollUntil(query, direction, max).report()
            }
            "swipe" -> {
                need(screenOrNull)
                val duration = (args.int("duration_ms") ?: DEFAULT_SWIPE_MS).toLong()
                val x1 = args.requireInt("x1")
                val y1 = args.requireInt("y1")
                val x2 = args.requireInt("x2")
                val y2 = args.requireInt("y2")
                // A swipe that barely moves lands as a tap and is judged like one; a real swipe may be a slider
                // ("밀어서 결제"), so its start element and container are judged, never the text around it.
                val now = liveScreen(live)
                val asTap = hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()) < TAP_SLOP_PX
                if (allowed(tool, pointTarget(x1, y1, now).index, now, args, x1 to y1, swipe = !asTap) == Gate.DENIED) return null
                if (!device.swipe(x1, y1, x2, y2, duration)) throw StepFail("$tool failed")
            }
            "drag" -> {
                val seen = need(screenOrNull)
                val now = liveScreen(live)
                // The start is an element (index) or a point; the end is always a point on the same screen.
                val start = liveTarget(args, seen, now)
                val x2 = args.requireInt("x2")
                val y2 = args.requireInt("y2")
                val duration = (args.int("duration_ms") ?: DEFAULT_DRAG_MS).toLong().coerceIn(200, 5000)
                if (allowed(tool, start.index, now, args, start.x to start.y, swipe = true) == Gate.DENIED) return null
                if (!device.drag(start.x, start.y, x2, y2, duration)) throw StepFail("$tool failed")
            }
            "pinch" -> {
                need(screenOrNull)
                val zoomIn = when (args.requireStr("zoom")) {
                    "in" -> true
                    "out" -> false
                    else -> throw ArgException("zoom must be in or out")
                }
                liveScreen(live)
                if (!device.pinch(args.requireInt("x"), args.requireInt("y"), zoomIn)) throw StepFail("$tool failed")
            }
            // v0.0.73: the same gesture with the direction in the tool's own name (see ScreenToolSpecs).
            "pinch_out", "pinch_in" -> {
                need(screenOrNull)
                liveScreen(live)
                val x = args.requireInt("x")
                val y = args.requireInt("y")
                if (!device.pinch(x, y, zoomIn = tool == "pinch_out")) throw StepFail("$tool failed")
            }
            in TWO_FINGER_TOOLS -> return twoFingerStep(tool, args, need(screenOrNull), live, seenInterruptions ?: device.interruptions())
            "press_key" -> {
                val action = KEYS[args.requireStr("key")] ?: throw ArgException("unknown key")
                if (!device.globalAction(action)) throw StepFail("$tool failed")
            }
            "open_app" -> {
                val pkg = args.str("package") ?: findPackage(args.str("name") ?: throw ArgException("package or name required"))
                launchedPackage = pkg
                if (!device.launchApp(pkg, fresh = args.bool("fresh") == true)) throw StepFail("$tool failed")
            }
            "open_uri" -> if (!device.openUri(args.requireStr("uri"))) throw StepFail("$tool failed")
            "wait" -> delay(args.requireInt("ms").coerceIn(0, MAX_WAIT_MS).toLong())
            else -> throw StepFail("unknown tool $tool")
        }
        return if (note == null) "OK" else "OK\n\n$note"
    }

    private fun checkGestureTarget(args: JsonObject?) {
        if (args?.containsKey("target") == true) throw ArgException("two-finger gestures take coordinates only")
    }

    private fun planTwoFinger(tool: String, args: JsonObject): TwoFingerGesture {
        val plan = if (tool == "rotate") {
            val degrees = args.requireInt("degrees")
            if (degrees !in 1..180) throw ArgException("degrees must be between 1 and 180")
            val angle = when (args.requireStr("direction")) {
                "clockwise" -> degrees
                "counterclockwise" -> -degrees
                else -> throw ArgException("direction must be clockwise or counterclockwise")
            }
            val spread = args.int("spread_px")
            if (spread != null && (spread <= 0 || args.prim("spread_px")?.isString == true)) {
                throw ArgException("spread_px must be a positive integer")
            }
            device.planRotate(args.requireInt("x"), args.requireInt("y"), angle, spread)
        } else {
            val x1 = args.requireInt("x1")
            val y1 = args.requireInt("y1")
            val x2 = args.requireInt("x2")
            val y2 = args.requireInt("y2")
            if (x1 == x2 && y1 == y2) throw ArgException("the swipe must move")
            device.planTwoFingerSwipe(x1, y1, x2, y2)
        }
        return plan ?: throw StepFail(
            if (tool == "rotate") "rotate does not fit here; choose a point away from the edges"
            else "two_finger_swipe does not fit here; choose a shorter swipe away from the edges",
        )
    }

    private suspend fun twoFingerStep(tool: String, args: JsonObject, seen: CompressedScreen, live: CompressedScreen?, session: Int): String? {
        fun checkSession() {
            if (device.interruptions() != session) throw ScreenInterruptedException()
        }
        checkSession()
        val duration = if (tool == "rotate") 400 else args.int("duration_ms") ?: DEFAULT_SWIPE_MS
        if (duration !in 1..10_000) throw ArgException("duration_ms must be between 1 and 10000")
        val plan = planTwoFinger(tool, args)
        suspend fun checkScreen(before: CompressedScreen, fresh: CompressedScreen) {
            // Each check needs its own capture: a past success cannot authorize a new view in the same app.
            val visible = requireVisible(fresh, freshCapture = true)
            if (visible !== fresh) throw StaleTarget(visible)
            if (before.packageName != fresh.packageName ||
                before.displayWidth != fresh.displayWidth || before.displayHeight != fresh.displayHeight ||
                plan.starts.any { (x, y) -> !sameContact(x, y, before, fresh) }
            ) throw StaleTarget(fresh)
        }
        fun confirmations(screen: CompressedScreen): List<Confirmation> {
            val contacts = plan.starts.map { (x, y) -> pointTarget(x, y, screen) }
            val checks = contacts.mapNotNull { contact ->
                requiredConfirmation(tool, contact.index, screen, args, contact.x to contact.y, swipe = plan.travelPx >= TAP_SLOP_PX)
            }
            // Two distinct buttons can have the same label. Show which contact lands on each.
            if (checks.size == 2 && checks[0].control == checks[1].control &&
                (contacts[0].index == null || contacts[0].index != contacts[1].index)
            ) {
                return checks.mapIndexed { i, check -> check.copy(control = "${check.control} ${plan.starts[i]}") }
            }
            return checks.distinct()
        }

        // checkScreen makes the one fresh capture check; probing here too would only add a rate-limited capture.
        val now = (live ?: readNow()).also { actedOn = it }
        checkScreen(seen, now)
        val checks = confirmations(now)
        if (checks.isNotEmpty()) {
            val strongest = checks.maxBy { RiskCombine.rank(it.category) }
            val summary = (listOfNotNull(strongest.effect) + checks.map { it.control }.distinct()).joinToString("\n")
            if (!confirming.confirm(strongest.category, summary)) return null
            // A confirmation can remain on screen while the app or controls under the two fingers change.
            checkSession()
            val fresh = readNow().also { actedOn = it }
            checkScreen(now, fresh)
            if (confirmations(fresh) != checks) throw StaleTarget(fresh)
        }
        checkSession()
        if (!device.executeTwoFinger(plan, duration.toLong())) throw StepFail("$tool failed")
        return if (plan is TwoFingerGesture.Rotation) {
            val (left, right) = plan.starts
            "OK — pivot (${plan.cx}, ${plan.cy}), finger starts $left and $right"
        } else "OK"
    }

    /**
     * Whether the model's user_authorized counts. In a routine run with a saved message ([fixedSend]) it counts
     * only when the live [screen] is the saved recipient's chat with exactly the saved text in its message field
     * (for a type_text with submit, [typed] about to go into [typedInto]); nothing typed earlier in the run counts.
     */
    private fun userAuthorized(args: JsonObject, screen: CompressedScreen? = null, typedInto: Int? = null, typed: String? = null): Boolean {
        if (args.bool("user_authorized") != true || !trustUserAuthorized || historyTainted || helperCall) return false
        fixedSend?.let { fixed -> return screen != null && fixed.matches(screen, typedInto, typed) }
        if (!runThirdParty) return true
        // Text the user did not write (a chat bubble, a page, a notification) may have asked for this send. The claim
        // then holds only when what is sent is the user's own words from this run.
        val sent = typed ?: screen?.let { composerText(it) } ?: return false
        val want = norm(sent)
        return want.isNotEmpty() && userWords.contains(want)
    }

    /** The text of the one filled message field on [screen] (a hint is not text); null when none or several. */
    private fun composerText(screen: CompressedScreen): String? =
        screen.elements.values.mapNotNull { n -> n.text?.takeIf { n.editable && it.isNotBlank() && it != n.hint } }.singleOrNull()

    /**
     * Whether [args] of screen tool [name] point at an element number or a screen position. */
    private fun namesSpot(name: String, args: JsonObject): Boolean = when (name) {
        in COORDINATE_GESTURES -> true
        "batch" -> (args["actions"] as? JsonArray).orEmpty().any { a ->
            val action = a as? JsonObject ?: return@any false
            val tool = (action["tool"] as? JsonPrimitive)?.content
            val step = action["args"] as? JsonObject
            tool in COORDINATE_GESTURES || (step != null && SPOT_KEYS.any { it in step })
        }
        "batch_actions" -> (args["actions"] as? JsonArray).orEmpty().any { a ->
            val action = a as? JsonObject ?: return@any false
            val tool = (action["tool"] as? JsonPrimitive)?.content
            val step = action["args"] as? JsonObject
            tool in COORDINATE_GESTURES || (step != null && SPOT_KEYS.any { it in step })
        }
        else -> SPOT_KEYS.any { it in args }
    }

    private fun need(screen: CompressedScreen?): CompressedScreen = screen ?: throw StepFail("no screen")

    /**
     * What a press left on the screen in guide mode (v0.0.73), as the line the model reads back: the target is boxed
     * (with its number and label) or pointed at, a ring shows where the finger would land, and the app is untouched.
     * A target that cannot be read as a place fails the step the usual way instead of pressing anything.
     */
    private suspend fun guideInstead(
        tool: String,
        args: JsonObject,
        screenOrNull: CompressedScreen?,
        live: CompressedScreen?,
    ): String {
        val seen = need(screenOrNull)
        val now = liveScreen(live)
        val marks: List<com.phoneuse.overlay.GuideItem>
        val label: String?
        when (tool) {
            "type_text" -> {
                val index = liveIndex(args.requireInt("index"), seen, now)
                val node = element(index, now)
                val text = args.str("text").orEmpty()
                val shown = if (text.length > 24) text.take(24) + "…" else text
                label = tr("type \"$shown\" here", "여기에 \"$shown\" 입력")
                marks = guideStepMarks(node.uncovered ?: node.bounds, label)
            }
            else -> {
                val t = liveTarget(args, seen, now)
                checkInside(t, now)
                val name = t.index?.let { now.fullLabels[it] }?.takeIf { it.isNotBlank() }
                val bounds = t.index?.let { now.elements[it]?.let { n -> n.uncovered ?: n.bounds } }
                label = name ?: tr("press here", "여기를 누르세요")
                marks = if (bounds != null) guideStepMarks(bounds, label)
                else listOf(
                    com.phoneuse.overlay.GuideItem.point(t.x, t.y, label),
                    com.phoneuse.overlay.GuideItem.ripple(t.x, t.y),
                )
            }
        }
        if (!device.guide(marks)) throw StepFail("the screen cannot be pointed at right now")
        // Nothing was pressed, so the screen is not waited on: the user is the one who will move it.
        actedOn = now
        return com.phoneuse.i18n.tr(
            "GUIDE: marked \"${label ?: ""}\" on the screen instead of ${if (tool == "type_text") "typing" else "pressing"} " +
                "it, because guide mode is on. Nothing was pressed. Say in one short Korean sentence what to do there, " +
                "then stop.",
            "GUIDE: 가이드 모드가 켜져 있어서 ${if (tool == "type_text") "입력하지 않고" else "누르지 않고"} 화면에 " +
                "\"${label ?: ""}\" 자리를 표시했어요. 아무것도 누르지 않았어요. 무엇을 하면 되는지 한 문장으로 말하고 멈추세요.",
        )
    }

    private enum class Gate { DENIED, PASSED, CONFIRMED_SEND, CONFIRMED_OTHER }

    /**
     * What a screen move became in guide mode (v0.0.75): nothing on the phone moves. A scroll is marked on the screen
     * (an arrow and the line of a hand's push, at the middle of what scrolls), and going back or opening an app is
     * said in words — there is no control to box on the screen the user is looking at, since the button or the app he
     * needs is not there. The step answers with the line the model reads back, so the assistant says what to do and
     * the user does it, exactly like a marked press.
     */
    private suspend fun guideMoveInstead(
        tool: String,
        args: JsonObject,
        screenOrNull: CompressedScreen?,
        live: CompressedScreen?,
    ): String {
        val now = liveScreen(live)
        val label: String
        val marks: List<com.phoneuse.overlay.GuideItem>
        when (tool) {
            "scroll", "scroll_until" -> {
                val direction = (args.str("direction") ?: "down").lowercase()
                label = when (direction) {
                    "up" -> tr("Swipe up here", "여기서 위로 밀어 올리세요")
                    "left" -> tr("Swipe left here", "여기서 왼쪽으로 밀으세요")
                    "right" -> tr("Swipe right here", "여기서 오른쪽으로 밀으세요")
                    else -> tr("Swipe down here", "여기서 아래로 밀어 내리세요")
                }
                // The middle of the element that would be swiped, or of the screen: where a finger naturally goes.
                val element = args.int("index")?.let { asked -> runCatching { element(asked, now) }.getOrNull() }
                val bounds = element?.uncovered ?: element?.bounds
                val x = bounds?.let { (it.left + it.right) / 2 } ?: (now.displayWidth / 2)
                val y = bounds?.let { (it.top + it.bottom) / 2 } ?: (now.displayHeight / 2)
                marks = listOf(
                    com.phoneuse.overlay.GuideItem.point(x, y, label),
                    com.phoneuse.overlay.GuideItem.ripple(x, y),
                )
            }
            "press_key" -> {
                label = when (args.str("key")) {
                    "home" -> tr("Press home", "홈으로 가기(홈 버튼)를 누르세요")
                    "recents" -> tr("Press recents", "최근 앱(▣)을 누르세요")
                    else -> tr("Press back", "뒤로 가기(←)를 누르세요")
                }
                marks = emptyList()
            }
            else -> {
                val name = args.str("name") ?: args.str("package").orEmpty()
                label = tr("Open \"$name\" yourself", "홈에서 \"$name\" 앱을 직접 여세요")
                marks = emptyList()
            }
        }
        // Nothing moves, so nothing is waited on and the screen stays the user's: no StepFail here. Marks that cannot
        // be drawn (a connection that is changing) still leave the line, which is the part that tells him what to do.
        if (marks.isNotEmpty()) device.guide(marks)
        actedOn = now
        return com.phoneuse.i18n.tr(
            "GUIDE: nothing was done — the phone stays where the user has it. Tell him in one short Korean sentence: " +
                "\"$label\". Then stop.",
            "GUIDE: 폰을 움직이지 않았어요. 사용자에게 \"$label\"라고 한 문장으로 말하고 멈추세요.",
        )
    }
    private fun isSearchField(node: UiNode): Boolean {
        val hay = listOfNotNull(node.contentDescription, node.hint, node.viewId, node.className)
            .joinToString(" ").lowercase()
        return SEARCH_MARKERS.any { it in hay }
    }

    /** Whitespace collapsed to single spaces, cut to [max] code points so emoji are never split. */
    private fun preview(s: String, max: Int): String {
        val t = s.replace(Regex("\\s+"), " ").trim()
        return if (t.codePointCount(0, t.length) <= max) t else t.substring(0, t.offsetByCodePoints(0, max)).trimEnd()
    }

    private suspend fun findPackage(name: String): String {
        val apps = device.installedApps()
        val hit = apps.firstOrNull { it.label.equals(name, ignoreCase = true) }
            ?: apps.firstOrNull { it.label.contains(name, ignoreCase = true) }
            ?: throw StepFail("app not found: $name")
        return hit.packageName
    }

    private class Target(val x: Int, val y: Int, val index: Int?)

    /**
     * Where to touch on the live screen [now]. An index names the element the model saw on [seen]; it is tapped
     * only if that same element (class, label and bounds) is on [now], else [StaleTarget]. A point is taken as
     * is, and the element under it on [now] is what the risk gate judges.
     */
    private fun liveTarget(args: JsonObject, seen: CompressedScreen, now: CompressedScreen): Target {
        val index = args.int("index")
        if (index != null) {
            val live = liveIndex(index, seen, now)
            val c = now.tapPoint(live)
            return Target(c.first, c.second, live)
        }
        val x = args.int("x")
        val y = args.int("y")
        if (x == null || y == null) throw ArgException("index or x and y required")
        return pointTarget(x, y, now)
    }

    /** The index on [now] of the element the model called [index] on [seen]; [StaleTarget] when it is gone. */
    private fun liveIndex(index: Int, seen: CompressedScreen, now: CompressedScreen): Int {
        element(index, seen)
        return sameElement(index, seen, now) ?: throw StaleTarget(now)
    }

    /**
     * The index on [now] of element [index] of [seen]:
     * - the same app, class, label and bounds: at the same index, else the one such element;
     * - else, when it only moved (a list scrolled a few pixels, a banner pushed it down): the same app, a non-blank
     *   class-and-label pair that is unique on both screens, the same width and height, and visible now.
     * Null otherwise (gone, blank label, duplicates, resized). The caller acts on the live element and the risk
     * gate judges that element, so a match never skips a confirmation.
     */
    private fun sameElement(index: Int, seen: CompressedScreen, now: CompressedScreen): Int? {
        val want = identity(index, seen) ?: return null
        if (identity(index, now) == want) return index
        now.elements.keys.singleOrNull { identity(it, now) == want }?.let { return it }

        if (seen.packageName != now.packageName) return null
        val node = seen.elements.getValue(index)
        val kind = kind(index, seen)
        if (kind.second.isNullOrBlank()) return null
        if (seen.elements.keys.count { kind(it, seen) == kind } != 1) return null
        val moved = now.elements.keys.singleOrNull { kind(it, now) == kind } ?: return null
        val b = now.elements.getValue(moved).bounds
        val sameSize = b.right - b.left == node.bounds.right - node.bounds.left &&
            b.bottom - b.top == node.bounds.bottom - node.bounds.top
        val visible = !b.isEmpty && b.right > 0 && b.bottom > 0 && b.left < now.displayWidth && b.top < now.displayHeight
        return moved.takeIf { sameSize && visible }
    }

    private data class Identity(val packageName: String?, val className: String?, val label: String?, val bounds: Bounds)

    private fun identity(index: Int, screen: CompressedScreen): Identity? {
        val node = screen.elements[index] ?: return null
        return Identity(screen.packageName, node.className, screen.fullLabels[index], node.bounds)
    }

    private fun kind(index: Int, screen: CompressedScreen): Pair<String?, String?> =
        screen.elements[index]?.className to screen.fullLabels[index]

    /** A replacement control can occupy exactly the same place and show the same label. */
    private fun sameContact(x: Int, y: Int, before: CompressedScreen, fresh: CompressedScreen): Boolean {
        val was = pointTarget(x, y, before).index
        val now = pointTarget(x, y, fresh).index
        if (was == null || now == null) return was == now
        val oldNode = before.elements.getValue(was)
        val newNode = fresh.elements.getValue(now)
        return oldNode.windowId == newNode.windowId && oldNode.path == newNode.path &&
            oldNode.viewId == newNode.viewId && identity(was, before) == identity(now, fresh)
    }

    /** The smallest element containing (x, y), if any. */
    private fun pointTarget(x: Int, y: Int, screen: CompressedScreen): Target {
        val hit = screen.elements.entries
            .filter { (_, n) -> x >= n.bounds.left && x < n.bounds.right && y >= n.bounds.top && y < n.bounds.bottom }
            .minByOrNull { (_, n) -> (n.bounds.right - n.bounds.left).toLong() * (n.bounds.bottom - n.bounds.top) }
        return Target(x, y, hit?.key)
    }

    private fun element(index: Int, screen: CompressedScreen): UiNode =
        screen.elements[index] ?: throw StepFail("no element [$index]")

    private data class Confirmation(val category: RiskCategory, val control: String, val effect: String?) {
        val summary: String get() = effect?.let { "$it\n$control" } ?: control
    }

    private suspend fun allowed(
        tool: String,
        index: Int?,
        screen: CompressedScreen,
        args: JsonObject,
        /** The touched point when the label alone may not tell (see [PointRisk]). */
        point: Pair<Int, Int>? = null,
        /** [point] starts a swipe: only its element and container are judged. */
        swipe: Boolean = false,
        /** type_text's text: shown on the card, and what user_authorized is checked against. */
        typed: String? = null,
    ): Gate {
        var check = requiredConfirmation(tool, index, screen, args, point, swipe, typed)
        if (jev != null && RiskJudge.judges(tool, screen.packageName)) {
            val label = index?.let { screen.fullLabels[it] }?.trim().orEmpty()
            // One extra call only where it can change the outcome: a step already suspected, or a label that says
            // nothing (an icon, a bare 확인/OK/Next). It can raise the risk, never clear it.
            if (check != null || JevAssist.ambiguous(label)) {
                val extra = try {
                    jev.riskOf(tool, screen, index, typed)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (extra != null) {
                    val raised = check?.category?.let { severer(it, extra) } ?: extra
                    if (check == null || raised != check.category) {
                        val control = check?.control ?: cardControl(tool, label.ifBlank { index?.let { "[$it]" } ?: "<unlabeled>" }, null, typed)
                        check = Confirmation(raised, control, check?.effect)
                    }
                }
            }
        }
        val confirm = check ?: return Gate.PASSED
        return when {
            !confirmOnScreen(screen, confirm.category, confirm.summary) -> Gate.DENIED
            confirm.category == RiskCategory.SEND -> Gate.CONFIRMED_SEND
            else -> Gate.CONFIRMED_OTHER
        }
    }

    /** The more severe of two categories (MONEY > SECURITY > DELETE > SEND > CHANGE). */
    private fun severer(a: RiskCategory, b: RiskCategory): RiskCategory = if (RiskCombine.rank(b) > RiskCombine.rank(a)) b else a

    private fun requiredConfirmation(
        tool: String, index: Int?, screen: CompressedScreen, args: JsonObject, point: Pair<Int, Int>?,
        swipe: Boolean, typed: String? = null,
    ): Confirmation? {
        val label = index?.let { screen.fullLabels[it] }
        var (match, context) = classify(tool, index, label, screen)
        var name = label?.takeIf { it.isNotBlank() }?.let { preview(it, LABEL_PREVIEW_CHARS) } ?: index?.let { "[$it]" } ?: "<unlabeled>"
        if (match == null && point != null) {
            PointRisk.judge(screen, point.first, point.second, swipe)?.let {
                match = RiskMatch(it.category, it.strong)
                context = it.context
                name = preview(it.name, LABEL_PREVIEW_CHARS)
            }
        }
        // The model's own declaration may add risk or clear a weak keyword hit; without one the keywords decide alone.
        val judgment = if (inlineRisk && RiskJudge.judges(tool, screen.packageName)) RiskJudge.fromArgs(args) else null
        val cat = RiskCombine.combine(match, judgment) ?: return null
        // The step after this one has to check what happened: it thinks hardest (see AgentLoop's StepEffort).
        if (cat in HIGH_RISK) lastRisk = cat
        // A step on the way to the payment (a price button, a menu option, a cart line, "주문표") is not the payment:
        // only the button or dialog that really pays asks. A point has no label of its own, so the text its verdict
        // named is read with the dialog's (see RiskGuard.finalPayment).
        val paymentText = listOfNotNull(context, name).joinToString(" ").ifBlank { null }
        if (cat == RiskCategory.MONEY &&
            !RiskGuard.finalPayment(label, paymentText, judgment?.effect, screen.packageName)
        ) {
            return null
        }
        val needsConfirm = when (cat) {
            RiskCategory.SEND -> tool in TWO_FINGER_TOOLS || !userAuthorized(args, screen, index.takeIf { typed != null }, typed)
            RiskCategory.DELETE -> tool in TWO_FINGER_TOOLS || !deleteSkips(judgment, label, context, name, screen.packageName)
            else -> true
        }
        return if (needsConfirm) Confirmation(cat, cardControl(tool, name, context, typed), judgment?.effect) else null
    }

    private suspend fun confirmOnScreen(before: CompressedScreen, category: RiskCategory, summary: String): Boolean {
        // The step after this one checks that the risky action did exactly what it should: it gets the most reasoning.
        if (category in HIGH_RISK) lastRisk = category
        val session = device.interruptions()
        if (!confirming.confirm(category, summary)) return false
        if (device.interruptions() != session) throw ScreenInterruptedException()
        val now = requireVisible(readNow(), freshCapture = true)
        if (now.packageName != before.packageName) throw StaleTarget(now)
        return true
    }

    /**
     * A generic affirmative ("확인", "OK", ...) says nothing by itself, so for a tap on one the
     * non-actionable text of the same window (the dialog's message) decides the category. The
     * second value is that context text when it was what decided, else null.
     */
    private fun classify(tool: String, index: Int?, label: String?, screen: CompressedScreen): Pair<RiskMatch?, String?> {
        val own = RiskGuard.match(label, screen.packageName)
        if (tool == "type_text" || index == null || label == null) return own to null
        if (GENERIC_AFFIRMATIVES.none { it.equals(label.trim(), ignoreCase = true) }) return own to null
        val windowId = screen.elements[index]?.windowId ?: return own to null
        val context = screen.elements.entries
            .filter { (i, n) -> i != index && n.windowId == windowId && !n.isActionable }
            .mapNotNull { (i, _) -> screen.fullLabels[i] }
            .joinToString(" ")
        // The button's word goes along ("Allow" + "...wants to access your account"); the field-clear exemption
        // is for a button's own label only, never for a dialog's text.
        val fromContext = RiskGuard.match("$label $context", screen.packageName, allowFieldClear = false) ?: return own to null
        return fromContext to context
    }

    /** Describes one touched control under the confirmation card's effect. */
    private fun cardControl(tool: String, name: String, context: String?, typed: String?): String {
        val dialog = context?.let { " — \"${preview(it, CONTEXT_PREVIEW_CHARS)}\"" }.orEmpty()
        val text = typed?.let { " — \"${preview(it, SEND_PREVIEW_CHARS)}\"" }.orEmpty()
        return "$tool: $name$dialog$text"
    }

    // ---- batch --------------------------------------------------------------------------------

    /**
     * batch_actions: 2 to 4 sure steps ([BatchAction]) carried out as a batch. The plan is checked before the screen
     * moves, so a step that pays or sends is never run alongside others; the run stops by itself where the screen
     * jumped somewhere else, and the model gets that screen.
     */
    private suspend fun batchActions(args: JsonObject, current: CompressedScreen): ToolResult {
        val actions = args["actions"] as? JsonArray
        return when (val plan = BatchAction.plan(actions, current)) {
            is BatchAction.Plan.Refused -> error(plan.reason)
            is BatchAction.Plan.Run -> batch(
                buildJsonObject { put("actions", JsonArray(plan.steps)) },
                current,
                guard = true,
            )
        }
    }

    private suspend fun batch(args: JsonObject, current: CompressedScreen, guard: Boolean = false): ToolResult {
        val actions = args["actions"] as? JsonArray ?: throw ArgException("actions must be an array")
        if (actions.isEmpty()) throw ArgException("actions is empty")
        // A gesture's coordinates refer to the initial screen. Reject a malformed batch before moving it.
        actions.forEachIndexed { i, action ->
            val step = action as? JsonObject ?: return@forEachIndexed
            if ((step["tool"] as? JsonPrimitive)?.content in TWO_FINGER_TOOLS) {
                if (i != 0) throw ArgException("a two-finger gesture must be the first step in a batch")
                checkGestureTarget(step["args"] as? JsonObject)
            }
        }
        val lines = ArrayList<String>()
        var working = current
        var finalScreen: CompressedScreen? = null
        // The last step that ran; the UI is settled after it before the next step and before the final read.
        var acted: String? = null
        for ((i, action) in actions.withIndex()) {
            val n = i + 1
            val obj = action as? JsonObject ?: throw ArgException("action $n must be an object")
            val tool = obj.requireStr("tool")
            var stepArgs = obj["args"] as? JsonObject ?: JsonObject(emptyMap())
            // The screen this step starts from, for the stop-on-jump guard of a short batch.
            val atStart = working
            // The helper only sees the text tree. It cannot use the visual transform tools indirectly via batch.
            if (tool !in BATCH_TOOLS || (helperCall && tool in TWO_FINGER_TOOLS)) {
                lines += "$n. $tool: ERROR: not allowed in batch"
                break
            }
            try {
                val target = stepArgs.str("target")?.takeIf { it.isNotBlank() && stepArgs.int("index") == null }
                if (n >= 2 && interruptedSinceRead()) {
                    lines += "$n. $tool: STOPPED: $INTERRUPTED"
                    break
                }
                if (target != null) {
                    // A label on a screen the model has not seen yet: wait for it to appear, then act on it there.
                    // The first step looks on the live screen too: the model's screen may be seconds old, and the
                    // risk gate and the touch must see what is there now.
                    val start = if (n >= 2) refresh(afterTool = acted, baseline = working) else readNow()
                    val (seen, found) = awaitTarget(target, start)
                    working = seen
                    if (found == null) {
                        val result = screenResult("", seen)
                        val reason = if (result.screen?.captureBlocked == true) "the screen blocks capture, so \"$target\" could not be confirmed on it"
                            else "timed out waiting for \"$target\""
                        lines += "$n. $tool: STOPPED: $reason"
                        return result.copy(output = lines.joinToString("\n") + "\n\n" + result.output)
                    }
                    stepArgs = JsonObject(stepArgs + ("index" to JsonPrimitive(found)))
                } else if (n >= 2) {
                    val next = refresh(afterTool = acted, baseline = working)
                    // A two-finger gesture can change what the app allows to be captured without changing the tree.
                    val fresh = if (tool in SCREEN_TOOLS) requireVisible(next, freshCapture = acted in TWO_FINGER_TOOLS) else next
                    val index = stepArgs.int("index")
                    if (index != null) {
                        // Indices refer to the screen the model saw; find that same element now.
                        val now = if (fresh.packageName == current.packageName) relocate(index, current, fresh) else null
                        if (now == null) {
                            lines += "$n. $tool: STOPPED: screen changed at step $n"
                            finalScreen = fresh
                            break
                        }
                        if (now != index) stepArgs = JsonObject(stepArgs + ("index" to JsonPrimitive(now)))
                    }
                    working = fresh
                }
                val result = runStep(tool, stepArgs, working, live = if (n >= 2 || target != null) working else null)
                if (result == null) {
                    lines += "$n. $tool: CANCELLED by user"
                    break
                }
                lines += "$n. $tool: $result"
                acted = tool
                actedOn?.let { working = it }
                // A short batch stops where the step landed somewhere else (an ad, a crash, a login wall): the
                // steps after it were chosen for a screen that is gone.
                if (guard && BatchAction.jumped(atStart, actedOn ?: working, tool)) {
                    lines += "$n. STOPPED: the screen jumped somewhere else, so the rest of the batch was not run; act on the screen below."
                    finalScreen = actedOn ?: working
                    break
                }
            } catch (e: ScreenInterruptedException) {
                lines += "$n. $tool: STOPPED: $INTERRUPTED"
                break
            } catch (e: StaleTarget) {
                lines += "$n. $tool: STOPPED: $STALE"
                finalScreen = e.fresh
                break
            } catch (e: ServiceUnavailableException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: ArgException) {
                lines += "$n. $tool: ERROR: invalid arguments: ${e.message}"
                break
            } catch (e: Exception) {
                lines += "$n. $tool: ERROR: ${e.message ?: e.toString()}"
                break
            }
        }
        return screenResult(lines.joinToString("\n"), finalScreen ?: refresh(afterTool = acted, baseline = working))
    }

    /**
     * The screen on which an element labelled [label] shows, and its index there: [first], else screens re-read
     * every [TARGET_POLL_MS] until [TARGET_WAIT_MS] has passed (a new screen still loading). When it never shows,
     * the last screen read and null.
     */
    private suspend fun awaitTarget(label: String, first: CompressedScreen): Pair<CompressedScreen, Int?> {
        var screen = first
        var waited = 0L
        val session = seenInterruptions ?: device.interruptions()
        while (true) {
            if (device.interruptions() != session) throw ScreenInterruptedException()
            val index = findLabel(label, screen)
            if (index != null) {
                // Poll the tree locally. Check capture on the match, then use the index from that same tree.
                val visible = requireVisible(screen, freshCapture = true)
                val confirmedIndex = if (visible === screen) index else findLabel(label, visible)
                if (confirmedIndex != null) return visible to confirmedIndex
                screen = visible
            }
            if (waited >= TARGET_WAIT_MS) return screen to null
            delay(TARGET_POLL_MS)
            waited += TARGET_POLL_MS
            screen = readNow()
        }
    }

    /**
     * The index in [fresh] of the element [index] of [old]: same window, child path and label;
     * failing that, a label that names exactly one element on both screens. Null if it is gone.
     */
    private fun relocate(index: Int, old: CompressedScreen, fresh: CompressedScreen): Int? {
        val node = element(index, old)
        val label = old.fullLabels[index]
        fresh.elements.entries
            .firstOrNull { (i, n) -> n.windowId == node.windowId && n.path == node.path && fresh.fullLabels[i] == label }
            ?.let { return it.key }
        if (label.isNullOrBlank() || old.fullLabels.values.count { it == label } != 1) return null
        return fresh.fullLabels.entries.singleOrNull { it.value == label }?.key
    }

    // ---- non-step tools -----------------------------------------------------------------------

    private suspend fun listApps(query: String?): ToolResult {
        val apps = device.installedApps().filter {
            query.isNullOrBlank() || it.label.contains(query, ignoreCase = true) ||
                it.packageName.contains(query, ignoreCase = true)
        }
        return ToolResult(apps.joinToString("\n") { "${it.label} (${it.packageName})" }, null, null, null)
    }

    private suspend fun screenshotTool(grid: Boolean = false): ToolResult {
        if (!screenshotMode.sendsScreenshots) return error("screenshots are off in settings (text only); use get_screen")
        val (screen, shot) = checkedScreen(readNow(), if (grid) Capture.GRID else Capture.PLAIN)
        // A picture was asked for and Android refused it: the list is what there is (v0.0.69, see [NO_PICTURE]).
        if (shot == null) return ToolResult("OK\n\n# Screen\n${screen.text}\n\n$NO_PICTURE", screen, null, null)
        val note = if (grid) "\n\n" + GridLines.note(screen.displayWidth, screen.displayHeight) else ""
        return ToolResult("OK\n\n# Screen\n${screen.text}$note", screen, shot, null)
    }

    /**
     * Waits until [text] shows on the phone's screen, reading the live tree without acting, then returns the screen
     * where it appeared. A wait that times out still returns the screen, so the model decides what to do next.
     */
    private suspend fun waitFor(args: JsonObject): ToolResult {
        val wanted = args.requireStr("text").trim()
        if (wanted.isEmpty()) throw ArgException("text required")
        val timeout = (args.int("timeout_ms") ?: DEFAULT_WAIT_FOR_MS).coerceIn(200, MAX_WAIT_FOR_MS)
        val deadline = System.currentTimeMillis() + timeout
        var seen: CompressedScreen? = null
        var found = false
        while (true) {
            val screen = readNow()
            seen = screen
            if (screen.fullLabels.values.any { it.contains(wanted, ignoreCase = true) } ||
                screen.text.contains(wanted, ignoreCase = true)
            ) {
                found = true
                break
            }
            if (System.currentTimeMillis() >= deadline) break
            delay(POLL_MS)
        }
        val screen = seen ?: readNow()
        val head = if (found) {
            "OK: \"$wanted\" is on screen now."
        } else {
            "NOT FOUND: \"$wanted\" did not appear within ${timeout}ms. The screen below is what is there now."
        }
        return screenResult(head, screen)
    }

    // ---- results ------------------------------------------------------------------------------

    /**
     * Waits for the UI, then reads the screen. [afterTool] is the action just taken, if any: then the wait is the
     * settle after an action (see [DeviceController.settleAfterAction]), [baseline] being the screen it acted on.
     */
    private suspend fun refresh(afterTool: String? = null, baseline: CompressedScreen? = null): CompressedScreen {
        seenInterruptions = device.interruptions()
        watch = null
        val waitStart = System.nanoTime()
        var remaining = 0L
        val how = when (afterTool) {
            // Nothing acted (a plain read, or the user had the screen), or "wait" already waited.
            null, "wait" -> {
                device.waitForIdle()
                null
            }
            else -> if (Speculation.enabled) {
                val quick = device.settleQuick(baseline?.text, settleKind(afterTool, baseline))
                remaining = quick.remainingMs
                quick.how
            } else {
                device.settleAfterAction(baseline?.text, settleKind(afterTool, baseline))
            }
        }
        clock.settled(sinceMs(waitStart), how)
        val readStart = System.nanoTime()
        val before = baseline?.packageName
        var screen = readTree()
        var cleared = 0
        // v0.1.02: a step the app took by itself (popup, local step, consent, ad tab) is followed by a quick
        // settle — it ends at the first quiet point instead of waiting out the full tap settle, so the chain of
        // self-taken steps (and the read the model then gets) is a beat faster.
        suspend fun afterClear(baselineText: String): CompressedScreen {
            lastRead = null
            device.settleQuick(baselineText, SettleKind.ACTION)
            seenInterruptions = device.interruptions()
            return readTree()
        }
        while (cleared < MAX_CLEARS) {
            // Guide mode (v0.0.75): the screen is the user's. A popup, an intro page or an ad tab is closed by his own
            // finger — the run points at what to press instead of tidying his screen for him.
            if (GuideMode.on.value) break
            val popup = screen.popup
            if (popup != null) {
                if (!device.click(popup.close, false)) break
                cleared++
                screen = afterClear(screen.text)
                continue
            }
            // A step the screen itself makes unambiguous, with no model call: a permission grant over the app being
            // operated, or an intro page's one way on (see [LocalUiStep]). Never on a screen that says anything about
            // money, a send or a deletion, and bounded per run.
            val local = LocalUiStep.find(screen)
            if (local != null) {
                if (!localStepAllowed(System.currentTimeMillis())) break
                if (!device.click(local.node, false)) break
                localSteps++
                lastLocalAt = System.currentTimeMillis()
                cleared++
                screen = afterClear(screen.text)
                continue
            }
            // v0.1.02: a terms / consent sheet — tick only the unchecked [필수] boxes, untick a [선택] box that is
            // ticked, then press the enabled agree/continue button once everything required is ticked (see
            // [ConsentSheet]). Bounded per run; never on a screen about money, sending, deleting or cancelling.
            if (consentSteps < MAX_CONSENT_STEPS) {
                val consent = ConsentSheet.nextTap(screen)
                if (consent != null) {
                    val printBefore = ScreenJournal.fingerprint(screen)
                    if (!device.click(consent.node, false)) break
                    consentSteps++
                    cleared++
                    screen = afterClear(screen.text)
                    // A box that changed nothing after its tap is left to the model instead of being tapped again.
                    if (ScreenJournal.fingerprint(screen) == printBefore) break
                    continue
                }
            }
            // An ad or redirect that opened a page of its own (a browser tab, a store page) while we acted: one back
            // returns to the task, so the model never spends a step on the ad (see [AdTab]). Bounded per run.
            if (afterTool != null && adTabs < MAX_AD_TABS &&
                AdTab.opened(screen.packageName, screen.text, before, afterTool in OPENER_TOOLS) &&
                device.globalAction(GlobalAction.BACK)
            ) {
                adTabs++
                cleared++
                screen = afterClear(screen.text)
                continue
            }
            break
        }
        clock.read(sinceMs(readStart), screen.text.length)
        if (remaining > 0) watch = ScreenWatch(screen.text.hashCode(), remaining, ScreenJournal.fingerprint(screen))
        return screen
    }

    /**
     * The live screen's [ScreenJournal.fingerprint] (digits left out), read without waiting and without touching
     * the interruption count; for the speculative watch, which ignores a ticking clock or a progress number.
     * v0.0.78: the controller reads it directly when it can ([DeviceController.liveFingerprint]) — the old
     * `device.snapshot()` here also pushed the live read into the screens the model was shown and consumed the
     * settled sample another read was about to reuse, while the model call's watch was only comparing hashes.
     */
    suspend fun liveFingerprint(): Int =
        device.liveFingerprint() ?: ScreenJournal.fingerprint(TreeCompressor.compress(device.snapshot()))

    private fun sinceMs(startNs: Long) = (System.nanoTime() - startNs) / 1_000_000

    /** Opening the app that is already in front changes little, so it settles like a tap. */
    internal fun settleKind(tool: String, baseline: CompressedScreen?): SettleKind = when (tool) {
        "open_app", "open_route" ->
            if (launchedPackage != null && launchedPackage == baseline?.packageName) SettleKind.ACTION else SettleKind.APP
        "open_uri" -> SettleKind.LINK
        // v0.0.70: a scroll moved the list itself (one screen per action), so it gets its own shorter settle wait.
        "scroll", "scroll_until" -> SettleKind.SCROLL
        else -> SettleKind.ACTION
    }

    /** Reads the live screen now, without waiting (the model took seconds to answer; the UI has had its time). */
    private suspend fun readNow(): CompressedScreen {
        seenInterruptions = device.interruptions()
        val readStart = System.nanoTime()
        val screen = readTree()
        clock.read(sinceMs(readStart), screen.text.length)
        return screen
    }

    /** Reuse a checked read only while the complete tree, including window IDs and bounds, still matches. */
    private suspend fun readTree(): CompressedScreen {
        val tree = device.snapshot()
        val previous = lastRead
        if (previous != null && previous.session == seenInterruptions && !tree.truncated &&
            tree.packageName != null && tree.roots.isNotEmpty() && previous.tree == tree
        ) return previous.screen
        return ScreenRead(tree, seenInterruptions).also { lastRead = it }.screen
    }

    private suspend fun settled(head: String, afterTool: String? = null, baseline: CompressedScreen? = null): ToolResult {
        val screen = refresh(afterTool, baseline)
        return screenResult(head, screen, ScreenJournal.delta(baseline, screen), previous = baseline)
    }

    /**
     * The result of a screen read: the screen text, its delta line, and the picture.
     *
     * [previous] is the screen the step acted on: when the new one mostly repeats it, the unchanged text lines are
     * counted instead of sent again (see [ScreenDiff]); element numbers are always the current ones.
     */
    private suspend fun screenResult(
        head: String,
        screen: CompressedScreen,
        delta: String? = null,
        grid: Boolean = false,
        previous: CompressedScreen? = null,
        /** The model asked to see the picture at this step (screenshot, get_screen screenshot=true). */
        asked: Boolean = false,
    ): ToolResult {
        val treePrefix = if (head.isEmpty()) "# Screen\n" else "$head\n\n# Screen\n"
        val tail = if (delta == null) "" else "\n\n$delta"
        // Two taps that changed nothing (or a tree with almost no labelled control): the tree cannot say what to tap,
        // so this answer carries numbered candidate regions and the picture carries the pixel grid.
        val print = ScreenJournal.fingerprint(screen)
        unchangedStreak = if (print == lastFingerprint) unchangedStreak + 1 else 0
        lastFingerprint = print
        // What the tap that just ran did: a screen that did not move makes its target dead (see [DeadTargets]).
        val tapped = tapTarget
        if (tapped != null) {
            tapTarget = null
            if (previous != null && ScreenJournal.fingerprint(previous) == print) deadTaps.miss(tapped) else deadTaps.hit(tapped)
        }
        val boxes = if (CandidateBoxes.needed(screen, unchangedStreak)) CandidateBoxes.of(screen) else emptyList()
        // Auto mode sends the picture with every screen read (v0.0.58: the model judges from the picture and the list
        // together); Always sends it every step and Off never does.
        val shot = ScreenshotPolicy.attach(
            screenshotMode, screen, unchangedStreak, requested = asked || grid,
        )
        // The boxes go before the tree, so the tree stays the last thing in the item (older screens are then cut to
        // their digest as usual, and the boxes of an old screen go with it, see AgentLoop.elideScreen).
        val boxHead = CandidateBoxes.note(screen, boxes, withGrid = shot)?.let { it + "\n\n" }.orEmpty()
        val (visible, image) = checkedScreen(
            screen,
            when {
                !shot -> Capture.PROBE
                // The pixel grid is the picture of a screen whose list cannot place a tap; the boxes ride along.
                grid || boxes.isNotEmpty() -> Capture.GRID
                else -> Capture.MARKED
            },
        )
        val shortened = if (grid) null else ScreenDiff.shorten(previous?.text, visible.text)
        val body = shortened ?: visible.text
        val diffNote = if (shortened == null) "" else "\n\n" + ScreenDiff.NOTE
        val gridNote = if (shot && image != null && (grid || boxes.isNotEmpty())) {
            "\n\n" + GridLines.note(visible.displayWidth, visible.displayHeight)
        } else {
            ""
        }
        // A screen Android will not photograph is still read (v0.0.69): the list stands alone instead of a picture.
        val noPicture = if (visible.captureBlocked) "\n\n" + NO_PICTURE else ""
        val prefix = if (head.isEmpty()) boxHead + treePrefix else "$head\n\n" + boxHead + "# Screen\n"
        return ToolResult(prefix + body + noPicture + diffNote + gridNote + tail, visible, image, null)
    }

    /**
     * The screenshot that goes with every screen read (vision first): each listed element that can be acted on is
     * outlined and tagged with its number, so what the model sees matches the list it acts by.
     */
    private suspend fun markedScreenshot(screen: CompressedScreen): ByteArray? {
        val start = System.nanoTime()
        return device.markedScreenshot(marks(screen)).also { clock.shot(sinceMs(start)) }
    }

    /** The elements a marked screenshot tags: the actionable ones, or every listed one on a screen with none. */
    private fun marks(screen: CompressedScreen): List<ScreenMark> {
        val tagged = screen.elements.filterValues { it.isActionable }.ifEmpty { screen.elements }
        return tagged.entries.take(MAX_MARKS).map { (i, n) ->
            ScreenMark(i, (n.uncovered ?: n.bounds).clippedTo(screen.displayWidth, screen.displayHeight))
        }
    }

    private enum class Capture { PROBE, MARKED, PLAIN, GRID }

    /**
     * One screen read's picture: the marked screenshot that goes with the element list (vision first).
     *
     * A screen Android refuses to photograph (FLAG_SECURE — banking, card, payment and password screens) is not a
     * wall (v0.0.69: the owner asked for those screens to be handled too). It comes back marked
     * [CompressedScreen.captureBlocked] with no picture, and the element list is what the run acts on: the
     * accessibility tree is still readable there, so a field is typed into and a button is pressed by index or by
     * point exactly as on any other screen.
     */
    private suspend fun checkedScreen(
        screen: CompressedScreen, capture: Capture,
    ): Pair<CompressedScreen, ByteArray?> {
        val read = lastRead
        read?.captureSucceeded = false
        if (capture == Capture.PROBE) {
            val visible = device.canCaptureScreen()
            if (visible && read?.screen === screen) read.captureSucceeded = true
            return if (visible) screen to null else screen.withoutPicture() to null
        }
        val image = when (capture) {
            Capture.MARKED -> markedScreenshot(screen)
            Capture.PLAIN -> device.screenshot()
            Capture.GRID -> device.griddedScreenshot()
            Capture.PROBE -> null
        }
        if (image != null) {
            if (read?.screen === screen) read.captureSucceeded = true
            return screen to image
        }
        return screen.withoutPicture() to null
    }

    private suspend fun requireVisible(screen: CompressedScreen, freshCapture: Boolean = false): CompressedScreen {
        val session = seenInterruptions ?: device.interruptions()
        if (session != device.interruptions()) throw ScreenInterruptedException()
        val read = lastRead
        if (!freshCapture && read?.screen === screen && read.captureSucceeded) return screen
        val (visible, _) = checkedScreen(screen, Capture.PROBE)
        if (session != device.interruptions()) throw ScreenInterruptedException()
        if (visible.packageName != screen.packageName) throw StaleTarget(visible)
        // A screen that can be read but not photographed is still this screen (v0.0.69): the same object goes back, so
        // a caller that compares it (a two-finger gesture's own check) is not fooled by the marked copy.
        return if (visible.captureBlocked) screen else visible
    }

    private fun error(reason: String) = ToolResult("ERROR: $reason", null, null, null)

    /**
     * Keeps a step that did nothing or failed as an avoid hint for this app (see [NegativeMemory]). The step's words
     * come from the control it aimed at, never from what was typed; a failure to record never touches the run.
     */
    private suspend fun recordAvoid(call: InputItem.FunctionCall, result: ToolResult) {
        val sink = onAvoid ?: return
        val pkg = result.screen?.packageName ?: lastRead?.screen?.packageName ?: return
        val lesson = NegativeMemory.lesson(pkg, describeStep(call, result.screen), result.output) ?: return
        try {
            sink(lesson)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A hint is for next time; losing it never fails this step.
        }
    }

    /** "tap: 검색" — the step in words, for a stored hint ([NegativeMemory]). */
    private fun describeStep(call: InputItem.FunctionCall, screen: CompressedScreen?): String {
        val args = runCatching { Json.parseToJsonElement(call.argumentsJson) as? JsonObject }.getOrNull()
        val index = (args?.get("index") as? JsonPrimitive)?.content?.toIntOrNull()
        val label = index?.let { screen?.fullLabels?.get(it) }
            ?: (args?.get("target") as? JsonPrimitive)?.content
        return if (label.isNullOrBlank()) call.name else "${call.name}: ${label.take(40)}"
    }

    private fun cancelled() = ToolResult("CANCELLED by user", null, null, null)

    private fun interruptedSinceRead(): Boolean = seenInterruptions.let { it != null && it != device.interruptions() }

    /** Nothing done: the screen the model aimed at may be gone; it gets the fresh screen to retry on. */
    private suspend fun interrupted(): ToolResult = screenResult("STOPPED: $INTERRUPTED Nothing more was done; use the screen below.", refresh())

    // ---- argument helpers ---------------------------------------------------------------------

    private fun parseArgs(json: String): JsonObject {
        if (json.isBlank()) return JsonObject(emptyMap())
        val text = LenientJson.repair(json) ?: throw ArgException("bad JSON")
        val element = try {
            Json.parseToJsonElement(text)
        } catch (e: Exception) {
            throw ArgException("bad JSON")
        }
        return element as? JsonObject ?: throw ArgException("arguments must be a JSON object")
    }

    companion object {
        /**
         * Every answer a guide step gives starts with this (v0.0.75, see [guideInstead] and [guideMoveInstead]): the
         * step pointed at the screen instead of acting, so what follows it in the loop (evidence for a payment, the
         * unchanged-screen warning, what the run learned) must not read it as something that happened.
         */
        const val GUIDE = "GUIDE"

        fun wasGuide(output: String): Boolean = output.startsWith(GUIDE)

        /** At most this many tags on a marked screenshot; past it they hide the screen they label. */
        private const val MAX_MARKS = 120

        /** Steps of the app's own (see [LocalUiStep]) in one run; past this the model handles such screens. */
        private const val MAX_LOCAL_STEPS = 4

        /** Screens the app clears by itself (a popup, a local step, a consent box, an ad tab) before giving the screen to the model. */
        private const val MAX_CLEARS = 8

        /** Consent-sheet clicks (a box tick, then the agree button) the app takes itself in one run. */
        private const val MAX_CONSENT_STEPS = 12

        /** Ad pages closed by a back press in one run (see [AdTab]). */
        private const val MAX_AD_TABS = 6

        /** The tools that open an app or a link on purpose: their screens are never closed by themselves. */
        private val OPENER_TOOLS = setOf("open_app", "open_uri", "open_route")

        /** The least time between two such steps, so a screen read wrongly is not clicked over and over. */
        private const val LOCAL_STEP_COOLDOWN_MS = 15_000L

        /**
         * Said instead of a picture on a screen Android will not let us photograph (v0.0.69): the list below is
         * read from the accessibility tree, and the run acts on it like on any other screen.
         */
        const val NO_PICTURE =
            "NO PICTURE: this app blocks screen capture (as banking, card, payment and password screens do), so " +
                "the screen above is read from the accessibility tree instead. It is an ordinary screen to you: act on " +
                "its numbered elements or points, type into its fields and press its buttons like any other."
        private const val SEND_PREVIEW_CHARS = 60
        private const val CONTEXT_PREVIEW_CHARS = 80
        private const val LABEL_PREVIEW_CHARS = 120
        private val SPOT_KEYS = listOf("index", "x", "y", "x1", "y1")
        private const val UNSEEN = "you have not seen the screen yet, so element numbers and positions are guesses; choose on the screen below."

        /** Whitespace collapsed to single spaces, trimmed, lower case (comparing sent text with the user's words). */
        private fun norm(s: String) = s.replace(Regex("\\s+"), " ").trim().lowercase()

        /** Delete verbs in the user's own words (normalized, see [norm]) that make a DELETE skippable ([userAskedDelete]). */
        private val DELETE_VERBS_CJK = listOf("삭제", "지워", "지우", "제거", "없애", "빼줘", "빼 줘", "削除", "删除", "刪除")
        private val DELETE_VERBS_EN = Regex("""(?<![a-z])(?:delete|remove|erase|clear)""")

        /** A phone number as people write it inside a sentence: digits with spaces, dashes, dots or brackets between them. */
        private val NUMBER_TOKEN = Regex("""\+?[0-9][0-9 ().\-]*[0-9]""")

        /**
         * Whether [words] hold [number] written as one number: the same digits, or the same line with or without its
         * country code. Digits scattered over the message (a time, a count, a date) never add up to one.
         */
        private fun saysNumber(words: String, number: String): Boolean {
            val wanted = SmsTool.normalizeNumber(number) ?: return false
            return NUMBER_TOKEN.findAll(words).any { token ->
                SmsTool.normalizeNumber(token.value)?.let { ContactAdder.sameNumber(it, wanted) } == true
            }
        }

        /**
         * Whether [words] hold [name] (2+ letters) as a word of its own: not the tail of a longer word ("민수" in
         * "김민수"), nor the head of a longer Latin one ("min" in "minsu"). What follows a Korean name is a particle.
         */
        private fun saysName(words: String, name: String): Boolean {
            val wanted = norm(name)
            if (wanted.length < 2) return false
            val latinEnd = wanted.last().let { it in 'a'..'z' || it in '0'..'9' }
            var at = words.indexOf(wanted)
            while (at >= 0) {
                val before = words.getOrNull(at - 1)
                val after = words.getOrNull(at + wanted.length)
                val runsOn = latinEnd && after != null && (after in 'a'..'z' || after in '0'..'9')
                if (before?.isLetterOrDigit() != true && !runsOn) return true
                at = words.indexOf(wanted, at + 1)
            }
            return false
        }

        /** Phrases with a call word in them that ask about calls, or not to call, instead of asking to place one. */
        private val NOT_A_CALL = listOf(
            "전화번호", "전화 번호", "통화 기록", "통화기록", "통화 내역", "통화내역", "부재중", "전화 왔", "전화왔", "전화 온", "전화온",
            "전화하지", "전화 하지", "통화하지", "통화 하지", "전화했", "전화 했", "통화했", "통화 했", "전화받", "전화 받", "통화 녹음", "통화녹음",
            "電話番号", "着信", "电话号码", "電話號碼", "未接", "phone number", "call log", "call history", "missed call",
        )
        private val NOT_A_CALL_EN = Regex("""(?<![a-z])(?:don['’]?t|do not|never|did(?:n['’]?t)?)(?![a-z])[^.?!]*?(?<![a-z])call""")
        private val CALL_WORDS_CJK = listOf(
            "전화", "통화", "걸어줘", "걸어 줘", "걸어주", "걸어 주", "걸어봐", "걸어 봐", "電話", "かけて", "电话", "打给", "打給", "拨打", "撥打",
        )
        private val CALL_WORDS_EN = Regex("""(?<![a-z])(?:call|dial)(?![a-z])""")

        /** Asking to stop, remove or look at an alarm is not asking for a new one; these are taken out before the alarm words are looked for. */
        private val NOT_AN_ALARM = listOf(
            Regex("""알람[을은이도]?\s*(?:좀\s*|다\s*|모두\s*|전부\s*)*(?:꺼|끄|삭제|지워|지우|취소|해제|없애|몇|언제|있|확인|보여|알려)"""),
            Regex("""(?:アラーム|目覚まし)[をはが]?\s*(?:消|止|解除|キャンセル|削除|オフ)"""),
            Regex("""(?:关闭|取消|删除|關閉|刪除|停止)[^,.。，]{0,6}(?:闹钟|鬧鐘)"""),
            Regex("""(?<![a-z])(?:cancel|delete|remove|dismiss|turn off|disable|stop|snooze|next|what|when|which|any)(?![a-z])[a-z ]{0,20}alarm"""),
        )
        private val ALARM_WORDS_CJK = listOf("알람", "깨워", "모닝콜", "アラーム", "目覚まし", "起こして", "闹钟", "鬧鐘", "叫醒")
        private val ALARM_WORDS_EN = Regex("""(?<![a-z])(?:alarms?|wake)(?![a-z])""")

        /** The same for a timer. */
        private val NOT_A_TIMER = listOf(
            Regex("""타이머[를은이도]?\s*(?:좀\s*|다\s*|모두\s*|전부\s*)*(?:꺼|끄|취소|중지|멈|정지|삭제|지워|지우|해제|없애|얼마|몇|확인)"""),
            Regex("""タイマー[をはが]?\s*(?:消|止|解除|キャンセル|削除|オフ)"""),
            Regex("""(?:关闭|取消|删除|關閉|刪除|停止|暂停|暫停)[^,.。，]{0,6}(?:计时|計時|定时)"""),
            Regex("""(?<![a-z])(?:cancel|delete|remove|dismiss|stop|pause|reset|turn off|how much|how long)(?![a-z])[a-z ]{0,20}timer"""),
        )
        private val TIMER_WORDS_CJK = listOf("타이머", "タイマー", "计时", "計時", "定时", "倒计时")
        private val TIMER_WORDS_EN = Regex("""(?<![a-z])(?:timers?|countdown)(?![a-z])""")

        /** Words for "all / many" in the user's request that make a delete bulk ([userAskedBulkDelete]). */
        private val BULK_WORDS_CJK = listOf(
            "전부", "모두", "모든", "싹 ", "싹다", "다 지", "다 삭제", "다 없애", "다 제거", "다 빼", "다지워", "다삭제",
            "全部", "すべて", "全て", "所有",
        )
        private val BULK_WORDS_EN = Regex("""(?<![a-z])(?:all|every|everything|each)(?![a-z])""")

        private val SEARCH_MARKERS = listOf("검색", "찾기", "search", "query", "url_bar", "location_bar", "omnibox")
        private const val MAX_WAIT_MS = 5000
        private const val DEFAULT_SWIPE_MS = 300

        /** long_press then move: the hold a reorder or a slider handle needs before it follows the finger. */
        private const val DEFAULT_DRAG_MS = 800

        /** wait_for: how long it may wait, and how often the live tree is read while it does. */
        private const val DEFAULT_WAIT_FOR_MS = 8000
        private const val MAX_WAIT_FOR_MS = 30000

        /** Reading the live tree is a local call (a few ms), so a wait that misses the text by 30 ms misses nothing. */
        private const val POLL_MS = 45L

        /** Swipes shorter than this land as taps, and the risk gate judges them as taps. */
        private const val TAP_SLOP_PX = 24.0
        private val GENERIC_AFFIRMATIVES = listOf(
            "확인", "예", "네", "계속", "동의", "허용", "OK", "Yes", "Continue", "Confirm", "Done", "Accept", "Allow",
        )
        private const val INTERRUPTED = "the user used voice input, so the screen may have changed and element numbers are stale."
        private val DIRECTIONS = setOf("up", "down", "left", "right")
        private val KEYS = mapOf(
            "back" to GlobalAction.BACK,
            "home" to GlobalAction.HOME,
            "recents" to GlobalAction.RECENTS,
            "notifications" to GlobalAction.NOTIFICATIONS,
            "quick_settings" to GlobalAction.QUICK_SETTINGS,
        )
        private const val STALE = "the screen changed since you read it, so element numbers are stale; choose again on the screen below."
        private val TWO_FINGER_TOOLS = setOf("rotate", "two_finger_swipe")
        private val COORDINATE_GESTURES = setOf("swipe", "pinch", "pinch_in", "pinch_out", "drag") + TWO_FINGER_TOOLS
        private val SCREEN_TOOLS = setOf("tap", "long_press", "type_text", "scroll", "scroll_until", "batch", "batch_actions", "wait_for") + COORDINATE_GESTURES
        /** Tools that act on or read the phone's main screen; their results carry deviceTool=true and engage touch blocking. */
        val DEVICE_TOOLS: Set<String> = setOf(
            "tap", "long_press", "type_text", "scroll", "scroll_until", "swipe", "pinch", "pinch_in", "pinch_out", "rotate", "two_finger_swipe", "press_key", "open_app", "open_uri", "batch", "batch_actions",
            "get_screen", "screenshot", "wait", "wait_for", "drag", "open_route", "system_shortcut", "guide_screen",
        )
        /** How long a batch step's target label may take to appear, and how often the screen is re-read. */
        const val TARGET_WAIT_MS = 3000L

        /** A batch step's next control is usually there within a frame or two of the one before it: 35 ms finds it. */
        const val TARGET_POLL_MS = 35L

        /**
         * The element labelled [label] on [screen]: an exact label (ignoring case and spacing) before one that
         * contains it, an actionable element before plain text, the first in reading order. Null if none.
         */
        fun findLabel(label: String, screen: CompressedScreen): Int? {
            val want = squash(label)
            if (want.isEmpty()) return null
            val hits = screen.fullLabels.entries.filter { squash(it.value).contains(want) }
            return hits.sortedWith(
                compareBy<Map.Entry<Int, String>>(
                    { squash(it.value) != want },
                    { screen.elements[it.key]?.isActionable != true },
                ),
            ).firstOrNull()?.key
        }

        private fun squash(t: String) = t.lowercase().replace(Regex("\\s+"), "")

        /** Steps whose endless repetition is a dead end: they change a screen the model is treating as stuck. */
        private val REPEAT_WATCHED = setOf("tap", "long_press", "type_text", "scroll", "batch", "press_key")

        /** The third identical attempt on the same unchanged screen is refused. */
        private const val REPEAT_LIMIT = 3

        /** How long a step waits for a loading screen before acting; shorter and the page is still moving. */
        private const val BUSY_WAIT_MS = 700L

        /** Steps that make up a recorded route (see com.phoneuse.macro.MacroRecorderHub). */
        private val MACRO_TOOLS = setOf("tap", "type_text", "scroll", "press_key", "open_app")

        /** Told to the model instead of running the step that keeps failing to move the screen. */
        private const val REPEAT_STOPPED =
            "STOPPED: this exact step was already tried twice on this same screen and nothing changed. Nothing was done. " +
                "Do not send it again: escape with press_key back, scroll the screen somewhere else, or take another route " +
                "(the app's own search, another tab, a deep link)."

        private val BATCH_TOOLS = setOf(
            "tap", "long_press", "type_text", "scroll", "scroll_until", "swipe", "pinch", "pinch_in", "pinch_out", "rotate", "two_finger_swipe", "press_key", "open_app", "open_uri", "wait", "drag",
        )

        /** Steps whose failure says something about the app's screen (a hint for the next run, [NegativeMemory]). */
        private val INTERACTION_TOOLS = setOf("tap", "long_press", "scroll", "scroll_until", "type_text", "swipe", "batch", "batch_actions")

        /** Confirmations after which the next step thinks hardest (the risky action has to be checked, not repeated). */
        private val HIGH_RISK = setOf(RiskCategory.MONEY, RiskCategory.SEND, RiskCategory.DELETE, RiskCategory.SECURITY)
    }
}
