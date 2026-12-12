package com.phoneuse.app

import com.phoneuse.agent.FallbackModelClient
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelOptions
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Settings' Gemini key as a second lane for the main agent.
 *
 * With a Gemini key saved — the call feature's "Gemini Live API 키", or a Gemini provider key — a run asks Google's
 * own free-tier Gemini first (`gemini-3.5-flash-lite`, the fastest tool-calling model of that tier) over the API's
 * OpenAI-compatible endpoint, and the provider the user chose (the free `muse-ember-1.1`, or whatever they picked)
 * takes over the moment the free tier says no: its rate limit (429), a 5xx, a bad key, a dropped connection. The run's
 * next step is the same step, one lane over (see [FallbackModelClient]), so the free key makes a task faster when it
 * works and costs nothing when it does not.
 *
 * The direct lane is only ever added, never moved to: the model, provider and key in Settings stay exactly what the
 * user set, and no run is reported as using a model it did not.
 */
object HybridModel {
    /**
     * The free tier's fastest tool-calling model: what a step is asked with when the direct lane is up. Measured on the
     * owner's own free key: 0.49 s to the answer. `gemini-3.8-flash` answers too (200) but takes ~25 s because its
     * thinking is on by default, so it is never used here: the direct lane exists to make a step faster, not slower.
     */
    const val DIRECT_MODEL = "gemini-3.5-flash-lite"

    /**
     * One run's two lanes, sharing one switch: [client] builds a client at [options]'s model — the direct Gemini one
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

    /** The run's lanes for [geminiKey] (empty = none saved) over the provider [chosen]. */
    fun lane(geminiKey: String?, chosen: ModelBackend, http: OkHttpClient): Lane =
        Lane(geminiKey?.trim().orEmpty(), chosen, http)

    /**
     * The key a direct lane may use: the call feature's Gemini key, else the Gemini provider key, else none. Both are
     * Google AI Studio keys and reach the same API.
     */
    fun key(live: String?, provider: String?): String =
        live?.trim().orEmpty().ifEmpty { provider?.trim().orEmpty() }
}
