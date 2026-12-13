package com.phoneuse.security

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Path
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import com.phoneuse.service.PhoneUseAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Unlocks the phone with the PIN the user saved in Settings, so a task that needs the screen can start while the
 * phone is locked (v0.0.55, the owner's request). Off unless the user turns it on and saves a PIN.
 *
 * What it does, and only this: wakes a dark screen, swipes the lock screen up to the PIN keypad, presses the digits
 * of the saved PIN on the keypad, presses its confirm key when the lock screen has one, and checks that the keyguard
 * is gone. What it never does: keep the PIN anywhere but the sealed settings store, put it in a log, read it into a
 * model's input, or use a fingerprint (there is nothing to press). A phone that asks for a pattern, a password typed
 * on a full keyboard it cannot read, or a lock screen that changed since the PIN was saved is left locked and the run
 * goes on without the device — the user is told, and nothing is guessed at.
 *
 * Android forbids an accessibility service from unlocking some vendor lock screens; then this returns false after the
 * first try and no further attempt is made in that run.
 */
object ScreenUnlock {
    private const val TAG = "PhoneUse"
    private const val DIGITS = "0123456789"
    private const val WINDOW_WAIT_MS = 450L
    private const val AFTER_SWIPE_MS = 650L
    private const val KEY_GAP_MS = 90L
    private const val AFTER_CONFIRM_MS = 800L
    private const val MAX_ATTEMPTS = 2

    /** After a reboot Android wants the PIN with strong auth and the keyguard may refuse help for a while. */
    private const val SETTLE_AFTER_BOOT_MS = 90_000L

    /**
     * Makes sure the phone is unlocked, using [pin] when the lock screen is a PIN keypad it can press.
     * Returns true when the keyguard is gone (or was never up); false with [reason] when it stayed.
     */
    suspend fun ensure(context: Context, pin: String, onProgress: (String) -> Unit = {}): Result {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
            ?: return Result(false, "no keyguard service")
        if (keyguard.isKeyguardLocked.not()) return Result(true)
        if (pin.isBlank()) return Result(false, "no PIN saved")
        // Right after a restart the first unlock must be the user's own: do not try to type it for them.
        if (SystemClock.elapsedRealtime() < SETTLE_AFTER_BOOT_MS) return Result(false, "just restarted")
        val power = context.getSystemService(PowerManager::class.java)
        if (power?.isInteractive != true) {
            wake(context)
            delay(500)
        }
        val service = PhoneUseAccessibilityService.instance ?: return Result(false, "accessibility off")
        onProgress("unlock")
        var last = "locked"
        repeat(MAX_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(400)
            if (keyguard.isKeyguardLocked.not()) return Result(true)
            // A locked screen sometimes shows notifications first: one swipe up opens the PIN keypad.
            swipeUp(service)
            delay(AFTER_SWIPE_MS)
            if (keyguard.isKeyguardLocked.not()) return Result(true)
            val pads = keypad(service)
            if (pads.isEmpty()) {
                last = "no PIN keypad"
                return@repeat
            }
            var pressed = 0
            for (ch in pin.take(16)) {
                if (ch !in DIGITS) continue
                val node = pads.firstOrNull { PinPad.digitOf(it) == ch.digitToInt() }
                if (node == null) {
                    last = "key $ch not on the keypad"
                    break
                }
                tap(node)
                pressed++
                delay(KEY_GAP_MS)
            }
            if (pressed == 0) return@repeat
            // Most lock screens submit a PIN of the right length by themselves; the confirm key is for the rest.
            val confirm = keypad(service).firstOrNull { PinPad.isConfirm(it) }
            if (confirm != null) tap(confirm)
            delay(AFTER_CONFIRM_MS)
            if (keyguard.isKeyguardLocked.not()) return Result(true)
            last = "keyguard still up"
            // Try again only if the keypad is still there (a wrong PIN would be a second failure, so stop).
            if (keypad(service).isEmpty()) return Result(false, last)
            if (attempt + 1 < MAX_ATTEMPTS) return Result(false, "wrong PIN?")
        }
        return Result(false, last)
    }

    /** The screen has to be lit for the keyguard to take a gesture; this is the same short lock the wake word uses. */
    @Suppress("DEPRECATION")
    private fun wake(context: Context) {
        val pm = context.getSystemService(PowerManager::class.java) ?: return
        runCatching {
            val lock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                "OpenPhoneUse:unlock",
            )
            lock.setReferenceCounted(false)
            lock.acquire(8_000)
        }.onFailure { Log.w(TAG, "could not light the screen for the unlock", it) }
    }

    private suspend fun swipeUp(service: AccessibilityService) {
        val dm = service.resources.displayMetrics
        val x = dm.widthPixels / 2f
        val path = Path().apply {
            moveTo(x, dm.heightPixels * 0.82f)
            lineTo(x, dm.heightPixels * 0.28f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 220))
            .build()
        runCatching {
            suspendCancellableCoroutine { cont ->
                val sent = service.dispatchGesture(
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
                if (!sent && cont.isActive) cont.resume(false)
            }
        }
    }

    /** Every node of the lock screen's windows, at most a few levels deep: the keypad is a grid of buttons. */
    private fun keypad(service: AccessibilityService): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val windows = try {
            service.windows
        } catch (_: Exception) {
            emptyList()
        }
        val roots = windows.mapNotNull { w -> runCatching { w.root }.getOrNull() }
            .ifEmpty { listOfNotNull(runCatching { service.rootInActiveWindow }.getOrNull()) }
        for (root in roots) collect(root, 0, out)
        return out
    }

    private fun collect(node: AccessibilityNodeInfo?, depth: Int, out: MutableList<AccessibilityNodeInfo>) {
        node ?: return
        if (depth > 8 || out.size > 220) return
        if (PinPad.digitOf(node) != null || PinPad.isConfirm(node)) out += node
        for (i in 0 until node.childCount) collect(node.getChild(i), depth + 1, out)
    }

    private fun tap(node: AccessibilityNodeInfo) {
        var cur: AccessibilityNodeInfo? = node
        repeat(3) {
            val n = cur ?: return
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            cur = n.parent
        }
    }

    /** Whether the keyguard is up right now (used by the run to know if the unlock worked). */
    fun locked(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    /** True when this phone's lock screen asks for a PIN or password at all. */
    fun secure(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    data class Result(val unlocked: Boolean, val reason: String? = null)
}

/**
 * Reading a lock screen keypad: the pure part, tested on the JVM. A key is a button whose text, description or id
 * reads as exactly one digit ("1", "5"), and the confirm key is the one that says so in the languages this phone is
 * set to. Anything else on the screen is not touched.
 */
object PinPad {
    private val CONFIRM_WORDS = setOf(
        "ok", "enter", "done", "confirm", "확인", "엔터", "입력", "완료", "확인 버튼",
    )

    fun digitOf(node: AccessibilityNodeInfo): Int? {
        for (raw in listOf(node.text, node.contentDescription, node.viewIdResourceName)) {
            val s = raw?.toString()?.trim() ?: continue
            if (s.length == 1 && s[0] in '0'..'9') return s[0].digitToInt()
            // "1번" / "1 button" / "key 1": the digit stands alone in the label.
            val words = s.lowercase().split(' ', '·', '(', ')', ',')
            val digit = words.firstOrNull { it.length == 1 && it[0] in '0'..'9' } ?: continue
            return digit[0].digitToInt()
        }
        return null
    }

    fun isConfirm(node: AccessibilityNodeInfo): Boolean {
        for (raw in listOf(node.text, node.contentDescription, node.viewIdResourceName)) {
            val s = raw?.toString()?.trim()?.lowercase() ?: continue
            if (s.isNotEmpty() && CONFIRM_WORDS.any { s == it || s.endsWith(" $it") || s.startsWith("$it ") }) return true
        }
        return false
    }

    /** The pure label match, for the unit test: the digit a key label stands for, or null. */
    fun digitOfLabel(label: String?): Int? {
        val s = label?.trim() ?: return null
        if (s.isEmpty()) return null
        if (s.length == 1 && s[0] in '0'..'9') return s[0].digitToInt()
        val words = s.lowercase().split(' ', '·', '(', ')', ',')
        val digit = words.firstOrNull { it.length == 1 && it[0] in '0'..'9' } ?: return null
        return digit[0].digitToInt()
    }

    /** The pure confirm match, for the unit test. */
    fun isConfirmLabel(label: String?): Boolean {
        val s = label?.trim()?.lowercase() ?: return false
        if (s.isEmpty()) return false
        return CONFIRM_WORDS.any { s == it || s.endsWith(" $it") || s.startsWith("$it ") }
    }
}
