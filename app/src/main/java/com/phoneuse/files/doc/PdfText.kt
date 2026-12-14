package com.phoneuse.files.doc

import java.util.zip.Inflater

/**
 * A small PDF text reader: it inflates the page content streams and keeps what the text operators show. A PDF made
 * from text (Word, 한글, Google Docs, a browser's print) reads well; a scan has no text at all and a subset font
 * without a Unicode map gives bytes that are not letters, so this returns null there and the caller says the page is
 * a picture instead of inventing words.
 */
object PdfText {
    private const val MAX_STREAM_BYTES = 4 * 1024 * 1024

    /** The text of [bytes], at most [maxChars] characters; null when there is no readable text. */
    fun extract(bytes: ByteArray, maxChars: Int = 20_000): String? {
        val latin = String(bytes, Charsets.ISO_8859_1)
        val out = StringBuilder()
        var at = 0
        while (at < latin.length && out.length < maxChars) {
            val start = latin.indexOf("stream", at)
            if (start < 0) break
            // "endstream" also contains "stream": skip it.
            if (start >= 3 && latin.regionMatches(start - 3, "end", 0, 3)) {
                at = start + 6
                continue
            }
            var body = start + 6
            if (body < latin.length && latin[body] == '\r') body++
            if (body < latin.length && latin[body] == '\n') body++
            val end = latin.indexOf("endstream", body)
            if (end < 0) break
            at = end + 9
            if (end - body > MAX_STREAM_BYTES) continue
            val raw = latin.substring(body, end).toByteArray(Charsets.ISO_8859_1)
            val content = inflate(raw) ?: raw
            if (!looksLikeContent(content)) continue
            out.append(textOf(content))
            if (out.length >= maxChars) break
        }
        val text = tidy(out.toString())
        if (text.isEmpty()) return null
        if (!readsAsText(text)) return null
        return text.take(maxChars)
    }

    private fun inflate(raw: ByteArray): ByteArray? = try {
        val inflater = Inflater()
        inflater.setInput(raw)
        val out = java.io.ByteArrayOutputStream(raw.size.coerceAtLeast(64) * 4)
        val buffer = ByteArray(16 * 1024)
        var guard = 0
        while (!inflater.finished() && guard < 4096) {
            val n = inflater.inflate(buffer)
            if (n == 0) {
                if (inflater.needsInput() || inflater.needsDictionary()) break
            } else {
                out.write(buffer, 0, n)
            }
            guard++
        }
        inflater.end()
        out.toByteArray().takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        null
    }

    private fun looksLikeContent(content: ByteArray): Boolean {
        if (content.size < 8) return false
        val text = String(content, Charsets.ISO_8859_1)
        return text.contains("BT") && (text.contains("Tj") || text.contains("TJ"))
    }

    /** The strings the text operators show, a newline where a new line starts. */
    private fun textOf(content: ByteArray): String {
        val text = String(content, Charsets.ISO_8859_1)
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '(' -> {
                    val result = literal(text, i + 1)
                    out.append(result.first)
                    i = result.second
                }
                c == '<' && !text.startsWith("<<", i) -> {
                    val close = text.indexOf('>', i + 1)
                    if (close < 0) {
                        i++
                    } else {
                        out.append(hexText(text.substring(i + 1, close)))
                        i = close + 1
                    }
                }
                text.startsWith("T*", i) || text.startsWith("ET", i) || text.startsWith("TD", i) || text.startsWith("Td", i) -> {
                    out.append('\n')
                    i += 2
                }
                else -> i++
            }
        }
        return out.toString()
    }

    /** A PDF literal string from [start] (just after its "("): its text and the index after ") ". */
    private fun literal(text: String, start: Int): Pair<String, Int> {
        val bytes = java.io.ByteArrayOutputStream()
        var i = start
        var depth = 1
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\\' -> {
                    val next = text.getOrNull(i + 1)
                    when (next) {
                        'n' -> { bytes.write('\n'.code); i += 2 }
                        'r' -> { bytes.write('\r'.code); i += 2 }
                        't' -> { bytes.write('\t'.code); i += 2 }
                        'b' -> { bytes.write(8); i += 2 }
                        'f' -> { bytes.write(12); i += 2 }
                        '(', ')', '\\' -> { bytes.write(next.code); i += 2 }
                        null -> i = text.length
                        else -> {
                            // \ddd is a byte in octal.
                            var digits = 0
                            var value = 0
                            var j = i + 1
                            while (j < text.length && digits < 3 && text[j] in '0'..'7') {
                                value = value * 8 + (text[j] - '0')
                                j++
                                digits++
                            }
                            if (digits == 0) {
                                i += 2
                            } else {
                                bytes.write(value and 0xFF)
                                i = j
                            }
                        }
                    }
                }
                c == '(' -> { depth++; bytes.write(c.code); i++ }
                c == ')' -> {
                    depth--
                    i++
                    if (depth == 0) break
                    bytes.write(c.code)
                }
                else -> { bytes.write(c.code and 0xFF); i++ }
            }
        }
        return decodeBytes(bytes.toByteArray()) to i
    }

    /**
     * A hex string: the bytes decoded as the text they hold — UTF-8 when they are, else UTF-16BE (how a Korean PDF
     * with a two-byte font writes it), else one byte a character.
     */
    private fun hexText(hex: String): String {
        val digits = hex.filter { it.isLetterOrDigit() }
        if (digits.length < 2) return ""
        val bytes = ByteArray(digits.length / 2)
        for (at in bytes.indices) {
            val value = digits.substring(at * 2, at * 2 + 2).toIntOrNull(16) ?: return ""
            bytes[at] = (value and 0xFF).toByte()
        }
        return decodeBytes(bytes)
    }

    /** [bytes] as text: strict UTF-8 first, then a two-byte encoding, then one byte a character. */
    private fun decodeBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        utf8(bytes)?.let { return it }
        if (bytes.size >= 2 && bytes.size % 2 == 0) {
            val wide = String(bytes, Charsets.UTF_16BE)
            val letters = wide.count { it.isLetterOrDigit() || it == ' ' }
            if ('\uFFFD' !in wide && letters * 2 >= wide.length) return wide
        }
        return String(bytes, Charsets.ISO_8859_1)
    }

    private fun utf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes))
            .toString()
    } catch (e: Exception) {
        null
    }

    /** Lines trimmed, runs of blank lines collapsed to one. */
    private fun tidy(raw: String): String {
        val lines = raw.replace("\r", "\n").split('\n').map { line -> line.replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), "").trim() }
        val out = ArrayList<String>()
        for (line in lines) {
            if (line.isEmpty() && (out.isEmpty() || out.last().isEmpty())) continue
            out += line
        }
        return out.joinToString("\n").trim()
    }

    /** Whether what came out is letters, not a font's internal codes (a CID stream reads as replacement boxes). */
    private fun readsAsText(text: String): Boolean {
        val letters = text.count { it.isLetterOrDigit() || it == ' ' || it in ".,;:!?()[]\"'%-/·–—‘’“”…" || it == '\n' }
        if (letters < 4) return false
        return letters.toDouble() / text.length >= 0.85
    }
}
