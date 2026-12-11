package com.phoneuse.memory

import com.phoneuse.i18n.tr

/** A memory refused because it holds a secret; the message says why (the model relays it to the user). */
class SecretInMemoryException(message: String) : IllegalArgumentException(message)

/**
 * Secrets never go into memory: memories are stored as plain text in the chat database and are sent to the model
 * with every request they match, and the model must never type a password. Refused: a password, PIN, passcode or
 * one-time code given with its value, a card number (Luhn-valid 13-19 digits), and a resident registration number.
 * A fact that only mentions such a thing ("uses a password manager") is fine.
 *
 * [redact] is for text the app writes itself (a task summary, a learned tip): the value of a secret is masked
 * where it stands, so "인증번호 123456 입력" is kept as "인증번호 ****** 입력".
 */
object MemorySecrets {
    /** Words that name a secret. */
    private const val SECRET_WORDS =
        "(?i)비밀\\s*번호|비번|암호|패스워드|핀\\s*번호|인증\\s*번호|보안\\s*코드|일회용|" +
            "\\b(?:password|passwd|pwd|passcode|pin|otp|cvc|cvv|verification code|security code|one[- ]time code)\\b"

    private val secretWord = Regex(SECRET_WORDS)

    /** A value next to the word: 4+ digits, or "word: value" / "word is value" with a digit or 6+ characters. */
    private val secretValue = Regex(
        """\d{4,}|(?i)(?:[:=]|\bis\b|(?:는|은|이|가)\s)\s*\S*\d\S*|[:=]\s*\S{6,}""",
    )

    private val cardLike = Regex("""(?<!\d)(?:\d[ -]?){12,18}\d(?!\d)""")
    private val rrn = Regex("""(?<!\d)(\d{2})(\d{2})(\d{2})\s*-?\s*([1-8])\d{6}(?!\d)""")

    /** A secret word and the value written right after it, so [redact] can keep the word and mask only the value. */
    private val wordThenValue = Regex(
        "($SECRET_WORDS)\\s*(?:[:=]|은|는|이|가|을|를|\\bis\\b)?\\s*(\\d{4,}|\\S{6,})",
    )

    /** Why [text] may not be remembered, or null when it may. */
    fun refusal(text: String): String? = when {
        rrn.findAll(text).any { m -> plausibleBirth(m.groupValues[2], m.groupValues[3]) } ->
            tr(
                "Not remembered: it contains a resident registration number. Memories are plain text sent to the model, so ID numbers are never kept",
                "기억하지 않았어요: 주민등록번호가 들어 있어요. 기억은 암호화되지 않고 모델에게 보내지므로 주민등록번호는 저장하지 않아요",
            )
        cardLike.findAll(text).any { luhn(it.value.filter(Char::isDigit)) } ->
            tr(
                "Not remembered: it contains a card number. Memories are plain text sent to the model, so card numbers are never kept",
                "기억하지 않았어요: 카드 번호가 들어 있어요. 기억은 암호화되지 않고 모델에게 보내지므로 카드 번호는 저장하지 않아요",
            )
        secretWord.containsMatchIn(text) && secretValue.containsMatchIn(text) ->
            tr(
                "Not remembered: it looks like a password, PIN or verification code. Memories are plain text sent to the model, and the app never types passwords, so secrets are never kept",
                "기억하지 않았어요: 비밀번호·PIN·인증번호로 보여요. 기억은 암호화되지 않고 모델에게 보내지며, 앱은 비밀번호를 직접 입력하지 않으므로 비밀 정보는 저장하지 않아요",
            )
        else -> null
    }

    /** Throws [SecretInMemoryException] when [text] holds a secret. */
    fun check(text: String) {
        refusal(text)?.let { throw SecretInMemoryException(it) }
    }

    /**
     * [text] with the values of secrets masked: text the app writes itself may say "인증번호 입력 완료" without
     * keeping the code. Card and resident numbers are masked whole. What is left only mentions the kind of secret,
     * which [refusal] allows (see [PostRunReflector]).
     */
    fun redact(text: String): String {
        var out = wordThenValue.replace(text) { m ->
            val word = m.groupValues[1]
            val value = m.groupValues[2]
            // Only a value that looks like one: digits, or a token written after a colon.
            if (value.count { it.isDigit() } >= 4 || m.value.contains(':') || m.value.contains('=')) {
                word + " " + MASK.repeat(value.count { it.isDigit() }.coerceIn(4, 8))
            } else {
                m.value
            }
        }
        out = rrn.replace(out) { m -> if (plausibleBirth(m.groupValues[2], m.groupValues[3])) MASK.repeat(6) + "-" + MASK.repeat(7) else m.value }
        out = cardLike.replace(out) { m -> if (luhn(m.value.filter(Char::isDigit))) MASK.repeat(8) else m.value }
        return out
    }

    /**
     * Whether [text] carries a card or resident number: an account number is never recorded, masked or not (unlike a
     * one-time code, which [redact] masks and a summary may then keep as "입력 완료").
     */
    fun hasAccountNumber(text: String): Boolean =
        rrn.findAll(text).any { m -> plausibleBirth(m.groupValues[2], m.groupValues[3]) } ||
            cardLike.findAll(text).any { luhn(it.value.filter(Char::isDigit)) }

    /** Whether [text] states a standing rule ("앞으로 …만", "항상 …"), worth remembering as a preference. */
    fun statesRule(text: String): Boolean = ruleWord.containsMatchIn(text)

    private val ruleWord = Regex(
        "앞으로|이제부터|앞으론|항상|매번|될\\s*때마다|할\\s*때마다|말고|대신|부터는|지\\s*마|만\\s*써|좋아해|싫어해|" +
            // A like or a dislike said plainly, and feedback on what was just done: kept so the next task does not
            // repeat it ("그건 별로야", "이렇게 해 주면 좋겠어", "다음엔 짧게").
            "별로|싫어|싫다|좋아|좋겠|편해|불편|거슬|귀찮|답답|만족|다음엔|다음\\s*부터|이렇게\\s*해|저렇게\\s*하지",
    )

    /** The masked form of one secret character. */
    private const val MASK = "*"

    private fun plausibleBirth(month: String, day: String): Boolean =
        month.toInt() in 1..12 && day.toInt() in 1..31

    private fun luhn(digits: String): Boolean {
        if (digits.length !in 13..19) return false
        var sum = 0
        for ((i, ch) in digits.reversed().withIndex()) {
            var d = ch - '0'
            if (i % 2 == 1) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
        }
        return sum % 10 == 0
    }
}
