package com.phoneuse.app

import android.content.Context
import android.content.SharedPreferences
import com.phoneuse.agent.FastPath
import com.phoneuse.agent.FastRoute
import kotlinx.serialization.json.Json

/**
 * Where the fast paths are kept: one JSON list per app in the app's own preferences, on the phone only. No route
 * ever leaves the device, and clearing it is one call (see [clear]).
 */
class FastPathStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("phoneuse_fastpath", Context.MODE_PRIVATE)

    /** The stored routes of [app], empty when there are none (or the stored text is unreadable). */
    fun routes(app: String): List<FastRoute> = try {
        Json.decodeFromString<List<FastRoute>>(prefs.getString(key(app), null) ?: "[]")
    } catch (e: Exception) {
        emptyList()
    }

    /** The route to offer for [task] in [app], or null. */
    fun best(app: String, task: String): FastRoute? = FastPath.best(routes(app), task)

    /**
     * Adds the route of a task that just finished in [app] and returns it, or null when the steps are not a
     * mechanical route worth keeping (see [FastPath.route]).
     */
    fun remember(app: String, steps: List<String>): FastRoute? {
        val route = FastPath.route(app, steps, System.currentTimeMillis()) ?: return null
        val kept = FastPath.keep(routes(app), route)
        prefs.edit().putString(key(app), Json.encodeToString(kept)).apply()
        return kept.firstOrNull { it.steps == route.steps } ?: route
    }

    /** Forgets every stored route. */
    fun clear() {
        prefs.edit().clear().apply()
    }

    /** The task was answered from a fast path once more; the route's count says how well it works. */
    fun used(app: String, route: FastRoute) {
        val kept = FastPath.keep(routes(app), route.copy(uses = route.uses))
        prefs.edit().putString(key(app), Json.encodeToString(kept)).apply()
    }

    private fun key(app: String) = "routes:" + app
}
