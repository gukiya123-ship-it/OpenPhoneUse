package com.phoneuse.app

import android.content.Context
import android.content.SharedPreferences
import com.phoneuse.agent.NegativeMemory
import com.phoneuse.memory.MemorySecrets
import kotlinx.serialization.json.Json

/**
 * Where the "what not to try again in this app" hints are kept (see [NegativeMemory]): one short line per wasted
 * step, per app, in the app's own preferences on the phone. Nothing here leaves the device, the same hint is stored
 * once, and a line that looks like a secret is never kept.
 */
class AvoidNoteStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("phoneuse_avoid", Context.MODE_PRIVATE)

    /** The hints kept for [pkg], newest first; empty when there are none (or the stored text is unreadable). */
    fun lines(pkg: String): List<String> = try {
        Json.decodeFromString<List<String>>(prefs.getString(key(pkg), null) ?: "[]")
    } catch (e: Exception) {
        emptyList()
    }

    /** Keeps [lesson]'s line for its app; the same line again moves it to the front instead of piling up. */
    fun add(lesson: NegativeMemory.Lesson) {
        if (lesson.packageName.isBlank() || lesson.line.isBlank()) return
        if (MemorySecrets.refusal(lesson.line) != null) return
        val kept = merge(lines(lesson.packageName), lesson.line)
        prefs.edit().putString(key(lesson.packageName), Json.encodeToString(kept)).apply()
    }

    /** The note a run gets when it reaches [pkg]; null when nothing was kept for it. */
    fun note(pkg: String): String? = NegativeMemory.note(lines(pkg))

    /** Forgets every hint. */
    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun key(pkg: String) = "avoid:" + pkg

    companion object {
        /** Hints kept per app: a few lines steer a run, a wall of them hides the screen's own instructions. */
        const val MAX_PER_APP = 6

        /** [lines] with [line] first: the same line moves up, the list stays at [MAX_PER_APP], case/spacing ignored. */
        fun merge(lines: List<String>, line: String, max: Int = MAX_PER_APP): List<String> {
            val text = line.trim()
            if (text.isEmpty()) return lines.take(max)
            val same = { a: String, b: String -> a.replace(Regex("\\s+"), " ").equals(b.replace(Regex("\\s+"), " "), ignoreCase = true) }
            return (listOf(text) + lines.filterNot { same(it, text) }).take(max)
        }
    }
}
