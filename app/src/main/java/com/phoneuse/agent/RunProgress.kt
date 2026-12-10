package com.phoneuse.agent

import com.phoneuse.i18n.tr

/** How a run ended; the report the user reads is built from it (see [RunProgress.report]). */
enum class StopReason {
    FINISHED,

    /** The user pressed Stop. */
    STOPPED_BY_USER,

    /** The step limit was reached with the task still open. */
    STEP_LIMIT,

    /** A model call failed (network, sign-in, usage, an unreadable reply). */
    MODEL_ERROR,

    /** The accessibility service went away mid-run. */
    SERVICE_LOST,

    /** The service was off when the run reached the device. */
    NO_SERVICE,

    /** The run ended while a sign-in or account screen was still in the way. */
    LOGIN_WALL,

    /** Anything else that threw the run off. */
    ERROR,
}

/**
 * What a run did, kept while it works.
 *
 * A run can end without `finish`: the user stops it, a model call fails, the step limit is reached, a sign-in wall
 * blocks it, a new task takes over. None of those may leave the user with just "중단됨": this tracker collects the
 * steps, the apps worked in, the web searches, the plan's progress, the cards and memories, the instructions given
 * mid-run and the wall it met, and [report] turns them into a short answer - how far it got, what blocked it and
 * what the user can do next. The loop fills it in; the runner reads it when the run ends.
 */
class RunProgress(
    /** The app's name for a package ("쿠팡"), for the report; the package name is used when this returns null. */
    private val appLabel: (String) -> String? = { null },
) {
    var steps: Int = 0
        private set

    /** The actions taken on the phone, oldest first; only the last few are kept. */
    private val actions = ArrayList<String>()

    /** The apps the run worked in, in order, with the number of actions taken in each. */
    private val apps = LinkedHashMap<String, Int>()
    private val searches = ArrayList<String>()

    var searchCount: Int = 0
        private set
    private val cards = ArrayList<String>()
    private val memories = ArrayList<String>()

    /** Instructions the user gave while the run was working (steering). */
    private val instructions = ArrayList<String>()
    private var planDone = 0
    private var planTotal = 0
    private var planCurrent: String? = null

    /** The sign-in wall of the screen the run is on, or null once it moved on. */
    var loginWall: LoginWall.Kind? = null
        private set
    private var stop: StopReason? = null
    private var stopDetail: String? = null
    private var lastFailure: String? = null

    /** Screens that jumped far more than a scroll step asked for (see [SmoothScroll.jumpDetected]). */
    private var jumps = 0

    val actionCount: Int get() = actions.size

    /** The run did something worth reporting (acted, searched, showed a card, saved a memory). */
    val hasWork: Boolean
        get() = actions.isNotEmpty() || searchCount > 0 || cards.isNotEmpty() || memories.isNotEmpty() ||
            instructions.isNotEmpty()

    /** Nothing worth reporting happened: the caller keeps its own short message. */
    val isEmpty: Boolean
        get() = steps == 0 && actions.isEmpty() && searchCount == 0 && cards.isEmpty() && memories.isEmpty() &&
            instructions.isEmpty() && planTotal == 0

    fun step(n: Int) {
        if (n > steps) steps = n
    }

    /** One action: [description] is the step line the user saw ("탭: 검색"), [pkg] the app it happened in. */
    fun action(description: String, pkg: String? = null) {
        val text = description.trim()
        if (text.isEmpty()) return
        actions += text.take(MAX_ACTION)
        if (actions.size > MAX_ACTIONS) actions.removeAt(0)
        if (!pkg.isNullOrBlank()) {
            apps[pkg] = (apps[pkg] ?: 0) + 1
            if (apps.size > MAX_APPS) apps.remove(apps.keys.first())
        }
    }

    fun search(queries: List<String>) {
        searchCount++
        val query = queries.filter { it.isNotBlank() }.joinToString(", ").take(MAX_QUERY)
        if (query.isNotEmpty()) {
            searches += query
            if (searches.size > MAX_SEARCHES) searches.removeAt(0)
        }
    }

    /** A card the run showed the user ([title] is its heading or first line). */
    fun card(title: String) {
        val text = title.trim().take(MAX_ACTION)
        if (text.isNotEmpty() && cards.size < MAX_CARDS) cards += text
    }

    /** A memory the run saved. */
    fun remembered(text: String) {
        if (memories.size < MAX_MEMORIES) memories += text.trim().take(MAX_ACTION)
    }

    /** The model's plan (update_plan): how many steps are done, out of how many, and the one it is on. */
    fun plan(done: Int, total: Int, current: String?) {
        if (total <= 0) return
        planDone = done
        planTotal = total
        planCurrent = current?.trim()?.take(MAX_ACTION)
    }

    /** An instruction the user sent while the run was working. */
    fun steering(text: String) {
        val said = text.trim().take(MAX_ACTION)
        if (said.isEmpty()) return
        instructions += said
        if (instructions.size > MAX_INSTRUCTIONS) instructions.removeAt(0)
    }

    /** The screen the run is on now: its sign-in wall, if it has one. */
    fun screen(wall: LoginWall.Kind?) {
        loginWall = wall
    }

    /** A step that failed (the first line of its result is kept for the report). */
    fun failed(output: String) {
        lastFailure = output.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(MAX_DETAIL)
    }

    fun blocked(reason: StopReason, detail: String? = null) {
        if (stop == null) {
            stop = reason
            stopDetail = detail
        }
    }

    /** A scroll moved the screen far more than a step (a list reset, a form redrawn): the report says how often. */
    fun jumped() {
        jumps++
    }

    /**
     * One short line of where the run is, shown to the user while it works (long tasks): "23단계 · 쿠팡 12동작 ·
     * 웹 검색 2회 · 계획 3/5 · 마지막: 옵션 선택".
     */
    fun milestone(): String = buildString {
        append(tr("Step $steps", "${steps}단계"))
        apps.entries.lastOrNull()?.let { (pkg, count) ->
            append(" · ").append(label(pkg)).append(' ').append(count).append(tr(" actions", "동작"))
        }
        if (searchCount > 0) append(" · ").append(tr("web $searchCount", "웹 검색 ${searchCount}회"))
        if (planTotal > 0) append(" · ").append(tr("plan $planDone/$planTotal", "계획 ${planDone}/${planTotal}"))
        planCurrent?.let { append(" · ").append(it.take(30)) }
        actions.lastOrNull()?.let { append(tr(" · last: ", " · 마지막: ")).append(it.take(40)) }
    }

    /**
     * The answer the user gets when the run ends without finish: how far it got, what it collected, what blocked it
     * and what they can do next. [reason] is how the run ended; [detail] the failure text when there is one.
     */
    fun report(reason: StopReason, detail: String? = null): String {
        val why = stop ?: reason
        // A run that ended on a sign-in screen says so, whatever stopped it.
        val wall = loginWall
        val head = when {
            why == StopReason.LOGIN_WALL || (wall != null && why != StopReason.STOPPED_BY_USER) -> header(StopReason.LOGIN_WALL)
            else -> header(why)
        }
        val lines = ArrayList<String>()
        appsLine()?.let { lines += it }
        actionsLine()?.let { lines += it }
        planLine()?.let { lines += it }
        checksLine()?.let { lines += it }
        if (memories.isNotEmpty()) {
            lines += "- " + tr("Saved ${memories.size} memories", "기억 ${memories.size}개 저장") + ": " +
                memories.joinToString(", ") { "\"$it\"" }
        }
        if (instructions.isNotEmpty()) {
            lines += "- " + tr("Mid-run instructions", "추가 지시") + ": " +
                instructions.joinToString(", ") { "\"$it\"" }
        }
        if (jumps > 0) {
            lines += "- " + tr(
                "$jumps screen jumps (the list moved far at once, so check the earlier choice)",
                "화면 점프 ${jumps}회 (목록이 한 번에 크게 넘어가서 고른 값 확인 필요)",
            )
        }
        blockedLine(wall, detail ?: stopDetail)?.let { lines += it }
        lines += "- " + tr("Next: ", "다음: ") + nextStep(why, wall)
        return (listOf(head) + lines).joinToString("\n")
    }

    /** The answer for a run that finished without a summary of its own: never an empty reply. */
    fun summary(): String = buildString {
        append(tr("**Done", "**끝냈어요"))
        if (steps > 0) append(tr(" · $steps steps", " · ${steps}단계"))
        if (actions.isNotEmpty()) append(tr(" · ${actions.size} actions", " · 동작 ${actions.size}개"))
        append("**")
        appsLine()?.let { append("\n").append(it) }
    }

    private fun header(reason: StopReason): String {
        val done = tr("$steps steps done", "${steps}단계까지 함")
        return when (reason) {
            StopReason.STEP_LIMIT -> tr(
                "**Stopped at the step limit · $done**",
                "**단계 한도에 닿아 멈췄어요 · $done**",
            )
            StopReason.LOGIN_WALL -> tr(
                "**Stopped at a sign-in · $done**",
                "**로그인 때문에 멈췄어요 · $done**",
            )
            StopReason.STOPPED_BY_USER -> tr("**Stopped · $done**", "**멈췄어요 · $done**")
            StopReason.SERVICE_LOST -> tr(
                "**Stopped: the accessibility service turned off · $done**",
                "**접근성 서비스가 꺼져서 멈췄어요 · $done**",
            )
            StopReason.NO_SERVICE -> tr(
                "**Stopped: the accessibility service is off · $done**",
                "**접근성 서비스가 꺼져 있어서 멈췄어요 · $done**",
            )
            StopReason.MODEL_ERROR -> tr(
                "**Stopped: the model call failed · $done**",
                "**모델 호출이 실패해서 멈췄어요 · $done**",
            )
            StopReason.ERROR -> tr("**Something went wrong · $done**", "**오류로 멈췄어요 · $done**")
            StopReason.FINISHED -> summary()
        }
    }

    /** "앱: 쿠팡 12동작, 크롬 3동작" - where the run worked, most recently first. */
    private fun appsLine(): String? {
        if (apps.isEmpty()) return null
        val text = apps.entries.reversed().joinToString(", ") { (pkg, count) ->
            label(pkg) + " " + tr("$count actions", "${count}동작")
        }
        return "- " + tr("Apps: ", "앱: ") + text
    }

    /** "한 일: 검색 → 입력: 무선 이어폰 → 옵션 선택" - the last few steps, in order. */
    private fun actionsLine(): String? {
        if (actions.isEmpty()) return null
        val shown = actions.takeLast(MAX_REPORT_ACTIONS)
        val more = if (actions.size > shown.size) tr(" (+${actions.size - shown.size} earlier)", " (앞서 ${actions.size - shown.size}개)") else ""
        return "- " + tr("Did: ", "한 일: ") + shown.joinToString(" → ") + more
    }

    private fun planLine(): String? {
        if (planTotal <= 0) return null
        val progress = tr("$planDone/$planTotal done", "${planDone}/${planTotal} 완료")
        return "- " + tr("Plan: ", "계획: ") + progress + (planCurrent?.let { tr(" · working on: $it", " · 하던 것: $it") } ?: "")
    }

    /** What it collected on the way: web searches, cards shown. */
    private fun checksLine(): String? {
        val parts = ArrayList<String>()
        if (searchCount > 0) {
            val queries = if (searches.isEmpty()) "" else " (" + searches.joinToString(", ") + ")"
            parts += tr("$searchCount web searches", "웹 검색 ${searchCount}회") + queries
        }
        if (cards.isNotEmpty()) {
            parts += tr("${cards.size} cards", "카드 ${cards.size}개") + " (" + cards.joinToString(", ") + ")"
        }
        if (parts.isEmpty()) return null
        return "- " + tr("Checked: ", "확인: ") + parts.joinToString(" · ")
    }

    private fun blockedLine(wall: LoginWall.Kind?, detail: String?): String? {
        val text = when {
            wall != null -> LoginWall.blocked(wall) + (detail?.takeIf { it.isNotBlank() && !it.contains("로그인") }?.let { " · $it" } ?: "")
            !detail.isNullOrBlank() -> detail
            lastFailure != null -> lastFailure
            else -> null
        } ?: return null
        return "- " + tr("Blocked by: ", "막힌 데: ") + text
    }

    private fun nextStep(reason: StopReason, wall: LoginWall.Kind?): String = when {
        wall != null -> LoginWall.nextStep(wall)
        reason == StopReason.STEP_LIMIT || reason == StopReason.STOPPED_BY_USER ->
            tr(
                "Say \"이어서\" (continue) and I'll go on from the screen it stopped on.",
                "\"이어서\"라고 하면 멈춘 화면부터 계속할게요.",
            )
        reason == StopReason.SERVICE_LOST || reason == StopReason.NO_SERVICE ->
            tr(
                "Turn the accessibility service back on, then say \"이어서\".",
                "접근성 서비스를 다시 켜고 \"이어서\"라고 해 주세요.",
            )
        else -> tr(
            "Try again in a moment; \"이어서\" continues from the same screen.",
            "잠시 뒤 다시 시도해 주세요. \"이어서\"라고 하면 같은 화면부터 계속할게요.",
        )
    }

    private fun label(pkg: String): String = appLabel(pkg)?.takeIf { it.isNotBlank() } ?: pkg

    private companion object {
        const val MAX_ACTION = 60
        const val MAX_ACTIONS = 10
        const val MAX_REPORT_ACTIONS = 5
        const val MAX_APPS = 4
        const val MAX_QUERY = 60
        const val MAX_SEARCHES = 3
        const val MAX_CARDS = 3
        const val MAX_MEMORIES = 3
        const val MAX_INSTRUCTIONS = 2
        const val MAX_DETAIL = 120
    }
}
