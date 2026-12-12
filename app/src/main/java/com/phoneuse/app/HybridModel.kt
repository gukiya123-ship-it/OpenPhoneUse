package com.phoneuse.app

import com.phoneuse.agent.FallbackModelClient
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
    ) {
        /** Set by the first fallback of the run; every later level client is built on the chosen provider. */
        private val switched = AtomicBoolean(false)

        /** Whether this run is on the direct Gemini lane (false when there is no key, or after a fallback). */
        val direct: Boolean get() = geminiKey.isNotBlank() && !switched.get()

        fun client(options: ModelOptions): ModelClient {
            val provider = chosen.client(options, http)
            // Nothing to add: no key, the chosen provider is Gemini itself, or the run already moved over.
            if (geminiKey.isBlank() || switched.get() || chosen.mode == AuthMode.GEMINI) return provider
            val endpoint = ModelProviders.endpoint(AuthMode.GEMINI) ?: return provider
            val direct = ModelBackend.Chat(AuthMode.GEMINI, endpoint, geminiKey)
            val first = direct.client(options.copy(model = DIRECT_MODEL), http)
            return FallbackModelClient(first, provider, switched)
        }
    }

    /**
     * The run's lane for the provider [chosen]: the chosen model alone. Any [intercept] key (null or blank = none)
     * would put the free Gemini lane back in front, which no default path does.
     */
    fun lane(chosen: ModelBackend, http: OkHttpClient, intercept: String? = null): Lane =
        Lane(intercept?.trim().orEmpty(), chosen, http)

    /**
     * The key an opt-in direct lane may use: the call feature's Gemini key, else the Gemini provider key, else none.
     * Both are Google AI Studio keys and reach the same API. Unused by the default lane.
     */
    fun key(live: String?, provider: String?): String =
        live?.trim().orEmpty().ifEmpty { provider?.trim().orEmpty() }
}
