package com.phoneuse.files.doc

/**
 * Breaks text into lines that fit a width, for the PDF writer: Korean breaks between characters, Latin at the last
 * space so a word is not cut in half. [measure] is how wide a line is drawn (a font's own measurement), so the
 * breaking is the same code in a test and on the phone.
 */
object TextWrap {
    /** [text] in lines no wider than [width]; a "\n" in it starts a new line. */
    fun lines(text: String, width: Float, measure: (String) -> Float): List<String> {
        val out = ArrayList<String>()
        for (paragraph in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            if (paragraph.isEmpty()) {
                out += ""
                continue
            }
            var line = StringBuilder()
            for (ch in paragraph) {
                if (line.isNotEmpty() && measure(line.toString() + ch) > width) {
                    val space = line.lastIndexOf(" ")
                    if (ch != ' ' && space > 0) {
                        out += line.substring(0, space).trimEnd()
                        line = StringBuilder(line.substring(space + 1))
                    } else {
                        out += line.toString().trimEnd()
                        line = StringBuilder()
                    }
                    if (ch == ' ') continue
                }
                line.append(ch)
            }
            out += line.toString().trimEnd()
        }
        return out
    }

    /** How many lines [text] takes at [width]. */
    fun count(text: String, width: Float, measure: (String) -> Float): Int = lines(text, width, measure).size
}
