package com.phoneuse.voice

/**
 * The three real-time engines a call can run on, in the order the call prefers them (v0.0.91, the same order
 * SkyLive shipped):
 *
 *  1. [COMPAT]  — the APIMaster hybrid: continuous speech recognition hears the user, Daisy's own agent answers and
 *                 works the phone in the background virtual display, and the voice speaks sentence by sentence the
 *                 moment each sentence is written. No extra key: it runs on the chat's own brain.
 *  2. [OPENAI]  — OpenAI Realtime over one WebSocket (gpt-realtime-2.1-mini by default, gpt-realtime-2.1 optional):
 *                 the model's own voice both ways, server VAD barge-in.
 *  3. [GEMINI]  — Gemini Live (gemini-4-live), the free-key backup with up to three keys rotating.
 */
enum class LiveEngine { COMPAT, OPENAI, GEMINI }

/** What the phone holds, as far as choosing an engine goes. */
data class CallKeys(
    /** The chat's own model server answers (COMPAT needs no key of its own: it runs on Daisy's agent). */
    val compat: Boolean = true,
    val openAiRealtime: Boolean = false,
    val gemini: Boolean = false,
)

/**
 * Picks the engine a call runs on: the one the user chose when its key is there, otherwise the first engine in
 * [ORDER] the phone can run. Null only when nothing at all can carry a call (no chat brain and no Live key).
 */
object CallEngines {
    val ORDER: List<LiveEngine> = listOf(LiveEngine.COMPAT, LiveEngine.OPENAI, LiveEngine.GEMINI)

    fun has(engine: LiveEngine, keys: CallKeys): Boolean = when (engine) {
        LiveEngine.COMPAT -> keys.compat
        LiveEngine.OPENAI -> keys.openAiRealtime
        LiveEngine.GEMINI -> keys.gemini
    }

    fun preferred(backend: LiveBackend): LiveEngine? = when (backend) {
        LiveBackend.AUTO -> null
        LiveBackend.COMPAT -> LiveEngine.COMPAT
        LiveBackend.OPENAI -> LiveEngine.OPENAI
        LiveBackend.GEMINI -> LiveEngine.GEMINI
    }

    fun resolve(backend: LiveBackend, keys: CallKeys): LiveEngine? {
        val wanted = preferred(backend)
        if (wanted != null && has(wanted, keys)) return wanted
        return ORDER.firstOrNull { has(it, keys) }
    }

    /** The settings value that selects [engine] directly. */
    fun backendOf(engine: LiveEngine): LiveBackend = when (engine) {
        LiveEngine.COMPAT -> LiveBackend.COMPAT
        LiveEngine.OPENAI -> LiveBackend.OPENAI
        LiveEngine.GEMINI -> LiveBackend.GEMINI
    }
}
