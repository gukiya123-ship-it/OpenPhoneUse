package com.phoneuse.overlay

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate

/** How the floating button's edge shows a run: nothing, a turning aqua sweep, or a held ring while it is paused. */
internal enum class BubbleGlowMode { NONE, SWEEP, HELD }

/**
 * The floating button's edge light while a task works: one turn of the brand aqua (#00CEC8) around the circle,
 * a comet tail fading behind its head. It is driven by the run itself, not by the overlay windows, so the button
 * keeps it while the run works somewhere else (the chat, an app the agent has not touched yet).
 *
 * The button's disc is aqua itself, so the light is laid on a narrow ink rim ([RIM_WIDTH_FRAC]) that appears with
 * it: the brand aqua reads as light against that rim instead of vanishing into the disc. The rim exists only while
 * a run is shown.
 *
 * The turning only exists in [BubbleGlowMode.SWEEP]: a paused run ([BubbleGlowMode.HELD]) holds one dim, still
 * ring, and a finished run ([BubbleGlowMode.NONE]) draws nothing and animates nothing at all — no frames are left
 * running to spend battery once the work is over.
 */
internal object BubbleGlow {
    /** One turn, slow enough to read as a calm glow rather than a spinner. */
    const val TURN_MS = 2600

    /** The held ring of a paused run, as a share of the turning sweep's strength. */
    const val HELD_ALPHA = 0.45f

    /** The ink rim the light runs on, as a share of the button's width (the outermost band of the disc). */
    const val RIM_WIDTH_FRAC = 0.22f

    /** How much of the rim's ink shows through under the light. */
    const val RIM_ALPHA = 0.78f

    /**
     * The comet: a position around the circle (0..1, the head at 1) and the share of the tint's full strength
     * there. The step at the wrap is the comet's head; the long, dim ramp before it is the tail.
     */
    val STOPS: List<Pair<Float, Float>> = listOf(
        0.00f to 0.00f,
        0.45f to 0.18f,
        0.80f to 0.72f,
        0.97f to 1.00f,
        1.00f to 0.30f,
    )

    /**
     * The rings drawn over the button's edge, widest and faintest first, each as a share of the button's width
     * (so the light fits any size) and its own strength. The last one is the crisp edge line.
     */
    val RINGS: List<GlowRing> = listOf(
        GlowRing(widthFrac = 0.15f, alpha = 0.10f),
        GlowRing(widthFrac = 0.09f, alpha = 0.22f),
        GlowRing(widthFrac = 0.045f, alpha = 1.00f),
    )

    /** What the edge shows for the run's state: no run, a paused one, or one that is working. */
    fun mode(running: Boolean, paused: Boolean): BubbleGlowMode = when {
        !running -> BubbleGlowMode.NONE
        paused -> BubbleGlowMode.HELD
        else -> BubbleGlowMode.SWEEP
    }

    /** Whether this mode turns (and so needs an animation at all). */
    fun turns(mode: BubbleGlowMode): Boolean = mode == BubbleGlowMode.SWEEP

    /** The strength of the whole glow in this mode: the held ring of a pause is dimmer than the sweep. */
    fun strength(mode: BubbleGlowMode): Float = when (mode) {
        BubbleGlowMode.SWEEP -> 1f
        BubbleGlowMode.HELD -> HELD_ALPHA
        BubbleGlowMode.NONE -> 0f
    }
}

/** One ring of [BubbleGlow]: its width as a share of the button and the share of the tint it is drawn with. */
internal data class GlowRing(val widthFrac: Float, val alpha: Float)

/**
 * Draws [mode]'s light over the button's edge, inside a box shaped like the button: an ink rim with the aqua comet
 * running along it. Call it from a box that is clipped to the button's circle so the light follows the same edge.
 * [tint] is the brand aqua; [rim] is the ink the disc is built on (dark in both themes).
 */
@Composable
internal fun BubbleEdgeGlow(mode: BubbleGlowMode, tint: Color, rim: Color) {
    if (mode == BubbleGlowMode.NONE) return
    // The turn exists only while the run works: a paused run holds a still ring (no animation, no frames).
    val turn: State<Float>? = if (BubbleGlow.turns(mode)) {
        rememberInfiniteTransition(label = "bubbleEdge").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(BubbleGlow.TURN_MS, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "bubbleEdgeTurn",
        )
    } else {
        null
    }
    val strength = BubbleGlow.strength(mode)
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind {
                val side = size.minDimension
                val center = Offset(size.width / 2f, size.height / 2f)
                val rimWidth = side * BubbleGlow.RIM_WIDTH_FRAC
                drawCircle(
                    color = rim.copy(alpha = BubbleGlow.RIM_ALPHA),
                    radius = side / 2f - rimWidth / 2f,
                    center = center,
                    style = Stroke(rimWidth),
                )
                // Read in the draw phase: each frame redraws the light without recomposing anything.
                val degrees = turn?.value ?: 0f
                rotate(degrees, pivot = center) {
                    BubbleGlow.RINGS.forEach { ring ->
                        val width = side * ring.widthFrac
                        drawCircle(
                            brush = sweep(tint, ring.alpha * strength),
                            radius = (side / 2f - width / 2f).coerceAtLeast(0f),
                            center = center,
                            style = Stroke(width),
                        )
                    }
                }
            },
    )
}

/** The comet's colours for [tint] at [strength], as a sweep around the box. */
private fun sweep(tint: Color, strength: Float): Brush = Brush.sweepGradient(
    *BubbleGlow.STOPS.map { (at, alpha) -> at to tint.copy(alpha = (alpha * strength).coerceIn(0f, 1f)) }
        .toTypedArray(),
)
