package com.phoneuse.virtual

/**
 * v0.0.97: automatic detection and recovery for the Shizuku / background virtual display (the owner: "자동복구도 같이").
 *
 * A task that works on the background display loses it when Shizuku's server stops, the binder dies, or the display
 * is torn down. Instead of one refusal that ends the run, the app now checks the connection again (re-binds the
 * Shizuku user service), rebuilds the display once, and when neither is possible falls back to the user's own screen
 * automatically — only a failure of all of that is reported, in one line with the action the user can take.
 *
 * The decision and the error match are pure text, so they are unit-tested on the JVM ([BackgroundRecoveryTest]).
 */
object BackgroundRecovery {
    /** What to try now for a background display that is missing or failed. */
    enum class Step {
        /** The display is up on the virtual route and Shizuku is ready: nothing to do. */
        NONE,

        /** Re-bind Shizuku and rebuild the display (also covers the app's own adb connection). */
        REBUILD_DISPLAY,

        /** No shell user can be reached: work on the user's own screen and say why in one line. */
        FALLBACK_MAIN,
    }

    /** The next step for the current state: display up, on the virtual route, Shizuku ready, adb connected. */
    fun step(displayUp: Boolean, virtualRoute: Boolean, shizukuReady: Boolean, adbConnected: Boolean): Step = when {
        displayUp && virtualRoute && shizukuReady -> Step.NONE
        shizukuReady || adbConnected -> Step.REBUILD_DISPLAY
        else -> Step.FALLBACK_MAIN
    }

    /** Tool results that mean the background display or its shell link went away (not a wrong tap or a missing app). */
    private val DISCONNECT = listOf(
        "no display", "background mode is off", "the background display is off", "shizuku", "binder",
        "not bound", "not ready", "connection was lost", "the display gave no picture", "screencap failed",
        "not available right now", "background-only", "연결이 끊겼", "백그라운드 모드가 꺼져", "백그라운드 화면이 꺼져",
    )

    /** True when [output] is an ERROR caused by a lost display/connection, so one automatic recovery is worth it. */
    fun isDisconnect(output: String): Boolean {
        val t = output.trim().lowercase()
        if (!t.startsWith("error")) return false
        return DISCONNECT.any { it in t }
    }

    /** The one line the model (and the user) reads when recovery failed and the run goes on with the user's screen. */
    fun fallbackNote(error: String, why: String): String =
        "ERROR: ${error.trim().removePrefix("ERROR:").trim().take(200)} — 자동 복구도 실패했어요(${why.trim().take(160)}). " +
            "지금부터는 평소 화면 도구(open_app, get_screen, tap …)로 같은 작업을 이어서 끝내세요. " +
            "사용자에게는 이유 한 줄과 필요한 조치(시주쿠 실행·무선 디버깅 연결)만 짧게 알려 주세요."

    /** The user-facing one-liner per Shizuku state, with the action that fixes it. */
    fun failureLine(state: ShizukuState, withAdb: Boolean = false): String = when (state) {
        ShizukuState.READY -> "시주쿠 연결은 되지만 백그라운드 화면을 다시 못 켰어요. 지금은 메인 화면에서 이어서 할게요 — 설정 › 시주쿠(Shizuku) 셸에서 다시 연결해 보세요."
        ShizukuState.PERMISSION_DENIED -> "데이지의 시주쿠 권한이 없어 백그라운드 화면을 다시 못 켰어요. 지금은 메인 화면에서 이어서 할게요 — 설정 › 시주쿠(Shizuku) 셸에서 한 번만 허용해 주세요."
        ShizukuState.NOT_RUNNING -> if (withAdb) {
            "시주쿠가 꺼져 있어 백그라운드 화면을 다시 못 켰어요. 지금은 메인 화면에서 이어서 할게요 — 시주쿠 앱을 열어 시작해 주세요."
        } else {
            "시주쿠가 꺼져 있어 백그라운드 화면을 다시 못 켰어요. 지금은 메인 화면에서 이어서 할게요 — 시주쿠 앱을 열어 시작하거나 설정 › 시주쿠(Shizuku) 셸에서 무선 디버깅을 연결해 주세요."
        }
        ShizukuState.NOT_INSTALLED -> if (withAdb) {
            "셸 연결이 끊겨 백그라운드 화면을 다시 못 켰어요. 지금은 메인 화면에서 이어서 할게요 — 설정 › 시주쿠(Shizuku) 셸에서 무선 디버깅을 다시 연결해 주세요."
        } else {
            "시주쿠가 없고 무선 디버깅도 연결돼 있지 않아 백그라운드 화면을 못 켰어요. 지금은 메인 화면에서 이어서 할게요 — 설정 › 시주쿠(Shizuku) 셸에서 시주쿠를 설치하거나 무선 디버깅을 연결해 주세요."
        }
    }
}
