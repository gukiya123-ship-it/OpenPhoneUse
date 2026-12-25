package com.phoneuse.agent

/**
 * v0.0.89 (the owner: "데이지에 치는 모든 입력은 다 가상화면 작동에만 쓰이게 할거야"): strict BACKGROUND-ONLY mode.
 *
 * While the background display is the screen this run works on, the model must not slip back to the user's own screen
 * (display 0). In v0.0.88's first device try it started with background_open_app and then, from step 13, fell back to
 * the ordinary tools (키: back, 앱 열기, get_screen, 탭) — the prompt alone did not hold. Now the app itself refuses
 * every user's-screen tool at the tool executor with an error telling the model to use the background_* tools only.
 *
 * The mode is read at every tool call ([mode]): the background display can drop mid-run (Shizuku disconnected), and
 * then the main screen is still not touched on the quiet — the model is told to say so to the user and stop.
 *
 * The rule is pure so it is unit-tested without a phone ([V089IntegrityTest]).
 */
object BackgroundOnly {

    /** Tools that act on or read the user's own screen (display 0) — the ones BACKGROUND-ONLY refuses. */
    val MAIN_SCREEN_TOOLS: Set<String> = setOf(
        "tap", "long_press", "type_text", "scroll", "scroll_until", "swipe", "pinch", "pinch_in", "pinch_out",
        "rotate", "two_finger_swipe", "drag", "press_key", "open_app", "open_uri", "batch", "batch_actions",
        "get_screen", "screenshot", "wait_for", "open_route", "system_shortcut", "guide_screen",
    )

    enum class Mode {
        /** Background mode is not on: the ordinary screen tools work as before. */
        OFF,

        /** The background display is up: only background_* tools may run. */
        ACTIVE,

        /** Background mode is wanted but the display is not there (Shizuku gone, creation failed): touch nothing, tell the user. */
        UNAVAILABLE,
    }

    /** The mode for this moment: a display that is up means ACTIVE; wanted but not up means UNAVAILABLE. */
    fun mode(backgroundPreferred: Boolean, displayUp: Boolean): Mode = when {
        displayUp -> Mode.ACTIVE
        backgroundPreferred -> Mode.UNAVAILABLE
        else -> Mode.OFF
    }

    /** True when [tool] must not run in [mode]. */
    fun blocked(mode: Mode, tool: String, argumentsJson: String = ""): Boolean {
        if (mode == Mode.OFF) return false
        if (tool in MAIN_SCREEN_TOOLS) return true
        // background_mode(on=false) would take the display down under a strict run: it stays up until the task ends.
        if (tool == "background_mode" && OFF_ARG.containsMatchIn(argumentsJson)) return true
        return false
    }

    /** The error the model reads instead of the step that was refused. */
    fun refusal(mode: Mode): String = when (mode) {
        Mode.ACTIVE -> REFUSAL_ACTIVE
        Mode.UNAVAILABLE -> REFUSAL_UNAVAILABLE
        Mode.OFF -> ""
    }

    private val OFF_ARG = Regex("""["']?on["']?\s*:\s*false""")

    const val REFUSAL_ACTIVE: String =
        "ERROR: BACKGROUND-ONLY — the user's own screen cannot be used in this run. Nothing was done on it. " +
            "Use the background_* tools only: background_screenshot to look, background_open_app to open an app, " +
            "background_tap / background_long_press / background_swipe / background_text / background_key to act, " +
            "and finish(stay_in_app=true) at the end."

    const val REFUSAL_UNAVAILABLE: String =
        "ERROR: BACKGROUND-ONLY — the background display is not available right now (Shizuku is disconnected or the " +
            "virtual display could not be created). Nothing was done on the user's screen. Do not touch the user's " +
            "screen: tell the user in one line to check Shizuku and allow Daisy, then stop."
}
