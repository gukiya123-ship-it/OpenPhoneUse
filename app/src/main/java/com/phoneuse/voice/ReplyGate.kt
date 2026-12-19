package com.phoneuse.voice

/**
 * The interrupt gate of a live reply (v0.0.81): once the user cuts the assistant off (the HUD's interrupt button,
 * or a barge-in), the audio chunks of that reply that were already on the wire are dropped until the turn ends, so
 * the voice does not resume a moment after it was silenced. A new turn (or the server's own `interrupted` /
 * `response.done`) reopens it. Pure, so the rule is checked without a phone.
 */
internal class ReplyGate {
    @Volatile
    private var cut = false

    /** True while the rest of a cut-off reply must be dropped. */
    val suppressed: Boolean get() = cut

    /** The user interrupted: drop the rest of this reply. */
    fun interrupt() {
        cut = true
    }

    /** The reply is over (turn complete, or the server said it stopped): the next reply is heard again. */
    fun onTurnEnd() {
        cut = false
    }
}
