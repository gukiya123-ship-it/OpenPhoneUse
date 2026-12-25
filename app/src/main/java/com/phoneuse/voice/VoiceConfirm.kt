package com.phoneuse.voice

import com.phoneuse.app.AppGraph
import com.phoneuse.app.ChatCard

/**
 * The bridge between a spoken sentence during a call and the confirmation card a run is waiting on (v0.0.91):
 * hands-free voice approval ("응 / 진행해" · "취소 / 멈춰") for every call engine — the APIMaster hybrid, OpenAI
 * Realtime and Gemini Live alike.
 */
object VoiceConfirm {
    /** The confirmation card a run is waiting on, or null when nothing is asked. */
    fun pending(): ChatCard.Confirm? = AppGraph.runner.chatGate.card.value as? ChatCard.Confirm

    /**
     * A recognised sentence while a confirmation is pending. Returns the reply when the sentence decided the card
     * (APPROVE / DENY / STOP); UNKNOWN when it says none of the approval words, so it is taken as an ordinary
     * sentence instead.
     */
    fun resolve(said: String): ApprovalReply {
        val card = pending() ?: return ApprovalReply.UNKNOWN
        val reply = VoiceApproval.parse(said)
        val answer = VoiceApproval.gateAnswer(reply) ?: return ApprovalReply.UNKNOWN
        if (!AppGraph.runner.chatGate.answer(card.id, answer)) return ApprovalReply.UNKNOWN
        // "멈춰" refuses the confirmation it was waiting on and stops the task itself.
        if (reply == ApprovalReply.STOP) runCatching { AppGraph.runner.stop() }
        return reply
    }
}
