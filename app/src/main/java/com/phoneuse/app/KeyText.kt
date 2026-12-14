package com.phoneuse.app

/**
 * A key or token exactly as it may go into a request (v0.0.56).
 *
 * Keys are pasted from a web page, a chat message or an email, so they arrive with a trailing line break, a stray
 * space, or two lines when the copy caught the next line too. In a header or a URL query a line break is not a
 * harmless character: the server rejects the whole request — Jetty answers `Unexpected char 0x0a at 60 in
 * Authorization value` — and the app looks broken while the key itself is fine.
 *
 * The owner's own storage may also hold a key saved before this cleaning existed, so the value is cleaned again on
 * the way out (SettingsStore) and once more at every place a header is built. Cleaning twice costs nothing; a key
 * with a line break must never reach the network.
 */
object KeyText {
    private val lineBreaks = Regex("[\\r\\n]+")

    /** Anything that already separates keys: a comma, a semicolon, a newline. */
    private val separators = Regex("[\\r\\n,;]+")

    private val whitespace = Regex("\\s+")

    /** [v] without line breaks or surrounding space: what a single header value may hold. */
    fun header(v: String?): String = v.orEmpty().replace(lineBreaks, "").trim()

    /** One key: no line breaks, no spaces anywhere (a key never contains one, a copy often brings one). */
    fun key(v: String?): String = header(v).replace(whitespace, "")

    /**
     * The single key to use out of a field that may hold several (the Gemini Live keys are one per line, for
     * rotation): the first one, cleaned. Empty when the field is empty.
     *
     * A field of several keys must never be handed to one header whole: the second key would ride along as a line
     * break and the server would refuse the request.
     */
    fun first(v: String?): String = key(v.orEmpty().split(separators).firstOrNull())
}
