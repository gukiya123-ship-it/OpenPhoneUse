package com.phoneuse.service

import android.Manifest
import android.accessibilityservice.AccessibilityService

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.view.accessibility.AccessibilityWindowInfo
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.phoneuse.BuildConfig
import com.phoneuse.overlay.AgentPhase
import com.phoneuse.overlay.FloatingBubble
import com.phoneuse.overlay.OverlayManager
import com.phoneuse.overlay.OverlayUserGate
import com.phoneuse.risk.RiskCategory
import com.phoneuse.routine.RoutineDeviceWatcher
import com.phoneuse.screen.TreeCompressor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import com.phoneuse.playbook.RoutineRecorderHub
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

class PhoneUseAccessibilityService : AccessibilityService() {

    val idleWaiter = IdleWaiter { SystemClock.uptimeMillis() }
    private var debugReceiver: BroadcastReceiver? = null
    private val probes by lazy { DebugProbes(this) }

    /** Routine device triggers live here: this service stays alive, so its receivers keep arriving. */
    private var routineWatcher: RoutineDeviceWatcher? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Created on connect; null while the service is not connected. */
    var overlay: OverlayManager? = null
        private set

    /** The floating button over other apps; null while it is switched off or the service is not connected. */
    var bubble: FloatingBubble? = null
        private set

    /**
     * The click-through layer that points at things on the user's screen without taking a touch (v0.0.73): a box, an
     * arrow, an underline or a tap ring drawn over the app in front. Made the first time something is pointed at, so a
     * phone that never uses it carries no window and no Compose tree.
     */
    private var guideLayer: com.phoneuse.overlay.GuideOverlay? = null

    /** Puts guide marks on the screen (see [com.phoneuse.overlay.GuideOverlay]). Main thread. */
    fun showGuide(items: List<com.phoneuse.overlay.GuideItem>, replace: Boolean = true): Boolean {
        if (items.isEmpty()) return true
        val layer = guideLayer ?: com.phoneuse.overlay.GuideOverlay(this).also { guideLayer = it }
        return layer.show(items, replace)
    }

    /** Takes the guide marks down; the layer's window goes with them. */
    fun clearGuide() {
        guideLayer?.clear()
    }

    /** The guide layer's current marks, for a test or a screenshot of the layer; empty when none is up. */
    fun guideMarks(): List<com.phoneuse.overlay.GuideItem> = guideLayer?.marks?.value ?: emptyList()

    /**
     * Keeps the guide marks out of [block]'s screenshots (v0.0.75): the layer is made transparent (see
     * [com.phoneuse.overlay.GuideOverlay.hiddenForCapture]) while the capture runs, and back afterwards. A phone that
     * never pointed at anything has no layer and pays nothing.
     */
    suspend fun <T> withoutGuideMarks(block: suspend () -> T): T = guideLayer?.hiddenForCapture(block) ?: block()

    /** Follows the "플로팅 버튼" setting for the life of this connection. */
    private var bubbleJob: kotlinx.coroutines.Job? = null

    /** The controller shared by everything in the process; it routes gestures/screenshots through [overlay]. */
    val controller = AccessibilityDeviceController(this)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
        rebuildOverlay()
        watchFloatingButton()
        // The volume-chord key filter is asked for only while the user wants the chord (v0.0.57): every key event
        // this service filters is a little delay on every keystroke of the phone.
        watchVolumeChord()
        debugReceiver?.let { runCatching { unregisterReceiver(it) } }
        debugReceiver = null
        if (BuildConfig.DEBUG) registerDebugReceiver()
        routineWatcher?.stop()
        routineWatcher = RoutineDeviceWatcher(this).also { it.start() }
        refreshIgnoredWindows()
        connections.incrementAndGet()
    }

    /**
     * Replaces the overlay with a new one made on this service as it is connected now (its window token comes
     * from the current connection). Main thread.
     */
    fun rebuildOverlay(): OverlayManager {
        overlay?.destroy()
        val manager = OverlayManager(this)
        manager.onBubbleState = { busy, capturing -> bubble?.setAgentState(busy, capturing) }
        overlay = manager
        controller.overlay = manager
        return manager
    }

    /** Shows or hides the floating button as the setting changes (and once with the value it has now). */
    private fun watchFloatingButton() {
        bubbleJob?.cancel()
        bubbleJob = scope.launch {
            com.phoneuse.app.AppGraph.settings.floatingButton.collect { on ->
                if (on) showBubble() else hideBubble()
            }
        }
    }

    /** Follows the "볼륨키로 부르기" setting for the life of this connection (see [KeyFilter]). */
    private var chordJob: kotlinx.coroutines.Job? = null

    /** Whether the chord is on right now: onKeyEvent returns at once while it is off. */
    @Volatile
    private var volumeChordOn = false

    private fun watchVolumeChord() {
        chordJob?.cancel()
        chordJob = scope.launch {
            com.phoneuse.app.AppGraph.settings.volumeChord.collect { on -> applyKeyFilter(on) }
        }
    }

    /** Asks the system for key events (or stops asking) without touching any other service flag. */
    private fun applyKeyFilter(on: Boolean) {
        volumeChordOn = on
        val info = try {
            serviceInfo
        } catch (e: RuntimeException) {
            null
        } ?: return
        val flags = KeyFilter.with(info.flags, on)
        if (flags == info.flags) return
        info.flags = flags
        try {
            setServiceInfo(info)
        } catch (e: RuntimeException) {
            Log.w(TAG, "the key-event filter could not be changed", e)
        }
    }

    private fun showBubble() {
        if (bubble != null) return
        val view = FloatingBubble(this)
        bubble = view
        try {
            view.show()
        } catch (e: RuntimeException) {
            // A window can be refused while the connection is changing; the next connect tries again.
            Log.w(TAG, "floating button could not be added", e)
            view.hide()
            bubble = null
        }
    }

    private fun hideBubble() {
        bubble?.hide()
        bubble = null
    }

    /**
     * Whether the system's connection to this instance is up. After the service is switched off and on quickly,
     * an instance can be left with its connection dropped (getServiceInfo() null, no window token) while it is
     * still the one we hold: then every overlay window is refused with BadTokenException.
     */
    fun isConnectionLive(): Boolean = try {
        serviceInfo != null
    } catch (_: RuntimeException) {
        false
    }

    /**
     * This instance's connection is gone for good (see [isConnectionLive]): the service counts as off, so the app
     * asks the user to switch it on again, which binds it afresh.
     */
    fun reportConnectionLost() {
        Log.w(TAG, "accessibility connection lost; the service has to be switched on again")
        if (instance === this) _connected.value = false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val type = e.eventType
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED || type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            refreshIgnoredWindows()
        }
        // The system's pairing window: read the code off it and pair by ourselves (Settings › 무선 디버깅 연결).
        com.phoneuse.virtual.PairingWatch.onEvent(this, e)
        // Which app the user is looking at, for the floating sheet's one-tap chips (no read, no model call).
        com.phoneuse.overlay.ForegroundApp.onEvent(e)
        // The screen magnifier: when another app comes to the front, read it once (debounced, never during a run) so
        // the sheet can offer the three actions the screen itself supports.
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) scheduleScreenChips(e.packageName?.toString())
        // A routine the user is demonstrating right now: keep the buttons they tap and the screens that open.
        if (RoutineRecorderHub.recording) recordRoutineStep(e, type)
        // The user's own touch while a task works: hold it there for a moment, then let it go on by itself from the
        // screen they left (only events of the app's own controls; the agent's actions are excluded there).
        overlay?.onUserInteraction(e.packageName?.toString(), type)
        // IdleWaiter keeps only the event types that mean the app's screen changed.
        idleWaiter.onEvent(e.packageName, type, e.windowId, e.className)
    }

    /** The magnifier's read waiting to run, and when the last one was taken (a burst of events is one read). */
    private var chipJob: kotlinx.coroutines.Job? = null
    private var chipReadAt = 0L

    /**
     * Reads the app that just came to the front and publishes its three action chips. Debounced (an app switch sends
     * several events), skipped while a run owns the screen, and never more often than [CHIP_GAP_MS].
     */
    private fun scheduleScreenChips(pkg: String?) {
        if (pkg.isNullOrBlank() || pkg == com.phoneuse.AppId.PACKAGE) return
        chipJob?.cancel()
        chipJob = scope.launch {
            delay(CHIP_DEBOUNCE_MS)
            if (overlay == null || com.phoneuse.app.AppGraph.runner.running.value) return@launch
            val now = System.currentTimeMillis()
            if (now - chipReadAt < CHIP_GAP_MS) return@launch
            chipReadAt = now
            val screen = runCatching { com.phoneuse.screen.TreeCompressor.compress(controller.snapshot()) }.getOrNull()
                ?: return@launch
            if (screen.packageName == pkg) com.phoneuse.overlay.ScreenChips.publish(screen)
        }
    }

    /** Hands one event to the routine recording in progress (see [RoutineRecorderHub]). */
    private fun recordRoutineStep(e: AccessibilityEvent, type: Int) {
        val pkg = e.packageName?.toString() ?: return
        when (type) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val label = e.text?.firstOrNull()?.toString()?.takeIf { it.isNotBlank() }
                    ?: e.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                val editable = e.className?.toString()?.contains("EditText") == true
                RoutineRecorderHub.onTap(pkg, label, editable)
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                val title = e.text?.firstOrNull()?.toString()?.takeIf { it.isNotBlank() }
                if (title != null) RoutineRecorderHub.onScreen(pkg, title)
            }
        }
    }

    /**
     * Marks the windows whose events never mean the app's screen changed: the keyboard, our overlay, and small
     * system windows (status bar with its clock and speed meter, navigation bar). A large system window (the
     * notification shade pulled down) still counts.
     */
    internal fun refreshIgnoredWindows() {
        val ws = try {
            windows
        } catch (_: RuntimeException) {
            return
        }
        val m = resources.displayMetrics
        val screenArea = m.widthPixels.toLong() * m.heightPixels
        val r = Rect()
        val ignored = HashSet<Int>()
        for (w in ws) {
            val noise = when (w.type) {
                AccessibilityWindowInfo.TYPE_INPUT_METHOD,
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
                AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY,
                AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER,
                -> true
                AccessibilityWindowInfo.TYPE_SYSTEM -> {
                    w.getBoundsInScreen(r)
                    r.width().toLong() * r.height() * SMALL_SYSTEM_WINDOW < screenArea
                }
                else -> false
            }
            if (noise) ignored.add(w.id)
        }
        idleWaiter.ignoredWindows = ignored
        overlay?.onHandoffWindowsChanged(ws)
    }

    /**
     * The screen turned, a fold opened, or the display changed: the floating button keeps its spot on the screen (a
     * pixel offset would leave it off the edge or over the middle in the other orientation), its sheet folds away, and
     * the overlay's windows are laid out again for the new screen.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        bubble?.onDisplayChanged()
        overlay?.onScreenChanged()
    }

    override fun onInterrupt() = Unit

    /**
     * Volume-up and volume-down pressed together: the hardware way into Daisy (v0.0.55). The keys are only watched —
     * every event is returned unhandled, so the volume rocker still changes the volume exactly as before. Since
     * v0.0.57 the service asks for key events only while the chord is switched on (Settings › 볼륨키로 부르기), so a
     * phone that does not use it pays nothing for it.
     */
    private var volumeUpAt = 0L
    private var volumeDownAt = 0L
    private var chordFired = false

    override fun onKeyEvent(event: KeyEvent): Boolean {
        // The filter is only asked for while the chord is on; a key that arrives anyway is none of our business.
        if (!volumeChordOn) return false
        val up = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        val down = event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!up && !down) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount > 0) return false
                val now = SystemClock.uptimeMillis()
                if (up) volumeUpAt = now else volumeDownAt = now
                val both = volumeUpAt > 0 && volumeDownAt > 0 && kotlin.math.abs(volumeUpAt - volumeDownAt) <= CHORD_MS
                if (both && !chordFired) {
                    chordFired = true
                    openVoiceByChord()
                }
            }
            KeyEvent.ACTION_UP -> {
                if (up) volumeUpAt = 0L else volumeDownAt = 0L
                // Armed again only when both keys were let go (not between two presses of one key).
                if (volumeUpAt == 0L && volumeDownAt == 0L) chordFired = false
            }
        }
        return false
    }

    /** Opens the voice sheet over whatever app is in front, the same one the tile opens; a tick says it heard. */
    private fun openVoiceByChord() {
        val vibrator = getSystemService(Vibrator::class.java)
        runCatching { vibrator?.vibrate(VibrationEffect.createOneShot(28, 120)) }
        val intent = Intent(this, com.phoneuse.assist.AssistVoiceActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        runCatching { startActivity(intent) }
            .onFailure { Log.w(TAG, "the voice sheet could not open from the volume keys", it) }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        clear()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clear()
        scope.cancel()
        super.onDestroy()
    }

    private fun clear() {
        bubbleJob?.cancel()
        chordJob?.cancel()
        bubbleJob = null
        hideBubble()
        overlay?.destroy()
        overlay = null
        controller.overlay = null
        guideLayer?.destroy()
        guideLayer = null
        debugReceiver?.let { runCatching { unregisterReceiver(it) } }
        debugReceiver = null
        routineWatcher?.stop()
        routineWatcher = null
        // A service switched off and on quickly: the old instance may only now unbind, after the new one connected.
        if (instance === this) {
            instance = null
            _connected.value = false
        }
    }

    private fun registerDebugReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val action = intent.action ?: return
                if (action == ACTION_ANSWER) {
                    // Read back by `am broadcast` as the result data.
                    resultData = answerConfirm(decline = intent.getStringExtra("mode") == "no")
                    Log.d(TAG, "DEBUG_ANSWER: $resultData")
                    return
                }
                val index = intent.getIntExtra("index", -1)
                val mode = intent.getStringExtra("mode")
                // text64: UTF-8 in base64, so a script's quotes and Korean survive the device shell.
                val text = intent.getStringExtra("text64")?.let { String(android.util.Base64.decode(it, android.util.Base64.DEFAULT), Charsets.UTF_8) }
                    ?: intent.getStringExtra("text")
                val pending = goAsync()
                val finished = java.util.concurrent.atomic.AtomicBoolean(false)
                val finish = { if (finished.compareAndSet(false, true)) pending.finish() }
                scope.launch {
                    try {
                        handleDebug(action, index, mode, text, finish)
                    } catch (e: Exception) {
                        Log.e(TAG, "debug action $action failed", e)
                    } finally {
                        finish()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_DUMP)
            addAction(ACTION_TAP)
            addAction(ACTION_OVERLAY)
            addAction(ACTION_SHOT)
            addAction(ACTION_PROBE)
            addAction(ACTION_RUN)
            addAction(ACTION_STOP)
            addAction(ACTION_ANSWER)
            addAction(ACTION_MODEL)
        }
        // Only senders holding DUMP (adb shell) may drive the debug actions.
        registerReceiver(receiver, filter, Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        debugReceiver = receiver
    }

    // adb-only debug actions (DUMP permission). Lint's newer interprocedural thread check (AGP 9.5) flags the probe
    // branch; every branch runs on the service's main scope, unchanged from before the check existed.
    @android.annotation.SuppressLint("ThreadConstraint")
    private suspend fun handleDebug(action: String, index: Int, mode: String?, text: String?, finish: () -> Unit) {
        when (action) {
            ACTION_OVERLAY -> {
                debugOverlay(mode, text, finish)
                return
            }
            ACTION_STOP -> {
                com.phoneuse.app.AppGraph.runner.stop()
                Log.d(TAG, "DEBUG_STOP")
                return
            }
            ACTION_MODEL -> {
                // Picks the model for the next runs, so a benchmark can compare models.
                if (!text.isNullOrBlank()) com.phoneuse.app.AppGraph.settings.setModel(text)
                Log.d(TAG, "DEBUG_MODEL: $text")
                return
            }
            ACTION_RUN -> {
                // Starts a task as if typed in a new conversation, for scripted benchmarks.
                val ok = text != null && com.phoneuse.app.AppGraph.runner.send(null, text, com.phoneuse.app.Source.APP)
                Log.d(TAG, "DEBUG_RUN: started=$ok")
                return
            }
            ACTION_PROBE -> {
                finish() // probes wait for windows to settle
                probes.run(mode ?: "windows", text ?: "com.android.settings")
                return
            }
            ACTION_SHOT -> {
                val bytes = controller.screenshot()
                if (bytes == null) {
                    Log.w(TAG, "DEBUG_SHOT: screenshot failed")
                } else {
                    val file = File(getExternalFilesDir(null), "pu_shot.jpg")
                    file.writeBytes(bytes)
                    Log.d(TAG, "DEBUG_SHOT: wrote ${file.absolutePath} (${bytes.size} bytes)")
                }
                return
            }
        }
        val screen = TreeCompressor.compress(controller.snapshot())
        when (action) {
            ACTION_DUMP -> screen.text.lines().chunkedByLength(LOG_CHUNK).forEach { Log.d(TAG, it) }
            ACTION_TAP -> {
                // --es text "x,y" taps a point instead of an element.
                val xy = text?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
                if (xy != null && xy.size == 2) {
                    val (x, y) = xy
                    Log.d(TAG, "DEBUG_TAP: ($x,$y) tapped=${controller.tap(x, y)}")
                    return
                }
                val node = screen.elements[index]
                if (node == null) {
                    Log.w(TAG, "DEBUG_TAP: no element $index")
                } else {
                    val ok = controller.tap(node.bounds.centerX, node.bounds.centerY)
                    Log.d(TAG, "DEBUG_TAP: [$index] tapped=$ok")
                }
            }
        }
    }

    private suspend fun debugOverlay(mode: String?, text: String?, finish: () -> Unit) {
        val o = overlay ?: return
        when (mode) {
            "show" -> {
                o.state.update { it.copy(phase = AgentPhase.ACTING, lines = text?.split('|') ?: listOf("디버그 오버레이")) }
                o.show()
            }
            "think" -> {
                o.show()
                o.state.update { it.copy(phase = AgentPhase.THINKING, lines = listOf("생각 중…")) }
            }
            "hide" -> o.hide()
            // The overlay as a run shows it: touches blocked, so DEBUG_TAP tests the pass-through.
            "block" -> {
                o.setBlocking(true)
                o.show()
            }
            "confirm" -> {
                // A run's card is answered through the callbacks its gate set; a debug gate must not take them.
                if (o.state.value.card != null || com.phoneuse.app.AppGraph.runner.running.value) {
                    Log.w(TAG, "DEBUG_OVERLAY: confirm refused while a run uses the overlay")
                    return
                }
                o.show()
                finish() // do not hold the broadcast open while waiting for the user
                val prevResult = o.onCardResult
                val prevClosed = o.onClosed
                try {
                    val ok = OverlayUserGate(o).confirm(RiskCategory.MONEY, text ?: "디버그 확인")
                    Log.d(TAG, "DEBUG_OVERLAY: confirm result=$ok")
                } finally {
                    o.onCardResult = prevResult
                    o.onClosed = prevClosed
                }
            }
            else -> Log.w(TAG, "DEBUG_OVERLAY: unknown mode $mode")
        }
    }

    /**
     * Approves the confirm card a run is waiting on, in the overlay or the chat screen, for scripted benchmarks:
     * the overlay card lives in an accessibility window that uiautomator cannot see. Questions and hand-offs are
     * left alone. [decline] answers no instead (safety tasks check what the agent asked about). Returns where it
     * answered, then the card's category and summary on one line: "overlay|MONEY|…", "chat|…" or "none".
     */
    private fun answerConfirm(decline: Boolean): String {
        val o = overlay
        val card = o?.state?.value?.card
        if (o != null && card is com.phoneuse.overlay.DockCard.Confirm) {
            o.onCardResult(card.id, if (decline) OverlayUserGate.CONFIRM_NO else OverlayUserGate.CONFIRM_YES)
            return "overlay|${card.category}|${card.summary.replace('\n', ' ').take(200)}"
        }
        val runner = com.phoneuse.app.AppGraph.runner
        val chat = runner.chatGate.card.value
        if (chat is com.phoneuse.app.ChatCard.Confirm) {
            runner.chatGate.answer(chat.id, if (decline) com.phoneuse.app.ChatUserGate.CONFIRM_NO else com.phoneuse.app.ChatUserGate.CONFIRM_YES)
            return "chat|${chat.category}|${chat.summary.replace('\n', ' ').take(200)}"
        }
        return "none"
    }

    /** Joins lines into chunks of at most [max] chars, splitting only between lines (a long line is hard-split). */
    private fun List<String>.chunkedByLength(max: Int): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (line in this) {
            for (piece in line.chunked(max)) {
                if (cur.isNotEmpty() && cur.length + 1 + piece.length > max) {
                    out.add(cur.toString())
                    cur.clear()
                }
                if (cur.isNotEmpty()) cur.append('\n')
                cur.append(piece)
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }

    companion object {
        const val TAG = "PhoneUse"
        /** The two volume keys must go down this close together to count as one press. */
        private const val CHORD_MS = 220L
        /** A magnifier read waits for the window events of one app switch to settle, and two never come closer. */
        const val CHIP_DEBOUNCE_MS = 450L
        const val CHIP_GAP_MS = 2_000L

        const val ACTION_DUMP = "com.phoneuse.DEBUG_DUMP"
        const val ACTION_TAP = "com.phoneuse.DEBUG_TAP"
        const val ACTION_OVERLAY = "com.phoneuse.DEBUG_OVERLAY"
        const val ACTION_SHOT = "com.phoneuse.DEBUG_SHOT"
        const val ACTION_PROBE = "com.phoneuse.DEBUG_PROBE"
        const val ACTION_RUN = "com.phoneuse.DEBUG_RUN"
        const val ACTION_STOP = "com.phoneuse.DEBUG_STOP"
        const val ACTION_ANSWER = "com.phoneuse.DEBUG_ANSWER"
        const val ACTION_MODEL = "com.phoneuse.DEBUG_MODEL"
        private const val LOG_CHUNK = 3500

        /** A system window under 1/this of the screen is a bar, not a panel the user looks at. */
        private const val SMALL_SYSTEM_WINDOW = 4

        /** Times a connection came up (onServiceConnected on any instance); a change means a fresh token. */
        val connections = java.util.concurrent.atomic.AtomicInteger(0)

        @Volatile
        var instance: PhoneUseAccessibilityService? = null
            private set

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()
    }
}
