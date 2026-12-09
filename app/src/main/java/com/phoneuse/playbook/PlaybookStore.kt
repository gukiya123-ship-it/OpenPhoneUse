package com.phoneuse.playbook

import java.io.File

/**
 * The app guides on the phone: one markdown file per package under `playbooks/` in the app's own files directory.
 *
 * A guide becomes guidance the model reads, so a text that is oversized, malformed or trying to imitate the screen
 * wrapper is refused instead of stored ([parse]). Files are small and plain, so the user can read or delete them.
 */
class PlaybookStore private constructor(private val dir: File?) {
    private val cache = HashMap<String, Playbook?>()

    /** The guide for [packageName], or null when there is none. */
    fun forPackage(packageName: String): Playbook? = synchronized(cache) {
        if (cache.containsKey(packageName)) return cache[packageName]
        val file = dir?.let { File(it, "$packageName.md") }
        val loaded = if (file != null && file.isFile) {
            parse(file.name, file.readText()).getOrNull()
        } else {
            null
        }
        cache[packageName] = loaded
        loaded
    }

    /** Every stored guide, newest file first. */
    fun all(): List<Playbook> {
        val files = dir?.listFiles { f -> f.isFile && f.name.endsWith(".md") } ?: return emptyList()
        return files.sortedByDescending { it.lastModified() }.mapNotNull { f ->
            parse(f.name, f.readText()).getOrNull()
        }
    }

    /** Validates and stores [playbook], replacing the guide for its package. */
    fun save(playbook: Playbook): Result<File> = runCatching {
        val file = File(requireNotNull(dir) { "no playbook directory" }, "${playbook.packageName}.md")
        val text = render(playbook)
        parse(file.name, text).getOrThrow()
        file.writeText(text)
        synchronized(cache) { cache[playbook.packageName] = playbook }
        file
    }

    /** Removes the guide for [packageName]; true when a file was removed. */
    fun delete(packageName: String): Boolean {
        val removed = dir?.let { File(it, "$packageName.md").delete() } ?: false
        synchronized(cache) { cache.remove(packageName) }
        return removed
    }

    companion object {
        const val MAX_BYTES = 4096
        private val KEYS = listOf("app", "package", "tested_version")
        private val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

        /** The store under [root] (the app's files directory), created on first use. */
        fun of(root: File): PlaybookStore {
            val dir = File(root, "playbooks")
            if (!dir.isDirectory) dir.mkdirs()
            return PlaybookStore(dir)
        }

        /** A store that keeps nothing (a unit test, or a run with no files directory). */
        fun none(): PlaybookStore = PlaybookStore(null)

        /** [playbook] as the markdown file text. */
        fun render(playbook: Playbook): String = buildString {
            append("---\n")
            append("app: ").append(oneLine(playbook.app)).append('\n')
            append("package: ").append(playbook.packageName).append('\n')
            append("tested_version: ").append(oneLine(playbook.testedVersion)).append('\n')
            append("---\n\n")
            append(playbook.body.trim()).append('\n')
        }

        /** Reads one file; a failure says what is wrong with it. */
        fun parse(fileName: String, text: String): Result<Playbook> =
            try {
                Result.success(parseOrThrow(fileName, text))
            } catch (e: IllegalArgumentException) {
                Result.failure(IllegalArgumentException("$fileName: ${e.message}"))
            }

        private fun parseOrThrow(fileName: String, text: String): Playbook {
            val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
            val bytes = normalized.toByteArray(Charsets.UTF_8).size
            require(bytes <= MAX_BYTES) { "is $bytes bytes, the limit is $MAX_BYTES" }
            require(normalized.none { it.isISOControl() && it != '\n' && it != '\t' }) { "contains a control character" }

            val lines = normalized.split('\n')
            require(lines.first().trim() == "---") { "must start with a --- line" }
            val close = (1 until lines.size).firstOrNull { lines[it].trim() == "---" }
            requireNotNull(close) { "frontmatter is not closed by a --- line" }

            val fields = HashMap<String, String>()
            for (line in lines.subList(1, close)) {
                if (line.isBlank()) continue
                val colon = line.indexOf(':')
                require(colon > 0) { "frontmatter line \"${line.trim()}\" is not key: value" }
                val key = line.substring(0, colon).trim()
                require(key in KEYS) { "unknown frontmatter key \"$key\"" }
                require(key !in fields) { "duplicate key \"$key\"" }
                fields[key] = line.substring(colon + 1).trim()
            }
            for (key in KEYS) require(!fields[key].isNullOrEmpty()) { "missing $key" }

            val packageName = fields.getValue("package")
            require(PACKAGE_NAME.matches(packageName)) { "\"$packageName\" is not a valid package name" }
            require(fileName == "$packageName.md") { "file name must be $packageName.md" }
            val body = lines.drop(close + 1).joinToString("\n").trim()
            require(body.isNotEmpty()) { "has no body after the frontmatter" }
            return Playbook(fields.getValue("app"), packageName, fields.getValue("tested_version"), body)
        }

        private fun oneLine(value: String): String =
            value.replace('\n', ' ').replace('\r', ' ').trim().ifEmpty { "unknown" }
    }
}
