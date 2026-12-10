package com.phoneuse.agent

import java.util.regex.Pattern

/**
 * Finds one-time verification codes in notification text, on the phone, with no model call.
 *
 * A code is 4 to 8 digits (one inner dash, one inner space between two groups of 3 or 4 digits such as "123 456",
 * or single spaces between single digits) and counts only when the text also holds a trigger word such as "인증번호".
 * Longer digit runs and spaced groups of phone numbers ("98765 43210"), amounts and dd-mm-yyyy dates are not codes.
 *
 * One notification has several fields (title, app name, text). [findIn] treats them as one text for the trigger: a
 * trigger word in any field makes codes in every field count, so "로그인 인증" as a title finds the code in
 * "인증번호 482913을 5분 안에 입력하세요".
 */
object CodeFinder {
    const val MASK = "••••••"

    private val triggers = wordStartPattern(
        listOf(
            "otp", "code", "verification", "verify", "passcode", "one time password", "do not share", "don't share",
            "인증번호", "인증 번호", "인증코드", "인증 코드", "확인번호", "확인 번호", "일회용", "보안코드", "보안 코드",
            "認証番号", "認証コード", "验证码", "驗證碼",
        ),
    )

    private val shape: Pattern = Pattern.compile(
        """(?<!\p{N})(?:\p{Nd}{3,4} \p{Nd}{3,4}|\p{Nd}(?: \p{Nd}){3,7}|\p{Nd}{2,4}-\p{Nd}{2,4}|\p{Nd}{2}-\p{Nd}{2}-\p{Nd}{2}|\p{Nd}{4,8})(?!\p{N})""",
    )
    private val currencyBefore: Pattern = Pattern.compile("""(?<![\p{L}\p{N}])(?:rs\.?|inr|₩|원|\$)\s*$""", Pattern.CASE_INSENSITIVE)

    /** The first code in [text], or null when the text holds no trigger word or no code shape. */
    fun find(text: String): String? = findIn(listOf(text))

    /** [text] with its codes masked; unchanged when it holds no trigger word. */
    fun mask(text: String): String = maskAll(listOf(text)).single()

    /**
     * The first code in [fields] when any field holds a trigger word. Fields that hold a trigger themselves are
     * searched first, then the rest.
     */
    fun findIn(fields: List<String>): String? {
        val forms = fields.map(::matchForm)
        if (forms.none { triggered(it) }) return null
        val (triggeredFields, others) = forms.partition { triggered(it) }
        for (form in triggeredFields + others) {
            val r = codeRanges(form).firstOrNull() ?: continue
            return form.substring(r.first, r.last + 1).filter { it in '0'..'9' }
        }
        return null
    }

    /** Every field in [matchForm], with codes masked in all of them when any field holds a trigger word. */
    fun maskAll(fields: List<String>): List<String> {
        val forms = fields.map(::matchForm)
        if (forms.none { triggered(it) }) return forms
        return forms.map(::maskShapes)
    }

    /** Whether [form] holds a trigger word anywhere. */
    private fun triggered(form: String): Boolean = triggers.matcher(form).find()

    /** Lowercase, with every run of whitespace one space, so the trigger and shape patterns see one form. */
    private fun matchForm(text: String): String =
        text.lowercase().replace(WHITESPACE, " ").trim()

    private fun maskShapes(form: String): String {
        val sb = StringBuilder()
        var last = 0
        for (r in codeRanges(form)) {
            sb.append(form, last, r.first).append(MASK)
            last = r.last + 1
        }
        return sb.append(form, last, form.length).toString()
    }

    private fun codeRanges(form: String): List<IntRange> {
        val out = mutableListOf<IntRange>()
        val m = shape.matcher(form)
        while (m.find()) {
            val digits = m.group().count { it in '0'..'9' }
            if (digits !in 4..8) continue
            if (joinedToDigits(form, m.start(), m.end())) continue
            if (spacedNextToGroup(form, m.start(), m.end())) continue
            if (currencyBefore.matcher(form.substring(0, m.start())).find()) continue
            out += m.start() until m.end()
        }
        return out
    }

    /** True for date shapes: a dash or slash plus a digit on either side of the run. */
    private fun joinedToDigits(s: String, start: Int, end: Int): Boolean {
        val before = start >= 2 && s[start - 1] in "-/" && s[start - 2].isDigit()
        val after = end + 1 < s.length && s[end] in "-/" && s[end + 1].isDigit()
        return before || after
    }

    /**
     * True when one space joins the run to another group of 3 or more digits, as in "98765 43210" or
     * "+82 10 1234 5678": that is a phone number. A short number after a code ("인증번호 4829 5분") does not count.
     */
    private fun spacedNextToGroup(s: String, start: Int, end: Int): Boolean {
        var before = 0
        if (start >= 2 && s[start - 1] == ' ') {
            var i = start - 2
            while (i >= 0 && s[i].isDigit()) { before++; i-- }
        }
        var after = 0
        if (end + 1 < s.length && s[end] == ' ') {
            var i = end + 1
            while (i < s.length && s[i].isDigit()) { after++; i++ }
        }
        return before >= 3 || after >= 3
    }

    private val WHITESPACE = Regex("\\s+")

    /** Any of [words] as a whole word (English) or anywhere in a script without spaces (Korean, Japanese, Chinese). */
    private fun wordStartPattern(words: List<String>): Pattern {
        val latin = words.filter { it.all { c -> c.code < 0x80 } }
        val other = words.filterNot { it.all { c -> c.code < 0x80 } }
        val parts = ArrayList<String>()
        if (latin.isNotEmpty()) {
            parts += latin.joinToString("|") { Regex.escape(it) }
        }
        other.forEach { parts += Regex.escape(it) }
        return Pattern.compile(
            if (latin.isEmpty()) parts.joinToString("|") else "(?<![a-z0-9])(?:" + parts.joinToString("|") + ")",
        )
    }
}
