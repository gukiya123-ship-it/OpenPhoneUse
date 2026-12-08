package com.phoneuse.security

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Path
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
    NO_PIN("No PIN", "PIN 없음", "No device PIN is saved in the vault, so the screen was not unlocked", "볼트에 기기 PIN이 없어서 잠금을 풀지 못했어요. 설정 → 암호화 금고에서 등록하세요"),
    NO_SERVICE("No accessibility", "접근성 꺼짐", "The accessibility service is off, so the screen could not be unlocked", "접근성 서비스가 꺼져 있어 잠금을 풀지 못했어요"),
    FAILED("Locked", "잠금 실패", "Couldn't unlock the screen. Nothing else was tried, so the phone is not locked out", "화면 잠금을 풀지 못했어요. 한 번만 시도하고 멈췄으니 폰이 잠기지는 않아요"),
    COOLDOWN("Unlock paused", "잠금 해제 잠시 멈춤", "An unlock failed recently, so nothing is tried again for a while", "최근에 잠금 해제를 한 번 시도했기 때문에 잠시 다시 시도하지 않아요");

    val status: String get() = tr(en, ko)
    val message: String get() = tr(messageEn, messageKo)
}

/**
 * Wakes the screen and, when it is locked, types the vault's device PIN on the lock screen's keypad through the
 * accessibility service: swipe up to bring the keypad, then press each digit in order.
 *
 * Safety rules, none of which are negotiable: at most one attempt per call (a wrong PIN is never retyped, so the
 * phone cannot be locked out), nothing is tried without a saved PIN, and a key that is not a digit (PIN, delete,
 * emergency) is never pressed. Every failure returns a [UnlockResult] the caller reports; nothing loops.
 */
class ScreenUnlocker(context: Context, private val vault: SecureVault) {
    private val app = context.applicationContext
    private val keyguard = app.getSystemService(KeyguardManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)

    suspend fun unlock(): UnlockResult = withContext(Dispatchers.Main) {
        val kg = keyguard ?: return@withContext UnlockResult.FAILED
        if (!kg.isKeyguardLocked) return@withContext UnlockResult.NOT_LOCKED
        // A wrong PIN is never repeated: one failed attempt pauses every unlock for a while (two tasks at the same
        // minute must not spend two of the phone's attempts).
        if (System.currentTimeMillis() - lastFailedAt < RETRY_COOLDOWN_MS) return@withContext UnlockResult.COOLDOWN
        // A swipe-only lock needs no PIN; a secure lock does, and nothing is tried without it.
        val pin = vault.pin()
        if (pin == null && kg.isDeviceSecure) return@withContext UnlockResult.NO_PIN
        val service = PhoneUseAccessibilityService.instance ?: return@withContext UnlockResult.NO_SERVICE
        val wake = wakeScreen()
        try {
            delay(SETTLE_MS)
            if (!kg.isKeyguardLocked) return@withContext UnlockResult.UNLOCKED
            // The keypad is behind the lock screen's first page: swipe up once.
            swipeUp(service)
            if (awaitUnlocked(kg, KEYPAD_WAIT_MS)) return@withContext UnlockResult.UNLOCKED
            if (pin == null) return@withContext UnlockResult.FAILED
            // Some lock screens ask for the PIN behind a "PIN" button, with no keypad on screen yet.
            if (!hasDigitKey(service)) clickText(service, PIN_BUTTONS)
            for (digit in PinPad.plan(pin)) {
                if (!clickDigit(service, digit)) return@withContext failed()
                delay(KEY_GAP_MS)
            }
            return@withContext if (awaitUnlocked(kg, UNLOCK_WAIT_MS)) UnlockResult.UNLOCKED else failed()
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
        val bounds = try {
            (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).currentWindowMetrics.bounds
        } catch (e: Exception) {
            return
        }
        val x = bounds.width() / 2f
        val path = Path().apply {
            moveTo(x, bounds.height() * 0.82f)
            lineTo(x, bounds.height() * 0.18f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, SWIPE_MS))
            .build()
        withTimeoutOrNull(SWIPE_MS + GESTURE_SLACK_MS) {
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
        }
    }

    private suspend fun awaitUnlocked(kg: KeyguardManager, timeoutMs: Long): Boolean {
        var waited = 0L
        while (waited < timeoutMs) {
            if (!kg.isKeyguardLocked) return true
            delay(POLL_MS)
            waited += POLL_MS
        }
        return !kg.isKeyguardLocked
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

        /** After a wrong PIN, no unlock is attempted for this long however many tasks fire. */
        const val RETRY_COOLDOWN_MS = 30 * 60 * 1000L

        @Volatile private var lastFailedAt = 0L
        const val SETTLE_MS = 500L
        const val KEYPAD_WAIT_MS = 1_400L
        const val UNLOCK_WAIT_MS = 2_000L
        const val POLL_MS = 100L
        const val KEY_GAP_MS = 180L
        const val SWIPE_MS = 220L
        const val GESTURE_SLACK_MS = 1_500L
        const val WAKE_LIMIT_MS = 60_000L
        const val MAX_NODES = 1_200
    }
}
