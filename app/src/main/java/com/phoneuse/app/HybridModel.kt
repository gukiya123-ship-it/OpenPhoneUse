package com.phoneuse.app

import com.phoneuse.agent.GeminiFailsafeClient
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelOptions
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * The run's model lane: the model the user chose, with the CheaperInference failsafe behind it.
 *
 * v0.0.52 turned the free-tier Gemini "direct lane" off for judging steps; v0.0.56 let it back in for the steps that
 * looked mechanical, and that was the mistake v0.0.58 undoes with the whole lane: a run whose Settings said
 * `muse-ember-1.1` was really answered by `gemini-3.5-flash-lite` on almost every screen of an ordinary app
 * (1 to 60 controls), which is what the user saw as the assistant getting stupid ("개멍청해진 이유"). The chosen
 * model now judges every step itself, with the picture and the element list the step was given.
 *
 * What stays is the failsafe ([GeminiFailsafeClient]): the chosen server answers first, and two failures in a row in
 * this run finish the step on the Gemini key already in the app. That key's other job — Gemini Live Call — does not go
 * through here ([com.phoneuse.voice.GeminiLiveCall]).
 */
object HybridModel {
    /**
     * One run's lanes, sharing one switch: [client] builds a client at [options]'s model — the chosen provider, wrapped
     * in the failsafe when one is set.
     */
    class Lane internal constructor(
        private val chosen: ModelBackend,
        private val http: OkHttpClient,
        /** The Gemini key the CheaperInference failsafe may answer with; blank = no failsafe. */
        private val failsafeKey: String = "",
    ) {
        /** One run's consecutive CheaperInference failures, shared by every level client of the run. */
        private val failsafeFailures = AtomicInteger(0)
        private val failsafeOn = AtomicBoolean(false)

        fun client(options: ModelOptions): ModelClient {
            val provider = chosen.client(options, http)
            // Nothing to add: no key, or the chosen provider is Gemini itself.
            if (failsafeKey.isBlank() || chosen.mode == AuthMode.GEMINI) return provider
            val gemini = ModelProviders.endpoint(AuthMode.GEMINI)?.let { endpoint ->
                ModelBackend.Chat(AuthMode.GEMINI, endpoint, failsafeKey)
            } ?: return provider
            // The failsafe is Google's own lane, not the chosen server's (v0.0.60): handing it `options` whole sent the
            // chosen id to Google, and a run on CheaperInference's `muse-ember-1.1` died on the very step the failsafe
            // was meant to save — `models/muse-ember-1.1 is not found for API version v1main, or is not supported for
            // generateContent`. It always asks for [ModelProviders.GEMINI_DEFAULT].
            val backup = options.copy(model = ModelProviders.GEMINI_DEFAULT, webSearch = false)
            val spare = gemini.client(backup, http)
            return GeminiFailsafeClient(
                primary = provider,
                fallback = spare,
                failures = failsafeFailures,
                state = failsafeOn,
            )
        }
    }

    /**
     * The run's lane for the provider [chosen]: the chosen model for every step (v0.0.58), and — with a [failsafe]
     * key — the Gemini failsafe behind it. No key: the chosen model alone.
     */
    fun lane(chosen: ModelBackend, http: OkHttpClient, failsafe: String? = null): Lane =
        Lane(chosen, http, KeyText.first(failsafe))

    /**
     * The key the failsafe may answer with: the call feature's Gemini key, else the Gemini provider key, else none.
     * Both are Google AI Studio keys and reach the same API.
     *
     * One key only (v0.0.56): the Live field may hold several keys, one per line, for rotation, and handing that whole
     * field to one `Authorization: Bearer` header put a line break in it — the server answered `Unexpected char 0x0a at
     * 60 in Authorization value` and every step of the run failed.
     */
    fun key(live: String?, provider: String?): String =
        KeyText.first(live).ifEmpty { KeyText.first(provider) }
}
