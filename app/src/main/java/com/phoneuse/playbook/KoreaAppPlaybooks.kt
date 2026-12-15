package com.phoneuse.playbook

import java.io.File

/**
 * Puts the built-in guides of [KoreaApps] into the phone's playbook store on first launch, so the very first task
 * in 카카오톡, 쿠팡 or 네이버 지도 starts from a guide instead of from exploring the app.
 *
 * What it never does:
 * - it never replaces a guide the user owns. A guide they recorded themselves (a demonstrated routine) or the model
 *   wrote with save_playbook is theirs, and a built-in guide must not overwrite it. A guide that came with an older seed
 *   (tested_version "builtin") is refreshed, because a new build carries newer text for it;
 * - it never runs twice for the same seed version: a marker file next to the guides keeps the first-launch cost to
 *   one small write of [KoreaApps.COUNT] files per install;
 * - a guide that does not pass the store's own checks ([PlaybookStore.parse]) is skipped, not forced in.
 *
 * The marker is not a playbook (no `.md` extension), so [PlaybookStore.all] never lists it.
 */
object KoreaAppPlaybooks {
    /** Bumped when a built-in guide changes in a way worth re-seeding for existing installs. */
    const val SEED_VERSION = 3

    /** The marker file's name, under `playbooks/`. */
    const val MARKER = ".korea-apps-seed"

    /**
     * Seeds [store] (whose files live under [root]) with a guide for every registry app that has none. Returns how
     * many files it wrote. With [force], the version marker is ignored (a test, or a repair).
     */
    fun seed(store: PlaybookStore, root: File, force: Boolean = false): Int {
        val dir = File(root, "playbooks")
        val marker = File(dir, MARKER)
        val seeded = if (marker.isFile) marker.readText().trim().toIntOrNull() ?: 0 else 0
        if (!force && seeded >= SEED_VERSION) return 0
        if (!dir.isDirectory && !dir.mkdirs()) return 0
        var written = 0
        for (app in KoreaApps.apps) {
            val file = File(dir, "${app.packageName}.md")
            // A guide on disk is either the user's own (a recording or one the model wrote) and is left alone, or a
            // seed of an older build, which this build's text replaces (v0.0.64: the same file, newer steps). The file
            // is read rather than the store's cache, so a guide removed from disk is put back.
            if (file.isFile) {
                val existing = PlaybookStore.parse(file.name, file.readText()).getOrNull()
                if (existing == null || existing.testedVersion != KoreaApp.BUILTIN_VERSION) continue
            }
            val guide = app.playbook()
            val text = PlaybookStore.render(guide)
            if (PlaybookStore.parse("${app.packageName}.md", text).isFailure) continue
            if (store.save(guide).isSuccess) written++
        }
        runCatching { marker.writeText(SEED_VERSION.toString()) }
        return written
    }

    /** Whether [root]'s store already carries the current seed, so nothing is read or written. */
    fun seeded(root: File): Boolean {
        val marker = File(File(root, "playbooks"), MARKER)
        val version = if (marker.isFile) marker.readText().trim().toIntOrNull() ?: 0 else 0
        return version >= SEED_VERSION
    }

    /** The guide note for [packageName] without a store (a run that has no files directory): the registry's own. */
    fun note(packageName: String?): String? = KoreaApps.note(packageName)
}
