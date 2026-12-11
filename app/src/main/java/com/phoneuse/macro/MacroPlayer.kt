package com.phoneuse.macro

import com.phoneuse.agent.DeviceController
import com.phoneuse.agent.GlobalAction
import com.phoneuse.agent.SettleKind
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode

/**
 * Carries out a saved route again, on the phone alone: no model call, no thinking, no screenshot. The live screen is
 * read between steps, but only to find the control the route names and to check the app did not wander off.
 *
 * It refuses to replay when the screen is not the one the route was recorded on ([matches]): a changed screen is
 * exactly where a remembered tap would land on the wrong thing, and the caller then hands the request to the model
 * as usual. The whole route is expected in about a second; a step that cannot be completed fails the replay rather
 * than guessing a point.
 */
object MacroPlayer {

    data class Result(val ok: Boolean, val reason: String = "", val ms: Long = 0L, val steps: Int = 0)

    /**
     * Whether [macro] may run on [screen]: the same app, and (unless the route starts by opening the app) at least
     * [MATCH_SHARE] of the labels it was recorded on are on the screen now. A screen with none of them is a
     * different screen.
     */
    fun matches(macro: Macro, screen: CompressedScreen?): Boolean {
        if (screen == null) return false
        if (macro.screen.isEmpty()) return screen.packageName == macro.packageName
        if (screen.packageName != macro.packageName) return false
        val live = MacroRecorderHub.labelsOf(screen)
        if (live.isEmpty()) return false
        val shared = macro.screen.count { want -> live.any { it == want || it.contains(want) || want.contains(it) } }
        return shared >= maxOf(1, (macro.screen.size * MATCH_SHARE).toInt())
    }

    /** Plays [macro] from wherever the phone is now. */
    suspend fun play(device: DeviceController, macro: Macro): Result {
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started) / 1_000_000
        var screen = read(device)
        var done = 0
        for ((at, step) in macro.steps.withIndex()) {
            if (at == 0 && step.action == "open") {
                if (!device.launchApp(step.packageName.ifEmpty { macro.packageName })) {
                    return Result(false, "앱을 열지 못했어요", elapsed(), done)
                }
                device.settleAfterAction(null, SettleKind.APP)
                screen = read(device)
                done++
                continue
            }
            if (at == 0 || screen?.packageName != macro.packageName) {
                // Without an open step the route starts on the screen the user is looking at: it must be the one
                // the route was recorded on.
                if (!matches(macro, screen)) return Result(false, "화면이 달라졌어요", elapsed(), done)
            }
            val ok = when (step.action) {
                "tap" -> tap(device, screen, step)
                "type" -> type(device, screen, step)
                "scroll" -> device.scroll(null, step.direction.ifEmpty { "down" })
                "key" -> device.globalAction(
                    when (step.key) {
                        "home" -> GlobalAction.HOME
                        "recents" -> GlobalAction.RECENTS
                        else -> GlobalAction.BACK
                    },
                )
                else -> false
            }
            if (!ok) return Result(false, "${at + 1}번째 동작에서 막혔어요", elapsed(), done)
            device.settleAfterAction(null)
            screen = read(device)
            done++
        }
        return Result(true, "", elapsed(), done)
    }

    private suspend fun read(device: DeviceController): CompressedScreen? =
        runCatching { TreeCompressor.compress(device.snapshot()) }.getOrNull()

    /** The element [label] names: an exact label first, then one that contains it; the first clickable match. */
    fun find(screen: CompressedScreen?, label: String, editable: Boolean = false): UiNode? {
        if (screen == null || label.isBlank()) return null
        val all = screen.elements.keys.sorted().mapNotNull { i -> screen.elements[i]?.let { i to it } }
        fun pick(predicate: (Int, UiNode) -> Boolean): UiNode? = all.firstOrNull { (i, n) ->
            val text = screen.fullLabels[i]?.trim().orEmpty()
            predicate(i, n) && text.isNotEmpty()
        }?.second
        val exact = { i: Int, _: UiNode -> screen.fullLabels[i]?.trim() == label }
        val loose = { i: Int, _: UiNode -> screen.fullLabels[i]?.trim()?.contains(label) == true }
        return pick { i, n -> exact(i, n) && if (editable) n.editable else n.clickable }
            ?: pick { i, n -> loose(i, n) && if (editable) n.editable else n.clickable }
            ?: pick { i, n -> exact(i, n) }
            ?: pick { i, n -> loose(i, n) }
    }

    private suspend fun tap(device: DeviceController, screen: CompressedScreen?, step: MacroStep): Boolean {
        val node = find(screen, step.label)
        if (node != null) {
            if (device.click(node)) return true
            val b = node.bounds
            return device.tap(b.centerX, b.centerY)
        }
        val w = screen?.displayWidth ?: 0
        val h = screen?.displayHeight ?: 0
        if (step.x in 0f..1f && step.y in 0f..1f && w > 0 && h > 0) {
            // The control is gone but the route still knows where it sat: only the exact recorded spot is used.
            return device.tap((step.x * w).toInt(), (step.y * h).toInt())
        }
        return false
    }

    private suspend fun type(device: DeviceController, screen: CompressedScreen?, step: MacroStep): Boolean {
        val node = find(screen, step.label, editable = true) ?: return false
        if (!device.setText(node, step.text)) return false
        if (step.key == "submit") device.imeEnter(node)
        return true
    }

    /** How much of the recorded screen must still be visible; a near match is a changed screen. */
    const val MATCH_SHARE = 0.60f
}

/**
 * The macro a one-tap button asked for, held until the run that carries it out starts (the button puts the macro's
 * sentence in the chat, and the runner picks the pending macro up for that sentence rather than asking a model).
 */
object MacroLaunch {
    @Volatile
    private var pending: String? = null

    @Volatile
    private var pendingTitle: String = ""

    fun request(id: String, title: String) {
        pending = id
        pendingTitle = title
    }

    /** The macro id waiting for [text], when the sentence is the one the button wrote; it is consumed. */
    @Synchronized
    fun take(text: String): String? {
        val id = pending ?: return null
        if (pendingTitle.isNotBlank() && text.trim() != pendingTitle.trim()) return null
        pending = null
        pendingTitle = ""
        return id
    }

    @Synchronized
    fun clear() {
        pending = null
        pendingTitle = ""
    }
}
