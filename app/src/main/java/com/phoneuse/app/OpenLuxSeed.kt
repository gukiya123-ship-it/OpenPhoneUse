package com.phoneuse.app

/**
 * The one-time move to OpenLux (v0.0.68), decided without a settings store so every rule can be checked on the JVM.
 *
 * A personal build carries the owner's OpenLux key — the lowest-price router at [CompatibleEndpoints.OPENLUX_BASE_URL],
 * whose `gpt-6.1-terra` calls tools, reads pictures and thinks over `/v1/chat/completions`. The first start on such a
 * build puts the app on it: the server, that model and the `low` reasoning step (v0.0.77: `high` was the 5-15 second
 * wait the owner felt), so the build the owner installs is already running on it, fast. The move happens once ([SettingsStore.openluxSeeded]): a server, model or key the user later
 * chooses is theirs and is never overridden again.
 *
 * It moves nothing when the app is somewhere the user deliberately put it — another compatible server, or a key the
 * build did not put in the field — and nothing in a public build, which carries no key.
 */
object OpenLuxSeed {
    /** What the first start should write; null when this install is already the user's own arrangement. */
    data class Plan(
        /** The compatible server becomes OpenLux (false when it already is). */
        val useOpenLux: Boolean,
        /** The compatible key field gets the build's OpenLux key. */
        val writeKey: Boolean,
        /** The reasoning step stored with the move: [CompatibleEndpoints.OPENLUX_EFFORT]. */
        val effort: ReasoningEffort,
        /** The model stored for the compatible provider: [CompatibleEndpoints.OPENLUX_MODEL]. */
        val model: String,
    )

    /**
     * [seeded] this build already made the move; [baseUrl] and [storedKey] what the compatible provider has now;
     * [seededCheaperKey] the CheaperInference key this build also carries (so a field holding it counts as the build's
     * own); [openluxKey] the OpenLux key this build carries, blank in a public build.
     */
    fun plan(
        seeded: Boolean,
        baseUrl: String,
        storedKey: String,
        seededCheaperKey: String,
        openluxKey: String,
    ): Plan? {
        if (seeded || openluxKey.isBlank()) return null
        // Where the build itself put the app: its own default server, or OpenLux already.
        val here = CompatibleEndpoints.isOpenLux(baseUrl) || sameServer(baseUrl, CompatibleEndpoints.DEFAULT_BASE_URL)
        if (!here) return null
        // Whose key the field holds: none, or one this build carries. Another key is the user's own arrangement.
        val buildKey = storedKey.isBlank() || storedKey == seededCheaperKey || storedKey == openluxKey
        if (!buildKey) return null
        return Plan(
            useOpenLux = !CompatibleEndpoints.isOpenLux(baseUrl),
            writeKey = storedKey != openluxKey,
            effort = ReasoningEffort.NONE,
            model = CompatibleEndpoints.OPENLUX_MODEL,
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
suspend fun SettingsStore.applyOpenLux(plan: OpenLuxSeed.Plan, openluxKey: String) {
    setAuthMode(AuthMode.COMPATIBLE)
    if (plan.useOpenLux) setCompatibleBaseUrl(CompatibleEndpoints.OPENLUX_BASE_URL)
    setModel(plan.model)
    if (plan.writeKey) setProviderKey(AuthMode.COMPATIBLE, openluxKey)
    setReasoningEffort(plan.effort)
    markOpenLuxSeeded()
}
