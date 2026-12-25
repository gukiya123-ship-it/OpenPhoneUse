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

    /**
     * v0.0.91: a sentence typed on the call screen ("글로 지시하기"), handled the way a spoken one is: a pending
     * confirmation is decided by it, an instruction goes to the agent, and anything else is handed to the model as a
     * user turn. The default is simply [tell].
     */
    fun sendTyped(text: String) {
        tell(text)
    }
}

/**
 * Which real-time engine a call uses (v0.0.80; COMPAT added in v0.0.91). AUTO follows [CallEngines.ORDER] — the
 * APIMaster hybrid first (v0.0.91, SkyLive's order), then OpenAI Realtime when an OpenAI key is saved, then Gemini
 * Live. The explicit choices let someone with several keys pick; a choice whose key is missing falls back to the
 * first engine in that order the phone can run rather than to the slow turn-by-turn voice.
 */
enum class LiveBackend(val id: String) {
    AUTO("auto"),

    /** v0.0.91 (SkyLive's default): continuous speech recognition → Daisy's own agent → sentence-by-sentence voice. */
    COMPAT("compat"),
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

/**
 * The engine that can open a real-time line from what the settings hold (v0.0.91: the three engines of SkyLive).
 * [compat] is whether the chat's own model brain is there for the APIMaster hybrid (true on every install with a
 * model server). Pure so the choice is checked without a phone; the rule itself is [CallEngines.resolve].
 */
fun chooseLiveEngine(
    backend: LiveBackend,
    geminiKey: String,
    openAiKey: String,
    compat: Boolean = true,
): LiveEngine? = CallEngines.resolve(
    backend,
    CallKeys(compat = compat, openAiRealtime = openAiKey.isNotBlank(), gemini = geminiKey.isNotBlank()),
)
