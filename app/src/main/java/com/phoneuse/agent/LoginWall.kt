package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.screen.CompressedScreen

/**
 * The sign-in walls a run can reach, recognised from the screen itself.
 *
 * A wall is never a dead end and never a reason to stop silently: the run is told (once per screen) how to get past
 * it - a saved account, Samsung Pass or the app's own autofill - and, when none of those can fill it, to hand the
 * phone to the user with [hand_to_user] and carry on afterwards. If the run ends while a wall is still on screen,
 * the end-of-run report names it and says what the user should do.
 */
object LoginWall {
    enum class Kind {
        /** A sign-in form: an account field and a password (or a provider's own login page). */
        CREDENTIALS,

        /** The account picker ("계정 선택" / "Choose an account"): the user must say which account. */
        ACCOUNT_CHOOSER,

        /** An OAuth consent page ("Continue with Google" and the like). */
        OAUTH,

        /** A fingerprint / Samsung Pass / face check: the system will not let automation through. */
        BIOMETRIC,
    }

    /** Korean and English: the app runs in one of the two, and most apps show both. */
    private val ACCOUNT_CHOOSER = Regex(
        "(?i)choose an account|account chooser|use another account|select an account|" +
            "계정 선택|계정을 선택|다른 계정 사용|계정 고르기",
    )
    private val OAUTH = Regex(
        "(?i)continue with google|sign in with google|log in with google|sign in with apple|" +
            "google로 계속|google 계정으로|google로 로그인|apple로 로그인|accounts\\.google\\.com",
    )
    private val BIOMETRIC = Regex(
        "(?i)samsung pass|삼성 패스|biometric|생체 인증|지문 인식|지문으로|face unlock|얼굴 인식",
    )
    private val LOGIN_WORD = Regex("(?i)로그인|sign in|sign-in|log in|login")
    private val LOGIN_FIELD = Regex("(?i)비밀번호|password|passwd|이메일|email|휴대전화|phone number|아이디")

    /** The wall [screen] shows, or null when it is an ordinary screen. */
    fun detect(screen: CompressedScreen?): Kind? {
        if (screen == null) return null
        // A password input is a sign-in screen whatever else it says.
        if (screen.elements.values.any { it.password }) return Kind.CREDENTIALS
        val text = screen.text
        return when {
            BIOMETRIC.containsMatchIn(text) -> Kind.BIOMETRIC
            ACCOUNT_CHOOSER.containsMatchIn(text) -> Kind.ACCOUNT_CHOOSER
            OAUTH.containsMatchIn(text) -> Kind.OAUTH
            LOGIN_WORD.containsMatchIn(text) && LOGIN_FIELD.containsMatchIn(text) -> Kind.CREDENTIALS
            else -> null
        }
    }

    /**
     * What the model is told, once, when the wall appears: fill it and carry on. v0.0.52: a password is typed like
     * any other text (the vault's entry, or the value the user gave), so the screen is a step, not a wall.
     */
    fun note(kind: Kind): String =
        "# Sign-in screen (${label(kind)}): a step, not a wall. Fill it and carry on with the task: vault_list then " +
            "vault_fill for a saved sign-in, the password, PIN or code the user gave you in the chat, or the saved " +
            "account chip / Samsung Pass / autofill / the app's own sign-in button on this screen. Pick the account " +
            "the user named (or the only one) and type into the fields like any other field. A fingerprint, face " +
            "unlock, Samsung Pass confirmation or CAPTCHA: look for 다른 방법 · 비밀번호 사용 · 취소 · 문자로 받기 on " +
            "that sheet and finish the step with the password instead; only a sheet that offers nothing else is the " +
            "user's own half-second, and then hand_to_user with one short line and go on from the screen they leave. " +
            "Never end the task at this screen without finish."

    /** What the model is told when it is still on the same wall two steps later: change the approach. */
    fun stuckNote(kind: Kind): String =
        "# Still on the same sign-in screen (${label(kind)}) and nothing changed. Do not tap the same controls again. " +
            "Tap the account or password field itself and type (the value the user gave, or vault_fill), or use the " +
            "saved account chip / Samsung Pass / autofill route you have not tried yet; a fingerprint or face prompt " +
            "first gets 다른 방법 · 비밀번호 사용, and hand_to_user only with one short line when it has none. Never " +
            "end the task here without finish."

    /** The line the user sees while the run works: what it is and what the run will do about it. */
    fun line(kind: Kind): String = when (kind) {
        Kind.CREDENTIALS -> tr(
            "Sign-in screen · filling it and carrying on",
            "로그인 화면이에요 · 입력하고 바로 이어서 할게요",
        )
        Kind.ACCOUNT_CHOOSER -> tr(
            "Account chooser · trying a saved account first",
            "계정 선택 화면이에요 · 저장된 계정으로 먼저 시도할게요",
        )
        Kind.OAUTH -> tr(
            "Google sign-in page · trying a saved account first",
            "구글 로그인 화면이에요 · 저장된 계정으로 먼저 시도할게요",
        )
        Kind.BIOMETRIC -> tr(
            "Fingerprint / Samsung Pass check · looking for the password way in",
            "지문·삼성 패스 확인이에요 · 비밀번호 방법을 먼저 찾아볼게요",
        )
    }

    /** What the end-of-run report says was in the way. */
    fun blocked(kind: Kind): String = when (kind) {
        Kind.CREDENTIALS -> tr("a sign-in form (account and password)", "로그인 화면(아이디·비밀번호)")
        Kind.ACCOUNT_CHOOSER -> tr("an account chooser", "계정 선택 화면")
        Kind.OAUTH -> tr("a Google sign-in page", "구글 로그인 화면")
        Kind.BIOMETRIC -> tr("a fingerprint / Samsung Pass check", "지문·삼성 패스 확인")
    }

    /** What the user should do next, in the report, when the run ended at [kind]. */
    fun nextStep(kind: Kind): String = when (kind) {
        Kind.CREDENTIALS, Kind.OAUTH -> tr(
            "Give me the password (or the fingerprint prompt on the phone), then say \"이어서\" and I'll go on.",
            "비밀번호를 알려 주시면 바로 입력할게요. 지문 확인만 폰에서 해 주고 \"이어서\"라고 하면 계속할게요.",
        )
        Kind.ACCOUNT_CHOOSER -> tr(
            "Pick the account on the phone, then say \"이어서\" (continue) and I'll go on from there.",
            "폰에서 계정을 고른 뒤 \"이어서\"라고 해 주세요. 그 화면부터 계속할게요.",
        )
        Kind.BIOMETRIC -> tr(
            "Unlock it with your fingerprint or Samsung Pass on the phone, then say \"이어서\".",
            "폰에서 지문이나 삼성 패스로 확인한 뒤 \"이어서\"라고 해 주세요.",
        )
    }

    private fun label(kind: Kind): String = when (kind) {
        Kind.CREDENTIALS -> "sign-in form"
        Kind.ACCOUNT_CHOOSER -> "account chooser"
        Kind.OAUTH -> "OAuth / Continue with Google"
        Kind.BIOMETRIC -> "biometric / Samsung Pass"
    }
}
