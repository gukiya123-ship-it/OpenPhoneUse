package com.phoneuse.app

import com.phoneuse.i18n.tr
import com.phoneuse.agent.AgentEvent
import com.phoneuse.model.Citation
import com.phoneuse.model.WebSearch
import com.phoneuse.overlay.AgentPhase
import com.phoneuse.overlay.AgentUiState

private const val MAX_LINES = 3

/** Appends [line], keeping only the most recent lines the dock can show. */
fun withLine(state: AgentUiState, line: String): AgentUiState =
    state.copy(lines = (state.lines + line).takeLast(MAX_LINES))

/**
 * The line a hosted web search puts in the work log: every query it ran at once, or that a search just started
 * (the call arrives before its queries are known). [AgentRunner] writes the same line as a run step.
 */
fun searchLine(queries: List<String>): String {
    val asked = queries.map { it.trim() }.filter { it.isNotEmpty() }
    if (asked.isEmpty()) return tr("Web searching…", "웹 검색 중…")
    return tr("Web search: ", "웹 검색: ") + asked.joinToString(", ") { "\"$it\"" }
}

/**
 * The line for what a search turned up: how many sources the answer cites and the sites they are on, so the log
 * shows where the answer came from. Null when there is nothing to say.
 */
fun sourcesLine(sources: List<Citation>): String? {
    if (sources.isEmpty()) return null
    val head = tr("Web search done · ${sources.size} sources", "웹 검색 완료 · 출처 ${sources.size}건")
    val sites = sources.mapNotNull { WebSearch.site(it.url) }.distinct().take(SOURCES_SHOWN)
    return if (sites.isEmpty()) head else "$head (" + sites.joinToString(", ") + ")"
}

/** How many sites a source line names; the count still covers all of them. */
private const val SOURCES_SHOWN = 6

/** Maps one loop event onto the overlay state. Cancellation is not an event; the runner handles it. */
fun reduce(state: AgentUiState, event: AgentEvent): AgentUiState = when (event) {
    AgentEvent.Thinking -> state.copy(phase = AgentPhase.THINKING)
    is AgentEvent.Acting -> withLine(state.copy(phase = AgentPhase.ACTING), event.description)
    is AgentEvent.Log -> withLine(state, event.text)
    is AgentEvent.Note -> withLine(state, event.text)
    is AgentEvent.Usage -> state
    is AgentEvent.Card -> state
    is AgentEvent.Searching -> withLine(state, searchLine(event.queries))
    is AgentEvent.Sources -> sourcesLine(event.sources)?.let { withLine(state, it) } ?: state
    is AgentEvent.Remembered -> withLine(state, tr("Remembered: ${event.memory.text}", "기억: ${event.memory.text}"))
    is AgentEvent.Forgot -> withLine(state, tr("Forgot: ${event.memory.text}", "기억 지움: ${event.memory.text}"))
    is AgentEvent.DeviceTaskDone -> state
    is AgentEvent.TextDelta -> state
    AgentEvent.TextReset -> state
    // The run now operates the phone: the dock folds to one line so the app's own screen stays visible.
    AgentEvent.DeviceUse -> state.copy(compact = true)
    is AgentEvent.Shot -> state
    is AgentEvent.Finished -> withLine(
        state.copy(phase = AgentPhase.IDLE, card = null, compact = false),
        // A run that stopped on a sign-in screen keeps it on screen: the line says what is left to the user.
        if (event.loginWall) {
            tr("Sign-in needed · finish it on this screen", "로그인이 필요해요 · 이 화면에서 마무리해 주세요")
        } else {
            tr("Done: ${event.summary}", "완료: ${event.summary}")
        },
    )
    is AgentEvent.Failed -> withLine(state.copy(phase = AgentPhase.IDLE, card = null, compact = false), tr("Failed: ${event.message}", "실패: ${event.message}"))
    AgentEvent.Cancelled -> withLine(state.copy(phase = AgentPhase.IDLE, card = null, compact = false), tr("Stopped", "중단됨"))
}
