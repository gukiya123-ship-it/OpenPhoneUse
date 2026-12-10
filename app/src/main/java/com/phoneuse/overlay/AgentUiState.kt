package com.phoneuse.overlay

import com.phoneuse.i18n.tr
import com.phoneuse.risk.RiskCategory

enum class AgentPhase { IDLE, THINKING, ACTING, WAITING_USER }

/** [id] identifies one request; taps carry it so a stale card cannot answer a newer request. */
sealed interface DockCard {
    val id: Long

    data class Confirm(val category: RiskCategory, val summary: String, override val id: Long = 0) : DockCard
    data class Ask(val question: String, val options: List<String>, override val id: Long = 0) : DockCard
    data class HandOff(val reason: String, override val id: Long = 0) : DockCard
}

/** [lines] holds the most recent progress lines (the dock shows at most the last three). */
data class AgentUiState(
    val phase: AgentPhase = AgentPhase.IDLE,
    val lines: List<String> = emptyList(),
    val card: DockCard? = null,
    /**
     * The run is operating the phone: the dock shrinks to a one-line bar so the app's own screen (and the
     * agent's touch on it) stays visible. A card always shows in full; the user can tap the bar to open it.
     */
    val compact: Boolean = false,
    /** The user took the phone: the run holds at its next step until they press Resume. */
    val paused: Boolean = false,
)

/** What one submit from the dock's field asks the run to do. */
enum class DockSubmit {
    /** The text answers the question card that is on screen, with that card's id. */
    ANSWER,

    /** A paused run: the text is the instruction that carries on from the screen in front. */
    RESUME,

    /** The text is an instruction to the running task (and a new message when it has just ended). */
    STEER,

    /** Nothing to send. */
    REFUSED,
}

/**
 * Where a submit goes. [card] is the card the field belonged to when it was typed on; [shown] is the card on
 * screen at the moment of sending, which may already have moved on (the question was answered elsewhere, the next
 * one arrived, or the run ended). A card that is no longer shown never swallows the words: they go to the run as
 * an instruction, and the run's own fallback turns them into the conversation's next message when it has ended.
 */
fun dockSubmitRoute(card: DockCard?, shown: DockCard?, text: String, paused: Boolean): DockSubmit = when {
    text.isBlank() -> DockSubmit.REFUSED
    card is DockCard.Ask && card == shown -> DockSubmit.ANSWER
    card != shown -> DockSubmit.STEER
    paused -> DockSubmit.RESUME
    else -> DockSubmit.STEER
}

/**
 * One submit from the dock's field: the route decides who takes the words, and true means they were taken (so the
 * field clears). [card] is the card the field belonged to when it was typed on; [shown] is the card on screen now,
 * which may already have moved on. A question that is no longer shown is never answered — the words steer the run,
 * and [steer] falls through to the conversation's next message when the run has just ended.
 */
fun submitFromDock(
    card: DockCard?,
    shown: DockCard?,
    text: String,
    paused: Boolean,
    answer: (id: Long, text: String) -> Boolean,
    steer: (String) -> Boolean,
    resumeWith: (String) -> Boolean,
): Boolean {
    val t = text.trim()
    return when (dockSubmitRoute(card, shown, t, paused)) {
        DockSubmit.ANSWER -> answer((card as DockCard.Ask).id, t)
        DockSubmit.STEER -> steer(t)
        DockSubmit.RESUME -> resumeWith(t)
        DockSubmit.REFUSED -> false
    }
}

fun RiskCategory.koreanName(): String = when (this) {

    RiskCategory.MONEY -> tr("Payment", "결제")
    RiskCategory.SECURITY -> tr("Security", "보안")
    RiskCategory.DELETE -> tr("Delete", "삭제")
    RiskCategory.SEND -> tr("Send", "전송")
    RiskCategory.CHANGE -> tr("Change", "변경")
}
