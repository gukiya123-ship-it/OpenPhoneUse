package com.phoneuse.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu

/**
 * What the floating button opens on a tap: an order in the chat, the run's own pause / stop while a task is in
 * progress, and a call (v0.0.72). Tapping the order row opens the order sheet; holding it opens the same sheet already
 * listening, and what is said is sent by itself when the words end, without a second tap.
 *
 * The window behind it is as big as the usable screen so that a tap anywhere else — on the button itself included —
 * folds the buttons away, the way a tap outside any other popup does. [at] is where they sit in it, in pixels.
 */
@Composable
internal fun BubbleMenu(
    at: OverlayBox,
    rows: List<BubbleMenuLogic.Row>,
    paused: Boolean,
    callActive: Boolean,
    screenOn: Boolean,
    onDismiss: () -> Unit,
    onChat: () -> Unit,
    onSpeak: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onCall: () -> Unit,
    onScreen: () -> Unit,
) {
    val c = pu
    val shape = RoundedCornerShape(18.dp)
    val density = LocalDensity.current
    Box(
        Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
    ) {
        Column(
            Modifier
                .offset { IntOffset(at.x, at.y) }
                .width(with(density) { at.width.toDp() })
                .height(with(density) { at.height.toDp() })
                .shadow(8.dp, shape)
                .clip(shape)
                .background(c.surface)
                .border(1.dp, c.line, shape)
                // A tap on the panel itself is not a tap outside it.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(horizontal = 4.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for (row in rows) {
                when (row) {
                    BubbleMenuLogic.Row.ORDER -> {
                        MenuRow(
                            PuIcons.Lines,
                            tr("Give an order in chat", "채팅으로 명령하기"),
                            onClick = onChat,
                            onLongClick = onSpeak,
                        )
                        Text(
                            tr("Hold to speak, then let go", "꾹 누르면 말해서 바로 보내요"),
                            color = c.textSub,
                            fontSize = 9.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp, bottom = 1.dp),
                        )
                    }
                    BubbleMenuLogic.Row.PAUSE -> MenuRow(
                        if (paused) PuIcons.Play else PuIcons.Pause,
                        if (paused) tr("Resume", "계속") else tr("Pause", "일시정지"),
                        onClick = if (paused) onResume else onPause,
                    )
                    BubbleMenuLogic.Row.STOP -> MenuRow(
                        PuIcons.Close,
                        tr("Stop task", "작업 중단"),
                        onClick = onStop,
                        danger = true,
                    )
                    BubbleMenuLogic.Row.CALL -> MenuRow(
                        PuIcons.Phone,
                        if (callActive) tr("Go to call", "통화 화면") else tr("Start a call", "통화 걸기"),
                        onClick = onCall,
                    )
                    // v0.0.85: the background screen preview (system-overlay PIP) — one tap opens it, another closes it.
                    BubbleMenuLogic.Row.SCREEN -> MenuRow(
                        PuIcons.Screen,
                        if (screenOn) tr("Turn off screen preview", "화면 끄기") else tr("Screen preview", "화면"),
                        onClick = onScreen,
                    )
                }
            }
        }
    }
}

/** One row of the menu: an icon, its words, and a whole row that answers a tap (and, for the chat, a hold). */
@Composable
private fun MenuRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    danger: Boolean = false,
) {
    val c = pu
    val ink = if (danger) c.danger else c.text
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                role = Role.Button,
                onClickLabel = label,
                onLongClickLabel = onLongClick?.let { tr("Speak", "말해서 보내기") },
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(c.sunken),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(13.dp))
        }
        Spacer(Modifier.width(7.dp))
        Text(
            label,
            color = ink,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
