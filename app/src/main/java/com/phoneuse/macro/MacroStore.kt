package com.phoneuse.macro

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The success routes on the phone: one small text file per macro under `macros/` in the app's own files directory.
 *
 * A macro is read only by the phone's own replay ([MacroPlayer]); it is never sent to a model, so a saved route is
 * local and private. The store bumps [changes] on every write, which is what the one-tap buttons list.
 */
class MacroStore private constructor(private val dir: File?) {
    private val cache = ConcurrentHashMap<String, Macro>()
    private var loaded = false

    /** Bumped on every save, delete and run: a screen listing the macros reads it again. */
    val changes = MutableStateFlow(0)

    /** Every saved macro, most recently recorded first. */
    fun all(): List<Macro> = synchronized(this) {
        load()
        cache.values.sortedByDescending { it.createdAt }
    }

    /** The macro with [id], or null when it was deleted. */
    fun byId(id: String): Macro? = synchronized(this) {
        load()
        cache[id]
    }

    /** The newest macro that is for [packageName], or null. */
    fun newestFor(packageName: String): Macro? = all().firstOrNull { it.packageName == packageName }

    /** Stores [macro], replacing a macro of the same id. Returns the file, or a failure. */
    fun save(macro: Macro): Result<File> = runCatching {
        val folder = requireNotNull(dir) { "no macro directory" }
        if (!folder.isDirectory) folder.mkdirs()
        val file = File(folder, "${safe(macro.id)}.macro")
        file.writeText(MacroFormat.render(macro))
        synchronized(this) { cache[macro.id] = macro }
        changes.value += 1
        file
    }

    /** Removes the macro with [id]; true when a file was removed. */
    fun delete(id: String): Boolean {
        val removed = dir?.let { File(it, "${safe(id)}.macro").delete() } ?: false
        synchronized(this) {
            cache.remove(id)
            changes.value += 1
        }
        return removed
    }

    /** Records that [macro] just ran, so the chip can say how many times it has helped. */
    fun markRun(macro: Macro, at: Long): Macro {
        val updated = macro.copy(lastRunAt = at, runs = macro.runs + 1)
        save(updated)
        return updated
    }

    private fun load() {
        if (loaded) return
        loaded = true
        val files = dir?.listFiles { f -> f.isFile && f.name.endsWith(".macro") } ?: return
        for (f in files) {
            MacroFormat.parse(f.readText()).getOrNull()?.let { cache[it.id] = it }
        }
    }

    private fun safe(id: String): String = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(48)
        .ifEmpty { "macro" }

    companion object {
        const val MAX_MACROS = 30

        @Volatile
        private var installed: MacroStore? = null

        /** Installs the store under [root] (the app's files directory); called once at process start. */
        fun install(root: File): MacroStore {
            val dir = File(root, "macros")
            if (!dir.isDirectory) dir.mkdirs()
            return MacroStore(dir).also { installed = it }
        }

        /** The phone's own store, or one that keeps nothing (a test, or before the app is up). */
        fun current(): MacroStore = installed ?: MacroStore(null)
    }
}
