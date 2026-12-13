package com.phoneuse.virtual

import android.content.Context
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import com.phoneuse.i18n.tr
import com.phoneuse.service.PhoneUseAccessibilityService
import kotlinx.coroutines.delay

/**
 * The wireless-debugging navigator (v0.0.55): instead of telling the user to find Developer options › Wireless
 * debugging › Pair device with pairing code themselves, the app opens those screens and presses the rows on them
 * with the accessibility service, leaving the pairing window — the one that prints the six digits — on screen.
 *
 * It only walks the phone's own Settings UI. Nothing here needs a computer, a shell or a permission beyond the
 * accessibility service the app already asks for. When the service is off (or the phone's Settings names these rows
 * differently) it opens Developer options and returns what it could not do, so the dialog can say so.
 */
object WirelessDebugNavigator {

    /** What happened, for the pairing dialog's status line. */
    data class Result(val opened: Boolean, val pairingShown: Boolean, val message: String)

    suspend fun open(context: Context, pairing: Boolean = true): Result {
        val service = PhoneUseAccessibilityService.instance
            ?: return Result(false, false, tr(
                "Accessibility is off, so the screens cannot be pressed for you. Developer options are open.",
                "접근성이 꺼져 있어 화면을 대신 눌러 줄 수 없어요. 개발자 옵션은 열어 두었어요.",
            )).also { openDeveloperOptions(context) }

        openDeveloperOptions(context)
        // The Settings app takes a moment to draw; the rows are pressed as soon as they are readable.
        val dev = awaitRow(service, DEV_WORDS, 4_000)
        if (dev == null) {
            return Result(false, false, tr(
                "Couldn't find \"Wireless debugging\" in Developer options. Turn it on there, then come back.",
                "개발자 옵션에서 \"무선 디버깅\"을 찾지 못했어요. 거기서 켜고 다시 와 주세요.",
            ))
        }
        click(dev)
        delay(700)
        val page = awaitRow(service, WIRELESS_WORDS, 3_000)
        // The switch on the wireless debugging page: on already is what the pairing window needs.
        val toggle = findRow(service, WIRELESS_TOGGLE_WORDS, checkable = true) ?: findRow(service, WIRELESS_WORDS, checkable = true)
        if (toggle != null && !toggle.isChecked) {
            click(toggle)
            delay(900)
        }
        // A first switch-on may ask about the network; the dialog's own OK is the way past it.
        clickAny(service, setOf("허용", "확인", "allow", "ok"))
        delay(400)
        if (!pairing) {
            return Result(true, false, tr(
                "Wireless debugging is open. Turn it on and keep this screen open.",
                "무선 디버깅 화면을 열었어요. 켜 두고 이 화면을 유지하세요.",
            ))
        }
        val pair = awaitRow(service, PAIR_WORDS, 4_000)
        if (pair == null) {
            return Result(true, false, tr(
                "Wireless debugging is open, but \"Pair device with pairing code\" was not found. Press it yourself and keep it open.",
                "무선 디버깅은 열었는데 \"페어링 코드로 기기 페어링\"을 찾지 못했어요. 직접 눌러 창을 열어 두세요.",
            ))
        }
        click(pair)
        delay(900)
        return Result(true, true, tr(
            "The pairing window is open. Its six-digit code is read by itself — keep it on screen.",
            "페어링 창을 열었어요. 6자리 코드는 알아서 읽어요 · 창을 닫지 마세요.",
        ))
    }

    private fun openDeveloperOptions(context: Context) {
        val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** Waits for a row whose text or description contains one of [words]; the row itself or a clickable parent. */
    private suspend fun awaitRow(
        service: PhoneUseAccessibilityService,
        words: List<String>,
        timeoutMs: Long,
    ): AccessibilityNodeInfo? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            findRow(service, words)?.let { return it }
            delay(180)
        }
        return null
    }

    private fun findRow(
        service: PhoneUseAccessibilityService,
        words: List<String>,
        checkable: Boolean = false,
    ): AccessibilityNodeInfo? {
        val roots = try {
            service.windows.mapNotNull { runCatching { it.root }.getOrNull() }
        } catch (_: Exception) {
            listOfNotNull(runCatching { service.rootInActiveWindow }.getOrNull())
        }
        for (root in roots) {
            hit(root, words, checkable, 0)?.let { return it }
        }
        return null
    }

    private fun hit(node: AccessibilityNodeInfo?, words: List<String>, checkable: Boolean, depth: Int): AccessibilityNodeInfo? {
        node ?: return null
        if (depth > 10) return null
        val label = listOfNotNull(node.text, node.contentDescription).joinToString(" ").lowercase()
        val matches = label.isNotEmpty() && words.any { label.contains(it) }
        if (matches && (!checkable || node.isCheckable)) return clickable(node) ?: node
        for (i in 0 until node.childCount) {
            hit(node.getChild(i), words, checkable, depth + 1)?.let { return it }
        }
        return null
    }

    private fun clickAny(service: PhoneUseAccessibilityService, words: Set<String>) {
        val row = findRow(service, words.toList()) ?: return
        click(row)
    }

    /** The node itself when it takes a click, else the nearest ancestor that does (a Settings row's label). */
    private fun clickable(start: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = start
        repeat(4) {
            val n = cur ?: return null
            if (n.isClickable) return n
            cur = n.parent
        }
        return null
    }

    private fun click(node: AccessibilityNodeInfo) {
        val target = clickable(node) ?: node
        if (!target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            // A switch row is often toggled by its own action rather than by a click.
            runCatching { target.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        }
    }

    private val DEV_WORDS = listOf("무선 디버깅", "wireless debugging")
    private val WIRELESS_WORDS = listOf("무선 디버깅", "wireless debugging")
    private val WIRELESS_TOGGLE_WORDS = listOf("무선 디버깅 사용", "use wireless debugging", "무선 디버깅")
    private val PAIR_WORDS = listOf("페어링 코드로 기기 페어링", "pair device with pairing code", "페어링 코드")
}
