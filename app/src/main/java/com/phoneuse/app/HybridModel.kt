package com.phoneuse.app

import com.phoneuse.agent.FallbackModelClient
import com.phoneuse.agent.GeminiFailsafeClient
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelOptions
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The run's model lane.
 *
 * v0.0.52: the free-tier Gemini "direct lane" is off. Until v0.0.51 a saved Gemini key put `gemini-3.5-flash-lite`
 * in front of every step, so a run whose Settings said `muse-ember-1.1` was really judged by that small model
 * ("데이지 너무멍청해 판단이 삐꾸야"): the chosen model now runs every step itself. The key keeps its other job, Gemini
 * Live Call ([com.phoneuse.voice.GeminiLiveCall]), which does not go through here.
 *
 * The two-lane machinery is kept for a caller that explicitly asks for it ([Lane.direct], [lane] with an [intercept]
 * key): the chosen provider still takes over the moment the free tier says no, one step over (see
 * [FallbackModelClient]). No run is ever reported as using a model it did not.
 */
object HybridModel {
    /**
     * The free tier's fastest tool-calling model. Only used when a caller opts into the lane; never the default.
     */
    const val DIRECT_MODEL = "gemini-3.5-flash-lite"

    /**
     * One run's lanes, sharing one switch: [client] builds a client at [options]'s model — the direct Gemini one
     * over the chosen provider while the direct lane is up, and the chosen provider alone once the run has moved over.
     */
    class Lane internal constructor(
        private val geminiKey: String,
        private val chosen: ModelBackend,
        private val http: OkHttpClient,
        /** The Gemini key the CheaperInference failsafe may answer with; blank = no failsafe. */
        private val failsafeKey: String = "",
    ) {
        /** Set by the first fallback of the run; every later level client is built on the chosen provider. */
        private val switched = AtomicBoolean(false)

        /** Whether this run is on the direct Gemini lane (false when there is no key, or after a fallback). */
        val direct: Boolean get() = geminiKey.isNotBlank() && !switched.get()

        /** One run's consecutive CheaperInference failures, shared by every level client of the run. */
        private val failsafeFailures = java.util.concurrent.atomic.AtomicInteger(0)
        private val failsafeOn = java.util.concurrent.atomic.AtomicBoolean(false)

        fun client(options: ModelOptions): ModelClient {
            val provider = chosen.client(options, http)
            // The failsafe (v0.0.55): the chosen server answers first, and two failures in a row in this run move it
            // onto the Gemini key without a wait. The same key the direct lane would use; never in front of the step.
            //
            // v0.0.56: it wraps the chosen lane and nothing else. In v0.0.55 this branch returned here, so every step
            // whose run had a Gemini key and a CheaperInference base URL left before the fast lane below and even a
            // simple click waited on the chosen server ("속도도 개구려지고"). The simple step still goes to
            // gemini-3.5-flash-lite first, and only what it cannot answer reaches this failsafe-wrapped lane.
            val slow: ModelClient = if (failsafeKey.isNotBlank() && chosen.mode != AuthMode.GEMINI) {
                val gemini = ModelProviders.endpoint(AuthMode.GEMINI)?.let { endpoint ->
                    ModelBackend.Chat(AuthMode.GEMINI, endpoint, failsafeKey)
                }
                if (gemini != null) {
                    val spare = gemini.client(options.copy(webSearch = false), http)
                    GeminiFailsafeClient(
                        primary = provider,
                        fallback = spare,
                        failures = failsafeFailures,
                        state = failsafeOn,
                    )
                } else {
                    provider
                }
            } else {
                provider
            }
            // Nothing to add: no key, the chosen provider is Gemini itself, or this lane already moved over.
            if (geminiKey.isBlank() || switched.get() || chosen.mode == AuthMode.GEMINI) return slow
            // v0.0.54: the free fast model takes only the steps with nothing to decide (see [StepEffort]: a mechanical
            // step that came back OK on a short screen). Plans, recovery, choices between candidates, risky checks and
            // ordinary judgement stay with the model the user chose.
            if (!simpleStep(options.effort)) return slow
            val endpoint = ModelProviders.endpoint(AuthMode.GEMINI) ?: return slow
            val direct = ModelBackend.Chat(AuthMode.GEMINI, endpoint, geminiKey)
            val first = direct.client(options.copy(model = DIRECT_MODEL), http)
            // One step's turn-over, not the run's: a refusal here must not take the lane away from every later step.
            return FallbackModelClient(first, slow, AtomicBoolean(false))
        }
    }

    /** The levels a step has when it has nothing to decide: the fast lane may take these, and only these. */
    fun simpleStep(effort: String?): Boolean {
        val level = effort?.trim()?.lowercase() ?: return false
        return level == "none" || level == "minimal"
    }

    /**
     * The run's lane for the provider [chosen]: the chosen model for every step that has to decide, and — with an
     * [intercept] key — the free fast model for the obvious ones. No key: the chosen model alone.
     */
    fun lane(chosen: ModelBackend, http: OkHttpClient, intercept: String? = null, failsafe: String? = null): Lane =
        Lane(KeyText.first(intercept), chosen, http, KeyText.first(failsafe))

    /**
     * The key an opt-in direct lane may use: the call feature's Gemini key, else the Gemini provider key, else none.
     * Both are Google AI Studio keys and reach the same API. Unused by the default lane.
     *
     * One key only (v0.0.56): the Live field may hold several keys, one per line, for rotation, and handing that whole
     * field to one `Authorization: Bearer` header put a line break in it — the server answered `Unexpected char 0x0a at
     * 60 in Authorization value` and every step of the run failed.
     */
    fun key(live: String?, provider: String?): String =
        KeyText.first(live).ifEmpty { KeyText.first(provider) }
}
