package com.phoneuse.agent

/**
 * Which tool calls of one turn may run beside the phone action instead of after it.
 *
 * The loop already lets a plan update and data lookups ride along in a turn, but it ran them one after another: a
 * search, a mailbox read and a screen tap each paid the full round trip, and a task that looked something up before
 * tapping spent the lookup twice. A call named here touches neither the phone's screen nor its input, so it can start
 * the moment the turn is read and be waited for when its own result is needed. The action still runs alone and still
 * sees the screen it chose on; only waiting is shared.
 *
 * Kept as a rule without Android types so it can be checked without a phone.
 */
object ParallelCalls {
    /** Tools that only read (a page, a mailbox, the PC, memory) and never touch this phone's screen. */
    val EXACT: Set<String> = setOf(
        "web_search", "web_read",
        "pc_aside", "pc_aside_status",
        // Reads of the PC (v0.0.67): the same machine's screen, its windows and its file names. Every write to the PC
        // (pc_click, pc_type, a clipboard write) is deliberately left out: it is an action, and it keeps its place
        // after the screen it chose on.
        "pc_screen", "pc_windows", "pc_files_search",
        "recall", "search_conversations",
        "calendar_list", "find_contact", "get_location", "geocode",
        "notifications_recent", "recent_calls", "sms_search", "device_status", "photos_find",
    )

    /** Connector tools are named after the service (`mcp__notion__search`, `gmail_send`, `drive_files`): all remote. */
    val PREFIXES: List<String> = listOf("mcp__", "gmail_", "drive_", "naver_", "google_")

    /**
     * Whether [name] can run beside the turn's action. A tool that sends or pays through a connector is still only a
     * request to a server, never a tap, so it is safe here too; what must never run beside an action is anything that
     * uses the screen or the device's input, and none of these do.
     */
    fun safe(name: String): Boolean =
        name in EXACT || PREFIXES.any { name.startsWith(it) }
}
