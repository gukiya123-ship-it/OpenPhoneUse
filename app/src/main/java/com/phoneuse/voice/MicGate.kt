package com.phoneuse.voice

import android.media.AudioManager

/**
 * Whether the microphone may be opened right now.
 *
 * It used to be read from [AudioManager.getActiveRecordingConfigurations]: any configuration listed meant the mic
 * was someone else's, and our own lingering one was forgiven for only 1.5 seconds. On a Galaxy, One UI and the
 * phone's own always-on listener keep entries in that list whether or not anything records, so the loop could sit
 * in "another app is recording" forever and the phrase never worked.
 *
 * So the decision now rests on what can end: a call in progress, and the engine's own ERROR_AUDIO from a session
 * that could not record (a cool-down, then a new attempt). A stale entry can no longer wedge the listener, and a
 * microphone that was really busy is picked up again by itself a couple of seconds later.
 */
internal object MicGate {

    fun free(audioMode: Int?, listening: Boolean, blockedUntil: Long, now: Long): Boolean {
        // Our own session holds it, which is the normal case while listening.
        if (listening) return true
        if (audioMode == AudioManager.MODE_IN_CALL || audioMode == AudioManager.MODE_IN_COMMUNICATION) return false
        return now >= blockedUntil
    }
}
