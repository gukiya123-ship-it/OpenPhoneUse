package com.phoneuse.virtual

/**
 * What a pairing window shows: the six-digit code and the port from its "IP:port" line. Either is null when the
 * window does not show it or shows two different ones (see [PairingScreenText.read]).
 */
data class PairingScreenReading(val code: String?, val port: Int?) {
    /** Both parts read: enough to pair without asking the user anything. */
    val complete: Boolean get() = code != null && port != null
}

/**
 * Reads the pairing code and the port off the words of Android's "Pair device with pairing code" window, so the app
 * can pair on its own the moment that window opens.
 *
 * Only the shape of the text is used — no control ids, no fixed layout, no language — so a Pixel and a Samsung build
 * read the same way. A window that shows two different codes (or two different ports) yields neither: a wrong guess
 * would spend a real code, and the user is better served by filling it in.
 */
object PairingScreenText {
    private val CODE = Regex("""\d{6}""")

    /** Six digits on their own inside a line that names the code: "Wi-Fi 페어링 코드 123456", "Pairing code: 123456". */
    private val CODE_IN_LINE = Regex("""(?<!\d)(\d{6})(?!\d)""")

    /** The words a line carries next to the code on the pairing window, in either language. */
    private val CODE_WORDS = listOf("페어링", "pairing", "코드", "code")

    /** 192.168.0.5:37123 */
    private val IPV4_PORT = Regex("""(?<![\w.:])(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}):(\d{1,5})(?![\w.:])""")

    /** [fe80::1%wlan0]:37123 */
    private val IPV6_PORT = Regex("""\[[0-9A-Fa-f]*:[0-9A-Fa-f:.]*(?:%[\w.]+)?]:(\d{1,5})(?![\w.:])""")

    /** A port alone in its node, as some builds print it: ":37123". */
    private val BARE_PORT = Regex("""(?<![\d:]):(\d{4,5})(?!\d)""")

    /** "포트: 37123" / "Port: 37123". */
    private val NAMED_PORT = Regex("""(?i)(?:port|포트)\s*[:：]\s*(\d{4,5})""")

    /** Words that only the wireless debugging screens carry. */
    private val WIRELESS_WORDS = listOf("무선 디버깅", "wireless debugging", "페어링", "pairing")

    fun read(texts: List<String>): PairingScreenReading {
        val codes = texts.flatMap(::codes).toSet()
        val ports = texts.flatMap(::ports).toSet()
        return PairingScreenReading(codes.singleOrNull(), ports.singleOrNull())
    }

    /**
     * The code(s) one node carries. A node that is only the six digits is the plain case; Samsung One UI and several
     * other builds put the label on the same node ("Wi-Fi 페어링 코드 123456"), which used to read as no code at all.
     * The number is taken only from a node that names the code, so an address, a port or an unrelated number never
     * turns into a code.
     */
    private fun codes(text: String): List<String> {
        val compact = text.filterNot(Char::isWhitespace)
        if (CODE.matches(compact)) return listOf(compact)
        val lower = text.lowercase()
        if (CODE_WORDS.none { lower.contains(it) }) return emptyList()
        // Look for the digits with the spaces a build may put between them removed: "페어링 코드 482 913" is one code.
        return CODE_IN_LINE.findAll(compact.replace(Regex("[^0-9]"), " ")).map { it.groupValues[1] }.toList()
    }

    /**
     * Whether these texts come from a wireless debugging pairing screen. The plain wireless debugging page shows the
     * connect address but no code, so it does not count: pairing is only tried where a code is on screen.
     */
    fun pairingWindow(texts: List<String>): Boolean {
        val read = read(texts)
        if (read.code == null) return false
        if (read.complete) return true
        return texts.any { t -> val s = t.lowercase(); WIRELESS_WORDS.any { s.contains(it) } }
    }

    private fun ports(text: String): List<Int> {
        val v4 = IPV4_PORT.findAll(text)
            .filter { m -> (1..4).all { m.groupValues[it].toInt() <= 255 } }
            .map { it.groupValues[5] }
        val v6 = IPV6_PORT.findAll(text).map { it.groupValues[1] }
        val bare = BARE_PORT.findAll(text).map { it.groupValues[1] }
        val named = NAMED_PORT.findAll(text).map { it.groupValues[1] }
        return (v4 + v6 + bare + named).mapNotNull { p -> p.toIntOrNull()?.takeIf { it in 1..65535 } }.toList()
    }
}
