package com.phoneuse.agent

import com.phoneuse.screen.CandidateBoxes
import com.phoneuse.screen.CompressedScreen

/**
 * Settings "모델에 보내는 화면 내용" — the adaptive (auto) screenshot mode: when a step's answer carries the screen
 * picture beside the numbered element list.
 *
 * [AUTO] is the default. A step pays for no image unless the picture is what decides it: a screen the element list
 * cannot carry (a web view, a map, an image or a video, a canvas, a screen still loading) or a tap that changed
 * nothing [CandidateBoxes.UNCHANGED_TRIGGER] times. The model can still ask for the picture itself at any step
 * (the screenshot tool, or get_screen with screenshot=true). [ALWAYS] sends it every step, [OFF] sends none at all
 * (text only: the screenshot tool refuses, so the privacy promise holds).
 *
 * The three settings live where the old on/off switch did ([com.phoneuse.app.SettingsStore]), and the old stored
 * names are read as their nearest new mode.
 */
enum class ScreenshotMode {
    AUTO, ALWAYS, OFF;

    /** Settings "항상 켜짐" or "자동": a picture may be sent at all. */
    val sendsScreenshots: Boolean get() = this != OFF

    companion object {
        /** A fresh install, and a stored value this build does not know. */
        val DEFAULT = AUTO
    }
}

/**
 * Whether one screen read carries the picture, and whether the element list alone is a poor guide to the screen.
 *
 * Pure, so it is tested on the JVM: the executor asks it for every answer it builds (see
 * [ToolExecutor.screenResult]) and the picture it adds is [CandidateBoxes]' pixel grid where the boxes are given.
 */
object ScreenshotPolicy {
    /**
     * A screen the element list cannot carry, so the picture is what the model has to act by:
     *  - the list is empty (an image-only or drawn screen the accessibility tree does not describe at all),
     *  - a tap changed nothing [CandidateBoxes.UNCHANGED_TRIGGER] times in a row (the list cannot say what to tap),
     *  - many nodes but almost no nameable control (a web view, a map, a canvas that draws its own buttons), or
     *  - nothing on the screen can be named at all (an image, a photo, a video, a screen still loading).
     * Never on a withheld screen: the picture would be of nothing.
     */
    fun treeIsThin(screen: CompressedScreen, unchangedStreak: Int): Boolean {
        if (screen.captureBlocked) return false
        if (screen.elements.isEmpty()) return true
        if (CandidateBoxes.needed(screen, unchangedStreak)) return true
        return CandidateBoxes.labelled(screen) == 0
    }

    /**
     * Whether this step's answer carries a screenshot. [requested] is the model asking for it itself (the screenshot
     * tool, get_screen with screenshot=true, or a pixel grid), which [ScreenshotMode.AUTO] honours at that step and
     * [ScreenshotMode.OFF] never does.
     */
    fun attach(
        mode: ScreenshotMode,
        screen: CompressedScreen?,
        unchangedStreak: Int,
        requested: Boolean = false,
        /** The next move is plainly obvious (see SimpleStep): the list alone is enough and the picture is skipped. */
        simple: Boolean = false,
    ): Boolean = when (mode) {
        ScreenshotMode.ALWAYS -> true
        ScreenshotMode.OFF -> false
        // On the default (auto) a plain step goes text-only: the picture is for the screen the list cannot carry.
        // A screen the list cannot carry keeps its picture whatever the step looked like; a plain step on a clean
        // screen goes text-only (the list alone carries it).
        ScreenshotMode.AUTO -> requested || (screen != null && treeIsThin(screen, unchangedStreak))
    }
}
