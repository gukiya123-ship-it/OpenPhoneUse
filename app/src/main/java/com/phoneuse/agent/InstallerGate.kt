package com.phoneuse.agent

import com.phoneuse.screen.CompressedScreen

/**
 * v0.1.02: the package-installer and Play Protect screens. Daisy (OpenPhoneUse) — and every app the owner builds —
 * is installed with the **Install with Options** app (Shizuku), never a plain package installer. When a model
 * without this rule met the 삼성/Play Protect block ("이 앱을 설치할 수 없습니다"), it tapped 확인 / 무시하고 설치 over
 * and over and never got further.
 *
 * [detect] names the screen, [note] tells the model to stop and say the one right next step instead of repeating.
 * It only advises: nothing here presses a button.
 */
object InstallerGate {
    enum class Kind {
        /** Play Protect / the installer refuses the APK ("이 앱을 설치할 수 없습니다", "무시하고 설치"). */
        BLOCKED,

        /** The "출처를 알 수 없는 앱 설치" permission page. */
        UNKNOWN_SOURCE,

        /** The ordinary package-installer screen asking to install. */
        INSTALLER,
    }

    private val INSTALLER_PACKAGES = setOf(
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.installer",
        "com.samsung.android.samsunginstaller",
    )

    /** Packages that can show a Play Protect block dialog. */
    private val SYSTEM_DIALOG_PACKAGES = setOf(
        "com.google.android.gms",
        "com.android.vending",
        "com.android.systemui",
        "com.samsung.android.sm",
    )

    private val BLOCKED = Regex(
        "(?i)play\\s*프로텍트|play protect|설치할 수 없습니다|설치가\\s*차단|차단된\\s*앱|위험한\\s*앱|무시하고\\s*설치|추가\\s*세부정보|for your security|안전하지 않은 앱",
    )
    private val UNKNOWN_SOURCE = Regex("(?i)출처를 알 수 없는 앱|알 수 없는 앱 설치|install unknown apps|이 출처의 앱")
    private val INSTALL_WORD = Regex("(?i)설치|install")

    fun detect(screen: CompressedScreen?): Kind? {
        if (screen == null) return null
        val pkg = screen.packageName ?: return null
        val text = screen.text
        if (pkg in INSTALLER_PACKAGES) {
            if (BLOCKED.containsMatchIn(text)) return Kind.BLOCKED
            if (UNKNOWN_SOURCE.containsMatchIn(text)) return Kind.UNKNOWN_SOURCE
            return Kind.INSTALLER
        }
        if (pkg in SYSTEM_DIALOG_PACKAGES && BLOCKED.containsMatchIn(text) && INSTALL_WORD.containsMatchIn(text)) {
            return Kind.BLOCKED
        }
        return null
    }

    /** What the model is told the first time this screen is seen. */
    fun note(kind: Kind): String = when (kind) {
        Kind.BLOCKED ->
            "# INSTALL BLOCKED (Play Protect / package installer, v0.1.02): do NOT tap \"무시하고 설치\" or 확인 again and again — repeating it does nothing. " +
                "Daisy (OpenPhoneUse) is always installed with the \"Install with Options\" app (Shizuku), never an ordinary installer: stop here and call hand_to_user with one short line " +
                "(\"설치 화면이 나왔어요. Install with Options로 설치해 주세요\"). Never download another installer. For an APK the user themselves asked to install, say in one line what blocked it."
        Kind.UNKNOWN_SOURCE ->
            "# INSTALL PERMISSION (unknown sources, v0.1.02): this page only grants one app permission to install APKs. Prefer the \"Install with Options\" app (Shizuku) instead of changing this setting; " +
                "if the user asked to install an APK from this source, allow it once, go back, and continue."
        Kind.INSTALLER ->
            "# PACKAGE INSTALLER (v0.1.02): the ordinary install confirmation. Tap 설치 once. If Play Protect then blocks it, stop and tell the user to use \"Install with Options\" — do not repeat 확인."
    }
}
