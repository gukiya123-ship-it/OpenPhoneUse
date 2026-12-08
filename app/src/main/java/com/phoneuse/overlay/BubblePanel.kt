package com.phoneuse.overlay

import com.phoneuse.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.app.AppGraph
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.SendCircle
import com.phoneuse.ui.theme.pu

/**
 * The floating button's order sheet: a dimmed screen with the order box at the bottom and the keyboard up. With
 * nothing running the text starts a task in the app in front; while a run goes it steers it, and while the run is
 * paused it carries it on. A paused or running task also gets Resume/Pause and Stop here, so the phone can be
 * handled from the button alone.
 *
 * It is drawn in an activity of the app's own ([BubbleAskActivity]) rather than an overlay window: only an app
 * window gets the keyboard the way the chat does — the cursor, Korean composition while a syllable is still open,
 * and the field staying above the keyboard.
 */
@Composable
internal fun BubbleSheet(
    /** Runs the text; false when nothing took it (then it stays in the field). */
    onSend: (String) -> Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
) {
    val c = pu
    val runner = AppGraph.runner
    val running by runner.running.collectAsState()
    val paused by runner.paused.collectAsState()
    val steps by runner.liveSteps.collectAsState()
    var draft by remember { mutableStateOf(TextFieldValue("")) }
    var refused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val text = draft.text

    LaunchedEffect(Unit) {
        // The activity's own window is already focusable, so the field takes the keyboard right away (an overlay
        // window had to wait for the window manager to hand it focus first).
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }

    fun send() {
        if (text.isBlank()) return
        if (onSend(text)) {
            refused = false
        } else {
            refused = true
        }
    }

    val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    Box(
        Modifier
            .fillMaxSize()
            .background(c.scrim)
            // A tap outside the sheet puts it away, like any other sheet.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(c.surface)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (running && !paused) c.agentDot else if (paused) c.accentText else c.line),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    if (running) {
                        if (paused) tr("Paused", "일시정지됨") else tr("Working", "작업 중")
                    } else {
                        tr("OpenPhoneUse", "오픈폰")
                    },
                    color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                IconBtn(
                    PuIcons.Close,
                    tr("Close", "닫기"),
                    onClick = onClose,
                    tint = c.textSub,
                    iconSize = 18.dp,
                    modifier = Modifier.size(32.dp),
                )
            }

            if (running) {
                Text(
                    steps.lastOrNull()?.text?.takeIf { !paused }
                        ?: tr("The screen is yours. Send an instruction to carry on.", "화면은 당신 거예요. 지시를 보내면 이어서 할게요."),
                    color = c.text2, fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (paused) {
                        BubbleChip(PuIcons.Play, tr("Resume", "계속"), onClick = onResume)
                    } else {
                        BubbleChip(PuIcons.Pause, tr("Pause", "일시정지"), onClick = onPause)
                    }
                    BubbleChip(PuIcons.Close, tr("Stop", "중단"), danger = true, onClick = onStop)
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(c.sunken)
                        .border(1.dp, c.inputBorder, RoundedCornerShape(24.dp))
                        .clickable(interactionSource = null, indication = null) {
                            runCatching { focus.requestFocus() }
                            keyboard?.show()
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) {
                        Text(
                            if (paused) tr("Send an instruction to carry on", "지시를 보내면 이어서 할게요")
                            else if (running) tr("Add an instruction…", "지시 추가…")
                            else tr("What should I do?", "무엇을 해 드릴까요?"),
                            color = c.textSub, fontSize = 15.sp, maxLines = 1,
                        )
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = {
                            draft = it
                            if (refused) refused = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus)
                            .semantics { contentDescription = tr("Order", "지시") },
                        textStyle = TextStyle(color = c.text, fontSize = 15.sp),
                        cursorBrush = SolidColor(c.accent),
                        // A TextFieldValue, not a plain string: the open Korean syllable keeps its composition.
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                    )
                }
                Spacer(Modifier.width(6.dp))
                SendCircle(onClick = { send() }, enabled = text.isNotBlank(), size = 44.dp)
            }

            Text(
                when {
                    refused -> tr("Nothing took it — a task may already be running.", "지금은 보낼 수 없어요. 이미 작업 중일 수 있어요.")
                    running -> tr("Steering goes in with the screen in front of you.", "추가 지시는 지금 화면과 함께 전달돼요.")
                    else -> tr("Ask without opening OpenPhoneUse.", "오픈폰을 열지 않고 바로 시키기.")
                },
                color = if (refused) c.danger else c.textSub, fontSize = 11.5.sp, maxLines = 1,
            )
        }
    }
}

/** A small pill button of the sheet (Pause / Resume / Stop). */
@Composable
private fun BubbleChip(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val c = pu
    val tint = if (danger) c.danger else c.text
    Row(
        Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (danger) c.dangerSoft else c.chip)
            .border(1.dp, if (danger) c.dangerBorder else c.line, RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, color = tint, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
