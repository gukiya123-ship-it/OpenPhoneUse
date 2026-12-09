package com.phoneuse.security

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.PowerManager
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import com.phoneuse.i18n.tr
import com.phoneuse.service.PhoneUseAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** How an unlock attempt ended; [status] is the one-line result kept with a scheduled task. */
enum class UnlockResult(private val en: String, private val ko: String, private val messageEn: String, private val messageKo: String) {
    UNLOCKED("Unlocked", "잠금 해제함", "Unlocked the screen", "화면 잠금을 풀었어요"),
    NOT_LOCKED("Screen on", "화면 켜짐", "The screen was already unlocked", "화면이 이미 잠겨 있지 않았어요"),
    NO_UNLOCK(
        "No unlock saved",
        "잠금 정보 없음",
        "No device PIN or pattern is saved in the vault, so the screen was not unlocked",
        "볼트에 기기 PIN이나 패턴이 없어서 잠금을 풀지 못했어요. 설정 → 암호화 금고에서 등록하세요",
    ),
    NO_SERVICE("No accessibility", "접근성 꺼짐", "The accessibility service is off, so the screen could not be unlocked", "접근성 서비스가 꺼져 있어 잠금을 풀지 못했어요"),
    FAILED("Locked", "잠금 실패", "Couldn't unlock the screen. Nothing else was tried, so the phone is not locked out", "화면 잠금을 풀지 못했어요. 한 번만 시도하고 멈췄으니 폰이 잠기지는 않아요"),
    COOLDOWN("Unlock paused", "잠금 해제 잠시 멈춤", "An unlock failed recently, so nothing is tried again for a while", "최근에 잠금 해제를 한 번 시도했기 때문에 잠시 다시 시도하지 않아요");

    val status: String get() = tr(en, ko)
    val message: String get() = tr(messageEn, messageKo)
}

/**
 * Wakes the screen and, when it is locked, opens it with what the vault holds: a PIN is typed on the lock screen's
 * keypad (press each digit in order), a pattern is drawn in one stroke across the 3×3 dots ([PatternGrid]).
 *
 * Safety rules, none of which are negotiable: at most one attempt per call (a wrong PIN or pattern is never
 * redrawn, so the phone cannot be locked out), nothing is tried without a saved PIN or pattern, and a key that is
 * not a digit (PIN, delete, emergency) is never pressed. Every failure returns a [UnlockResult] the caller reports;
 * nothing loops. The PIN and the pattern are never logged — a failure logs only the exception's class.
 */
class ScreenUnlocker(context: Context, private val vault: SecureVault) {
    private val app = context.applicationContext
    private val keyguard = app.getSystemService(KeyguardManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)

    suspend fun unlock(): UnlockResult = withContext(Dispatchers.Main) {
        val kg = keyguard ?: return@withContext UnlockResult.FAILED
        if (!kg.isKeyguardLocked) return@withContext UnlockResult.NOT_LOCKED
        // A wrong PIN or pattern is never repeated: one failed attempt pauses every unlock for a while (two tasks
        // at the same minute must not spend two of the phone's attempts).
        if (System.currentTimeMillis() - lastFailedAt < RETRY_COOLDOWN_MS) return@withContext UnlockResult.COOLDOWN
        // Only the chosen method's credential is read, so an old PIN left in the vault is never typed.
        val pin = if (vault.method() == UnlockMethod.PIN) vault.pin() else null
        val pattern = if (vault.method() == UnlockMethod.PATTERN) vault.pattern() else null
        // A swipe-only lock needs neither; a secure lock needs one, and nothing is tried without it.
        if (pin == null && pattern == null && kg.isDeviceSecure) return@withContext UnlockResult.NO_UNLOCK
        val service = PhoneUseAccessibilityService.instance ?: return@withContext UnlockResult.NO_SERVICE
        val wake = wakeScreen()
        try {
            delay(SETTLE_MS)
            if (!kg.isKeyguardLocked) return@withContext UnlockResult.UNLOCKED
            // The keypad and the dots are behind the lock screen's first page: swipe up once.
            swipeUp(service)
            if (awaitUnlocked(kg, KEYPAD_WAIT_MS)) return@withContext UnlockResult.UNLOCKED
            when {
                pattern != null -> {
                    // The dots fade in after the swipe; drawing too early is a wasted attempt.
                    delay(PATTERN_SETTLE_MS)
                    if (!drawPattern(service, pattern)) return@withContext failed()
                    if (awaitUnlocked(kg, UNLOCK_WAIT_MS)) UnlockResult.UNLOCKED else failed()
                }
                pin != null -> {
                    // Some lock screens ask for the PIN behind a "PIN" button, with no keypad on screen yet.
                    if (!hasDigitKey(service)) clickText(service, PIN_BUTTONS)
                    for (digit in PinPad.plan(pin)) {
                        if (!clickDigit(service, digit)) return@withContext failed()
                        delay(KEY_GAP_MS)
                    }
                    if (awaitUnlocked(kg, UNLOCK_WAIT_MS)) UnlockResult.UNLOCKED else failed()
                }
                // A swipe-only screen that is still locked after the swipe: nothing more is tried.
                else -> failed()
            }
        } catch (e: Exception) {
            Log.w(TAG, "unlock failed: ${e.javaClass.simpleName}")
            failed()
        } finally {
            runCatching { if (wake.isHeld) wake.release() }
        }
    }

    /** A failed attempt starts the pause; a success clears it. */
    private fun failed(): UnlockResult {
        lastFailedAt = System.currentTimeMillis()
        return UnlockResult.FAILED
    }

    /** Turns the screen on for a run that needs it (a task allowed to unlock); the lock lapses after a minute. */
    fun wake() {
        runCatching { wakeScreen() }
    }

    /** Turns the screen on (the phone is asleep when an exact alarm wakes the process). Held for one minute at most. */
    @Suppress("DEPRECATION")
    private fun wakeScreen(): PowerManager.WakeLock {
        val lock = power.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "OpenPhoneUse:unlock",
        )
        lock.setReferenceCounted(false)
        runCatching { lock.acquire(WAKE_LIMIT_MS) }
        return lock
    }

    private suspend fun swipeUp(service: AccessibilityService) {
        val bounds = screenBounds(service) ?: return
        val x = bounds.width() / 2f
        val path = Path().apply {
            moveTo(x, bounds.height() * 0.82f)
            lineTo(x, bounds.height() * 0.18f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, SWIPE_MS))
            .build()
        dispatch(service, gesture, SWIPE_MS + GESTURE_SLACK_MS)
    }

    /**
     * Draws the pattern as one continuous stroke through the centre of each dot, in the order it was recorded, with
     * `dispatchGesture`. The dots are the pattern view's if a lock screen exposes it; otherwise the middle of the
     * screen is used ([PatternGrid.fallbackFrame]), because a keyguard window usually hides its contents from
     * accessibility. False when the gesture was refused or cancelled.
     */
    private suspend fun drawPattern(service: AccessibilityService, pattern: String): Boolean {
        val points = PatternLock.parse(pattern) ?: return false
        val bounds = screenBounds(service) ?: return false
        val frame = patternFrame(service, bounds.width(), bounds.height())
            ?: PatternGrid.fallbackFrame(bounds.width(), bounds.height())
        val centers = points.mapNotNull { PatternGrid.center(it, frame) }
        if (centers.size != points.size) return false
        // One finger down at the first dot, straight through the rest, up at the last: a single StrokeDescription.
        val path = Path().apply {
            moveTo(centers.first().x, centers.first().y)
            for (c in centers.drop(1)) lineTo(c.x, c.y)
        }
        val duration = ((points.size - 1) * DOT_GAP_MS).coerceAtLeast(MIN_DRAW_MS)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        return dispatch(service, gesture, duration + GESTURE_SLACK_MS)
    }

    /** The area the lock screen draws its 3×3 dots in, when it tells accessibility about it. */
    private fun patternFrame(service: AccessibilityService, screenWidth: Int, screenHeight: Int): GridFrame? {
        val rect = Rect()
        var loose: GridFrame? = null
        for (node in nodes(service)) {
            if (!PatternGrid.isPatternNode(node.viewIdResourceName, node.className?.toString(), node.contentDescription?.toString())) continue
            val hasBounds = try {
                node.getBoundsInScreen(rect)
                rect.width() > 0 && rect.height() > 0
            } catch (e: Exception) {
                false
            }
            if (!hasBounds) continue
            val frame = GridFrame(rect.left.toFloat(), rect.top.toFloat(), rect.width().toFloat(), rect.height().toFloat())
            if (PatternGrid.looksLikePattern(frame, screenWidth, screenHeight)) return frame
            if (loose == null) loose = frame
        }
        return loose
    }

    /** Sends [gesture] and waits for its callback; false when it is refused, cancelled or never answers. */
    private suspend fun dispatch(service: AccessibilityService, gesture: GestureDescription, waitMs: Long): Boolean =
        withTimeoutOrNull(waitMs) {
            suspendCancellableCoroutine { cont ->
                val accepted = service.dispatchGesture(
                    gesture,
                    object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null,
                )
                if (!accepted && cont.isActive) cont.resume(false)
            }
        } == true

    private suspend fun awaitUnlocked(kg: KeyguardManager, timeoutMs: Long): Boolean {
        var waited = 0L
        while (waited < timeoutMs) {
            if (!kg.isKeyguardLocked) return true
            delay(POLL_MS)
            waited += POLL_MS
        }
        return !kg.isKeyguardLocked
    }

    private fun screenBounds(service: AccessibilityService): android.graphics.Rect? = try {
        (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).currentWindowMetrics.bounds
    } catch (e: Exception) {
        null
    }

    /** Whether any digit key is on screen right now. */
    private fun hasDigitKey(service: AccessibilityService): Boolean =
        nodes(service).any { node -> PinPad.digit(node.text?.toString(), node.contentDescription?.toString()) != null }

    /** Presses the key for [digit]; false when it is not on screen or the press was refused. */
    private fun clickDigit(service: AccessibilityService, digit: Int): Boolean {
        for (node in nodes(service)) {
            val shown = PinPad.digit(node.text?.toString(), node.contentDescription?.toString())
            if (shown != digit) continue
            if (press(node)) return true
        }
        return false
    }

    private fun clickText(service: AccessibilityService, labels: List<String>): Boolean {
        for (node in nodes(service)) {
            val text = listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).map { it.trim().lowercase() }
            if (text.none { it in labels }) continue
            if (press(node)) return true
        }
        return false
    }

    /** Clicks [node] or its nearest clickable ancestor. */
    private fun press(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        var depth = 0
        while (n != null && depth < 5) {
            if (n.isClickable) return runCatching { n!!.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            n = n.parent
            depth++
        }
        return false
    }

    /** Every node of the active window and the other interactive windows (the lock screen is one of them). */
    private fun nodes(service: AccessibilityService): List<AccessibilityNodeInfo> {
        val roots = ArrayList<AccessibilityNodeInfo>()
        runCatching { service.rootInActiveWindow?.let { roots += it } }
        runCatching { service.windows?.forEach { w -> w.root?.let { roots += it } } }
        val out = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque(roots)
        var guard = 0
        while (queue.isNotEmpty() && guard++ < MAX_NODES) {
            val n = queue.removeFirst()
            out += n
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue += it }
        }
        return out
    }

    private val PIN_BUTTONS = listOf("pin", "비밀번호", "pin 입력", "enter pin", "password")

    private companion object {
        const val TAG = "Vault"

        /** After a wrong PIN or pattern, no unlock is attempted for this long however many tasks fire. */
        const val RETRY_COOLDOWN_MS = 30 * 60 * 1000L

        @Volatile private var lastFailedAt = 0L
        const val SETTLE_MS = 500L
        const val KEYPAD_WAIT_MS = 1_400L
        const val PATTERN_SETTLE_MS = 350L
        const val UNLOCK_WAIT_MS = 2_000L
        const val POLL_MS = 100L
        const val KEY_GAP_MS = 180L
        const val SWIPE_MS = 220L

        /** Time the finger spends travelling from one dot to the next. */
        const val DOT_GAP_MS = 90L
        const val MIN_DRAW_MS = 320L
        const val GESTURE_SLACK_MS = 1_500L
        const val WAKE_LIMIT_MS = 60_000L
        const val MAX_NODES = 1_200
    }
}
