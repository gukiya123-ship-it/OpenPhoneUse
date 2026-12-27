package com.phoneuse.app

/**
 * v0.0.85: the one-time move to APIMaster (the owner's "api 마스터로 싹다 바꿔놔 모든 앱들").
 *
 * OpenLux's balance ran out (-$0.01) in v0.0.84, so the owner moved every app to APIMaster
 * ([CompatibleEndpoints.APIMASTER_BASE_URL]): the main model is `gpt-6.2-sol` and the cheap helper is `gpt-6-luna`.
 * A personal build carries the owner's APIMaster key ([SettingsStore.applyApiMaster]); the first start on such a
 * build puts the app on it — including phones that were on OpenLux or the old CheaperInference default — once
 * ([SettingsStore.apimasterSeeded]). A server, model or key the user later chooses is theirs and is never overridden.
 *
 * It moves nothing when the app is somewhere the user deliberately put it (another server, or a key the build did
 * not put in the field) and nothing in a public build, which carries no key.
 */
object ApiMasterSeed {
    /** The server older builds started on (CheaperInference); a phone still there is the build's own arrangement. */
    const val LEGACY_CHEAPER_BASE = "https://api.cheaperinference.com/v1/"

    /** What the first start should write; null when this install is already the user's own arrangement. */
    data class Plan(
        /** The compatible server becomes APIMaster (false when it already is). */
        val useApiMaster: Boolean,
        /** The compatible key field gets the build's APIMaster key. */
        val writeKey: Boolean,
        /** The reasoning step stored with the move: [CompatibleEndpoints.APIMASTER_EFFORT]. */
        val effort: ReasoningEffort,
        /** The model stored for the compatible provider: [CompatibleEndpoints.APIMASTER_MODEL]. */
        val model: String,
    )

    /**
     * [seeded] this build already made the move; [baseUrl] and [storedKey] what the compatible provider has now;
     * [buildKeys] the keys this install has carried (CheaperInference, OpenLux, APIMaster — so a field holding one
     * of them counts as the build's own); [apimasterKey] the APIMaster key this build carries, blank in a public
     * build.
     */
    fun plan(
        seeded: Boolean,
        baseUrl: String,
        storedKey: String,
        buildKeys: Set<String>,
        apimasterKey: String,
    ): Plan? {
        if (seeded || apimasterKey.isBlank()) return null
        // Where the build itself put the app: APIMaster, OpenLux (v0.0.68) or the old default server (CheaperInference).
        // v0.0.97: the default server is UnoRouter now (moved by [UnoRouterSeed]), so it is not this seed's to take over.
        val legacyDefault = CompatibleEndpoints.isOpenLux(baseUrl) || sameServer(baseUrl, LEGACY_CHEAPER_BASE)
        val here = CompatibleEndpoints.isApiMaster(baseUrl) || legacyDefault
        if (!here) return null
        // Whose key the field holds: none, or one this build carries. Another key is the user's own arrangement —
        // except on the build's old default servers (OpenLux / CheaperInference), whose stored key came from the older
        // build's personal.properties and is not in this file any more: those move to APIMaster outright (v0.0.85).
        val buildKey = storedKey.isBlank() || storedKey in buildKeys || storedKey == apimasterKey
        if (!buildKey && !legacyDefault) return null
        return Plan(
            useApiMaster = !CompatibleEndpoints.isApiMaster(baseUrl),
            writeKey = storedKey != apimasterKey,
            effort = ReasoningEffort.HIGH,
            model = CompatibleEndpoints.APIMASTER_MODEL,
        )
    }

    private fun sameServer(a: String, b: String): Boolean =
        a.trimEnd('/').equals(b.trimEnd('/'), ignoreCase = true)
}

/**
 * Writes [plan] into the settings as the app starts: the provider, its server, the model, the key and the reasoning
 * step, then the flag that stops this happening again. Order matters: another server clears the chosen model, so the
 * model is written after it.
 */
suspend fun SettingsStore.applyApiMaster(plan: ApiMasterSeed.Plan, apimasterKey: String) {
    setAuthMode(AuthMode.COMPATIBLE)
    if (plan.useApiMaster) setCompatibleBaseUrl(CompatibleEndpoints.APIMASTER_BASE_URL)
    setModel(plan.model)
    if (plan.writeKey) setProviderKey(AuthMode.COMPATIBLE, apimasterKey)
    setReasoningEffort(plan.effort)
    markApiMasterSeeded()
}
