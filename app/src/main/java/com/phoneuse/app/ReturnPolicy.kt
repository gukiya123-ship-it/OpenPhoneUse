package com.phoneuse.app

import com.phoneuse.i18n.tr

/** How a run ended. */
enum class RunOutcome {
    FINISHED,

    /** It ended without the result: a model or tool failure, the step limit, a run that could not go on. */
    FAILED,

    /** The user stopped it. */
    CANCELLED,

    /** The accessibility service was turned off under it. */
    SERVICE_LOST,

    /**
     * It stopped on a sign-in screen (see com.phoneuse.agent.LoginWall): the user has to sign in on the app's own
     * screen before anything can go on, and that screen is exactly where they should do it.
     */
    LOGIN_WALL,
}

/**
 * Whether the OpenPhoneUse chat comes back to the front when a run ends.
 *
 * Only a run that really finished hands the phone back to the chat ([RunOutcome.FINISHED]) and only when its result
 * is the answer rather than the other app ([stayInApp]). Everything else leaves the screen where it is:
 *
 * - A run that failed, was stopped or stopped at a sign-in screen was working in an app the user was looking at; the
 *   chat coming forward on top of it takes that screen away mid-thought, and the failure, the stop or the sign-in
 *   request reaches them as a notification (or the dock's last line) instead.
 * - A sign-in wall is the clearest case: the user has to sign in on the very screen the run stopped on, so pulling
 *   them into the chat means they lose it and have to find their way back.
 *
 * Side-button runs ([Source.ASSIST]) were started from the user's app, so they stay there. Routine runs
 * ([Source.ROUTINE]) started by themselves: they never pull the user into the app; their result is a notification and
 * the routine's conversation.
 */
object ReturnPolicy {
    /** Whether the chat should be brought forward after a run with these facts ended. */
    fun shouldReturn(source: Source, usedDevice: Boolean, stayInApp: Boolean, outcome: RunOutcome): Boolean {
        if (source == Source.ASSIST || source == Source.ROUTINE || !usedDevice) return false
        if (outcome != RunOutcome.FINISHED) return false
        return !stayInApp
    }

    /**
     * When (ms after starting the chat) to check that it resumed; if it has not by the last check, the launch
     * was blocked and a notification is posted instead.
     */
    val FALLBACK_CHECKS_MS = listOf(1500L, 4000L)
    private const val FALLBACK_MAX_CHARS = 80

    /**
     * True while the chat has not resumed at any point since the launch at [launchedAt] ([lastResumedAt]: the
     * elapsed-realtime of its last onResume). Leaving the chat again right away does not count as blocked.
     */
    fun needsFallback(launchedAt: Long, lastResumedAt: Long): Boolean = lastResumedAt < launchedAt

    /** The fallback notification's text: "작업 끝 · " and the summary's first non-blank line, shortened. */
    fun fallbackText(summary: String?): String {
        val line = summary?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() } ?: tr("Done", "완료")
        val short = if (line.length > FALLBACK_MAX_CHARS) line.take(FALLBACK_MAX_CHARS - 1).trimEnd() + "…" else line
        return tr("Task finished · $short", "작업 끝 · $short")
    }
}
