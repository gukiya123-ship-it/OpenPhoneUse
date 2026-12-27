package com.phoneuse.app

/**
 * v0.0.97: the one-time move to UnoRouter (the owner, 2026-12-27: "UnoRouter 결제·실측 검증 통과 → 데이지 기본 API도
 * UnoRouter로 전환해 줘").
 *
 * UnoRouter ([CompatibleEndpoints.UNOROUTER_BASE_URL]) is OpenAI-compatible: the main model is `gpt-6.2-sol`, the
 * cheap helper `gpt-6-luna`, the reasoning step `high` (measured 12.9 s, 649 chars, billed $0.000148 on the diluted-EPS
 * question). A personal build carries the owner's UnoRouter key ([SettingsStore.applyUnoRouter]); the first start on
 * such a build puts the app on it — including phones that were on APIMaster, OpenLux or the old CheaperInference
 * default — once ([SettingsStore.unorouterSeeded]). A server, model or key the user later chooses is theirs and is
 * never overridden, and the APIMaster / KuaiAPI presets stay so the user can pick them again.
 *
 * It moves nothing when the app is somewhere the user deliberately put it (another server, or a key the build did
 * not put in the field) and nothing in a public build, which carries no key.
 */
object UnoRouterSeed {
    /** What the first start should write; null when this install is already the user's own arrangement. */
    data class Plan(
        /** The compatible server becomes UnoRouter (false when it already is). */
        val useUnoRouter: Boolean,
        /** The compatible key field gets the build's UnoRouter key. */
        val writeKey: Boolean,
        /** The reasoning step stored with the move: [CompatibleEndpoints.UNOROUTER_EFFORT] (HIGH). */
        val effort: ReasoningEffort,
        /** The model stored for the compatible provider: [CompatibleEndpoints.UNOROUTER_MODEL]. */
        val model: String,
    )

    /**
     * [seeded] this build already made the move; [baseUrl] and [storedKey] what the compatible provider has now;
     * [buildKeys] the keys this install has carried (CheaperInference, OpenLux, APIMaster, UnoRouter — so a field
     * holding one of them counts as the build's own); [unorouterKey] the UnoRouter key this build carries, blank in a
     * public build.
     */
    fun plan(
        seeded: Boolean,
        baseUrl: String,
        storedKey: String,
        buildKeys: Set<String>,
        unorouterKey: String,
    ): Plan? {
        if (seeded || unorouterKey.isBlank()) return null
        // Where the build itself put the app: UnoRouter (new default), APIMaster (v0.0.85), OpenLux (v0.0.68) or the
        // old CheaperInference default.
        val oldDefault = CompatibleEndpoints.isOpenLux(baseUrl) || sameServer(baseUrl, ApiMasterSeed.LEGACY_CHEAPER_BASE)
        val here = CompatibleEndpoints.isUnoRouter(baseUrl) || CompatibleEndpoints.isApiMaster(baseUrl) || oldDefault
        if (!here) return null
        // Whose key the field holds: none, or one this build carries. Another key is the user's own arrangement —
        // except on the old default servers, whose stored key came from an older build's personal.properties.
        val buildKey = storedKey.isBlank() || storedKey in buildKeys || storedKey == unorouterKey ||
            CompatibleEndpoints.isOpenLux(baseUrl) || sameServer(baseUrl, ApiMasterSeed.LEGACY_CHEAPER_BASE)
        if (!buildKey) return null
        return Plan(
            useUnoRouter = !CompatibleEndpoints.isUnoRouter(baseUrl),
            writeKey = storedKey != unorouterKey,
            effort = ReasoningEffort.HIGH,
            model = CompatibleEndpoints.UNOROUTER_MODEL,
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
suspend fun SettingsStore.applyUnoRouter(plan: UnoRouterSeed.Plan, unorouterKey: String) {
    setAuthMode(AuthMode.COMPATIBLE)
    if (plan.useUnoRouter) setCompatibleBaseUrl(CompatibleEndpoints.UNOROUTER_BASE_URL)
    setModel(plan.model)
    if (plan.writeKey) setProviderKey(AuthMode.COMPATIBLE, unorouterKey)
    setReasoningEffort(plan.effort)
    markUnoRouterSeeded()
}
