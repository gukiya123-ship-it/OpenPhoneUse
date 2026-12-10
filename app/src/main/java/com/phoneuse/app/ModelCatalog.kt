package com.phoneuse.app

/**
 * What a model picker shows. A provider's own list, and the app's presets beside it, carry every generation it still
 * serves (gpt-5.6 next to gpt-6.1, claude-fable-5-1 next to 5-2); picking from that wall of ids is guesswork. This
 * keeps the newest generation of each family and leaves the rest to the search box.
 *
 * A family is everything before a model's first version number ("gpt", "claude-opus", "gemini-flash", "muse-ember"),
 * so one family's newest version never hides another family: Claude Opus and Claude Sonnet both stay. Variants of
 * the same version differ by a word after the number ("gpt-6.1-terra" and "gpt-6.1-sol") and all stay. An id with
 * no version at all is an alias a provider points at its newest ("muse-ember", "gemini-flash-latest") and stays too.
 */
object ModelCatalog {
    /** A model id split into what [latest] compares: [family] before the first number and [version] after it. */
    data class Key(val family: String, val version: List<Int>)

    /** [id] as a family and the version that follows it; a trailing date ("-2026-01-15") is not a version. */
    fun key(id: String): Key {
        val text = id.trim().lowercase()
        val start = text.indexOfFirst { it.isDigit() }
        if (start < 0) return Key(text, emptyList())
        val family = text.substring(0, start).trimEnd('-', '_', '.', '/')
        val version = ArrayList<Int>()
        var i = start
        while (i < text.length) {
            val digitStart = i
            while (i < text.length && text[i].isDigit()) i++
            val digits = text.substring(digitStart, i)
            // A four-digit run is a date (a snapshot id), not a version step.
            if (digits.length > 3) break
            version += digits.toInt()
            if (i < text.length && (text[i] == '.' || text[i] == '-')) {
                val next = i + 1
                var j = next
                while (j < text.length && text[j].isDigit()) j++
                val run = text.substring(next, j)
                if (run.isEmpty() || run.length > 2) break
                i = next
                continue
            }
            break
        }
        return Key(family, version)
    }

    /**
     * [ids] without the older generations of each family, in the order they came. [keep] (the model chosen now) is
     * always in the result, even when it belongs to an older generation: a picker must be able to show its own value.
     */
    fun latest(ids: List<String>, keep: String = ""): List<String> {
        val items = ids.filter { it.isNotBlank() }.distinct()
        val keys = items.associateWith(::key)
        val newest = keys.values
            .filter { it.version.isNotEmpty() }
            .groupBy { it.family }
            .mapValues { (_, group) -> group.maxWithOrNull(Comparator { a, b -> compareVersion(a, b) })?.version.orEmpty() }
        val kept = items.filter { id ->
            val k = keys.getValue(id)
            k.version.isEmpty() || k.version == newest[k.family] || id == keep
        }
        val current = keep.trim()
        if (current.isEmpty() || kept.any { it == current }) return kept
        return kept + current
    }

    private fun compareVersion(a: Key, b: Key): Int {
        for (i in 0 until maxOf(a.version.size, b.version.size)) {
            val x = a.version.getOrElse(i) { 0 }
            val y = b.version.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }
}
