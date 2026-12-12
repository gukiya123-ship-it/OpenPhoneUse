package com.phoneuse.agent

import com.phoneuse.i18n.tr

/**
 * The guard against a run going round in circles: the same call, with the same arguments, over and over.
 *
 * A weak model that did not understand a result repeats the step that produced it, and a screen that is not loading
 * gets tapped five times. The app learns a dead end for the *next* run ([NegativeMemory]); this stops the loop in the
 * run that is going round it, by telling the model plainly that the step has been done and it must choose differently.
 * A scroll, a wait or a key press is not checked: those are the steps a person repeats on purpose.
 *
 * The rule itself holds no Android types, so it is checked by a unit test rather than on a phone.
 */
object RepeatGuard {
    /** How many times one identical call may run before the next one is refused. */
    const val LIMIT = 3

    /** Tools whose whole point is being repeated while a screen moves (a list, a page, a keyboard). */
    val REPEATABLE: Set<String> = setOf(
        "scroll", "scroll_until", "swipe", "wait", "wait_for", "get_screen", "screenshot", "press_key",
        "rotate", "two_finger_swipe", "pinch",
    )

    /** Whether [name] is a call that may be repeated as many times as the screen needs it. */
    fun repeatable(name: String): Boolean = name in REPEATABLE

    /**
     * Whether this occurrence (1 = the first time) is one too many: the run has already done exactly this. The first
     * [LIMIT] go through, so a screen that really was slow still gets a few tries.
     */
    fun blocked(name: String, times: Int, limit: Int = LIMIT): Boolean = !repeatable(name) && times > limit

    /** What the model reads instead of running the call again: what happened and what to do instead. */
    fun refusal(name: String, times: Int = LIMIT + 1): String = tr(
        "STOPPED: \"$name\" with exactly these arguments has already been done ${times - 1} times in this task, and it " +
            "did not move the task on. Nothing was done this time. Choose a different step: re-read the screen " +
            "(get_screen), scroll to a part that was not tried, or ask the user which of two things they meant " +
            "(ask_user) instead of repeating it.",
        "STOPPED: 같은 인자로 \"$name\"을(를) 이 작업에서 이미 ${times - 1}번 했고, 그걸로 일이 진행되지 않았어요. 이번에는 " +
            "아무것도 하지 않았어요. 다른 방법을 고르세요: 화면을 다시 읽거나(get_screen), 아직 안 해 본 부분으로 " +
            "스크롤하거나, 둘 중 무엇을 원하는지 사용자에게 물어보세요(ask_user).",
    )
}
