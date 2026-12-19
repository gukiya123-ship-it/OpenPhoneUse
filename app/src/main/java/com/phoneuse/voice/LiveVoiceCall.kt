package com.phoneuse.voice

/**
 * One live call's socket, whichever real-time protocol carries it (v0.0.80).
 *
 * Gemini Live ([GeminiLiveCall]) and OpenAI Realtime ([OpenAiRealtimeCall]) both speak a WebSocket with the
 * microphone up and the model's own voice down, fast tools for the screen, and transcriptions for the call bar. The
 * call session ([CallSession]) drives either through this small surface, so choosing the engine needs no second copy
 * of the call logic.
 */
interface LiveVoiceCall {
    /** Connects and opens the microphone. The call is live when the session finishes its setup. */
    fun start()

    /** Ends the call now: closes the socket, the microphone and the speaker. */
    fun close()

    fun setMuted(value: Boolean)

    /** Cuts the reply being spoken; the next turn is heard from the first word. */
    fun stopSpeaking()

    /** Hands the model a line it did not ask for (a finished phone task's result) as a user turn. */
    fun tell(text: String)

    /** Gives the call the conversation it continues before the first sentence (role true = the user). */
    fun seed(turns: List<Pair<Boolean, String>>)
}

/**
 * Which real-time engine a call uses (v0.0.80). AUTO keeps the old behaviour — a saved Gemini Live key goes first —
 * and falls to OpenAI Realtime only when the user has saved an OpenAI key and no Gemini one. The explicit choices let
 * someone with both keys pick; a choice whose key is missing falls back to the other key rather than to the slow
 * turn-by-turn voice.
 */
enum class LiveBackend(val id: String) {
    AUTO("auto"),
    GEMINI("gemini"),
    OPENAI("openai"),
    ;

    companion object {
        val DEFAULT = AUTO

        fun parse(raw: String?): LiveBackend =
            entries.firstOrNull {
                it.id.equals(raw?.trim(), ignoreCase = true) || it.name.equals(raw?.trim(), ignoreCase = true)
            } ?: DEFAULT
    }
}

enum class LiveEngine { GEMINI, OPENAI }

/**
 * The engine that can open a real-time line from what the settings hold: null when neither key is saved. Pure so the
 * choice is checked without a phone.
 */
fun chooseLiveEngine(backend: LiveBackend, geminiKey: String, openAiKey: String): LiveEngine? {
    val hasGemini = geminiKey.isNotBlank()
    val hasOpenAi = openAiKey.isNotBlank()
    return when (backend) {
        LiveBackend.GEMINI -> if (hasGemini) LiveEngine.GEMINI else if (hasOpenAi) LiveEngine.OPENAI else null
        LiveBackend.OPENAI -> if (hasOpenAi) LiveEngine.OPENAI else if (hasGemini) LiveEngine.GEMINI else null
        LiveBackend.AUTO -> when {
            hasGemini -> LiveEngine.GEMINI
            hasOpenAi -> LiveEngine.OPENAI
            else -> null
        }
    }
}
