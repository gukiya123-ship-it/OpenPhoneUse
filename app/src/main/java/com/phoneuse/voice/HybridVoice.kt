package com.phoneuse.voice

/**
 * The pure rules of the APIMaster hybrid engine (v0.0.91): continuous speech recognition hears the user, Daisy's own
 * agent answers and works the phone, and the voice speaks sentence by sentence. The rules that do not need a phone
 * live here so a JVM test can check them.
 */
object HybridVoice {
    /**
     * Whether [heard] is the call's own voice coming back through the microphone (the recogniser heard the reply the
     * speaker is playing), not the user talking over it. A short word is never treated as an echo: "응" said over a
     * question that itself contains "응" is the user's answer to it.
     */
    fun looksLikeEcho(heard: String, spokenNow: String): Boolean {
        val said = VoiceApproval.normalize(heard)
        if (said.length < ECHO_MIN_CHARS) return false
        val spoken = VoiceApproval.normalize(spokenNow)
        if (spoken.isEmpty()) return false
        return spoken.contains(said) || said.contains(spoken) && spoken.length >= ECHO_MIN_CHARS
    }

    /** A phrase this long can only be the reply being read back, never a word said over it. */
    const val ECHO_MIN_CHARS = 4
}
