package com.phoneuse.overlay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/**
 * The soft breathing of the dock's dot and the border glow.
 *
 * It used to be an infinite Compose animation, which asks for a new value on every frame of the display: the
 * full-screen border layer and the dock were re-rendered 60 times a second for as long as a step was thinking (most
 * of the time a run is on screen), and that frame work is taken from the app the phone is being operated in. The same
 * look at a few frames a second costs almost nothing, because a pulse this slow has nothing to show between frames.
 *
 * [alpha] is the pure curve (0.5 to 1.0 and back over [periodMs]) so the shape can be checked without a device.
 */
object Pulse {
    /** The dimmest and brightest the pulse goes. */
    const val MIN = 0.5f
    const val MAX = 1.0f

    /** How long one full breath takes. */
    const val PERIOD_MS = 1800L

    /** How often the value is updated: about eight frames a second instead of every frame. */
    const val STEP_MS = 120L

    /** The value at [elapsedMs] into the pulse: [MIN] up to [MAX] and back, evenly. */
    fun alpha(elapsedMs: Long, periodMs: Long = PERIOD_MS): Float {
        if (periodMs <= 0) return MAX
        val phase = ((elapsedMs % periodMs) + periodMs) % periodMs / periodMs.toFloat()
        val triangle = if (phase < 0.5f) phase * 2f else (1f - phase) * 2f
        return MIN + (MAX - MIN) * triangle
    }
}

/** [Pulse.alpha] stepped a few times a second while [active]; still ([Pulse.MAX]) when it is not. */
@Composable
fun rememberSlowPulse(active: Boolean, periodMs: Long = Pulse.PERIOD_MS): Float {
    var value by remember { mutableFloatStateOf(Pulse.MAX) }
    LaunchedEffect(active, periodMs) {
        if (!active) {
            value = Pulse.MAX
            return@LaunchedEffect
        }
        var elapsed = 0L
        while (true) {
            value = Pulse.alpha(elapsed, periodMs)
            delay(Pulse.STEP_MS)
            elapsed += Pulse.STEP_MS
        }
    }
    return value
}
