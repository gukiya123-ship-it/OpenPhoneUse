package com.phoneuse.virtual

/**
 * Reads the id of the overlay display out of `dumpsys display`.
 *
 * The dump is cut down to the lines that matter before it gets here (display headers and their id/name fields), so
 * the whole dump never has to be held in memory or cut to a line count: on One UI a phone reports enough displays
 * that the overlay can sit thousands of lines down.
 *
 * A block starts with `Display N:` (one per logical display) and its text holds the display's `mDisplayId=` and the
 * `DisplayInfo{...}` naming it. The display `settings put global overlay_display_devices 'WxH/dpi'` creates is named
 * `overlay:1080x2400/420`, so a block whose name has that shape wins over any other display that merely mentions an
 * overlay (a cast or a recording display). The newest such block is the one the system just made.
 */
internal object DisplayDump {

    /** The start of a logical display's block in the dump. */
    private val HEADER = Regex("""^\s*Display (\d+):\s*$""")

    /** The id field inside a block, which is the same number as the header on every build seen. */
    private val DISPLAY_ID = Regex("""mDisplayId=(\d+)""")

    /** The name of the display the overlay setting creates: `overlay:1080x2400/420`. */
    private val OVERLAY_NAME = Regex("""overlay:\d+x\d+""", RegexOption.IGNORE_CASE)

    /** Any talk of an overlay display, including older builds' `Overlay #1`. */
    private val OVERLAY = Regex("""overlay""", RegexOption.IGNORE_CASE)

    /** The overlay display's id, or null when the phone does not report one. */
    fun overlayDisplayId(dump: String): Int? {
        val overlay = ArrayList<Int>()
        val named = ArrayList<Int>()
        for ((headerId, body) in blocks(dump)) {
            if (!OVERLAY.containsMatchIn(body)) continue
            val id = DISPLAY_ID.find(body)?.groupValues?.get(1)?.toIntOrNull() ?: headerId
            overlay += id
            if (OVERLAY_NAME.containsMatchIn(body)) named += id
        }
        // The display the overlay setting made, else any display that calls itself an overlay; the newest of them.
        return named.lastOrNull() ?: overlay.lastOrNull()
    }

    /** The `Display N:` blocks of [dump] as their header id and the text under them. */
    private fun blocks(dump: String): List<Pair<Int, String>> {
        val found = ArrayList<Pair<Int, String>>()
        var id: Int? = null
        val body = StringBuilder()
        fun close() {
            val open = id ?: return
            found += open to body.toString()
            body.setLength(0)
        }
        for (line in dump.lineSequence()) {
            val header = HEADER.find(line)
            if (header != null) {
                close()
                id = header.groupValues[1].toIntOrNull()
                body.setLength(0)
                continue
            }
            if (id != null) body.append(line).append('\n')
        }
        close()
        return found
    }
}
