package com.phoneuse.overlay

/**
 * Whether the dock draws anything at the bottom of the screen while a run is going (v0.0.72).
 *
 * It used to be a working card for the whole run — status, the last three log lines and an instruction field —
 * folding to a one-line bar once the agent started operating the phone. Both covered the app the agent was working
 * in, and the owner asked for it to go altogether ("작업중에 밑에 뜨는 거 그냥 없애주라 화면 가리니까 불편하다").
 * Now the run shows nothing there, and its controls (pause, resume, stop, a call) live on the floating button, which
 * is a window of its own and does not take the bottom of the screen.
 *
 * A card is the one thing still drawn: a question, a confirmation or a hand-off is the run waiting on the user, and
 * there has to be something to answer. Kept apart from the composable so the rule can be read, and checked, without
 * a device.
 */
object DockVisibility {

    /** True when the dock has something the user must see: a card waiting for an answer. */
    fun shows(state: AgentUiState): Boolean = state.card != null
}
