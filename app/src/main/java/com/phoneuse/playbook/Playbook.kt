package com.phoneuse.playbook

import com.phoneuse.i18n.tr

/**
 * A guide for one app, written either by a person recording a routine once (see [RoutineRecorder]) or by the model
 * through `save_playbook`. It is navigation help, not a script: the model reads it as a hint for how this app is
 * laid out, and the live screen still decides every step.
 */
data class Playbook(
    /** The app's label as it is shown in the launcher, e.g. "토스". */
    val app: String,
    /** The app's package name; the guide is offered when a task reaches this app. */
    val packageName: String,
    /** The version the routine was recorded on, or "unknown". */
    val testedVersion: String,
    /** The steps as short lines of markdown. */
    val body: String,
) {
    /** The note added to a run's input when it reaches this app; null when the body is empty. */
    fun note(): String? {
        if (body.isBlank()) return null
        return buildString {
            append(
                tr(
                    "[App guide · $packageName] A routine recorded in this app. It is a hint for where things are, " +
                        "not a script: check the live screen and take another route when it differs.",
                    "[앱 가이드 · $packageName] 이 앱에서 녹화한 루틴이에요. 화면이 다르면 참고만 하고 다른 길로 가세요.",
                ),
            )
            append('\n').append(body.trim())
        }
    }
}
