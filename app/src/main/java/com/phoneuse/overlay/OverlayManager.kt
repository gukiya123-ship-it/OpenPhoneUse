package com.phoneuse.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.phoneuse.app.AppGraph
import com.phoneuse.app.ThemeMode
import com.phoneuse.app.voiceLanguageNow
import com.phoneuse.screen.Bounds
import com.phoneuse.service.OverlayHooks
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.chat.PanelDraft
import com.phoneuse.ui.theme.PhoneUseTheme
import com.phoneuse.ui.theme.isDark
import com.phoneuse.voice.speechLanguageTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * Three accessibility-overlay windows, bottom to top: touch blocker, border glow, steering dock.
 * The dock's own 🎤 panel (see [DockVoice]) is drawn inside the dock window, above its card, so the keyboard,
 * the listening panel and the working card stay on screen together. All window mutations happen on the main
 * thread.
 */
class OverlayManager(private val service: PhoneUseAccessibilityService) : OverlayHooks, CardSink {

    override val state = MutableStateFlow(AgentUiState())

    /** Bumped to ask the dock to drop text-field focus; the dock clears focus on every change. */
    private val focusClears = MutableStateFlow(0)

    var onStop: () -> Unit = {}
    var onSteer: (String) -> Boolean = { false }
    /** The 우선 chip on the working field: the words become an urgent task, the run is held and comes back after it. */
    var onPriority: (String) -> Boolean = { false }
    /** Pause the run; the overlay then shows Resume and the screen is the user's again. */
    var onPause: () -> Unit = {}
    var onResume: () -> Unit = {}
    /** A hand on the phone: hold the run where it is, without calling it Paused. True when this started the hold. */
    var onHoldPause: () -> Boolean = { false }
    /** The hand is gone (or the caret left the dock's field): the run goes on. An explicit Pause stays. */
    var onHoldResume: () -> Unit = {}
    override var onCardResult: (id: Long, result: String) -> Boolean = { _, _ -> false }
    override var onClosed: () -> Unit = {}

    /**
     * Tells the floating button (a window of its own, outside a run) whether the run is operating the phone and
     * whether a screen is being captured, so it can step out of the agent's way and out of its screenshots.
     */
    var onBubbleState: (busy: Boolean, capturing: Boolean) -> Unit = { _, _ -> }

    @Volatile
    override var isClosed = false
        private set

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val displayManager = service.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val main = Handler(Looper.getMainLooper())
    private val owner = OverlayLifecycleOwner()

    private var blocker: View? = null
    private var border: ComposeView? = null
    private var dock: ComposeView? = null
    /** The call's small button at the very top, so a call stays reachable while the assistant works. */
    private var callPill: ComposeView? = null
    private var blockerParams: WindowManager.LayoutParams? = null
    private var borderParams: WindowManager.LayoutParams? = null
    private var dockParams: WindowManager.LayoutParams? = null
    private var dockFitInsets = 0

    @Volatile
    private var shown = false
    private var blocking = true
    private var inputFocusable = false

    /** Follows the card on screen (see [show]): its appearance changes the dock window's focus. */
    private var cardWatch: Job? = null

    /**
     * The card the user folded away with Back: the dock shows its one-line bar instead, and the run keeps waiting
     * for the answer behind it ([DockContent] opens it again on a tap). Compared by id, so the next card starts
     * open and a stale id means nothing.
     */
    private val foldedCard = MutableStateFlow<Long?>(null)

    /** The user's finger is in the dock's field (or was, until they sent or closed the keyboard). */
    private var inputTyping = false

    /** A finger (or a caret) holds the run for a moment, so the agent's next step never lands under it. */
    private val touchHold = TouchHold()
    private val holdResume = Runnable { if (touchHold.due(android.os.SystemClock.uptimeMillis())) onHoldResume() }

    /** The dock window's own dictation: its panel is drawn with the dock, so nothing has to disappear for it. */
    private val voiceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dockVoice = DockVoice(
        scope = voiceScope,
        onSpeech = { words -> panelDraft?.appendSpeech(words) },
        onRefinedSpeech = { spoken, polished -> panelDraft?.refineSpeech(spoken, polished) },
        hasMic = {
            service.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        },
        language = { speechLanguageTag(AppGraph.voiceLanguageNow(), java.util.Locale.getDefault()) },
        makeDictation = { onText, onPartial, onInterrupted, onAudioActivity, onRefined ->
            voiceDictation(service, onText, onPartial, onInterrupted, onAudioActivity, onRefined)
        },
    )

    private var handoffId: Long? = null
    private var handoffAtBottom = false

    /** How far (px) the dock was lifted out of the navigation bar (see [fitDockAboveNavBar]); 0 when it clears it. */
    private var dockLift = 0

    private var movedFrom: Bounds? = null
    private var handoffWindows = HandoffWindows()
    private var handoffSize by mutableStateOf<IntSize?>(null)
    private var passDepth = 0
    private var dockHideDepth = 0
    private var captureDepth = 0

    /** What was last pushed to the window manager (see [DockWindowPlan]); null = the windows are not laid out yet. */
    private var appliedWindows: DockWindowPlan.Applied? = null

    /** Uptime of the agent's last own action inside the app; the events just after it are not the user's touch. */
    @Volatile
    private var agentActionAt = 0L

    /** The agent's last own scroll: a fling keeps sending scroll events long after the swipe itself ended. */
    @Volatile
    private var agentScrollAt = 0L

    private var closing = false
    private var panelDraft: PanelDraft? = null

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (shown) relayout()
        }
    }

    /**
     * Adds the overlay's windows. Throws when the system refuses them (BadTokenException while the service is
     * between connections); then nothing stays added and a later show() tries again.
     */
    fun show(conversationId: Long? = null) = onMain {
        if (shown || isClosed) return@onMain
        shown = true
        closing = false
        owner.resume()
        try {
            addWindows(conversationId)
        } catch (e: RuntimeException) {
            hide()
            throw e
        }
        // A card on screen changes what the dock's window may do (it becomes focusable so Back reaches it, see
        // onDockBack), and the card is set by the user gate rather than through applyState — so watch its id.
        cardWatch = voiceScope.launch {
            state.map { it.card?.id }.distinctUntilChanged().collect { onMain { applyState() } }
        }
    }

    private fun addWindows(conversationId: Long?) {
        val bp = fullScreenParams(touchable = false)
        fitBlockerAboveNavBar(bp)
        // The blocker is a full-screen window that takes no touch at all (see DockLayers.blockerTouchable): the user
        // keeps the screen while a task works. Their touch is noticed from the accessibility events the app's own
        // controls send (see onUserInteraction), which hold the run for a moment and then let it go on by itself.
        val blockerView = View(service)
        wm.addView(blockerView, bp)
        blocker = blockerView
        blockerParams = bp

        val gp = fullScreenParams(touchable = false)
        val borderView = composeView {
            val s by state.collectAsState()
            val marks by touches.collectAsState()
            val spot by actions.collectAsState()
            BorderGlow(s.phase)
            ActionSpotLayer(spot)
            TouchMarks(marks)
        }
        wm.addView(borderView, gp)
        border = borderView
        borderParams = gp

        val dp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            DOCK_BASE_FLAGS or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Fixed at the bottom centre of the screen, over the home bar: the dock is where the field was in the
            // chat, and it never sits anywhere else (see fitDockAboveNavBar for the navigation bar).
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            @Suppress("DEPRECATION") // the replacement (setFitInsetsTypes) does not cover IME resizing on API 30
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            // The dock stops at the system bars: the home, back and recents buttons (and the gesture bar) stay the
            // user's, and the keyboard can take the bottom of the screen without the dock sliding under it.
            fitInsetsTypes = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            // v0.0.56: clear of the bar from the first frame, before any measurement. The dock is placed at the bottom
            // edge, so until it is laid out and measured it could sit over the home/back buttons even though
            // [fitDockAboveNavBar] lifts it later; starting one bar-height up means the navigation buttons are never
            // covered, on every device, from the moment the dock appears (the owner: "항상 홈·뒤로가기 버튼을 누를 수 있게").
            y = runCatching {
                wm.currentWindowMetrics.windowInsets
                    .getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
            }.getOrDefault(0)
            title = "PhoneUse dock"
        }
        val draft = PanelDraft(conversationId)
        panelDraft = draft
        val dockView = composeView {
            val s by state.collectAsState()
            val folded by foldedCard.collectAsState()
            val clears by focusClears.collectAsState()
            val voice by dockVoice.state.collectAsState()
            // The dock's call chip says whether a call is already up, and the chip stays usable while one is.
            val call by com.phoneuse.voice.CallSession.state.collectAsState()
            val handoff = s.card as? DockCard.HandOff
            SideEffect { setHandoff(handoff?.id) }
            DockContent(
                state = s,
                foldedCardId = folded,
                onUnfold = {
                    foldedCard.value = null
                    applyState()
                },
                draft = draft.value,
                onDraftChange = { draft.value = it },
                focusClears = clears,
                onStop = { onStop() },
                onSubmit = { card ->
                    // The card the field belonged to may already be gone: an answer that arrived elsewhere, the next
                    // question, or the run's end. The words are never dropped for that — they go to the run.
                    // A run that is already folding the dock away (its last words are being written) takes them as
                    // its next message instead of refusing them: the field must never be left holding text that
                    // says "send again when the task finishes" while the task has, in fact, finished.
                    if (!shown) {
                        false
                    } else {
                        draft.submit { text ->
                            submitFromDock(
                                card = card,
                                shown = state.value.card,
                                text = text,
                                paused = state.value.paused,
                                answer = onCardResult,
                                steer = onSteer,
                                resumeWith = { t -> submitWhilePaused(t) },
                            )
                        }
                    }
                },
                onPriority = { text -> draft.submit { t -> onPriority(t) } },
                onCardResult = { id, result -> onCardResult(id, result) },
                onInputFocus = { setInputFocus(it) },
                onVoice = { toggleVoice() },
                voice = voice.takeIf { it.active },
                onVoiceDone = { dockVoice.toggle() },
                onVoiceCancel = { dockVoice.cancel() },
                onVoiceRetry = { dockVoice.start() },
                onVoiceClear = { dockVoice.clear() },
                onMoveHandoff = {
                    if (handoff != null && state.value.card == handoff) moveHandoff()
                },
                handoffSize = handoffSize,
                onPause = { onPause() },
                onResume = { onResume() },
                onCall = { startOrShowCall() },
                callActive = call.active,
            )
        }
        // Back while the dock holds the keys: the keyboard and the field's focus first, then the card folds
        // (see onDockBack). Only a window with input focus receives keys, and the dock has that while a card is up
        // or the field is being typed in; otherwise Back stays the app's.
        dockView.setOnKeyListener { _, keyCode, event ->
            if (keyCode != KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
            // The down only says a Back is coming; the up decides what it did.
            if (event.action == KeyEvent.ACTION_DOWN) return@setOnKeyListener true
            onDockBack()
        }
        wm.addView(dockView, dp)
        dock = dockView
        dockParams = dp
        dockFitInsets = dp.fitInsetsTypes
        dockView.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) positionHandoff()
            // Measured, not assumed: a device that lays the overlay inside the navigation bar is corrected here.
            fitDockAboveNavBar()
        }

        // The call stays one tap away while the assistant works in another app: a small pill at the very top of the
        // screen (under the status bar) with the microphone and the end of the call. It draws nothing when no call
        // is on, so it costs no touch target then.
        val cp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dpToPx(4).toInt()
            fitInsetsTypes = WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
            title = "PhoneUse call"
        }
        val pillView = composeView {
            val call by com.phoneuse.voice.CallSession.state.collectAsState()
            com.phoneuse.ui.voice.CallPill(
                state = call,
                onMute = { com.phoneuse.voice.CallSession.toggleMute() },
                onStop = { com.phoneuse.voice.CallSession.stopSpeaking() },
                onEnd = { com.phoneuse.voice.CallSession.stop() },
            )
        }
        wm.addView(pillView, cp)
        callPill = pillView

        displayManager.registerDisplayListener(displayListener, main)
        applyState()
    }

    fun hide() = onMain {
        if (!shown) return@onMain
        shown = false
        cardWatch?.cancel()
        cardWatch = null
        displayManager.unregisterDisplayListener(displayListener)
        for (v in listOfNotNull(dock, border, blocker, callPill)) runCatching { wm.removeView(v) }
        dock = null
        callPill = null
        border = null
        blocker = null
        blockerParams = null
        borderParams = null
        dockParams = null
        inputFocusable = false
        inputTyping = false
        dockLift = 0
        appliedWindows = null
        foldedCard.value = null
        main.removeCallbacks(holdResume)
        touchHold.cancel()
        actions.value = null
        touches.value = emptyList()
        // Words heard but not yet finished go into the draft before it is handed to the conversation.
        dockVoice.interrupt()
        panelDraft?.close()
        panelDraft = null
        handoffId = null
        handoffWindows = HandoffWindows()
        handoffSize = null
        owner.pause()
        // The floating button is usable again the moment no run owns the screen.
        onBubbleState(false, false)
    }

    /** On a normal return to chat let the current phrase finish before taking its microphone away. */
    suspend fun finishInput(runJob: Job) {
        closing = true
        dockVoice.finishForRun(runJob)
    }

    /**
     * The dock's 🎤: a dictation in the dock's own window, so its panel is drawn above the keyboard with the
     * working card above it and nothing on screen has to disappear.
     */
    private fun toggleVoice() = onMain {
        if (!shown || closing) return@onMain
        dockVoice.toggle()
    }

    /** Final teardown: fails any open card request, hides the windows and ends the lifecycle for good. */
    fun destroy() {
        if (!isClosed) {
            isClosed = true
            onClosed()
        }
        onMain {
            hide()
            owner.destroy()
        }
        voiceScope.cancel()
    }


    /**
     * Text the user typed on the paused dock: it is queued as their next instruction, and the run is resumed so it
     * re-reads the screen in front of them and carries on with it. False when the run already ended (the text then
     * stays in the field).
     */
    private fun submitWhilePaused(text: String): Boolean {
        if (!onSteer(text)) return false
        onResume()
        return true
    }

    /** The run holds for the user: the state says so and the screen is theirs again (no touch blocker). */
    fun setPaused(paused: Boolean) = onMain {
        // Going on: the instruction field must not keep window focus (and the keyboard) over the app it works in.
        if (!paused) dropInputFocus()
        state.value = state.value.copy(paused = paused)
        blocking = !paused
        applyState()
    }

    /** False while the user drives the phone themselves (hand-off). */
    override fun setBlocking(enabled: Boolean) = onMain {
        blocking = enabled
        applyState()
    }

    override suspend fun <T> passThrough(starts: List<Pair<Int, Int>>, block: suspend () -> T): T {
        if (!shown) return block()
        var hidesDock = false
        var entered = false
        var changed = DockWindowPlan.Changes(false, false, false)
        try {
            // Not cancellable: the increment and the finally below must stay balanced.
            withContext(NonCancellableMain) {
                // The field keeps its focus and the keyboard: a tap Daisy makes elsewhere on the screen must not pull
                // the caret out of the user's hands. Only the dock's touch flag changes, for this gesture.
                hidesDock = starts.any { (x, y) -> isInDock(x, y) }
                passDepth++
                if (hidesDock) dockHideDepth++
                entered = true
                changed = applyState()
            }
            // Only a window that really changed has to reach the screen before the gesture: a tap that changes no
            // flag used to wait for two frames and a fixed delay anyway, on every gesture of every step.
            awaitApplied(changed)
            return block()
        } finally {
            if (entered) {
                withContext(NonCancellableMain) {
                    passDepth = (passDepth - 1).coerceAtLeast(0)
                    if (hidesDock) dockHideDepth = (dockHideDepth - 1).coerceAtLeast(0)
                    // Its events may still arrive after the gesture returned: those are not the user's touch either.
                    agentActionAt = android.os.SystemClock.uptimeMillis()
                    // A gesture that scrolled keeps sending scroll events while the list glides: cover the fling too.
                    agentScrollAt = agentActionAt
                    applyState()
                }
            }
        }
    }

    override suspend fun <T> hiddenForCapture(block: suspend () -> T): T {
        if (!shown) return block()
        var entered = false
        var changed = DockWindowPlan.Changes(false, false, false)
        try {
            withContext(NonCancellableMain) {
                captureDepth++
                entered = true
                changed = applyState()
            }
            // The dock and glow must be gone from the screen, not just marked hidden: wait for their next frame.
            // A capture inside another one changed nothing, so it has nothing to wait for.
            awaitApplied(changed)
            return block()
        } finally {
            if (entered) {
                withContext(NonCancellableMain) {
                    captureDepth = (captureDepth - 1).coerceAtLeast(0)
                    applyState()
                }
            }
        }
    }

    /**
     * Waits until a window's new state reached the screen: its next frame is committed (the window was laid out with
     * it), then one more frame for input to follow. A fixed delay was not enough on a busy phone: the gesture landed on
     * a window that had been told to stop taking touches but had not yet, and was lost while the step reported success.
     *
     * Nothing is waited for when no window changed: that wait (two frames and a fixed delay) was the most expensive
     * part of an ordinary gesture, and there was nothing for it to wait for.
     */
    private suspend fun awaitApplied(changed: DockWindowPlan.Changes) {
        val views = ArrayList<View>(3)
        if (changed.blocker) blocker?.let { views += it }
        // A tap under the dock (a bottom bar's Delete, a camera shutter) also waits for the dock to stop taking
        // touches; waiting for the blocker alone let the gesture land on the dock and vanish while reporting OK.
        if (changed.dock) dock?.let { views += it }
        if (changed.border) border?.let { views += it }
        if (views.isEmpty()) return
        awaitFramesCommitted(views)
        delay(APPLY_DELAY_MS)
    }

    /** Waits (at most [APPLIED_TIMEOUT_MS]) until each of [views] committed its next frame. */
    private suspend fun awaitFramesCommitted(views: List<View>) {
        if (views.isEmpty()) return
        withTimeoutOrNull(APPLIED_TIMEOUT_MS) {
            for (v in views) {
                suspendCancellableCoroutine<Unit> { cont ->
                    onMain {
                        v.viewTreeObserver.registerFrameCommitCallback { if (cont.isActive) cont.resume(Unit) }
                        v.invalidate()
                    }
                }
            }
        }
    }

    /** Touch marks the border layer draws (see [TouchMarks]); each removes itself after [TOUCH_MARK_MS]. */
    val touches = MutableStateFlow<List<TouchMark>>(emptyList())
    private var touchIds = 0L

    override fun showTouch(x: Int, y: Int, x2: Int?, y2: Int?, long: Boolean) {
        // v0.0.84: the task viewer draws the same pointer on its own picture of the screen.
        com.phoneuse.service.WorkFrameStore.publishTouch(x, y, x2, y2, long)
        if (JoyOverlay.active()) {
            JoyOverlay.point(x2 ?: x, y2 ?: y, x2 == null, if (x2 == null) 100 else 200)
            return
        }
        onMain {
            if (!shown) return@onMain
            val mark = TouchMark(++touchIds, x, y, x2, y2, long)
            touches.value = touches.value + mark
            main.postDelayed({ touches.value = touches.value - mark }, TOUCH_MARK_MS + if (long) 300 else 0)
        }
    }

    /** The element being acted on, drawn on the border layer for [ACTION_SPOT_MS]. */
    val actions = MutableStateFlow<ActionSpot?>(null)
    private var spotIds = 0L

    override fun showAction(bounds: Bounds?, label: String?, verb: String?) {
        if (JoyOverlay.active() && verb != null) JoyOverlay.caption(verb)
        bounds?.let { com.phoneuse.service.WorkFrameStore.publishAction(it.left, it.top, it.right, it.bottom, label, verb) }
        onMain {
            if (!shown) return@onMain
            val spot = ActionSpot(++spotIds, bounds ?: return@onMain, label, verb)
            actions.value = spot
            main.postDelayed({ if (actions.value?.id == spot.id) actions.value = null }, ACTION_SPOT_MS)
        }
    }

    override suspend fun releaseInputFocus() {
        if (!shown) return
        val changed = withContext(NonCancellableMain) { dropInputFocus() }
        if (changed) delay(APPLY_DELAY_MS)
    }

    /** Main thread. Makes the dock non-focusable again and clears its text-field focus. True if it was focusable. */
    private fun dropInputFocus(): Boolean {
        // Never mid-word: while the user is typing, a step of the run leaves their field (and keyboard) alone. The
        // focus goes back when they send or close the keyboard, which the dock reports itself (setInputFocus).
        if (inputTyping) return false
        focusClears.value++
        if (!inputFocusable) return false
        inputFocusable = false
        applyState()
        return true
    }

    private fun isInDock(x: Int, y: Int): Boolean {

        val d = dock ?: return false
        if (d.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        d.getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + d.width, loc[1] + d.height).contains(x, y)
    }

    /**
     * Back pressed while the dock has the keys (a card on screen, or the field's keyboard up): the keyboard and the
     * field's focus go first, exactly as Back behaves anywhere in Android; the next Back folds the card to the
     * dock's one-line bar (the run keeps waiting for the answer, and a tap opens it again); a Back with nothing to
     * fold is the app's, so the user is never trapped in the dock. Main thread.
     */
    private fun onDockBack(): Boolean {
        if (!shown) return false
        if (inputFocusable || inputTyping) {
            focusClears.value++
            if (inputFocusable) {
                inputFocusable = false
                applyState()
            }
            return true
        }
        val card = state.value.card ?: return false
        if (foldedCard.value == card.id) return false
        foldedCard.value = card.id
        focusClears.value++
        applyState()
        return true
    }

    private fun setInputFocus(focused: Boolean) {
        if (focused && state.value.card is DockCard.HandOff) return
        inputTyping = focused
        // The caret in the field is a hand on the phone too: the next step waits until the user sends or closes it.
        if (focused) holdStart() else holdRelease()
        if (inputFocusable == focused) return
        inputFocusable = focused
        applyState()
    }

    /** The user's finger or caret went down: hold the run at its next step, and keep the hold through re-touches. */
    private fun holdStart() {
        main.removeCallbacks(holdResume)
        if (touchHold.down(android.os.SystemClock.uptimeMillis())) onHoldPause()
    }

    /** The hand is gone: the run goes on after the grace, unless the user pressed Pause in the meantime. */
    private fun holdRelease() {
        val at = touchHold.up(android.os.SystemClock.uptimeMillis()) ?: return
        main.postDelayed(holdResume, (at - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L))
    }

    /**
     * The user touched the app the run is working in: hold it at its next step and start the grace again, so that a
     * scroll or a few taps keep the run waiting and it goes on by itself once the hand leaves (see [TouchHold]).
     *
     * The touch is not seen as a finger on a window - the blocker takes none (see [DockLayers.blockerTouchable]) so
     * the app gets it - but from the accessibility events that touch makes in the app's own controls. The agent's own
     * gestures make the same events, so anything inside a pass-through gesture, or just after one, is not the user.
     */
    fun onUserInteraction(packageName: String?, type: Int) {
        if (!shown || closing || captureDepth > 0) return
        if (type !in USER_TOUCH_EVENTS) return
        // Our own dock, its sheet and the system's windows are not the app's screen.
        if (packageName == null || packageName == service.packageName) return
        onMain {
            if (!shown || closing || !blocking) return@onMain
            val now = android.os.SystemClock.uptimeMillis()
            // A scroll keeps sending events while the list glides, well after the agent's swipe ended: those are the
            // agent's (it caused the fling), and counting one as a hand on the phone stopped the run for the whole
            // grace at every scroll step (see [TouchTail]).
            val scrolling = type == android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SCROLLED
            if (TouchTail.isAgentEvent(now, scrolling, agentActionAt, agentScrollAt, passDepth)) return@onMain
            // The hand went on the phone: a menu the floating button unfolded folds away, as an outside tap did.
            service.bubble?.onOutsideTap()
            // The run is held from this touch and the grace counts from it, so a scroll keeps it waiting and it goes
            // on by itself once the hand leaves (explicit Pause is the user's to keep; see TouchHold).
            if (touchHold.touch(now)) onHoldPause()
            main.removeCallbacks(holdResume)
            main.postDelayed(holdResume, TouchHold.GRACE_MS)
        }
    }

    /**
     * The agent itself just acted inside the app (typed, pressed a key, used an accessibility action): the events that
     * follows are not the user's touch, so they must not hold the run. Called from the device controller.
     */
    override fun markAgentAction() {
        agentActionAt = android.os.SystemClock.uptimeMillis()
    }

    /** The agent scrolled: the list keeps sending scroll events while it glides ([agentScrollAt] covers the fling). */
    override fun markAgentScroll() {
        agentScrollAt = android.os.SystemClock.uptimeMillis()
    }

    private fun setHandoff(id: Long?) {
        if (!shown || handoffId == id) return
        val params = dockParams ?: return
        handoffId = id
        handoffAtBottom = false
        movedFrom = null
        handoffWindows = HandoffWindows()
        handoffSize = null
        // Back at the bottom centre, where the dock always is.
        params.y = 0
        params.x = 0
        dockLift = 0
        params.width = if (id == null) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT
        params.gravity = if (id == null) Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL else Gravity.TOP or Gravity.CENTER_HORIZONTAL
        // Handoff positions use display coordinates. Apply the safe insets once, in positionHandoff.
        params.flags = withFlag(params.flags, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, id != null)
        params.fitInsetsTypes = if (id == null) dockFitInsets else 0
        params.layoutInDisplayCutoutMode = if (id == null) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        } else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        if (id != null) {
            inputFocusable = false
            inputTyping = false
            service.refreshIgnoredWindows()
            positionHandoff()
        } else {
            // Back at the bottom: the navigation bar is measured again once it is laid out there.
            dockLift = 0
            fitDockAboveNavBar()
        }
        applyState()
    }

    /** Window metadata, without reading nodes from a dialog or keyboard that opens during handoff. */
    internal fun onHandoffWindowsChanged(windows: List<AccessibilityWindowInfo>) {
        if (handoffId == null) return
        val next = HandoffWindows.from(windows.map { HandoffWindow(it.id, it.type, it.layer, it.frame()) })
        if (next == handoffWindows) return
        // A dialog or keyboard can replace the controls the user had moved the bar away from.
        if (next.appIds != handoffWindows.appIds || (next.keyboard == null) != (handoffWindows.keyboard == null)) {
            movedFrom = null
            handoffAtBottom = false
        }
        handoffWindows = next
        positionHandoff()
    }

    private fun AccessibilityWindowInfo.frame(): Bounds {
        val r = Rect()
        getBoundsInScreen(r)
        return Bounds(r.left, r.top, r.right, r.bottom)
    }

    private fun moveHandoff() {
        val v = dock ?: return
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        // Even a control absent from the tree can be reached by vacating the current touch region.
        positionHandoff(moveFrom = Bounds(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height))
    }

    private fun positionHandoff(moveFrom: Bounds? = null) {
        if (handoffId == null) return
        val v = dock ?: return
        val p = dockParams ?: return
        val metrics = wm.currentWindowMetrics
        val display = metrics.bounds
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val area = Bounds(
            display.left + insets.left, display.top + insets.top,
            display.right - insets.right, display.bottom - insets.bottom,
        )
        val ime = handoffWindows.keyboard
        val density = service.resources.displayMetrics.density
        val minHeight = (HANDOFF_BAR_COLLAPSED_DP * density).roundToInt()
        if (moveFrom != null) movedFrom = moveFrom
        val usable = handoffArea(area, ime, minHeight, movedFrom)
        // Bound the expanded instructions as well. Move needs room to uncover the previous footprint.
        handoffSize = IntSize(
            (usable.right - usable.left).coerceAtLeast(0),
            handoffBarMaxHeight(usable.bottom - usable.top, minHeight),
        )
        if (moveFrom != null) {
            handoffAtBottom = moveFrom.centerY <= usable.centerY
        }
        val controls = service.controller.lastShownControls(handoffWindows, display.width(), display.height())
        val dialog = handoffWindows.dialog?.takeUnless { it.contains(usable) }
        val avoid = controls.targets + listOfNotNull(dialog, movedFrom)
        val containers = controls.containers + listOfNotNull(ime?.takeUnless { it.contains(usable) })
        val y = handoffBarTop(
            usable, v.width, v.height, avoid, handoffAtBottom, containers, clearance = (8 * density).roundToInt(),
        ) - display.top
        val x = usable.centerX - display.centerX()
        if (p.x != x || p.y != y) {
            p.x = x
            p.y = y
            update(v, p)
        }
    }

    /** Recomputes flags and visibility of all windows from the current counters. Main thread only. */
    private fun applyState(): DockWindowPlan.Changes {
        if (!shown) {
            onBubbleState(false, false)
            return DockWindowPlan.Changes(false, false, false)
        }
        val cardOpen = state.value.card?.let { it.id != foldedCard.value } == true
        val plan = DockWindowPlan.desired(
            blocking = blocking,
            passDepth = passDepth,
            inputFocusable = inputFocusable,
            cardOpen = cardOpen,
            dockHideDepth = dockHideDepth,
            captureDepth = captureDepth,
        )
        // Only what really changed is pushed: a window manager call per window per step (full-screen relayouts,
        // surface transactions) was the dock's visible shaking and a large part of every step's delay.
        val changed = DockWindowPlan.changes(appliedWindows, plan)
        if (changed.any) appliedWindows = DockWindowPlan.Applied(
            plan.blockerTouchable, plan.dockFocusable, plan.dockTouchable, plan.dockOpaque, plan.borderOpaque,
        )
        if (changed.blocker) {
            blocker?.let { v ->
                blockerParams?.let { p ->
                    p.flags = withFlag(p.flags, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, !plan.blockerTouchable)
                    update(v, p)
                }
            }
        }
        // Hidden for a capture by alpha, not visibility: the view keeps drawing an empty frame, so the frame commit
        // that awaitFramesCommitted waits for comes promptly.
        if (changed.border) border?.alpha = if (plan.borderOpaque) 1f else 0f
        if (changed.dock) {
            dock?.let { v ->
                dockParams?.let { p ->
                    // Focus follows the field, and a card on screen: a focused window is the only way a hardware or
                    // navigation-bar Back reaches the dock at all, and Back is what lowers the keyboard and folds the
                    // card (see onDockBack). Without a card and without the field, the app keeps the keys.
                    p.flags = withFlag(p.flags, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, !plan.dockFocusable)
                    p.flags = withFlag(p.flags, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, !plan.dockTouchable)
                    // Hidden by alpha, not visibility, like the border: it keeps drawing, so its frame commit comes
                    // promptly. A dictation is no reason to hide it: its panel is drawn in this same window.
                    v.alpha = if (plan.dockOpaque) 1f else 0f
                    update(v, p)
                }
            }
        }
        // Also while a gesture passes through: the button would otherwise take a tap aimed at the app.
        onBubbleState(blocking || passDepth > 0, captureDepth > 0)
        return changed
    }

    private fun update(v: View, p: WindowManager.LayoutParams) {
        // The "windows changed" event this causes is ours, not the app's (see IdleWaiter.ownWindowsChanged).
        service.idleWaiter.ownWindowsChanged()
        try {
            wm.updateViewLayout(v, p)
        } catch (e: RuntimeException) {
            Log.w(TAG, "updateViewLayout failed", e)
        }
    }

    /**
     * The blocker covers the screen down to the top of the system navigation bar: during a run the home, back and
     * recents controls stay the user's (the agent works in the app above them, and a system button is not ours to
     * swallow). Main thread.
     */
    private fun fitBlockerAboveNavBar(p: WindowManager.LayoutParams) {
        val metrics = wm.currentWindowMetrics
        val nav = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
        p.width = WindowManager.LayoutParams.MATCH_PARENT
        p.height = OverlayGeometry.blockerHeight(metrics.bounds.height(), nav.bottom)
        p.gravity = Gravity.TOP or Gravity.START
    }

    private fun dpToPx(dp: Int): Float = dp * service.resources.displayMetrics.density

    /**
     * Keeps the dock out of the system navigation bar (home, back and recents). `fitInsetsTypes` already asks the system
     * for that, and on most devices it is enough; on some (Samsung's overlay windows) an accessibility overlay is laid
     * out inside the bar anyway, and the home button ends up under the dock. So the dock is measured where it really is
     * and lifted clear of the bar ([nav]) when it overlaps.
     *
     * The lift is the bar's own height, never a sum of measurements: a measurement taken while the window is still
     * being placed reads a position the window no longer has, and adding that to the lift walked the dock a little
     * further up the screen on every step — the field drifting while the agent worked. Lifted once, the measurement
     * reads 0 and nothing moves again. Main thread.
     */
    private fun fitDockAboveNavBar() {
        if (!shown) return
        val p = dockParams ?: return
        val v = dock ?: return
        // The hand-off bar lives at the top; its placement is computed against the windows it must avoid.
        if (handoffId != null) return
        if (v.visibility != View.VISIBLE || v.height == 0 || v.width == 0) return
        // Not while this size is still waiting for its layout: it has not been placed yet, so nothing can be measured.
        if (v.isLayoutRequested) return
        // Measured where the window really is, not where the insets say it should be: on a Samsung an accessibility
        // overlay is laid out inside the navigation bar even when `fitInsetsTypes` asks it not to, and the home, back
        // and recents buttons end up under the dock.
        val metrics = wm.currentWindowMetrics
        val nav = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val barTop = metrics.bounds.height() - nav.bottom
        val into = (loc[1] + v.height - barTop).coerceAtLeast(0)
        if (into == 0) return
        // It reaches into the bar: lift it by the bar's height, which puts its bottom edge exactly above the bar.
        val target = nav.bottom.coerceAtLeast(0)
        if (p.y == target) return
        dockLift = target
        // With the window at the bottom, a positive y moves it up from that edge, clear of the bar.
        p.y = dockLift
        update(v, p)
    }

    /**
     * The dock's call chip: a live call starts without leaving the work (its pill at the top of the screen keeps the
     * microphone and the end of it one tap away while the run goes on), and a call already up brings its screen back.
     * A foreground-service start the system refuses from the overlay falls back to the app's own screen.
     */
    private fun startOrShowCall() {
        if (com.phoneuse.voice.CallSession.state.value.active) {
            openApp()
            return
        }
        if (!com.phoneuse.voice.CallService.launch(service)) openApp()
    }

    private fun openApp() {
        runCatching {
            service.startActivity(
                Intent(service, com.phoneuse.ui.MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        }
    }

    /** A rotation, fold or display change: every window is placed again for the screen that is there now. Main thread. */
    fun onScreenChanged() = onMain { if (shown) relayout() }

    private fun relayout() {
        positionHandoff()
        blocker?.let { v -> blockerParams?.let { fitBlockerAboveNavBar(it); update(v, it) } }
        border?.let { v -> borderParams?.let { update(v, it) } }
        dock?.let { v -> dockParams?.let { update(v, it) } }
        // A rotation or a fold moves the bar: measure again after the new frames are laid out.
        dockLift = 0
        onMain { fitDockAboveNavBar() }
    }

    private fun fullScreenParams(touchable: Boolean): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = if (touchable) "PhoneUse blocker" else "PhoneUse border"
        }

    /**
     * A ComposeView that sees the Back key before the framework does. Only a window with input focus receives keys,
     * and the dock holds that focus while a card is up or the field is being typed in (applyState), so this is
     * exactly where Back means "lower the keyboard, then fold the card".
     */
    private fun composeView(content: @androidx.compose.runtime.Composable () -> Unit): ComposeView =
        ComposeView(service).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                // Loaded at process start, long before an overlay can come up; SYSTEM only covers a cold read.
                val mode by AppGraph.themeMode.collectAsState()
                PhoneUseTheme(isDark(mode ?: ThemeMode.SYSTEM)) { content() }
            }
        }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun withFlag(flags: Int, flag: Int, on: Boolean): Int = if (on) flags or flag else flags and flag.inv()

    private companion object {
        /** A run never holds the screen on longer than this, even if the overlay is never hidden. */
        const val TAG = "PhoneUse"
        const val APPLY_DELAY_MS = 12L
        /** The longest a gesture waits for the blocker's new flags to reach the screen (a frame that never comes). */
        const val APPLIED_TIMEOUT_MS = 400L
        /** How long a touch mark stays on screen. */
        const val TOUCH_MARK_MS = 700L

        /**
         * Accessibility events that only a person's own touch makes in an app: a tap, a long press on a control, a
         * scroll, typing. Used to notice the user's hand while a task works (see onUserInteraction).
         */
        val USER_TOUCH_EVENTS = setOf(
            android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED,
            android.view.accessibility.AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
            android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SCROLLED,
            android.view.accessibility.AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
        )

        /** How long the outline of the element being acted on stays (the layer fades it out before this). */
        const val ACTION_SPOT_MS = 1400L
        const val DOCK_BASE_FLAGS = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        val NonCancellableMain = Dispatchers.Main + kotlinx.coroutines.NonCancellable
    }
}
