package com.phoneuse.overlay

import com.phoneuse.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.ui.chat.CardHeader
import com.phoneuse.ui.chat.ConfirmDetails
import com.phoneuse.ui.chat.OptionButtons
import com.phoneuse.ui.chat.confirmCopy
import com.phoneuse.ui.chat.look
import com.phoneuse.ui.theme.ButtonKind
import com.phoneuse.ui.theme.ButtonPair
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.PlexSans
import com.phoneuse.ui.theme.PuButton
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.SendCircle
import com.phoneuse.ui.theme.pu
import com.phoneuse.ui.voice.VoiceBar
import com.phoneuse.voice.VoicePhase
import com.phoneuse.voice.VoiceState
import kotlinx.coroutines.delay

/** The agent-activity blue stays the same in light and dark (OverlayRunning board). */
private val GlowEdge = Color(0xFF00CEC8)
private val GlowSoft = Color(0xFF66E2DE)
private val Halo = Color(0xFF00CEC8)

/**
 * Takes the touch down that lands on the dock's field, before the text field sees it. The dock's window starts
 * non-focusable (`FLAG_NOT_FOCUSABLE`) so the app underneath keeps the screen while the agent works; a tap therefore
 * never gives the window focus, so `onFocusChanged` never fires and the field would wait for a focus it cannot get
 * (no keyboard, nothing to type into). Here the down itself asks for input focus — the manager drops the flag at
 * once — focuses the field, and the keyboard follows from [onTouchDown]'s "wants keyboard" state.
 */
private fun Modifier.dockTyping(focus: FocusRequester, onTouchDown: () -> Unit): Modifier =
    pointerInput(focus) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            onTouchDown()
            runCatching { focus.requestFocus() }
        }
    }

private const val GLOW_STEPS = 24
private const val CORNER_DP = 36f
private const val EDGE_DP = 3f
private const val GLOW_DP = 26f

/** The working card's log block: [WorkCardLog.ROWS] rows of this line height, the same height on every step. */
private val LOG_LINE = 19.5.sp

/** The one-line hint's height; the field below it keeps this distance from the window's bottom in every state. */
private val HINT_ROW = 18.dp

@Composable
fun BorderGlow(phase: AgentPhase) {
    // The glow breathes only while THINKING, and a few frames a second: a full-screen layer redrawn on every frame
    // is frame work taken from the app the agent is operating (see [Pulse]).
    val pulse = rememberSlowPulse(active = phase == AgentPhase.THINKING)
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = if (phase == AgentPhase.THINKING) pulse else 0.75f }
            .drawBehind { drawInnerGlow() },
    )
}

private fun DrawScope.drawInnerGlow() {
    val edge = EDGE_DP.dp.toPx()
    val glow = GLOW_DP.dp.toPx()
    val corner = CORNER_DP.dp.toPx()
    // Fading rings first (outermost = strongest), then the crisp edge on top.
    val stepPx = glow / GLOW_STEPS
    for (i in 0 until GLOW_STEPS) {
        val inset = edge + i * stepPx + stepPx / 2
        val falloff = 1f - i / GLOW_STEPS.toFloat()
        drawRoundRect(
            color = GlowSoft.copy(alpha = 0.32f * falloff * falloff),
            topLeft = Offset(inset, inset),
            size = Size(size.width - 2 * inset, size.height - 2 * inset),
            cornerRadius = CornerRadius((corner - inset).coerceAtLeast(0f)),
            style = Stroke(stepPx + 0.5f),
        )
    }
    drawRoundRect(
        color = GlowEdge,
        topLeft = Offset(edge / 2, edge / 2),
        size = Size(size.width - edge, size.height - edge),
        cornerRadius = CornerRadius(corner),
        style = Stroke(edge),
    )
}

/**
 * The docked panel at the bottom of the screen while the agent works (OverlayRunning board): status and
 * a stop chip, the last three log lines, and an input to steer. A question card takes the panel's place
 * (OverlayConfirm board), with the input and stop below it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DockContent(
    state: AgentUiState,
    draft: TextFieldValue,
    /** The id of the card the user folded away with Back; null when none is folded. */
    foldedCardId: Long? = null,
    /** A tap on the folded bar: the card comes back in full. */
    onUnfold: () -> Unit = {},
    onDraftChange: (TextFieldValue) -> Unit,
    focusClears: Int,
    onStop: () -> Unit,
    onSubmit: (DockCard?) -> Boolean,
    /** The 우선 chip on the working field: the words become an urgent task; the run is held and comes back after it. */
    onPriority: (String) -> Boolean = { false },
    onCardResult: (id: Long, result: String) -> Unit,
    onInputFocus: (Boolean) -> Unit,
    onVoice: () -> Unit = {},
    /** The dock's 🎤 panel: drawn above the card while a dictation is up, null when none is. */
    voice: VoiceState? = null,
    onVoiceDone: () -> Unit = {},
    onVoiceCancel: () -> Unit = {},
    onVoiceRetry: () -> Unit = {},
    onVoiceClear: () -> Unit = {},
    onMoveHandoff: () -> Unit = {},
    handoffSize: IntSize? = null,
    onPause: () -> Unit = {},
    onResume: () -> Unit = {},
    /** Starts a live call (or returns to one already on) without leaving the work on screen. */
    onCall: () -> Unit = {},
    /** A call is already up: the chip then just shows it. */
    callActive: Boolean = false,
) {
    val card = state.card
    if (card is DockCard.HandOff) {
        HandoffBar(
            card = card,
            availableSize = handoffSize,
            onMove = onMoveHandoff,
            onDone = { onCardResult(card.id, OverlayUserGate.HAND_OFF_DONE) },
            onStop = onStop,
        )
        return
    }
    // v0.0.72: with nothing to answer, the dock draws nothing at all — no working card, no one-line bar, no field.
    // The app under the run keeps its screen, and the run's controls are on the floating button (see [DockVisibility]).
    if (!DockVisibility.shows(state)) return

    var wantKeyboard by remember { mutableStateOf(false) }
    var sendRefused by remember(draft.text) { mutableStateOf(false) }
    // v0.0.63: bumped whenever a send emptied the field, so the text field is a fresh node. The keyboard can still
    // hold half a Korean syllable when 보내기 is pressed; a rebuilt field has nothing to put the sent words back into
    // (the owner: "작업 중 입력창 보내기 눌러도 글씨가 안 사라진다").
    var fieldEpoch by remember { mutableStateOf(0) }
    // While the agent operates the phone the dock is a one-line bar; a tap opens the full panel.
    var opened by rememberSaveable { mutableStateOf(false) }
    // Opened from the bar's 지시 button: the field takes the keyboard at once, so an instruction needs no extra tap.
    var focusOnOpen by remember { mutableStateOf(false) }
    val inputFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // v0.0.77: drops the Korean IME's composing syllable when a send empties the dock's field.
    val imeReset = com.phoneuse.ui.chat.rememberImeReset()

    LaunchedEffect(wantKeyboard) {
        if (wantKeyboard) {
            delay(120) // the window must become focusable before the IME can attach
            keyboard?.show()
            wantKeyboard = false
        }
    }

    LaunchedEffect(focusOnOpen) {
        if (!focusOnOpen) return@LaunchedEffect
        focusOnOpen = false
        wantKeyboard = true
        delay(60)
        runCatching { inputFocus.requestFocus() }
    }

    // The overlay asks for this before gestures and system keys so they reach the app, not the dock.
    LaunchedEffect(focusClears) {
        if (focusClears > 0) focusManager.clearFocus()
    }

    // Back or IME dismissal leaves the text field focused; drop focus so the dock gives the window focus back.
    val imeVisible = WindowInsets.isImeVisible
    var imeWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeWasVisible && !imeVisible) focusManager.clearFocus()
        imeWasVisible = imeVisible
    }

    // Text typed while a question card is open answers that card (with its id); otherwise it steers.
    // The field is emptied here, by the dock itself, the moment the words are taken: the run may be folding the dock
    // away, the draft may have moved to a conversation the panel only joined, and neither may leave the words behind.
    fun send() {
        if (draft.text.isBlank()) return
        val outcome = com.phoneuse.ui.chat.FieldSend.commit(draft.text) { onSubmit(state.card) }
        if (!com.phoneuse.ui.chat.FieldSend.empties(outcome)) {
            sendRefused = outcome == com.phoneuse.ui.chat.FieldSend.Outcome.KEPT
            return
        }
        sendRefused = false
        onDraftChange(com.phoneuse.ui.chat.FieldSend.valueAfter(outcome, draft))
        fieldEpoch++
        imeReset()
        focusManager.clearFocus()
        keyboard?.hide()
        // v0.0.68: the words went to the run, so the panel folds back to its bar — also while a task is running, which
        // used to leave the opened field and the keyboard sitting over the app after 보내기 ("작업 중 입력창 보내고
        // 안사라져"). A paused run is the same: the dock goes back to its one line over the app's screen.
        opened = false
    }

    // 우선: the words go in front of the run instead of into it; the run is held where it stands and comes back.
    // The same emptying as 보내기 (v0.0.63: this path used to leave the words in the field).
    fun priority() {
        if (state.card != null || draft.text.isBlank()) return
        val outcome = com.phoneuse.ui.chat.FieldSend.commit(draft.text) { onPriority(it) }
        if (!com.phoneuse.ui.chat.FieldSend.empties(outcome)) {
            sendRefused = outcome == com.phoneuse.ui.chat.FieldSend.Outcome.KEPT
            return
        }
        sendRefused = false
        onDraftChange(com.phoneuse.ui.chat.FieldSend.valueAfter(outcome, draft))
        fieldEpoch++
        imeReset()
        focusManager.clearFocus()
        keyboard?.hide()
        // The same fold as 보내기: the panel goes back to the working bar once its words are in.
        opened = false
    }

    // A paused run gets its own bar: the state, Resume, Stop, and an instruction field that resumes with it.
    val pausedBar = card == null && state.paused && !opened
    // While the agent operates the phone the dock is a one-line bar; a tap opens the full panel.
    val compactBar = card == null && state.compact && !opened
    // A card folded with Back keeps waiting in a one-line bar: the run does not lose its question, and a tap opens
    // it again.
    val foldedBar = card != null && card.id == foldedCardId && !opened

    val c = pu
    val border = when (card) {
        is DockCard.Confirm -> card.category.look(c).border
        null -> if (c.dark) c.line else c.accentBorder.copy(alpha = 0.6f)
        else -> c.line
    }
    val shape = RoundedCornerShape(30.dp)

    // One card stack in the dock's window: the keyboard at the bottom of the screen, then the 🎤 panel, then the
    // working card above it. Everything the run needs to show stays up while the user talks.
    Column(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(start = 8.dp, end = 8.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // The grabber: the dock's mark and the line it is held by. The dock stays at the bottom of the screen.
        Box(
            Modifier
                .fillMaxWidth()
                .height(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            // The app's mark rides on top of the working bar, so the dock reads as Daisy's while it works.
            com.phoneuse.ui.theme.DaisyLogo(
                size = 16.dp,
                description = null,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 6.dp),
                // The petals turn while Daisy works, as on the floating button; a waiting or paused run is still.
                spinning = state.phase == AgentPhase.THINKING || state.phase == AgentPhase.ACTING,
            )
            Box(Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(c.textSub.copy(alpha = 0.45f)))
        }
        if (voice != null) {
            DockVoicePanel(
                state = voice,
                onDone = onVoiceDone,
                onCancel = onVoiceCancel,
                onRetry = onVoiceRetry,
                onClear = onVoiceClear,
            )
        }
        when {
            foldedBar -> FoldedCardBar(
                card = card,
                onOpen = {
                    onUnfold()
                    opened = true
                },
                onStop = onStop,
            )
            pausedBar -> PausedBar(
                draft = draft,
                fieldEpoch = fieldEpoch,
                onDraftChange = onDraftChange,
                onSend = { send() },
                onFocus = { focused ->
                    onInputFocus(focused)
                    if (focused) wantKeyboard = true
                },
                onResume = onResume,
                onStop = onStop,
                onOpen = { opened = true },
                refused = sendRefused,
                onVoice = onVoice,
            )
            compactBar -> CompactBar(
                state, onStop, onPause, onResume,
                onOpen = { opened = true },
                onInstruct = {
                    opened = true
                    focusOnOpen = true
                },
                onCall = onCall,
                callActive = callActive,
            )
            else -> WorkCard(
                state = state,
                card = card,
                draft = draft,
                fieldEpoch = fieldEpoch,
                onDraftChange = onDraftChange,
                onStop = onStop,
                onCardResult = onCardResult,
                onInputFocus = onInputFocus,
                onVoice = onVoice,
                onSend = { send() },
                onPriority = { priority() },
                sendRefused = sendRefused,
                inputFocus = inputFocus,
                onNeedKeyboard = { wantKeyboard = true },
                onShrink = { opened = false },
                onPause = onPause,
                onResume = onResume,
                onCall = onCall,
                callActive = callActive,
                border = border,
                shape = shape,
            )
        }
    }
}

/**
 * The dock's 🎤 panel: it listens in the dock's own window, drawn just above the working card, so the keyboard,
 * the panel and the card are on screen together and a dictation never takes the working card away. Tapping the
 * ■ (or the 🎤 again) finishes and the words go into the instruction field.
 */
@Composable
private fun DockVoicePanel(
    state: VoiceState,
    onDone: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onClear: () -> Unit,
) {
    val c = pu
    val shape = RoundedCornerShape(22.dp)
    val listening = state.listening
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(16.dp, shape, ambientColor = Color(0x2E14161A), spotColor = Color(0x2E14161A))
            .clip(shape)
            .background(c.surface)
            .border(1.dp, if (listening) c.accentBorder else c.line, shape)
            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            Modifier.padding(start = 4.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                PuIcons.Mic,
                null,
                tint = if (state.phase == VoicePhase.ERROR) c.textSub else c.accentText,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                if (state.phase == VoicePhase.ERROR) tr("Voice input", "음성 입력") else tr("Speaking an instruction", "말로 지시하기"),
                Modifier.weight(1f),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = c.accentText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                tr("Goes into the field", "다 말하면 입력창에 들어가요"),
                fontSize = 11.5.sp,
                color = c.textSub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        VoiceBar(
            state = state,
            onCancel = onCancel,
            onDone = onDone,
            onRetry = onRetry,
            onClear = onClear,
        )
    }
}

/** The dock's working card: a question card, or the status, log lines and instruction field of a running one. */
@Composable
private fun WorkCard(
    state: AgentUiState,
    card: DockCard?,
    draft: TextFieldValue,
    /** Bumped when a send emptied the field: the field is rebuilt, so no pending syllable comes back (v0.0.63). */
    fieldEpoch: Int,
    onDraftChange: (TextFieldValue) -> Unit,
    onStop: () -> Unit,
    onCardResult: (id: Long, result: String) -> Unit,
    onInputFocus: (Boolean) -> Unit,
    onVoice: () -> Unit,
    onSend: () -> Unit,
    onPriority: () -> Unit,
    sendRefused: Boolean,
    inputFocus: FocusRequester,
    onNeedKeyboard: () -> Unit,
    onShrink: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    /** A drag on the card's header moves the dock, like the grabber above it. */
    onCall: () -> Unit,
    callActive: Boolean,
    border: Color,
    shape: RoundedCornerShape,
) {
    val c = pu
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(
                18.dp,
                shape,
                ambientColor = c.text.copy(alpha = if (c.dark) 0.5f else 0.14f),
                spotColor = c.text.copy(alpha = if (c.dark) 0.5f else 0.18f),
            )
            .clip(shape)
            .background(if (card == null) c.surface.copy(alpha = 0.97f) else c.surface)
            .border(1.5.dp, border, shape)
            .padding(
                start = if (card == null) 12.dp else 16.dp,
                end = if (card == null) 12.dp else 16.dp,
                top = if (card == null) 14.dp else 16.dp,
                bottom = if (card == null) 10.dp else 16.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(if (card == null) 10.dp else 12.dp),
    ) {
        val input: @Composable (String, Boolean) -> Unit = { placeholder, stopInPill ->
            InputPill(
                draft = draft,
                fieldEpoch = fieldEpoch,
                onText = onDraftChange,
                placeholder = placeholder,
                stopInPill = stopInPill,
                onSend = onSend,
                onStop = onStop,
                onVoice = onVoice,
                onPriority = onPriority.takeIf { card == null },
                focusRequester = if (card == null) inputFocus else null,
                onFocus = { focused ->
                    onInputFocus(focused)
                    if (focused) onNeedKeyboard()
                },
            )
        }
        if (card == null) {
            Row(
                Modifier.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusHeader(state.phase, state.paused, onStop, Modifier.weight(1f))
                CallChip(callActive, onCall)
                PauseChip(state.paused, onPause, onResume)
                IconBtn(
                    PuIcons.ChevronDown,
                    tr("Shrink to one line", "한 줄로 접기"),
                    onClick = onShrink,
                    tint = c.textSub,
                    modifier = Modifier.size(36.dp),
                )
            }
            LogLines(state)
            // The hint sits above the field, never below it: the field is the last line of the card and keeps the
            // same distance from the window's bottom whatever the card is showing (a card opening used to move it).
            Row(
                Modifier.align(Alignment.CenterHorizontally).height(HINT_ROW),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (state.paused) PuIcons.Play else PuIcons.Send,
                    null,
                    tint = c.textSub,
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    if (state.paused) tr("The screen is yours; sending carries on", "화면은 당신 거예요. 보내면 이어서 할게요")
                    else tr("Type below to add an instruction while I work", "작업 중에도 아래 입력창에 바로 지시할 수 있어요"),
                    fontSize = 11.5.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            input(
                if (state.paused) tr("Send an instruction to carry on", "지시를 보내면 이어서 할게요")
                else tr("Add instruction…", "지시 추가…"),
                false,
            )
        } else {
            // The card moves the dock as well: grab anywhere on its text, its buttons or the space around them and
            // the window follows (a tap still presses the button — a drag starts only past the touch slop).
            Column(Modifier.fillMaxWidth()) {
                CardBody(card) { result -> onCardResult(card.id, result) }
            }
            // The same height the hint takes, so the field stays exactly where it was when the card opened.
            Spacer(Modifier.height(HINT_ROW))
            input(if (card is DockCard.Ask) tr("You can type another answer", "다른 답을 써도 돼요") else tr("Tell me if you want it different", "다르게 하려면 말해 주세요"), true)
        }
        if (sendRefused) {
            Text(
                tr("Still here. Send again when the task finishes", "입력창에 남아 있어요. 작업이 끝나면 다시 보내 주세요"),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                fontSize = 13.sp, color = c.textSub,
            )
        }
    }
}

/** Pause / Resume: the user takes the screen while the agent holds its next step. */
@Composable
private fun CallChip(callActive: Boolean, onCall: () -> Unit) {
    val c = pu
    Row(
        Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(if (callActive) c.accent else c.sunken)
            .clickable(
                role = Role.Button,
                onClickLabel = if (callActive) tr("Back to the call", "통화로 돌아가기") else tr("Start a live call", "실시간 통화 시작"),
                onClick = onCall,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            PuIcons.Phone,
            null,
            tint = if (callActive) c.onPrimary else c.accentText,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            if (callActive) tr("On call", "통화 중") else tr("Call", "통화"),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (callActive) c.onPrimary else c.text,
        )
    }
}

/** Pause / Resume: the user takes the screen while the agent holds its next step. */
@Composable
private fun PauseChip(paused: Boolean, onPause: () -> Unit, onResume: () -> Unit) {
    val c = pu
    Row(
        Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(if (paused) c.accent else c.sunken)
            .clickable(role = Role.Button, onClickLabel = if (paused) tr("Resume", "계속") else tr("Pause", "일시정지")) {
                if (paused) onResume() else onPause()
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (paused) PuIcons.Play else PuIcons.Pause,
            null,
            tint = if (paused) c.onPrimary else c.text,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            if (paused) tr("Resume", "계속") else tr("Pause", "일시정지"),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (paused) c.onPrimary else c.text,
        )
    }
}

@Composable
private fun StatusHeader(phase: AgentPhase, paused: Boolean, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val c = pu
    val live = !paused && (phase == AgentPhase.THINKING || phase == AgentPhase.ACTING)
    Row(modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusDot(live)
        Spacer(Modifier.width(10.dp))
        Text(
            if (paused) {
                tr("Paused · your screen", "일시정지 · 당신이 조작 중")
            } else when (phase) {
                AgentPhase.THINKING -> tr("Thinking", "생각 중")
                AgentPhase.ACTING -> tr("Operating the phone", "폰 조작 중")
                AgentPhase.WAITING_USER -> tr("Waiting for your answer", "답을 기다리는 중")
                AgentPhase.IDLE -> tr("Wrapping up", "정리 중")
            },
            Modifier.weight(1f),
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            color = c.text,
            // One line whatever the phase says: a header that wrapped would change the card's height mid-run.
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            Modifier
                .height(36.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(c.dangerSoft)
                .clickable(role = Role.Button, onClick = onStop)
                .padding(start = 12.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(c.danger))
            Spacer(Modifier.width(6.dp))
            Text(tr("Stop", "중단"), fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = c.danger)
        }
    }
}

/**
 * A card the user folded away with Back: one line saying a question or a confirmation is waiting, a Stop, and a
 * tap (or 펼치기) that brings the card back in full. The run keeps waiting behind it — folding never answers it.
 */
@Composable
private fun FoldedCardBar(
    card: DockCard,
    onOpen: () -> Unit,
    onStop: () -> Unit,
) {
    val c = pu
    val shape = RoundedCornerShape(20.dp)
    val label = when (card) {
        is DockCard.Confirm -> tr("Waiting for your OK", "확인을 기다리고 있어요")
        is DockCard.Ask -> tr("Waiting for your answer", "답을 기다리고 있어요")
        is DockCard.HandOff -> tr("Your turn", "당신 차례예요")
    }
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(12.dp, shape, ambientColor = Color(0x2E14161A), spotColor = Color(0x2E14161A))
            .clip(shape)
            .background(c.surface.copy(alpha = 0.94f))
            .border(1.dp, if (c.dark) c.line else c.accentBorder.copy(alpha = 0.6f), shape)
            .clickable(
                role = Role.Button,
                onClickLabel = tr("Open it again", "다시 열기"),
                onClick = onOpen,
            )
            .padding(start = 13.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(true)
        Spacer(Modifier.width(8.dp))
        Text(label, Modifier.weight(1f), fontSize = 13.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(
            Modifier
                .height(30.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(c.accentSoft)
                .clickable(role = Role.Button, onClickLabel = tr("Open it again", "다시 열기"), onClick = onOpen)
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PuIcons.ChevronUp, null, tint = c.accentText, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
            Text(tr("Open", "펼치기"), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = c.accentText)
        }
        Spacer(Modifier.width(4.dp))
        StopChip(onStop)
    }
}

/**
 * The dock folded to one line while the agent operates the phone: the step it is on, a 지시 button that opens the
 * panel with the field ready to type, Stop, and a tap anywhere to open the panel. It keeps the app's own screen
 * (and the agent's touch on it) visible. The 🎤 lives in the chat input below, so the bar carries no second one.
 */
@Composable
private fun CompactBar(
    state: AgentUiState,
    onStop: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onOpen: () -> Unit,
    onInstruct: () -> Unit,
    onCall: () -> Unit,
    callActive: Boolean,
) {
    val c = pu
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(12.dp, shape, ambientColor = Color(0x2E14161A), spotColor = Color(0x2E14161A))
            .clip(shape)
            .background(c.surface.copy(alpha = 0.92f))
            .border(1.dp, if (c.dark) c.line else c.accentBorder.copy(alpha = 0.6f), shape)
            .clickable(
                role = Role.Button,
                onClickLabel = tr("Open the working panel", "작업 패널 열기"),
                onClick = onOpen,
            )
            .padding(start = 13.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
            StatusDot(!state.paused && (state.phase == AgentPhase.THINKING || state.phase == AgentPhase.ACTING))
            Spacer(Modifier.width(8.dp))
            Text(
                if (state.paused) {
                    tr("Paused · the screen is yours", "일시정지 · 화면은 당신 거예요")
                } else {
                    state.lines.lastOrNull() ?: tr("Operating the phone", "폰 조작 중")
                },
                Modifier.weight(1f),
                fontSize = 13.sp,
                lineHeight = 17.sp,
                color = c.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            PauseChip(state.paused, onPause, onResume)
            // The call stays one tap away while the work is on screen, folded or open.
            CallChip(callActive, onCall)
            StopChip(onStop)
            InstructChip(onInstruct)
        }
    }

/**
 * The one tap that corrects a run mid-task: the panel opens with its field focused and the keyboard up, so the
 * next keystroke is the instruction (no Pause, no Stop, no leaving the app).
 */
@Composable
private fun InstructChip(onClick: () -> Unit) {
    val c = pu
    Row(
        Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(c.accentSoft)
            .clickable(role = Role.Button, onClickLabel = tr("Type an instruction", "지시 입력"), onClick = onClick)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PuIcons.Send, null, tint = c.accentText, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(4.dp))
        Text(tr("Instruct", "지시"), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = c.accentText)
    }
}

/**
 * The dock while the run holds for the user: the state, Resume, Stop, and an instruction field under them. Text
 * typed here is sent to the running task and resumes it from the screen in front of the user, so correcting the
 * agent no longer means a Stop and a new message in the chat. Only the field takes window focus (and the keyboard)
 * while it is typed in, so the app behind keeps the rest of the screen.
 *
 * v0.0.62: the field wraps downward and has the same × as the working card's field, so an instruction typed here
 * reads as it is written instead of scrolling sideways, and can be wiped in one tap.
 */
@Composable
private fun PausedBar(
    draft: TextFieldValue,
    /** Bumped when a send emptied the field: the field is rebuilt, so no pending syllable comes back (v0.0.63). */
    fieldEpoch: Int,
    onDraftChange: (TextFieldValue) -> Unit,
    onSend: () -> Unit,
    onFocus: (Boolean) -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onOpen: () -> Unit,
    refused: Boolean,
    onVoice: () -> Unit = {},
) {
    val c = pu
    val shape = RoundedCornerShape(22.dp)
    val fieldFocus = remember { FocusRequester() }
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(12.dp, shape, ambientColor = Color(0x2E14161A), spotColor = Color(0x2E14161A))
            .clip(shape)
            .background(c.surface.copy(alpha = 0.95f))
            .border(1.dp, if (c.dark) c.line else c.accentBorder.copy(alpha = 0.6f), shape)
            .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(false)
                Spacer(Modifier.width(8.dp))
                Text(
                    tr("Paused", "일시정지"),
                    Modifier.weight(1f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                PauseChip(paused = true, onPause = {}, onResume = onResume)
                Spacer(Modifier.width(6.dp))
                StopChip(onStop)
                IconBtn(
                    PuIcons.ChevronUp,
                    tr("Open the working panel", "작업 패널 열기"),
                    onClick = onOpen,
                    tint = c.textSub,
                    modifier = Modifier.size(32.dp),
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(c.sunken)
                    .dockTyping(fieldFocus) { onFocus(true) }
                    .padding(start = DockInputMetrics.TextStart, end = DockInputMetrics.PillFrame),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(DockInputMetrics.Gap),
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .padding(end = DockInputMetrics.TextEnd, top = 8.dp, bottom = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (draft.text.isEmpty()) {
                        Text(
                            tr("Type an instruction and I'll carry on", "지시를 입력하면 이어서 할게요"),
                            fontSize = 13.5.sp,
                            color = c.textSub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    key(fieldEpoch) {
                    BasicTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(fieldFocus)
                            .dockTyping(fieldFocus) { onFocus(true) }
                            .onFocusChanged { onFocus(it.isFocused) }
                            .semantics { contentDescription = tr("Instruction to the agent", "에이전트에게 보낼 지시") },
                        // Wraps downward (v0.0.62): a sentence is read as it is typed, never scrolled sideways.
                        singleLine = false,
                        maxLines = 5,
                        textStyle = TextStyle(fontFamily = PlexSans, fontSize = 13.5.sp, lineHeight = 19.sp, color = c.text),
                        cursorBrush = SolidColor(c.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { onSend() }),
                    )
                    }
                }
                ClearInputButton(
                    enabled = draft.text.isNotEmpty(),
                    onClick = {
                        onDraftChange(com.phoneuse.ui.chat.FieldSend.CLEARED_FIELD)
                        runCatching { fieldFocus.requestFocus() }
                        onFocus(true)
                    },
                )
                IconBtn(PuIcons.Mic, tr("Voice input", "음성 입력"), onClick = onVoice, tint = c.textSub, modifier = Modifier.size(DockInputMetrics.BarMic))
                SendCircle(onSend, enabled = draft.text.isNotBlank(), size = DockInputMetrics.BarCommit)
            }
            if (refused) {
                Text(
                    tr("Not sent: the task has just ended", "지금은 보낼 수 없어요. 작업이 끝났는지 확인해 주세요"),
                    Modifier.padding(horizontal = 6.dp),
                    fontSize = 12.sp,
                    color = c.textSub,
                )
            }
        }
    }

@Composable
private fun StopChip(onStop: () -> Unit) {
    val c = pu
    Box(
        Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(c.dangerSoft)
            .clickable(role = Role.Button, onClick = onStop)
            .padding(start = 10.dp, end = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(tr("Stop", "중단"), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.danger)
    }
}

/** A 9dp dot in the text colour with a soft blue halo that breathes while the agent works. */
@Composable
private fun StatusDot(live: Boolean) {
    // Stepped a few times a second rather than every frame (see [Pulse]): the dock then redraws as rarely as it can.
    val halo: Float = if (live) 0.10f + 0.16f * rememberSlowPulse(active = true, periodMs = 1_000L) else 0.16f
    Box(Modifier.size(19.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(19.dp).clip(CircleShape).background(Halo.copy(alpha = halo)))
        Box(Modifier.size(9.dp).clip(CircleShape).background(pu.text))
    }
}

/**
 * The last three lines of the run, in a block that is always [WorkCardLog.ROWS] rows tall. The rows are fixed, so a
 * step that has nothing to add (or adds a line) never changes the card's height: the dock is as tall as its content
 * and sits on the bottom edge of the screen, so every height change moved the whole card, and the instruction field in
 * it, up and down while the agent worked.
 */
@Composable
private fun LogLines(state: AgentUiState) {
    val c = pu
    val lines = state.lines
    val slots = remember(lines) { WorkCardLog.slots(lines) }
    val latest = remember(slots) { slots.indexOfLast { it.isNotEmpty() } }
    val row: androidx.compose.ui.unit.Dp = with(LocalDensity.current) { LOG_LINE.toDp() }
    Column(Modifier.padding(horizontal = 4.dp).height(row * slots.size)) {
        slots.forEachIndexed { i, line ->
            Box(Modifier.fillMaxWidth().height(row), contentAlignment = Alignment.CenterStart) {
                // An empty row keeps its height: it is what holds the card still between steps.
                if (line.isNotEmpty()) {
                    Text(
                        line,
                        fontSize = 13.sp,
                        lineHeight = LOG_LINE,
                        color = if (i == latest) c.text else c.textSub,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun InputPill(
    draft: TextFieldValue,
    /** Bumped when a send emptied the field: the field is rebuilt, so no pending syllable comes back (v0.0.63). */
    fieldEpoch: Int,
    onText: (TextFieldValue) -> Unit,
    placeholder: String,
    stopInPill: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onFocus: (Boolean) -> Unit,
    onVoice: () -> Unit,
    /** Null while a card is waiting (text then answers the card, it is not an order of its own). */
    onPriority: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
) {
    val c = pu
    val text = draft.text
    // The field's own requester when the card is not the one that opens focused; the touch down below always uses it.
    val ownFocus = remember { FocusRequester() }
    val fieldFocus = focusRequester ?: ownFocus
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DockInputMetrics.Gap)) {
        // v0.0.62: 우선 has its own line above the pill. In the row it took the field's width away, so a sentence typed
        // while the task ran was squeezed into a sliver (and the × had no room at its side).
        if (!stopInPill && text.isNotBlank() && onPriority != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PriorityChip(onClick = onPriority)
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(c.sunken)
                .dockTyping(fieldFocus) { onFocus(true) }
                .padding(DockInputMetrics.PillFrame),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(DockInputMetrics.Gap),
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .padding(
                        start = DockInputMetrics.TextStart,
                        end = DockInputMetrics.TextEnd,
                        top = 9.dp,
                        bottom = 9.dp,
                    ),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (text.isEmpty()) {
                    Text(placeholder, fontSize = 15.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                key(fieldEpoch) {
                BasicTextField(
                    value = draft,
                    onValueChange = onText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(fieldFocus)
                        .dockTyping(fieldFocus) { onFocus(true) }
                        .onFocusChanged { onFocus(it.isFocused) }
                        .semantics { contentDescription = placeholder },
                    // Wraps downward like the chat's field: a long instruction is read as it is typed, never scrolled
                    // sideways out of sight (v0.0.62).
                    singleLine = false,
                    maxLines = 6,
                    textStyle = TextStyle(fontFamily = PlexSans, fontSize = 15.sp, lineHeight = 21.sp, color = c.text),
                    cursorBrush = SolidColor(c.accent),
                    // Enter still sends (the field wraps by itself), so a written instruction is one key away.
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                )
                }
            }
            // The × clears the whole draft — typed or dictated — and keeps the field and the keyboard where they are.
            ClearInputButton(
                enabled = text.isNotEmpty(),
                onClick = {
                    onText(com.phoneuse.ui.chat.FieldSend.CLEARED_FIELD)
                    runCatching { fieldFocus.requestFocus() }
                    onFocus(true)
                },
            )
            IconBtn(
                PuIcons.Mic,
                tr("Voice input", "음성 입력"),
                onClick = onVoice,
                tint = c.textSub,
                iconSize = 20.dp,
                size = DockInputMetrics.PillMic,
            )
            if (stopInPill && text.isBlank()) {
                Box(
                    Modifier
                        .size(DockInputMetrics.PillCommit)
                        .clip(CircleShape)
                        .background(c.dangerSoft)
                        .clickable(role = Role.Button, onClick = onStop)
                        .semantics { contentDescription = tr("Stop", "중단") },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(11.dp).clip(RoundedCornerShape(2.dp)).background(c.danger))
                }
            } else {
                SendCircle(onSend, enabled = text.isNotBlank(), size = DockInputMetrics.PillCommit)
            }
        }
    }
}

/** 우선: the same words, but in front of the work in progress (the run is held and comes back after it). */
@Composable
private fun PriorityChip(onClick: () -> Unit) {
    val c = pu
    Text(
        tr("Priority", "우선"),
        Modifier
            .heightIn(min = 30.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(c.accentSoft)
            .clickable(role = Role.Button, onClickLabel = tr("Send as a priority task", "우선 작업으로 보내기"), onClick = onClick)
            .semantics { contentDescription = tr("Send as a priority task", "우선 작업으로 보내기") }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = c.accentText,
        maxLines = 1,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.CardBody(card: DockCard, onResult: (String) -> Unit) {
    val c = pu
    when (card) {
        is DockCard.Confirm -> {
            val look = card.category.look(c)
            val copy = confirmCopy(card.category, card.summary)
            CardHeader(look.icon, look.fg, look.soft, copy.kicker, copy.question)
            ConfirmDetails(copy)
            copy.note?.let { Text(it, fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub) }
            ButtonPair {
                PuButton(tr("Deny", "거부"), { onResult(OverlayUserGate.CONFIRM_NO) }, Modifier.weight(1f), ButtonKind.OUTLINE)
                PuButton(
                    copy.allowLabel,
                    { onResult(OverlayUserGate.CONFIRM_YES) },
                    Modifier.weight(1f),
                    if (look.danger) ButtonKind.DANGER else ButtonKind.PRIMARY,
                )
            }
        }
        is DockCard.Ask -> {
            CardHeader(PuIcons.Question, c.accentText, c.accentSoft, null, card.question)
            OptionButtons(card.options, onResult)
        }
        is DockCard.HandOff -> Unit // Uses the compact handoff bar in place of the dock.
    }
}
