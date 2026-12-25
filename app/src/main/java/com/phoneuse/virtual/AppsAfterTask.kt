package com.phoneuse.virtual

/**
 * v0.0.90 (Mika's `AppsAfterTask`): what happens to the apps left on the virtual display when a task ends.
 *
 * Pure rules, no Android calls, unit-tested directly. Default: keep — move the task behind the main screen so the
 * user finds it in Recents at the page the task worked on, and the next task opening the same app resumes it there
 * instead of starting over. An app that is playing audio right now is closed instead (so restoring sound at the end
 * of the task does not suddenly make it blare). Marks from the model (`keep` / `close`) win over the defaults. Pages
 * that are not ordinary apps (launcher, recents) close with the display.
 */
object AppsAfterTask {
    /** Why a task on the display is kept or closed; [wire] goes into the result and the log. */
    enum class Why(val wire: String) {
        /** The model marked it. */
        Marked("marked"),

        /** It is playing audio right now. */
        Playing("playing"),

        /** Playback could not be read while the app was muted: treat it as playing. */
        PlaybackUnknown("playback_unknown"),

        /** Default: keep. */
        Default("default"),

        /** Daisy's own page. */
        Own("mika"),

        /** Not an ordinary app page. */
        NotApp("not_app"),

        /** This system cannot move tasks; close with the display as before. */
        MoveUnsupported("move_not_supported"),

        /** Still visible on the main screen after the settle wait: send it back so it dies with the display. */
        StillInFront("still_in_front"),
    }

    /** One task on the display: [keys] are its packages as keys (see [keyOf]), [playing] is null when unreadable. */
    data class Task(val id: Int, val keys: List<String>, val standard: Boolean, val own: Boolean, val playing: Boolean?, val muted: Boolean = false)

    data class Fate(val task: Task, val keep: Boolean, val why: Why) {
        val key: String get() = task.keys.firstOrNull().orEmpty()
    }

    /** The key of a package in [userId]: the main user is the bare package name, another user gets `package@user`. */
    fun keyOf(packageName: String, userId: Int, myUser: Int): String =
        if (userId != myUser && userId >= 0) "$packageName@$userId" else packageName

    /** The model's keys in the same form; malformed ones are dropped. */
    fun normalize(keys: Array<String>?, myUser: Int): Set<String> = keys.orEmpty().mapNotNull { k ->
        val trimmed = k.trim()
        if (trimmed.isEmpty()) return@mapNotNull null
        val at = trimmed.lastIndexOf('@')
        if (at > 0) {
            val pkg = trimmed.substring(0, at)
            val user = trimmed.substring(at + 1).toIntOrNull() ?: return@mapNotNull null
            keyOf(pkg, user, myUser)
        } else trimmed
    }.toSet()

    fun decide(tasks: List<Task>, keep: Set<String>, close: Set<String>): List<Fate> = tasks.map { t ->
        when {
            t.own -> Fate(t, false, Why.Own)
            !t.standard -> Fate(t, false, Why.NotApp)
            t.keys.any { it in close } -> Fate(t, false, Why.Marked)
            t.keys.any { it in keep } -> Fate(t, true, Why.Marked)
            t.playing == true -> Fate(t, false, Why.Playing)
            // Unreadable playback: an app that was not muted is kept (it would be making sound already); one that
            // was muted counts as playing so restoring the sound cannot suddenly make it blare.
            t.playing == null && t.muted -> Fate(t, false, Why.PlaybackUnknown)
            else -> Fate(t, true, Why.Default)
        }
    }

    /** After moving: one that was not marked keep and is playing now is closed instead (sound is restored at the end). */
    fun recheck(fate: Fate, playingNow: Boolean?): Fate =
        if (fate.keep && fate.why != Why.Marked && playingNow == true) fate.copy(keep = false, why = Why.Playing) else fate

    /**
     * The uids playing audio right now out of `dumpsys audio`: one `AudioPlaybackConfiguration piid:.. u/pid:<uid>/<pid>
     * state:started ..` line per player. Null when the audio section is not there (unreadable).
     */
    fun playingUids(dumpsys: String): Set<Int>? {
        if (!dumpsys.contains(PLAYBACK_SECTION)) return null
        return dumpsys.lineSequence().filter { "AudioPlaybackConfiguration" in it }
            .mapNotNull { PLAYER.find(it) }
            .filter { it.groupValues[2] == "started" }
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it >= 0 }
            .toSet()
    }

    /** One closed entry of the result: the key and why. */
    fun closedEntry(f: Fate): String = "${f.key}:${f.why.wire}"

    /**
     * One diagnostics line with counts only (no package names): e.g. "kept 1, closed 1 (playing 1)" or "none".
     */
    fun diagnosticsLine(kept: Int, closed: List<String>, note: String?): String {
        if (kept == 0 && closed.isEmpty()) return note?.let { "none ($it)" } ?: "none"
        val reasons = closed.map { it.substringAfterLast(':') }.groupingBy { it }.eachCount()
            .entries.sortedBy { it.key }.joinToString(", ") { "${it.key.replace('_', ' ')} ${it.value}" }
        val parts = listOfNotNull(
            "kept $kept".takeIf { kept > 0 },
            if (closed.isEmpty()) null else "closed ${closed.size}" + (if (reasons.isEmpty()) "" else " ($reasons)"),
        )
        return parts.joinToString(", ") + (note?.let { "; $it" } ?: "")
    }

    /** Notes written into the shell reply. */
    const val NOTE_MOVE_UNSUPPORTED = "move not supported"
    const val NOTE_PLAYBACK_UNKNOWN = "playback unknown"
    const val NOTE_STILL_IN_FRONT = "still visible on main, closed"
    const val NOTE_LEFT_HIDDEN = "left hidden on main"
    const val NOTE_SETTLE_UNKNOWN = "behind check unavailable"

    // AudioPlaybackConfiguration.PLAYER_STATE_STARTED
    const val PLAYER_STATE_STARTED = 2
    private const val PLAYBACK_SECTION = "PlaybackActivityMonitor"
    private val PLAYER = Regex("""u/pid:(-?\d+)/-?\d+\s+state:(\w+)""")
}

/**
 * A task kept behind the main screen after a task ended ([ShizukuShellService.kept]): its key and when it was kept
 * ([android.os.SystemClock.elapsedRealtime]).
 */
internal data class KeptTask(val key: String, val keptAt: Long) {
    /**
     * The user brought it to the front themselves after it was kept (the system's last active time is later than the
     * keep time): it is theirs now — the next task opening this app does not move it back or close it. Unreadable last
     * active time (null) still counts as kept by us.
     */
    fun userTookOver(lastActiveTime: Long?): Boolean = lastActiveTime != null && lastActiveTime > keptAt
}
