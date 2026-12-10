package com.phoneuse.agent

import com.phoneuse.screen.Bounds

/**
 * One gesture chain: the taps, the smooth scrolls and the field focus a run performed, with the numbers each used.
 *
 * A flow that worked once (tap an option, scroll softly to the form that appeared, focus the field) can be repeated
 * with the same distance, speed and order, so a replayed route lands where it did the first time instead of being
 * rediscovered with different swipes. The controller records into it as it works; a recorded route's note
 * ([note]) and [replay] carry the numbers on.
 */
class GestureChain(private val max: Int = 24) {
    sealed interface Step {
        data class Tap(val x: Int, val y: Int, val long: Boolean = false) : Step
        data class Focus(val x: Int, val y: Int) : Step
        data class Scroll(val direction: String, val fraction: Float, val ms: Long) : Step
    }

    private val steps = ArrayList<Step>()

    fun tap(x: Int, y: Int, long: Boolean = false) = add(Step.Tap(x, y, long))

    fun focus(x: Int, y: Int) = add(Step.Focus(x, y))

    /** A smooth scroll that was actually dispatched; a route replayed from this chain moves the same distance. */
    fun scroll(move: SmoothScroll.Move) = add(Step.Scroll(move.direction, move.fraction, move.ms))

    fun steps(): List<Step> = steps.toList()

    /** The last scroll of the chain, or null when it has none. */
    fun lastScroll(): SmoothScroll.Move? = (steps.lastOrNull { it is Step.Scroll } as? Step.Scroll)?.let {
        SmoothScroll.Move(it.direction, it.fraction, it.ms)
    }

    /**
     * The chain again, as the strokes it ran: a scroll keeps its direction, fraction and duration, a tap is a still
     * finger, a focus is a short press on the field. Empty when the chain is empty.
     */
    fun replay(viewport: Bounds): List<SmoothScroll.Stroke> = steps.map { step ->
        when (step) {
            is Step.Scroll -> SmoothScroll.stroke(viewport, step.direction, step.fraction).let { it.copy(ms = step.ms) }
            is Step.Tap -> SmoothScroll.Stroke(step.x, step.y, step.x, step.y, STILL_MS, "tap", 0f)
            is Step.Focus -> SmoothScroll.Stroke(step.x, step.y, step.x, step.y, STILL_MS, "focus", 0f)
        }
    }

    /** One line for a saved route ("탭 → 스크롤 below 30% · 420ms → 입력"). */
    fun note(): String = steps.joinToString(" → ") { step ->
        when (step) {
            is Step.Scroll -> "스크롤 ${directionWord(step.direction)} ${(step.fraction * 100).toInt()}% · ${step.ms}ms"
            is Step.Focus -> "입력"
            is Step.Tap -> if (step.long) "길게 누르기" else "탭"
        }
    }

    private fun add(step: Step) {
        steps += step
        while (steps.size > max) steps.removeAt(0)
    }

    private fun directionWord(direction: String): String = when (direction) {
        "down" -> "아래"
        "up" -> "위"
        "right" -> "오른쪽"
        else -> "왼쪽"
    }

    private companion object {
        /** A finger held still (a tap or a focus press). */
        const val STILL_MS = 120L
    }
}
