package com.phoneuse.app

object TerraSeed {
    const val MIX = "https://kuaiapi.net/v1/"
    class Plan(val base: String, val key: String) {
        val model = if (CompatibleEndpoints.isOpenCheap(base)) CompatibleEndpoints.OPENCHEAP_MODEL
            else CompatibleEndpoints.APIMASTER_MODEL
        val effort = ReasoningEffort.HIGH
    }

    fun plan(seeded: Boolean, mode: AuthMode, base: String, stored: String,
             uno: String, master: String, mix: String, openCheap: String = ""): Plan? {
        if (seeded || mode != AuthMode.COMPATIBLE) return null
        if (!CompatibleEndpoints.isApiMaster(base) && !CompatibleEndpoints.isUnoRouter(base) &&
            !CompatibleEndpoints.isKuaiApi(base) && !CompatibleEndpoints.isOpenCheap(base)) return null
        if (stored.isBlank() || stored !in setOf(uno, master, mix, openCheap)) return null
        // Personal build order (v0.1.01, was applied as a build patch in v0.1.00): OpenCheap first, then KuaiAPI Mix, then APIMaster.
        return when {
            openCheap.isNotBlank() -> Plan(CompatibleEndpoints.OPENCHEAP_BASE_URL, openCheap)
            mix.isNotBlank() -> Plan(MIX, mix)
            master.isNotBlank() -> Plan(CompatibleEndpoints.APIMASTER_BASE_URL, master)
            else -> null
        }
    }
}
