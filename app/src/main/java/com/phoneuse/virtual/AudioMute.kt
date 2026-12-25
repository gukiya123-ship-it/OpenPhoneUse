package com.phoneuse.virtual

import java.io.File

/**
 * v0.0.90 (Mika's `AppAudioKey`): the key under which one app copy's PLAY_AUDIO mode is kept. The copy in the
 * phone's main user is the bare package name; a copy in another user (dual apps, work profile) is `package@user`.
 */
object AppAudioKey {
    private val KEY = Regex("""([A-Za-z0-9_.]+)(?:@([0-9]+))?""")

    fun of(packageName: String, user: Int? = null): String = if (user == null) packageName else "$packageName@$user"

    /** Back to (package, user); the main user is null. Null for a malformed key. */
    fun parse(key: String): Pair<String, Int?>? =
        KEY.matchEntire(key)?.destructured?.let { (pkg, user) -> pkg to user.takeIf { it.isNotEmpty() }?.toIntOrNull() }
}

/**
 * v0.0.90 (Mika's `AudioMuteLedger`): the app put on mute while it runs on the virtual display → its PLAY_AUDIO
 * mode before, also written to a file, so that if the app process is killed while muted the next shell service
 * start puts the sound back. Written when muted, removed after the restore succeeded; when the file cannot be
 * written the record simply lives in memory. Only the packages in the ledger are ever restored.
 */
class AudioMuteLedger(private val file: File? = null) {
    private val modes = LinkedHashMap<String, String>()

    init {
        val text = runCatching { file?.takeIf { it.isFile }?.readText() }.getOrNull().orEmpty()
        modes.putAll(parse(text))
    }

    fun contains(key: String): Boolean = key in modes
    operator fun get(key: String): String? = modes[key]
    fun packages(): List<String> = modes.keys.toList()
    fun isEmpty(): Boolean = modes.isEmpty()

    fun put(key: String, mode: String) {
        modes[key] = mode
        save()
    }

    fun remove(key: String) {
        if (modes.remove(key) != null) save()
    }

    /** Restores every recorded key to [restoreMode]; a key is removed only when [write] said it worked. */
    fun restoreAll(write: (key: String, mode: String) -> Boolean): Boolean {
        packages().forEach { key -> if (write(key, restoreMode(modes.getValue(key)))) remove(key) }
        return modes.isEmpty()
    }

    private fun save() {
        val f = file ?: return
        runCatching {
            if (modes.isEmpty()) {
                f.delete()
            } else {
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(format(modes))
                if (!tmp.renameTo(f)) {
                    f.writeText(format(modes))
                    tmp.delete()
                }
            }
        }
    }

    companion object {
        private val LINE = Regex("""([A-Za-z0-9_.]+(?:@[0-9]+)?) ([a-z_]+)""")

        /**
         * The PLAY_AUDIO mode written when muting: `deny`, not `ignore` — `ignore` only turns the sound down while
         * the app still counts as playing and holds audio focus (stealing the foreground app's sound); `deny` stops
         * its audio from starting at all.
         */
        const val MUTED_MODE = "deny"

        /**
         * The mode written back on restore: what was set before is written as it was; unset (parsed as default)
         * becomes `allow` — Android plays sound only with PLAY_AUDIO allow, and an explicit `default` would leave
         * the app silent forever, while a never-set op already means allow.
         */
        fun restoreMode(prior: String?): String = if (prior.isNullOrEmpty() || prior == "default") "allow" else prior

        /** `appops get <pkg> PLAY_AUDIO` output: "PLAY_AUDIO: ignore; time=..." → "ignore"; "No operations." → null. */
        fun parseSetMode(output: String): String? = Regex("""PLAY_AUDIO:\s*([a-z_]+)""").find(output)?.groupValues?.get(1)

        /** Read-back distinguishing unset (default allow) from an explicit default. */
        fun readMode(output: String): String? = parseSetMode(output)
            ?: Regex("""(?m)^Default mode: ([a-z_]+)$""").find(output)?.groupValues?.get(1)
            ?: "allow".takeIf { output.trim() == "No operations." }

        fun format(modes: Map<String, String>): String = modes.entries.joinToString("") { "${it.key} ${it.value}\n" }

        fun parse(text: String): Map<String, String> =
            text.lineSequence().mapNotNull { LINE.matchEntire(it.trim())?.destructured }
                .associate { (pkg, mode) -> pkg to mode }
    }
}

/**
 * v0.0.90 (Mika's `AppMuter`, simplified): which app on the virtual display is muted during a task and which is not.
 *
 * An app Daisy opens on the background display is muted before it starts (so its first seconds are silent too), and
 * is remembered as muted until the task ends ([releaseAll]) — the shell service restores the sound then, and also
 * puts back anything the ledger still had after a crash. The caller does the actual shell call and reports back
 * with [noteMuted] / [noteRestored]; this class holds only the decisions, so it is unit-tested without a phone.
 * Never muted: Daisy itself and the shell package.
 */
class AppMuter(private val neverMute: (packageName: String) -> Boolean = { false }) {
    private val _muted = LinkedHashSet<String>()
    private val early = HashSet<String>()

    /** The apps muted now. */
    @Synchronized
    fun mutedKeys(): Set<String> = _muted.toSet()

    /** Should [packageName] be muted (not ours, not muted already)? */
    @Synchronized
    fun shouldMute(packageName: String): Boolean = packageName.isNotBlank() && packageName !in _muted && !neverMute(packageName)

    /** Muted before the launch; [early] marks one whose app has not shown up yet. */
    @Synchronized
    fun noteMuted(packageName: String, early: Boolean = false) {
        _muted += packageName
        if (early) this.early += packageName
    }

    /** The app is up: no longer an early mute. */
    @Synchronized
    fun opened(packageName: String) {
        early -= packageName
    }

    /** The launch was refused: this is the early mute that must be put back (null when there is none). */
    @Synchronized
    fun takeEarly(packageName: String): Boolean = early.remove(packageName)

    @Synchronized
    fun noteRestored(packageName: String) {
        _muted -= packageName
        early -= packageName
    }

    /** Everything muted is to be put back now (task end / background mode off): the set to restore. */
    @Synchronized
    fun takeAll(): Set<String> {
        val all = _muted.toSet()
        _muted.clear()
        early.clear()
        return all
    }

    internal fun reset() {
        _muted.clear()
        early.clear()
    }
}
