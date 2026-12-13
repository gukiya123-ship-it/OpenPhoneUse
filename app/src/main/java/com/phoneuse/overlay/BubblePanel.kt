package com.phoneuse.overlay

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.phoneuse.i18n.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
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
import com.phoneuse.assist.AssistVoiceActivity
import com.phoneuse.assist.VoiceBridge
import com.phoneuse.ui.chat.appendSpeech
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.SendCircle
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.launch

/**
 * The floating button's order sheet: a dimmed screen with the order box at the bottom and the keyboard up. With
 * nothing running the text starts a task in the app in front; while a run goes it steers it, and while the run is
 * paused it carries it on. A paused or running task also gets Resume/Pause and Stop here, so the phone can be
 * handled from the button alone.
 *
 * It is drawn in an activity of the app's own ([BubbleAskActivity]) rather than an overlay window: only an app
 * window gets the keyboard the way the chat does — the cursor, Korean composition while a syllable is still open,
 * and the field staying above the keyboard.
 *
 * With [autoSend] the sheet is opened by holding a button: it listens straight away and sends what was said by
 * itself when the words end, so one hold carries the whole order.
 *
 * Above the field sit the [OneTapChips] for [foreground], the app that was in front when the sheet opened: one tap
 * sends that chip's whole request, so the usual things asked of a chat, shop or map app take no typing at all.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun BubbleSheet(
    /** Runs the text; false when nothing took it (then it stays in the field). */
    onSend: (String) -> Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
    /** Turns the floating button itself off, from the sheet that belongs to it. */
    onHideButton: () -> Unit,
    /** Bumped when the sheet should start listening at once (the button's long press). */
    voiceSignal: Int = 0,
    /** Held rather than tapped: send what is said as soon as the words end, without a tap on the send button. */
    autoSend: Boolean = false,
    /** The package of the app that was in front before the sheet opened (null: a home screen or unknown). */
    foreground: String? = null,
) {
    val c = pu
    val runner = AppGraph.runner
    val running by runner.running.collectAsState()
    val paused by runner.paused.collectAsState()
    val steps by runner.liveSteps.collectAsState()
    var draft by remember { mutableStateOf(TextFieldValue("")) }
    val text = draft.text
    // A refusal belongs to the words that were refused: new words (typed or spoken) clear it.
    var refused by remember(text) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    // The second screen: the floating button is where the owner turns it on and looks at it, without opening the app.
    val bgOn by com.phoneuse.virtual.BackgroundDisplay.active.collectAsState()
    val bgPrefer by com.phoneuse.virtual.BackgroundDisplay.preferBackgroundFlow.collectAsState()
    var bgBusy by remember { mutableStateOf(false) }
    var bgPreview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(Unit) {
        com.phoneuse.virtual.BackgroundDisplay.initState(context)
        if (com.phoneuse.virtual.BackgroundDisplay.preferBackground(context) &&
            com.phoneuse.virtual.BackgroundDisplay.displayId == null
        ) {
            com.phoneuse.virtual.BackgroundDisplay.syncIfNeeded(context)
        }
    }
    val main = remember { Handler(Looper.getMainLooper()) }
    val scope = rememberCoroutineScope()
    var voiceRequest by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(Unit) {
        // Straight to listening: the keyboard would only be in the way of the voice sheet.
        if (voiceSignal > 0) return@LaunchedEffect
        // The activity's own window is already focusable, so the field takes the keyboard right away (an overlay
        // window had to wait for the window manager to hand it focus first).
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }

    // The chips for the app behind the sheet: fixed locally, in no time, and only while nothing is being typed.
    val hasLastTask = runner.currentTask.collectAsState().value.isNotBlank()
    // The screen magnifier: the three actions the screen in front actually supports, from its own labels. It is a
    // reading the service took when the app came forward, so the sheet opens with them and nothing is read behind
    // its own window.
    val magnifier by ScreenChips.latest.collectAsState()
    val guided = remember(foreground, magnifier) { ScreenChips.fresh(foreground, magnifier) }
    val chips = remember(foreground, hasLastTask, guided) {
        guided?.chips?.takeIf { it.isNotEmpty() }
            ?: if (foreground == null) OneTapChips.generic(hasLastTask) else OneTapChips.forPackage(foreground)
    }
    // The modes are one row of their own: a mode is a chain of steps run in one task, not a question about the screen.
    val modes = remember { OneTapChips.modes() }

    /** Listens with the app's own voice sheet and puts what it heard into the field. */
    fun startVoice() {
        if (voiceRequest != null) return
        // The voice sheet is a screen of its own: hand it the screen and the microphone cleanly.
        focusManager.clearFocus()
        keyboard?.hide()
        val id = VoiceBridge.request { spoken ->
            main.post {
                voiceRequest = null
                // The listener keeps its own latest words when the sheet takes them back; text lands where the
                // cursor would have put typed text.
                val words = if (spoken.isNullOrBlank()) null else draft.appendSpeech(spoken)
                if (words != null) draft = words
                if (autoSend) {
                    // One hold is the whole order: it leaves as soon as the words end. Nothing heard (or nothing
                    // taken) leaves the sheet where it is, with the field ready for the words typed instead.
                    if (words != null && words.text.isNotBlank()) refused = !onSend(words.text)
                    if (refused || words == null) {
                        runCatching { focus.requestFocus() }
                        keyboard?.show()
                    }
                }
            }
        }
        voiceRequest = id
        try {
            context.startActivity(
                Intent(context, AssistVoiceActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra(AssistVoiceActivity.EXTRA_BRIDGE_SESSION, id),
            )
        } catch (e: RuntimeException) {
            voiceRequest = null
            VoiceBridge.deliver(id, null)
            Toast.makeText(context, tr("Could not open voice input", "음성 입력을 열 수 없어요"), Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(voiceSignal) {
        if (voiceSignal > 0) startVoice()
    }

    // The sheet can go away while the listener is still open (an instruction sent from elsewhere, the run
    // taking the screen): the session must not stay waiting for a sheet that is gone.
    DisposableEffect(Unit) {
        onDispose { voiceRequest?.let { VoiceBridge.deliver(it, null) } }
    }

    // Back goes one step, like everywhere else on the phone: the keyboard (and the field's focus) first, the sheet
    // after it — never both at once, which is what made Back feel like it did nothing while typing.
    val imeVisible = WindowInsets.isImeVisible
    BackHandler {
        if (imeVisible) {
            focusManager.clearFocus()
            keyboard?.hide()
        } else {
            onClose()
        }
    }

    fun send() {
        if (text.isBlank()) return
        refused = !onSend(text)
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
                .padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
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
                        tr("Daisy", "데이지")
                    },
                    color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                // The button itself, for someone who has had enough of it: a quiet line next to the one that
                // just closes the sheet, so the two are never mistaken for each other.
                Text(
                    tr("Hide button", "버튼 끄기"),
                    color = c.textSub, fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button, onClick = onHideButton)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
                Spacer(Modifier.width(6.dp))
                ClosePill(onClick = onClose)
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

            // 백그라운드 화면: on/off and a small picture of it, so the owner sees what the second screen is doing.
            BackgroundRow(
                on = bgOn,
                prefer = bgPrefer,
                busy = bgBusy,
                preview = bgPreview,
                onToggle = {
                    if (!bgBusy) {
                    bgBusy = true
                    scope.launch {
                        if (bgOn) {
                            com.phoneuse.virtual.BackgroundDisplay.setPreferBackground(context, false)
                            val result = com.phoneuse.virtual.BackgroundDisplay.disable(context)
                            if (result.isFailure) Toast.makeText(context, result.exceptionOrNull()?.message, Toast.LENGTH_LONG).show()
                            bgPreview = null
                        } else {
                            val result = com.phoneuse.virtual.BackgroundDisplay.enable(context)
                            if (result.isSuccess) {
                                com.phoneuse.virtual.BackgroundDisplay.setPreferBackground(context, true)
                            } else {
                                Toast.makeText(context, result.exceptionOrNull()?.message, Toast.LENGTH_LONG).show()
                            }
                        }
                        bgBusy = false
                    }
                    }
                },
                onPreview = {
                    if (!bgBusy && bgOn) {
                    bgBusy = true
                    scope.launch {
                        val shot = com.phoneuse.virtual.BackgroundDisplay.screenshot(context)
                        bgPreview = shot.getOrNull()?.let { bytes ->
                            runCatching {
                                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                            }.getOrNull()
                        }
                        if (bgPreview == null) {
                            Toast.makeText(
                                context,
                                shot.exceptionOrNull()?.message ?: tr("No picture yet", "아직 화면이 없어요"),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                        bgBusy = false
                    }
                    }
                },
            )

            // What people ask of this kind of app, one tap each: the whole request goes, not just the words.
            if (chips.isNotEmpty() && text.isEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (chip in chips) {
                        ActionChip(chip.label, onClick = { refused = !onSend(chip.prompt) })
                    }
                }
            }
            // 공부 · 외출 · 취침: one request that carries the whole chain, run in this one task.
            if (modes.isNotEmpty() && text.isEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (chip in modes) {
                        ActionChip(chip.label, onClick = { refused = !onSend(chip.prompt) })
                    }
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
                        .padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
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
                                onValueChange = { draft = it },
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
                        // Inside the field, at the end of the words: one tap wipes everything typed or spoken and the
                        // keyboard stays up for the next take. Always drawn (faint when there is nothing to clear),
                        // so it is where a clear button is looked for instead of appearing out of nowhere.
                        ClearInputButton(
                            enabled = text.isNotEmpty(),
                            onClick = {
                                draft = TextFieldValue("")
                                runCatching { focus.requestFocus() }
                                keyboard?.show()
                            },
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
                IconBtn(
                    PuIcons.Mic,
                    tr("Voice input", "음성 입력"),
                    onClick = { startVoice() },
                    tint = c.textSub,
                    iconSize = 20.dp,
                    size = 40.dp,
                )
                SendCircle(onClick = { send() }, enabled = text.isNotBlank(), size = 44.dp)
            }

            Text(
                when {
                    refused -> tr("Nothing took it — a task may already be running.", "지금은 보낼 수 없어요. 이미 작업 중일 수 있어요.")
                    running -> tr("Steering goes in with the screen in front of you.", "추가 지시는 지금 화면과 함께 전달돼요.")
                    else -> tr("Ask without opening Daisy.", "데이지를 열지 않고 바로 시키기.")
                },
                color = if (refused) c.danger else c.textSub,
                fontSize = 11.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The background display's row: a toggle pill (백그라운드 · 켜짐), a picture button and the last picture taken, at the
 * size of a thumbnail. Only drawn when the phone has the shell user (the display needs it) or the display is up.
 */
@Composable
private fun BackgroundRow(
    on: Boolean,
    prefer: Boolean,
    busy: Boolean,
    preview: androidx.compose.ui.graphics.ImageBitmap?,
    onToggle: () -> Unit,
    onPreview: () -> Unit,
) {
    val c = pu
    if (!com.phoneuse.virtual.ShellAccess.isShellUser() && !on) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier
                .clip(RoundedCornerShape(18.dp))
                .background(if (on) c.accentSoft else c.chip)
                .border(1.dp, if (on) c.accentBorder else c.line, RoundedCornerShape(18.dp))
                .clickable(role = Role.Button, onClickLabel = tr("Background display", "백그라운드 화면"), onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when {
                    busy -> tr("Working…", "처리 중…")
                    on && prefer -> tr("Background ON", "백그라운드 켜짐")
                    on -> tr("Background ON", "백그라운드 켜짐")
                    else -> tr("Background", "백그라운드")
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (on) c.accentText else c.text2,
            )
        }
        if (on) {
            Text(
                if (preview == null) tr("Preview", "미리보기") else tr("Refresh", "새로고침"),
                Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(c.sunken)
                    .clickable(role = Role.Button, onClick = onPreview)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = c.text2,
            )
            preview?.let { bitmap ->
                androidx.compose.foundation.Image(
                    bitmap,
                    contentDescription = tr("Background display preview", "백그라운드 화면 미리보기"),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.size(40.dp, 64.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, c.line, RoundedCornerShape(8.dp)),
                )
            }
        }
    }
}

/**
 * The sheet's close button: an × and the word for it, in a pill of its own. A bare icon in the corner was where the
 * user looked and found nothing, and the field's clear × sat a few centimetres below it looking the same.
 */
@Composable
private fun ClosePill(onClick: () -> Unit) {
    val c = pu
    Row(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(c.chip)
            .border(1.dp, c.line, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = tr("Close", "닫기") }
            .padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PuIcons.Close, contentDescription = null, tint = c.text, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(tr("Close", "닫기"), color = c.text, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** A one-tap action chip over the order field: its whole request goes when it is tapped. */
@Composable
private fun ActionChip(label: String, onClick: () -> Unit) {
    val c = pu
    Row(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(c.chip)
            .border(1.dp, c.line, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = c.text, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/**
 * The × at the end of the input: clears the whole order (typed and spoken at once) and keeps the field and the
 * keyboard where they are. Faint and inert while there is nothing to clear, so the row stays calm and the button is
 * still in the same place every time.
 */
@Composable
private fun ClearInputButton(enabled: Boolean, onClick: () -> Unit) {
    val c = pu
    Box(
        Modifier
            .size(28.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = tr("Clear input", "입력한 내용 지우기") },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            PuIcons.Close,
            contentDescription = null,
            tint = c.textSub.copy(alpha = if (enabled) 0.9f else 0.25f),
            modifier = Modifier.size(16.dp),
        )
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

/** Toggles background-display multitasking directly from the floating sheet. */
