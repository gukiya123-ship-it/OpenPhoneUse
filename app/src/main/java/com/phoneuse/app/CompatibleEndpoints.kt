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

    const val OPENCHEAP_BASE_URL = "https://api.opencheap.si/v1/"
    /**
     * v0.1.01: OpenCheap's own `/v1/models` lists bare ids (`gpt-6.1-terra`) and `POST /v1/chat/completions` answers
     * them directly (measured 2026-12-30: HTTP 200 "OK", $0.14/$0.70 per 1M, provider Surplus). The v0.1.00 preset's
     * `opencheap/gpt-6.1-terra` still routes, but it is not an id the server lists.
     */
    const val OPENCHEAP_MODEL = "gpt-6.1-terra"

    /**
     * v0.1.01, the owner's "오픈 칩에서 연결가능한 모델 다 연결해줘": OpenCheap's `/v1/models` returned 753 ids on
     * 2026-12-30. These are the picks the owner's key actually answered that day — text "OK", a `get_weather` tool
     * call, and (marked) a 64px red image read back as "Red":
     *   gpt-6.1-terra       $0.14/$0.70    2.2s  tools OK, vision OK  (default)
     *   gpt-6.3-astra       $1.90/$9.50    2.6s  tools OK             (flagship)
     *   gpt-6.2-sol         $0.19/$0.95    2.8s  tools OK
     *   claude-sonnet-5.6   $1.68/$8.40    1.8s  tools OK, vision OK
     *   claude-opus-5.6     $3.36/$16.80   2.3s  tools OK
     *   claude-haiku-5.5    $0.07/$0.35    1.5s  tools OK
     *   gemini-3.8-flash    $0.34/$1.71    2.3s  tools OK, vision OK
     *   gemini-4-argon      $2.70/$13.49   3.4s  tools OK
     *   deepseek-v4.1-flash $0.02/$0.06    1.5s  tools OK
     * Every other id the server lists is one search away in the model sheet (the list is loaded from `/v1/models`).
     */
    val OPENCHEAP_MODELS = listOf(
        "gpt-6.1-terra", "gpt-6.3-astra", "gpt-6.2-sol", "claude-sonnet-5.6", "claude-opus-5.6",
        "claude-haiku-5.5", "gemini-3.8-flash", "gemini-4-argon", "deepseek-v4.1-flash",
    )

    val PRESETS = listOf(
        Preset("UnoRouter", "https://api.unorouter.com/v1/"),
        Preset("APIMaster", "https://apimaster.ai/v1/"),
        Preset("KuaiAPI Mix", "https://kuaiapi.net/v1/"),
        // Surplus · opencheap/gpt-6.1-terra. Owner measurements (HTTP 200): text 1.50s, tools 1.60s, vision 1.97s.
        // Per 1M tokens: input $0.14, output $0.70, cached read $0.007.
        Preset("OpenCheap", "https://api.opencheap.si/v1/"),
        // Added 2026-12-27: Venice — an OpenAI-style server whose open-weight models take vision and tool calls.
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
        // UnoRouter returns model_not_found for Terra.
        "api.unorouter.com" to listOf(
            "gpt-6.2-sol", "gpt-6-luna", "gpt-6.3-astra", "claude-sonnet-5-6", "claude-opus-5-6",
        ),
        // KuaiAPI (v0.0.97 preset, kept for the user to pick again).
        "kuaiapi.net" to listOf("gpt-6.1-terra", "gpt-6.2-sol", "gpt-6-luna"),
        // v0.1.01: the verified OpenCheap picks first; the server's own `/v1/models` list (753 ids) is loaded beside them.
        "api.opencheap.si" to OPENCHEAP_MODELS,
        "apimaster.ai" to listOf(
            "gpt-6.1-terra", "gpt-6.2-sol", "gpt-6-luna", "gpt-6.3-astra", "claude-haiku-5-5", "claude-sonnet-5-5",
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
     * shape at `/v1`; the main model is `gpt-6.1-terra`, the cheap helper is `gpt-6-luna`.
     */
    const val APIMASTER_BASE_URL = "https://apimaster.ai/v1/"
    const val APIMASTER_MODEL = "gpt-6.1-terra"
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

    fun isOpenCheap(baseUrl: String): Boolean =
        baseUrl.trimEnd('/').equals(OPENCHEAP_BASE_URL.trimEnd('/'), ignoreCase = true)

    /**
     * v0.1.01, the owner's "API 바꿀때 키도 자동으로 바뀌게해줘": the key this personal build carries for [baseUrl]'s
     * own server — the field of `assets/personal.properties` that holds the owner's key for it, else the key the build
     * was compiled with. Empty for a server the build carries no key for, and in every public build, so switching
     * servers never sends a key the build did not bring.
     */
    fun carriedKey(baseUrl: String): String = when {
        isOpenCheap(baseUrl) -> carried("opencheap.apiKey", com.phoneuse.BuildConfig.OPENCHEAP_KEY)
        isKuaiApi(baseUrl) -> carried("kuaimix.apiKey", com.phoneuse.BuildConfig.KUAIMIX_KEY)
        isApiMaster(baseUrl) -> carried("apimaster.apiKey", com.phoneuse.BuildConfig.APIMASTER_KEY)
        isUnoRouter(baseUrl) -> carried("unorouter.apiKey", com.phoneuse.BuildConfig.UNOROUTER_KEY)
        isOpenLux(baseUrl) -> carried("openlux.apiKey", com.phoneuse.BuildConfig.OPENLUX_KEY)
        isVenice(baseUrl) -> PersonalSeed.get("venice.apiKey")
        sameServer(baseUrl, "https://api.cheaperinference.com/v1/") ->
            carried("cheaperinference.apiKey", com.phoneuse.BuildConfig.CHEAPERINFERENCE_KEY)
        else -> ""
    }

    private fun carried(seedField: String, buildKey: String): String =
        PersonalSeed.get(seedField).ifBlank { buildKey }.trim()

    private fun sameServer(a: String, b: String): Boolean =
        a.trimEnd('/').equals(b.trimEnd('/'), ignoreCase = true)

    /**
     * The per-server slot an OpenAI-compatible key is kept under (v0.1.01): leaving a server files its key here and
     * coming back reads it again, so each preset (`OpenCheap`, `KuaiAPI Mix`, `APIMaster`, `UnoRouter`, …) brings its
     * own key when the server changes.
     */
    fun keySlot(baseUrl: String): String {
        val host = displayHost(baseUrl).lowercase().map { if (it.isLetterOrDigit()) it else '_' }.joinToString("")
        return "compat_slot_$host"
    }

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

    /** APIMaster Chat Completions is the default for new installs. */
    const val DEFAULT_BASE_URL = APIMASTER_BASE_URL

    const val DEFAULT_MODEL = APIMASTER_MODEL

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
