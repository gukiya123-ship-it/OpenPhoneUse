package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.screen.CompressedScreen

/**
 * v0.1.02: the screens only the user's body can pass — a fingerprint / face prompt, an app's simple-password or
 * pattern keypad, a secure keyboard. The old loop only recognised the sign-in wording of a Samsung Pass sheet
 * ([LoginWall.Kind.BIOMETRIC]); an app's 6-digit 간편비밀번호 pad or a pattern grid was treated as an ordinary screen,
 * so the model tapped the digits blindly and retried on the unchanged screen.
 *
 * [detect] is deliberately narrow: a normal login form with a password field is NOT an auth prompt (the agent types
 * it through the vault), and a Samsung Pass autofill suggestion chip is NOT a biometric check. Only a real OS
 * confirmation, a keypad without a text field to type into, or a secure keyboard is.
 */
object AuthGate {
    enum class Kind { BIOMETRIC, PASSCODE, PATTERN, SECURE_KEYBOARD }

    /** A label on the auth sheet that offers a way around it ("다른 방법", "비밀번호 사용", "문자로 받기"). */
    data class Alt(val node: com.phoneuse.screen.UiNode, val index: Int, val label: String)

    private val BIOMETRIC = Regex(
        "(?i)지문|fingerprint|얼굴\\s*(인식|인증|id|잠금)|face ?id|face unlock|생체\\s*인증|biometric|touch ?id|터치 ?아이디",
    )

    /** A Samsung Pass autofill suggestion ("삼성 패스로 로그인"): the user taps it and it fills — not a check. */
    private val AUTOFILL_SUGGESTION = Regex(
        "(?i)삼성 ?패스(로)?\\s*(로그인|자동완성|자동 ?입력|저장|채우기)|samsung pass\\s*(sign[- ]in|autofill|log[- ]in)",
    )
    private val CONFIRM = Regex("(?i)확인|인증|인식|해제|잠금|unlock|verify|confirm|결제|사용")

    private val PASSCODE = Regex(
        "(?i)간편\\s*비밀번호|비밀번호\\s*\\d+\\s*자리|비\\s*밀\\s*번\\s*호를?\\s*입력|비밀번호\\s*입력|패스코드|passcode|enter (your )?pin|\\bpin\\b",
    )
    private val PATTERN = Regex("(?i)패턴을\\s*그려|잠금\\s*패턴|패턴\\s*잠금|패턴\\s*인식|draw (your )?pattern|pattern lock")
    private val SECURE_KEYBOARD = Regex("(?i)보안\\s*키보드|secure\\s*keyboard|안전한\\s*입력|보안\\s*입력")

    /** Packages whose window is a system authentication sheet. */
    private val SYSTEM_AUTH = setOf(
        "com.android.systemui",
        "com.samsung.android.samsungpass",
        "com.samsung.android.samsungpassautofill",
        "com.google.android.gms",
    )

    /** The auth prompt [screen] shows, or null when it is an ordinary screen. */
    fun detect(screen: CompressedScreen?): Kind? {
        if (screen == null) return null
        val text = screen.text
        val lower = text.lowercase()
        if (SECURE_KEYBOARD.containsMatchIn(text)) return Kind.SECURE_KEYBOARD
        if (BIOMETRIC.containsMatchIn(text) && !AUTOFILL_SUGGESTION.containsMatchIn(text)) {
            val system = screen.packageName in SYSTEM_AUTH || "biometricprompt" in lower || "biometric_prompt" in lower
            if (system || CONFIRM.containsMatchIn(text)) return Kind.BIOMETRIC
        }
        val hasTextField = screen.elements.values.any { it.editable && !it.password }
        val hasPasswordField = screen.elements.values.any { it.password || it.editable }
        if (PATTERN.containsMatchIn(text) && !hasTextField) return Kind.PATTERN
        if (PASSCODE.containsMatchIn(text) && !hasTextField && (!hasPasswordField || digitKeys(screen) >= 6)) {
            // A keypad without text fields, or an app's 6-digit pad over a masked field. A normal login page has
            // an ID field (editable, not a password), so it never lands here.
            if (digitKeys(screen) >= 4 || !hasPasswordField) return Kind.PASSCODE
        }
        return null
    }

    /** How many single-digit buttons are on screen (an app's passcode keypad). */
    fun digitKeys(screen: CompressedScreen): Int = screen.fullLabels.count { (_, label) ->
        val t = label.trim()
        t.length == 1 && t[0] in '0'..'9'
    }

    /** The first actionable control that offers another way past the auth sheet, or null. */
    fun alternative(screen: CompressedScreen): Alt? {
        for ((index, node) in screen.elements.entries.sortedBy { it.key }) {
            if (!node.isActionable || node.covered || !node.visibleToUser) continue
            val label = (screen.fullLabels[index] ?: node.text ?: node.contentDescription ?: "").trim()
            if (label.isNotEmpty() && ALT.containsMatchIn(label)) return Alt(node, index, label)
        }
        return null
    }

    private val ALT = Regex(
        "(?i)다른\\s*방법|비밀번호로\\s*(인증|확인|사용|전환)|비밀번호\\s*사용|문자로\\s*(받기|인증)|use (password|pin)|other (way|option)|try another way",
    )

    /** What the model is told once, the first time the auth prompt is on screen. */
    fun note(kind: Kind, alternative: Alt? = null): String {
        val alt = alternative?.let { " [${it.index}] \"${it.label.take(30)}\" is offered as another way — you may try it once if it avoids the sensor." }
            ?: ""
        return "# AUTH PROMPT (${label(kind)}, v0.1.02): only the user can do this one. Do not tap the keypad, pattern or sensor, and do not retry on it.$alt " +
            "Call hand_to_user with one short line asking only for that check, leave the sheet on screen, and continue the same task step once the screen changes."
    }

    /** The line the user sees while the run waits on the auth prompt. */
    fun line(kind: Kind): String = when (kind) {
        Kind.BIOMETRIC -> tr(
            "Fingerprint / face check · I will go on as soon as it passes",
            "지문·얼굴 인증이에요 · 인증만 해 주시면 이어서 할게요",
        )
        Kind.PASSCODE -> tr(
            "Simple password screen · enter it and I will go on",
            "간편비밀번호 화면이에요 · 입력해 주시면 이어서 할게요",
        )
        Kind.PATTERN -> tr(
            "Pattern lock · unlock it and I will go on",
            "패턴 잠금이에요 · 풀어 주시면 이어서 할게요",
        )
        Kind.SECURE_KEYBOARD -> tr(
            "Secure keyboard · type it yourself and I will go on",
            "보안 키보드 입력이에요 · 직접 입력해 주시면 이어서 할게요",
        )
    }

    /** What the end-of-run report names when the run stopped at this auth screen. */
    fun blocked(kind: Kind): String = when (kind) {
        Kind.BIOMETRIC -> tr("a fingerprint / face check", "지문·얼굴 인증")
        Kind.PASSCODE -> tr("a simple-password keypad", "간편비밀번호 입력")
        Kind.PATTERN -> tr("a pattern lock", "패턴 잠금")
        Kind.SECURE_KEYBOARD -> tr("a secure keyboard field", "보안 키보드 입력")
    }

    /** Told to the model when the auth screen is gone: carry on from the same step. */
    fun resumeNote(): String =
        "# The auth step is done (the screen changed). Continue the task from the step you were on — the screen and plan before the auth prompt are still valid; re-read the current screen once before acting."

    private fun label(kind: Kind): String = when (kind) {
        Kind.BIOMETRIC -> "fingerprint / face"
        Kind.PASSCODE -> "passcode keypad"
        Kind.PATTERN -> "pattern lock"
        Kind.SECURE_KEYBOARD -> "secure keyboard"
    }
}
