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
 * Whether the Daisy screen comes back to the front when a run ends.
 *
 * A task the user gave and the agent carried out on the phone hands the phone back to Daisy once it has really
 * finished ([RunOutcome.FINISHED]): whatever app the agent worked in — a shop, a map, a form, a game — the summary
 * is on Daisy's chat when the task is over. The model's `stayInApp` no longer keeps the user sitting in that other
 * app: leaving them there is exactly what the user asked to stop, so the finish flag is recorded and the screen comes
 * back anyway. Every other ending leaves the screen where it is:
 *
 * - A run that failed, was stopped or stopped at a sign-in screen was working in an app the user was looking at; the
 *   chat coming forward on top of it takes that screen away mid-thought, and the failure, the stop or the sign-in
 *   request reaches them as a notification (or the dock's last line) instead.
 * - A sign-in wall is the clearest case: the user has to sign in on the very screen the run stopped on, so pulling
 *   them into the chat means they lose it and have to find their way back.
 *
 * Runs the user started from the floating button or the assistant sheet ([Source.ASSIST]) are their own tasks too,
 * so they come back. Routine runs ([Source.ROUTINE]) started by themselves: they never pull the user into the app;
 * their result is a notification and the routine's conversation.
 */
object ReturnPolicy {
    /**
     * Whether Daisy should be brought forward after a run with these facts ended.
     *
     * [stayInApp] is still passed (the model's finish says the result was the other app on screen) but it does not
     * decide any more: a finished task comes back so the user sees what was done.
     *
     * [enabled] is Settings › "작업 끝나면 채팅으로" (on unless the user turned it off), and [background] says the
     * phone is set to work on its background display: a task that ran without taking the screen must not take it
     * when it ends either.
     */
    @Suppress("UNUSED_PARAMETER")
    fun shouldReturn(
        source: Source,
        usedDevice: Boolean,
        stayInApp: Boolean,
        outcome: RunOutcome,
        enabled: Boolean = true,
        background: Boolean = false,
    ): Boolean {
        if (source == Source.ROUTINE || !usedDevice) return false
        if (!enabled || background) return false
        return outcome == RunOutcome.FINISHED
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
