package com.phoneuse.voice

/**
 * Rules for the on-device voice line (v0.0.81): when no real-time API key is saved (or the live socket failed on
 * every key, or the model in use is CheaperInference / OpenLux / GPT Plus), Android's own SpeechRecognizer is the
 * ears. Each finished sentence goes straight to the current chat model — the same run the chat uses — while the
 * real-time screen stream keeps it looking at the screen. Pure helpers, so they are tested without a phone.
 */
object DeviceVoice {
    private val STOP = listOf(
        "그만", "그만해", "멈춰", "멈춰줘", "중지", "중지해", "종료", "종료해", "통화끊어", "통화종료", "꺼줘", "스톱", "정지", "stop",
    )

    private fun squash(text: String): String =
        text.lowercase().replace(Regex("[\\s.!?~,。]+"), "")

    /** True when the sentence is the user telling the voice line to stop ("그만", "멈춰", "통화 종료"…). */
    fun isStop(words: String): Boolean = squash(words) in STOP

    /**
     * The new words in the recognizer's accumulated [committed] text compared with what was already dispatched
     * ([previous]): the fresh segment, or "" when nothing new arrived (or the accumulation was reset).
     */
    fun newSegment(previous: String, committed: String): String =
        if (committed.length > previous.length && committed.startsWith(previous)) {
            committed.removePrefix(previous).trim()
        } else {
            ""
        }
}
