package com.phoneuse.app

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The "OpenAI-compatible" provider ([AuthMode.COMPATIBLE]): any server that speaks Chat Completions, reached at a
 * base URL the user enters or picks from [PRESETS]. Plain http is allowed only for this phone itself (and the
 * emulator's host), the hosts res/xml/network_security_config.xml lets through; anything else needs https.
 */
object CompatibleEndpoints {
    /** A known server: [baseUrl] ends with a slash; [needsKey] false for local servers that take none. */
    data class Preset(val name: String, val baseUrl: String, val needsKey: Boolean = true)

    val PRESETS = listOf(
        // v0.0.97: UnoRouter is the server this build starts on (the owner's "데이지 기본 API도 UnoRouter로").
        Preset("UnoRouter", "https://api.unorouter.com/v1/"),
        // Kept as presets the user can pick again: APIMaster (v0.0.85) and KuaiAPI.
        Preset("APIMaster", "https://apimaster.ai/v1/"),
        Preset("KuaiAPI", "https://kuaiapi.net/v1/"),
        // Added 2026-12-27: Venice — an OpenAI-style server whose open-weight models take vision and tool calls.
        // Only a preset the user can pick in Settings; the starting server stays UnoRouter.
        Preset("Venice", "https://api.venice.ai/api/v1/"),
        Preset("OpenLux", "https://api.openlux.ai/v1/"),
        Preset("CheaperInference", "https://api.cheaperinference.com/v1/"),
        Preset("OpenRouter", "https://openrouter.ai/api/v1/"),
        Preset("Groq", "https://api.groq.com/openai/v1/"),
        Preset("Mistral", "https://api.mistral.ai/v1/"),
        Preset("Together", "https://api.together.xyz/v1/"),
        Preset("DeepSeek", "https://api.deepseek.com/v1/"),
        Preset("Ollama", "http://localhost:11434/v1/", needsKey = false),
        Preset("LM Studio", "http://localhost:1234/v1/", needsKey = false),
    )

    /**
     * Model ids offered as chips for a known server, before (and beside) the ids the server itself lists. Only ids:
     * the API key is always the user's own, entered in Settings, never shipped with the app.
     */
    val MODEL_PRESETS = mapOf(
        // v0.0.97: UnoRouter's starting pair — the main model (gpt-6.2-sol) and the cheap helper (gpt-6-luna).
        "api.unorouter.com" to listOf(
            "gpt-6.2-sol", "gpt-6-luna", "gpt-6.3-astra", "gpt-6.1-terra", "claude-sonnet-5-6", "claude-opus-5-6",
        ),
        // KuaiAPI (v0.0.97 preset, kept for the user to pick again).
        "kuaiapi.net" to listOf("gpt-6.2-sol", "gpt-6-luna"),
        // v0.0.85: APIMaster's starting pair — the main model (gpt-6.2-sol) and the cheap helper (gpt-6-luna).
        "apimaster.ai" to listOf(
            "gpt-6.2-sol", "gpt-6-luna", "gpt-6.1-terra", "gpt-6.3-astra", "claude-haiku-5-5", "claude-sonnet-5-5",
        ),
        // Venice (2026-12-27): the starting model is deepseek-v4-1-flash-1214-unrestricted (vision + tool calls);
        // the top recommendation right under it is obliteratus-kimi-k3-1-pro, then the other open-weight models.
        "api.venice.ai" to listOf(
            VENICE_MODEL, "obliteratus-kimi-k3-1-pro", "glm-5-3-flash-uncensored", "abliteration-abliterated-model-large-v2",
        ),
        // muse-ember-1.1 is free, holds 1M tokens of context and answers a step fastest on the phone; gemini-3-flash
        // and the terra models are the alternatives (faster on paper, heavier in a run; see DEFAULT_MODEL).
        "api.cheaperinference.com" to listOf(
            "muse-ember-1.1", "muse-ember", "gemini-3-flash", "gpt-6.1-terra", "gpt-6.1-terra-fast",
        ),
        // OpenLux's own list (278 ids at v0.0.68) puts its terra and sol families first: tools, vision and thinking,
        // the three things a run on a phone needs.
        "api.openlux.ai" to listOf(
            "gpt-6.1-terra", "gpt-5.6-terra", "gpt-6.1-sol", "gpt-5.4", "gpt-5.4-mini", "glm-5.1", "qwen-flash",
        ),
    )

    /**
     * OpenLux (v0.0.68): the lowest-price router this build's owner uses. It speaks the OpenAI shape at `/v1`
     * (`chat/completions`, `models`, and the Responses API for models that list `openai-response`), so it is the
     * app's [AuthMode.COMPATIBLE] provider — no new sign-in, only a server and a model.
     */
    const val OPENLUX_BASE_URL = "https://api.openlux.ai/v1/"

    /**
     * The model this build starts on at [OPENLUX_BASE_URL]: tool calling, screen pictures and thinking over
     * `/v1/chat/completions` (checked against the server's own catalog: `openai`, `openai-response`, 1M context).
     */
    const val OPENLUX_MODEL = "gpt-6.1-terra"

    /**
     * The reasoning step a fresh OpenLux install starts at (v0.0.78): `none` — the reasoning field is left out of
     * the request, which measured 2.46 s a step on the phone's server against 5.42 s for `low` and 8.38 s for
     * `minimal` (v0.0.77 was `low`; `high` before it was 5-15 s a step).
     */
    const val OPENLUX_EFFORT = "none"

    /** Whether [baseUrl] is OpenLux's own server. */
    fun isOpenLux(baseUrl: String): Boolean =
        baseUrl.trimEnd('/').equals(OPENLUX_BASE_URL.trimEnd('/'), ignoreCase = true)

    /**
     * APIMaster (v0.0.85): the server every owner app moved to ("api 마스터로 싹다 바꿔놔"). It speaks the OpenAI
     * shape at `/v1`; the main model is `gpt-6.2-sol`, the cheap helper is `gpt-6-luna`.
     */
    const val APIMASTER_BASE_URL = "https://apimaster.ai/v1/"
    const val APIMASTER_MODEL = "gpt-6.2-sol"
    const val APIMASTER_LIGHT_MODEL = "gpt-6-luna"

    /** v0.0.97: the owner's "6.2 솔 하이 기본모델로" — APIMaster's starting step is HIGH. */
    const val APIMASTER_EFFORT = "high"

    /** Whether [baseUrl] is APIMaster's own server. */
    fun isApiMaster(baseUrl: String): Boolean =
        baseUrl.trimEnd('/').equals(APIMASTER_BASE_URL.trimEnd('/'), ignoreCase = true)

    /**
     * UnoRouter (v0.0.97, the owner: "데이지 기본 API도 UnoRouter로 전환해 줘"): an OpenAI-compatible router at
     * `https://api.unorouter.com/v1` with `gpt-6.2-sol` as the main model and `gpt-6-luna` as the cheap helper, the
     * reasoning step `high` (measured 2026-12-27: 12.9 s, 649 chars on the diluted-EPS question, billed $0.000148).
     */
    const val UNOROUTER_BASE_URL = "https://api.unorouter.com/v1/"
    const val UNOROUTER_MODEL = "gpt-6.2-sol"
    const val UNOROUTER_LIGHT_MODEL = "gpt-6-luna"
    const val UNOROUTER_EFFORT = "high"

    /** Whether [baseUrl] is UnoRouter's own server. */
    fun isUnoRouter(baseUrl: String): Boolean =
        baseUrl.trimEnd('/').equals(UNOROUTER_BASE_URL.trimEnd('/'), ignoreCase = true)

    /** Whether [baseUrl] is KuaiAPI's own server (a kept preset). */
    fun isKuaiApi(baseUrl: String): Boolean =
        baseUrl.trimEnd('/').equals("https://kuaiapi.net/v1", ignoreCase = true)

    /**
     * Venice (2026-12-27): an OpenAI-compatible server at `https://api.venice.ai/api/v1` the user can pick from
     * Settings' presets. The starting model is `deepseek-v4-1-flash-1214-unrestricted` (vision + tool calls); the top
     * recommendation right under it is `obliteratus-kimi-k3-1-pro`, then `glm-5-3-flash-uncensored` and
     * `abliteration-abliterated-model-large-v2`. The key is always the user's own (entered in Settings, or carried by
     * a personal build as `venice.apiKey` later) — the default server stays UnoRouter.
     */
    const val VENICE_BASE_URL = "https://api.venice.ai/api/v1/"
    const val VENICE_MODEL = "deepseek-v4-1-flash-1214-unrestricted"
    /** Venice reasoning models count reasoning tokens toward max_tokens, so requests leave generous room (measured 2026-12-27). */
    const val VENICE_MAX_TOKENS = 16384
    val VENICE_MODELS = listOf(
        VENICE_MODEL, "obliteratus-kimi-k3-1-pro", "glm-5-3-flash-uncensored", "abliteration-abliterated-model-large-v2",
    )

    /** Whether [baseUrl] is Venice's own server. */
    fun isVenice(baseUrl: String): Boolean =
        baseUrl.trimEnd('/').equals(VENICE_BASE_URL.trimEnd('/'), ignoreCase = true)

    /** Whether the server has no transcription model, so the phone's own recognizer is used instead (OpenLux, APIMaster, UnoRouter, Venice). */
    fun hasNoTranscription(baseUrl: String): Boolean =
        isOpenLux(baseUrl) || isApiMaster(baseUrl) || isUnoRouter(baseUrl) || isVenice(baseUrl)

    /** The server this build defaults to: UnoRouter (v0.0.97; APIMaster v0.0.85, CheaperInference before it). */
    const val DEFAULT_BASE_URL = UNOROUTER_BASE_URL

    /** The model a new install starts on for [DEFAULT_BASE_URL]: UnoRouter's gpt-6.2-sol (v0.0.97). */
    const val DEFAULT_MODEL = UNOROUTER_MODEL

    /**
     * The model 0.0.49 and 0.0.50 started on; a saved choice of it goes back to [DEFAULT_MODEL] once (see
     * SettingsStore.migrateBackToStartingModel).
     */
    const val OLD_DEFAULT_MODEL = "gemini-3-flash"

    /** The model ids [MODEL_PRESETS] offers for [baseUrl]; empty for a server without a known list. */
    fun modelPresets(baseUrl: String): List<String> {
        val host = baseUrl.toHttpUrlOrNull()?.host?.lowercase() ?: return emptyList()
        return MODEL_PRESETS[host].orEmpty()
    }

    /** The hosts plain http may reach; keep in step with network_security_config.xml. */
    val CLEARTEXT_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")

    sealed interface Parsed {
        data class Ok(val baseUrl: String) : Parsed
        data object Invalid : Parsed
        /** http to a host other than [CLEARTEXT_HOSTS]: Android would refuse it, so ask for https. */
        data object NeedsHttps : Parsed
    }

    /**
     * [raw] as a base URL ending with a slash: trimmed, a pasted `…/chat/completions` or `…/models` cut back to
     * the base, query and fragment dropped.
     */
    fun parse(raw: String): Parsed {
        val text = raw.trim()
        if (text.isEmpty()) return Parsed.Invalid
        val url = text.toHttpUrlOrNull() ?: return Parsed.Invalid
        if (url.scheme == "http" && url.host.lowercase() !in CLEARTEXT_HOSTS) return Parsed.NeedsHttps
        val segments = url.pathSegments.filter { it.isNotEmpty() }.toMutableList()
        when {
            segments.takeLast(2) == listOf("chat", "completions") -> repeat(2) { segments.removeAt(segments.lastIndex) }
            segments.lastOrNull() == "models" -> segments.removeAt(segments.lastIndex)
        }
        val path = segments.joinToString("/") { it }
        val base = url.newBuilder().query(null).fragment(null).encodedPath("/" + if (path.isEmpty()) "" else "$path/").build()
        return Parsed.Ok(base.toString())
    }

    /** The host shown in Settings and the drawer ("openrouter.ai", "localhost:11434"). */
    fun displayHost(baseUrl: String): String {
        val url = baseUrl.toHttpUrlOrNull() ?: return baseUrl
        val defaultPort = if (url.scheme == "https") 443 else 80
        return if (url.port == defaultPort) url.host else "${url.host}:${url.port}"
    }
}
