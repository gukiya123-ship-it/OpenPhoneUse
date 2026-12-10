package com.phoneuse.security

/**
 * Reads the lock screen's PIN keypad from accessibility labels. Pure, so which labels count as a digit (and which
 * are the "PIN", "delete" or "emergency" keys that must never be pressed) is tested without a device.
 */
object PinPad {
    /** Words that mark a key as something other than a digit, even when its label carries a number. */
    private val NOT_A_DIGIT = Regex(
        "(?i)pin|비밀|암호|자리|password|passcode|delete|backspace|지우기|취소|back|emergency|긴급|번호|length|입력",
    )

    /** The digit a key with these labels stands for, or null when it is not a digit key. */
    fun digit(vararg labels: String?): Int? {
        for (raw in labels) {
            val label = raw?.trim().orEmpty()
            if (label.isEmpty() || label.length > 3 || NOT_A_DIGIT.containsMatchIn(label)) continue
            if (!label.first().isDigit()) continue
            // Exactly one digit in the label: "1", "1번", "1 key" are the key; "10" or "1 2" are not.
            if (label.count(Char::isDigit) != 1) continue
            return label.first() - '0'
        }
        return null
    }

    /** The digits to press for [pin], in order. */
    fun plan(pin: String): List<Int> = pin.filter(Char::isDigit).map { it - '0' }
}
