package com.phoneuse.agent

import com.phoneuse.screen.Bounds
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode

enum class GlobalAction { BACK, HOME, RECENTS, NOTIFICATIONS, QUICK_SETTINGS }

/**
 * What the action before a settle was: [ACTION] a touch, key or text (short settle); [APP] an app was opened
 * (a cold start can sit on a quiet splash screen, so it waits longer); [LINK] a link or intent was opened (waits
 * like [APP], but gives up sooner when nothing happens); [SCROLL] a scroll (v0.0.70: the action moved a screen at
 * once, so its own shorter wait — see `ScrollSettle`).
 */
enum class SettleKind { ACTION, APP, LINK, SCROLL }

/** Element [index] of the screen list, drawn at [bounds] (display pixels) on a marked screenshot. */
data class ScreenMark(val index: Int, val bounds: Bounds)

data class AppInfo(val packageName: String, val label: String)

class ServiceUnavailableException : Exception("accessibility service unavailable")

/** An action waited while the user used voice input, so the screen it was aimed at may be gone. */
class ScreenInterruptedException : Exception("screen changed during voice input")

interface DeviceController {
    suspend fun snapshot(): ScreenSnapshot
    suspend fun screenshot(): ByteArray? // JPEG. null on a secure screen

    /**
     * A live-call frame: the screen as it is right now, at most [maxWidth] pixels wide and JPEG-compressed at
     * [quality], so one picture is a few tens of KB rather than a megabyte (see [com.phoneuse.voice.LiveFrame]).
     * null on a screen Android will not let us photograph (FLAG_SECURE), which is also how a withheld screen is
     * kept out of a call.
     */
    suspend fun liveFrame(maxWidth: Int = 1280, quality: Int = 70): ByteArray? = screenshot()

    /** The display size in pixels, read without walking the element tree; null when unknown. */
    fun displaySize(): Pair<Int, Int>? = null
    /** Whether Android permits a capture now. A probe needs no copy of the image. */
    suspend fun canCaptureScreen(): Boolean = screenshot() != null

    /**
     * A screenshot with each of [marks] outlined and labelled with its element number (Set-of-Mark), so the model
     * can match what it sees to the numbered screen list. JPEG; null on a secure screen.
     */
    suspend fun markedScreenshot(marks: List<ScreenMark>): ByteArray? = screenshot()

    /**
     * A screenshot with the pixel coordinate grid drawn on it (see [com.phoneuse.screen.GridLines]), labelled with
     * real screen pixels: for a screen whose element tree is unreadable, a game or a canvas. JPEG; null on a secure
     * screen.
     */
    suspend fun griddedScreenshot(): ByteArray? = markedScreenshot(emptyList())
    suspend fun tap(x: Int, y: Int): Boolean
    suspend fun longPress(x: Int, y: Int): Boolean

    /**
     * Clicks [node] (or its nearest clickable parent) as an accessibility action, with no touch: it works under the
     * overlay that blocks the user's touches, so nothing has to be lifted. False when it cannot; tap instead.
     */
    suspend fun click(node: UiNode, long: Boolean = false): Boolean = false
    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 300): Boolean

    /** A tap ring at (x, y) with nothing pressed: the flash a guide mark leaves where a finger would land. */
    suspend fun ripple(x: Int, y: Int) {
        guide(listOf(com.phoneuse.overlay.GuideItem.ripple(x, y)), replace = false)
    }

    /**
     * Press at (x1, y1), hold, move to (x2, y2) and let go: a list item carried to a new position, a slider handle
     * pulled, an icon moved. False when the gesture cannot run.
     */
    suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 800): Boolean = false

    /** Two fingers around (x, y): spreading apart when [zoomIn] (a map or photo grows), closing in otherwise. */
    suspend fun pinch(x: Int, y: Int, zoomIn: Boolean, durationMs: Long = 400): Boolean = false

    /**
     * Two fingers spreading around (x, y): a map, a photo or a document gets bigger. v0.0.73 offers the two directions
     * as their own tools (`pinch_in` / `pinch_out`), because a model asked to "zoom in" says the direction and forgets
     * the extra argument; both are [pinch] underneath.
     */
    suspend fun pinchOut(x: Int, y: Int, durationMs: Long = 400): Boolean = pinch(x, y, true, durationMs)

    /** Two fingers closing around (x, y): the picture gets smaller. */
    suspend fun pinchIn(x: Int, y: Int, durationMs: Long = 400): Boolean = pinch(x, y, false, durationMs)

    /**
     * Draws [items] over the app's screen without taking a touch (v0.0.73): boxes with numbers, arrows, underlines
     * and tap rings, so the assistant can point at a control the user should press. A controller with no such layer
     * says false and the step is answered as one that pointed nowhere.
     */
    suspend fun guide(items: List<com.phoneuse.overlay.GuideItem>, replace: Boolean = true): Boolean = false

    /** Takes the guide marks down. */
    fun clearGuide() = Unit

    /**
     * Whether the flicker-free live capture is available right now (v0.0.80): Android 14+ with the accessibility
     * service connected can photograph the app's own window, so the click-through ink and dock stay out of the
     * picture without being hidden. When true the live call does not slow down while a task runs.
     */
    fun windowCaptureReady(): Boolean = false

    /** When the screen last changed (accessibility event time, uptime ms), for the live call's frame timer. 0 = unknown. */
    fun lastScreenEventAt(): Long = 0L

    /** The package of the app in front, read cheaply from the window list; null when unknown. */
    fun activePackageName(): String? = null
    /** Fit both contacts on the live display before their actual starting points are checked. */
    fun planRotate(x: Int, y: Int, degrees: Int, spreadPx: Int? = null): TwoFingerGesture? = null
    fun planTwoFingerSwipe(x1: Int, y1: Int, x2: Int, y2: Int): TwoFingerGesture? = null
    suspend fun executeTwoFinger(plan: TwoFingerGesture, durationMs: Long): Boolean = false
    suspend fun setText(node: UiNode, text: String): Boolean
    suspend fun imeEnter(node: UiNode): Boolean

    /** direction: "up"|"down"|"left"|"right". A null node swipes across the screen center. */
    suspend fun scroll(node: UiNode?, direction: String): Boolean

    /**
     * Scrolls smoothly [direction] while reading the screen itself, until [query] matches something on it, the list
     * stops moving, or [maxSwipes] is used (see [ScrollUntil]). No model call happens between swipes: the list is
     * searched on the phone and the search stops on the item, so the model's next step can tap it. A controller
     * with a faster read or a scan-sized swipe overrides this.
     */
    suspend fun scrollUntil(
        query: ScrollUntil.Query,
        direction: String = "down",
        maxSwipes: Int = ScrollUntil.DEFAULT_MAX_SWIPES,
    ): ScrollUntil.Result = ScrollUntil.run(
        query = query,
        direction = direction,
        maxSwipes = maxSwipes,
        read = { TreeCompressor.compress(snapshot()) },
        swipe = { scroll(null, direction) },
    )

    /**
     * How the last smooth scroll moved: the share of the viewport (58%-68%) and the duration (110-150 ms) it used,
     * so a recorded route repeats it instead of guessing. Null when no smooth scroll ran.
     */
    fun lastScroll(): SmoothScroll.Move? = null

    /**
     * Brings [node] into the safe middle of the screen with smooth swipes before it is tapped or typed into, so no
     * tap lands on a guessed point of an element that is off-screen. True when it is there now (or when this
     * controller cannot scroll, so the caller goes ahead anyway).
     */
    suspend fun reveal(node: UiNode): Boolean = true

    /** The gesture chain of this run so far (taps, smooth scrolls, field focus), for a route note or a replay. */
    fun gestureChain(): GestureChain? = null
    suspend fun globalAction(action: GlobalAction): Boolean
    /** [fresh] starts the app over at its start screen instead of resuming wherever it was last left. */
    suspend fun launchApp(packageName: String, fresh: Boolean = false): Boolean
    suspend fun openUri(uri: String): Boolean
    suspend fun installedApps(): List<AppInfo>
    suspend fun waitForIdle(timeoutMs: Long = 3000)

    /** Whether the phone is playing sound or in a call right now: a run's result can be that the user stays with it. */
    fun playingOrInCall(): Boolean = false

    /**
     * After an action: waits until the UI settles (first UI event, then a short quiet or a stable tree; capped).
     * [baseline] is the compressed text of the screen the action was aimed at, or null; [kind] what the action
     * was. Returns how the wait ended, for the step timing log.
     */
    suspend fun settleAfterAction(baseline: String?, kind: SettleKind = SettleKind.ACTION): String {
        waitForIdle()
        return "idle"
    }

    /**
     * A shorter settle for a speculative step: it returns at the first quiet point and reports how long the full
     * settle could still have lasted, so the loop can keep watching the screen while the model thinks (see
     * [ScreenWatch]). The default waits the full settle and leaves nothing to watch.
     */
    suspend fun settleQuick(baseline: String?, kind: SettleKind = SettleKind.ACTION): QuickSettle =
        QuickSettle(settleAfterAction(baseline, kind), 0)

    /** The hash of the screen text the model would see now, read without waiting; null when unknown. */
    suspend fun screenHash(): Int? = null

    /**
     * The live screen's digits-stripped fingerprint (see [ScreenJournal.fingerprint]) for [screenHash]'s caller,
     * read without waiting; null when this controller cannot read one that way (the caller falls back to
     * [snapshot]). It must not consume or record the screen read the model is about to get.
     */
    suspend fun liveFingerprint(): Int? = null

    /** Times the user took the screen over (dock voice input); a change means element indices are stale. */
    fun interruptions(): Int = 0

    /**
     * Whether the phone-control service (accessibility) is connected right now (v0.0.78). False means every screen
     * tool would fail: the loop then tells the model the real cause instead of letting it guess one.
     */
    fun deviceReady(): Boolean = true
}
