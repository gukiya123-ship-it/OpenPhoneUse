package com.phoneuse.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.agent.MessagePeek
import com.phoneuse.app.AppGraph
import com.phoneuse.app.ThemeMode
import com.phoneuse.i18n.tr
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.PhoneUseTheme
import com.phoneuse.ui.theme.isDark
import com.phoneuse.ui.theme.pu

/**
 * The message peek: a small card at the top of the screen when a long or money/date/address-carrying message arrives
 * from a messenger or the phone's text app. It says who and what, with the tags the message carries, and two taps:
 * 요약 and 답장 초안. Both open the chat with the words already in the field, so the work is one message the user chose
 * to send — not a model call per notification.
 *
 * Drawn by the accessibility service (like the floating button), above other apps; it folds itself away after
 * [MessagePeek.SHOW_MS] and never appears while a shell-less run is operating the screen (a card over the app would be
 * read as part of it). One at a time: a second message while the card is up replaces its text.
 */
class FloatingPeek(private val service: PhoneUseAccessibilityService) {

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())

    private var view: ComposeView? = null
    private var params: WindowManager.LayoutParams? = null
    private var hide: Runnable? = null

    /** The card on screen (read by its composition); null while folded away. */
    private val shown = androidx.compose.runtime.mutableStateOf<MessagePeek.Peek?>(null)

    /** Shows [peek], or replaces the card that is up with it. Main thread. */
    fun show(peek: MessagePeek.Peek) = onMain {
        // Never over a run's own screen: the agent's tap could land on this card.
        if (AppGraph.runner.running.value) return@onMain
        shown.value = peek
        if (view == null) add() else view?.alpha = 1f
        scheduleHide()
    }

    fun dismiss() = onMain {
        hide?.let { main.removeCallbacks(it) }
        hide = null
        shown.value = null
        view?.let { v -> runCatching { wm.removeView(v) } }
        view = null
        params = null
    }

    private fun scheduleHide() {
        hide?.let { main.removeCallbacks(it) }
        val r = Runnable { dismiss() }
        hide = r
        main.postDelayed(r, MessagePeek.SHOW_MS)
    }

    private fun add() {
        val width = WindowManager.LayoutParams.MATCH_PARENT
        val p = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(6)
            // Under the status bar, and clear of the cutout: the card is the first thing under the clock.
            fitInsetsTypes = WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
            title = "Daisy message peek"
        }
        val v = ComposeView(service).apply {
            val owner = OverlayLifecycleOwner()
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            owner.resume()
            setContent {
                val mode by AppGraph.themeMode.collectAsState()
                PhoneUseTheme(isDark(mode ?: ThemeMode.SYSTEM)) {
                    val peek = shown.value
                    if (peek != null) PeekCard(
                        peek = peek,
                        onSummary = { act(peek, MessagePeek.summaryPrompt(peek)) },
                        onReply = { act(peek, MessagePeek.replyPrompt(peek)) },
                        onClose = { dismiss() },
                    )
                }
            }
        }
        runCatching { wm.addView(v, p) }.onFailure {
            view = null
            params = null
            return
        }
        view = v
        params = p
    }

    /** Opens the chat with [prompt] started as a typed message, the same path the composer uses. */
    private fun act(peek: MessagePeek.Peek, prompt: String) {
        dismiss()
        runCatching {
            service.startActivity(
                com.phoneuse.widget.WidgetLinks.prompt(service, com.phoneuse.widget.WidgetPrompt(prompt, typed = true)),
            )
        }
    }

    private fun dp(v: Int): Int = (v * service.resources.displayMetrics.density).toInt()

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }
}

/** The card itself: who, what they said, what it carries, and the two taps. */
@Composable
private fun PeekCard(
    peek: MessagePeek.Peek,
    onSummary: () -> Unit,
    onReply: () -> Unit,
    onClose: () -> Unit,
) {
    val c = pu
    val shape = com.phoneuse.ui.theme.PuMetrics.cardShape
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.accentBorder, shape)
            .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(PuIcons.Chat, null, tint = c.accentText, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(7.dp))
            Text(
                peek.sender,
                Modifier.weight(1f),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = c.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(peek.appLabel, fontSize = 11.5.sp, color = c.textSub, maxLines = 1)
            Spacer(Modifier.width(6.dp))
            Icon(
                PuIcons.Close,
                tr("Close", "닫기"),
                tint = c.textSub,
                modifier = Modifier.size(30.dp).clip(RoundedCornerShape(15.dp)).clickable(role = Role.Button, onClick = onClose).padding(7.dp),
            )
        }
        Text(
            MessagePeek.line(peek.body),
            fontSize = 13.5.sp,
            lineHeight = 19.sp,
            color = c.text2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (tag in peek.tags.take(3)) {
                Text(
                    tag,
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.accentSoft)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.accentText,
                )
            }
            Spacer(Modifier.weight(1f))
            PeekButton(tr("Summary", "요약"), onSummary)
            PeekButton(tr("Reply draft", "답장 초안"), onReply, primary = true)
        }
    }
}

@Composable
private fun PeekButton(text: String, onClick: () -> Unit, primary: Boolean = false) {
    val c = pu
    Text(
        text,
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (primary) c.accent else c.sunken)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Medium,
        color = if (primary) c.onPrimary else c.text,
        maxLines = 1,
    )
}
