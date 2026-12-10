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

    /** What the model is told, once, when the wall appears: how to get past it instead of giving up. */
    fun note(kind: Kind): String =
        "# Sign-in screen (${label(kind)}): not a dead end and not a reason to stop. Before anything else, look for a " +
            "saved account chip, Samsung Pass, or the app's own autofill/sign-in button on this screen and use it, " +
            "then carry on with the task. Do not type passwords yourself and do not pick an account or sign up on " +
            "the user's behalf. If nothing on the screen fills the sign-in, call hand_to_user with one short line " +
            "about what the user should do (for example \"구글 계정을 골라 주세요\"); the run waits for them and goes on " +
            "from the screen they leave. If you must stop instead, call finish and say what you did before the wall, " +
            "that a sign-in is needed, and what the user should do next."

    /** What the model is told when it is still on the same wall two steps later: change the approach. */
    fun stuckNote(kind: Kind): String =
        "# Still on the same sign-in screen (${label(kind)}) and nothing changed. Do not tap the same controls again. " +
            "Either use the saved account / Samsung Pass / autofill route you have not tried yet, or call " +
            "hand_to_user now with one short line (the user signs in and the run continues). Never end the task " +
            "here without finish and without saying what is needed."

    /** The line the user sees while the run works: what it is and what the run will do about it. */
    fun line(kind: Kind): String = when (kind) {
        Kind.CREDENTIALS -> tr(
            "Sign-in screen · trying a saved account or autofill first",
            "로그인 화면이에요 · 저장된 계정이나 자동 입력으로 먼저 시도할게요",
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
            "Fingerprint / Samsung Pass check · may need you",
            "지문·삼성 패스 확인이에요 · 직접 하셔야 할 수 있어요",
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
            "Sign in on the phone, then say \"이어서\" (continue) and I'll go on from that screen.",
            "폰에서 로그인을 마친 뒤 \"이어서\"라고 해 주세요. 그 화면부터 계속할게요.",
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
