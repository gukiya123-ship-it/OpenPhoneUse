package com.phoneuse.agent

import com.phoneuse.screen.CandidateBoxes
import com.phoneuse.screen.CompressedScreen

/**
 * Settings "모델에 보내는 화면 내용" — the adaptive (auto) screenshot mode: when a step's answer carries the screen
 * picture beside the numbered element list.
 *
 * [AUTO] is the default, and since v0.0.58 it sends the picture at **every** step a screen was read on: the model the
 * user chose judges from the picture and the element list together, the way a person looking at the phone would. v0.0.54
 * made perfect sense on paper and was wrong in practice — an ordinary app screen (KakaoTalk, Settings, Coupang) has
 * enough named controls for the accessibility tree to look "rich", so the run went text-only for almost every step, and
 * the model answered over a screen it had never seen ("개멍청해진 이유"). [OFF] sends none at all (text only: the
 * screenshot tool refuses, so the privacy promise holds); [ALWAYS] is kept for a stored value of the old build.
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
     * A screen the element list cannot carry, so the list alone would leave the model guessing:
     *  - the list is empty (an image-only or drawn screen the accessibility tree does not describe at all),
     *  - a tap changed nothing [CandidateBoxes.UNCHANGED_TRIGGER] times in a row (the list cannot say what to tap),
     *  - many nodes but almost no nameable control (a web view, a map, a canvas that draws its own buttons), or
     *  - nothing on the screen can be named at all (an image, a photo, a video, a screen still loading).
     * Never on a withheld screen: the picture would be of nothing.
     *
     * Still used for the numbered candidate boxes and the pixel grid; the picture itself no longer waits for it (see
     * [attach]).
     */
    fun treeIsThin(screen: CompressedScreen, unchangedStreak: Int): Boolean {
        if (screen.captureBlocked) return false
        if (screen.elements.isEmpty()) return true
        if (CandidateBoxes.needed(screen, unchangedStreak)) return true
        return CandidateBoxes.labelled(screen) == 0
    }

    /**
     * Whether this step's answer carries a screenshot. [requested] is the model asking for it itself (the screenshot
     * tool, get_screen with screenshot=true, or a pixel grid), which every mode but [ScreenshotMode.OFF] honours.
     *
     * v0.0.58: [ScreenshotMode.AUTO] attaches it on every step where a screen was read — no step is "too plain" to
     * deserve the picture (the skip a brief called "화면을 안 보고 판단"). Only a withheld screen is never pictured.
     */
    fun attach(
        mode: ScreenshotMode,
        screen: CompressedScreen?,
        unchangedStreak: Int,
        requested: Boolean = false,
    ): Boolean = when (mode) {
        ScreenshotMode.ALWAYS -> true
        ScreenshotMode.OFF -> false
        // The default: the picture goes with the tree on every step. A withheld screen is checked by the capture
        // itself ([ToolExecutor.checkedScreen]), which never publishes a picture of one.
        ScreenshotMode.AUTO -> screen != null && !screen.captureBlocked
    }
}
