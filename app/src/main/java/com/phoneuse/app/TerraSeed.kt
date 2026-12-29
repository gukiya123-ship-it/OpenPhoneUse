package com.phoneuse.app

object TerraSeed {
    const val MIX = "https://kuaiapi.net/v1/"
    class Plan(val base: String, val key: String) {
        val model = CompatibleEndpoints.APIMASTER_MODEL
        val effort = ReasoningEffort.HIGH
    }

    fun plan(seeded: Boolean, mode: AuthMode, base: String, stored: String,
             uno: String, master: String, mix: String): Plan? {
        if (seeded || mode != AuthMode.COMPATIBLE) return null
        if (!CompatibleEndpoints.isApiMaster(base) && !CompatibleEndpoints.isUnoRouter(base) &&
            !CompatibleEndpoints.isKuaiApi(base)) return null
        if (stored.isBlank() || stored !in setOf(uno, master, mix)) return null
        return when {
            master.isNotBlank() -> Plan(CompatibleEndpoints.APIMASTER_BASE_URL, master)
            mix.isNotBlank() -> Plan(MIX, mix)
            else -> null
        }
    }
}
