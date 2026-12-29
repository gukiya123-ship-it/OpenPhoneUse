package com.phoneuse.ui.chat

import com.phoneuse.i18n.tr
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.withFrameNanos
import com.phoneuse.chat.MessageRole
import com.phoneuse.app.AppGraph
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import com.phoneuse.app.ChatCard
import com.phoneuse.chat.Attachment
import com.phoneuse.files.AttachmentStore
import com.phoneuse.phone.NotificationStore
import com.phoneuse.proactive.ProactiveSystem
import com.phoneuse.today.TodayLoader
import com.phoneuse.today.TodaySummary
import com.phoneuse.today.TodayTile
import com.phoneuse.ui.home.runNudgeAction
import com.phoneuse.ui.theme.FastTag
import com.phoneuse.ui.theme.DaisyTopBar
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.RoundGlassButton
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import com.phoneuse.ui.fold.FoldLayoutPolicy

/** Where the chat pane sits in the fold layouts (FoldLayoutPolicy). */
enum class ChatPaneLayout {
    NORMAL,

    /** Beside the unfolded result pane: the pane's card is not repeated in the conversation. */
    BESIDE_RESULT,

    /** A small window beside the app being operated (board UnfoldedSplit): progress header and the current request only. */
    PROGRESS,
}

/**
 * The chat screen: top bar (☰, model chip, 새 대화), the home screen or the conversation,
 * a question card when the agent asks, and the composer. Lays itself out above the keyboard.
 * The composer draft ([input]) is owned by the caller so it survives moving between layouts (fold/unfold).
 */
@Composable
fun ChatScreen(
    vm: ChatViewModel,
    current: Long?,
    attach: AttachActions,
    model: String,
    fast: Boolean,
    showMenuButton: Boolean,
    onMenu: () -> Unit,
    onModelChip: () -> Unit,
    input: TextFieldValue,
    /** The reasoning step now set (v0.0.77): shown on the top pill so the level is visible before tapping it. */
    effort: com.phoneuse.app.ReasoningEffort = com.phoneuse.app.ReasoningEffort.DEFAULT,
    onInput: (TextFieldValue) -> Unit,
    onAppendSpeech: (String) -> Unit,
    modifier: Modifier = Modifier,
    memoryIds: Set<Long>? = null,
    onForgetMemory: (Long) -> Unit = {},
    memoryTexts: Set<String>? = null,
    onRestoreMemory: (com.phoneuse.chat.ForgottenMemory) -> Unit = {},
    onOpenMemory: () -> Unit = {},
    layout: ChatPaneLayout = ChatPaneLayout.NORMAL,
    /** Board Digest, from the home notification tile. */
    onOpenDigest: () -> Unit = {},
    /** Scroll position and attach sheet; held by the caller so they survive flex mode, where no chat is drawn. */
    paneState: ChatPaneState = remember { ChatPaneState() },
    /**
     * False while the bottom bar stands under the chat: the bar covers the navigation bar's inset, so the composer
     * must not add it twice (the keyboard's inset is still its own).
     */
    reserveNavBar: Boolean = true,
    /** Starts a call with the assistant (the 📞 beside 새 대화); [callActive] marks the one already on. */
    onCall: () -> Unit = {},
    callActive: Boolean = false,
    /** v0.0.85: the top bar [화면] toggle — the background screen preview (system overlay PIP outside Daisy). */
    pipOn: Boolean = false,
    onTogglePip: () -> Unit = {},
    /** v0.0.85: the top bar [음성호출] toggle — the "데이지야" wake word (HotwordService). */
    hotwordOn: Boolean = false,
    onToggleHotword: () -> Unit = {},
    /** A long dictation's tidied sentence, replacing the words the composer already holds when untouched. */
    onRefineSpeech: (spoken: String, polished: String) -> Unit = { _, _ -> },
) {
    val c = pu
    val messages by vm.messages.collectAsState()
    val conversations by vm.conversations.collectAsState()
    val live by vm.live.collectAsState()
    val running by vm.running.collectAsState()
    val runningHere by vm.runningHere.collectAsState()
    val active by vm.activeConversation.collectAsState()
    val streaming by vm.streamingText.collectAsState()
    val liveSteps by vm.liveSteps.collectAsState()
    val liveSearches by vm.liveSearches.collectAsState()
    val liveShots by vm.liveShots.collectAsState()
    // Only the card of the run shown here; another chat's question shows as the banner below.
    val card by vm.cardHere.collectAsState()
    val anyCard by vm.card.collectAsState()
    val pending by vm.pending.collectAsState()
    // v0.0.85: the parallel web tasks (병렬 웹) running beside this chat.
    val parallelSessions by vm.parallelSessions.collectAsState()
    val parallelAttention by vm.parallelAttention.collectAsState()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { AttachmentStore(context) }
    var attachOpen by paneState::attachOpen
    val focus = remember { FocusRequester() }
    // v0.0.77: restarts the IME connection when a send empties the field — a Korean keyboard's composing syllable
    // must not be pushed back into the rebuilt field.
    val imeReset = rememberImeReset()
    // v0.0.89 ("아직도 데이지 보내고 입력창 글자 안사라져"): drops the Korean keyboard's late echo of the sent words.
    val echoGuard = remember { FieldEchoGuard() }
    var focusRequest by remember { mutableStateOf(0) }
    // v0.0.63: bumped every time a send emptied the field, so the text field itself is new. The keyboard can still
    // hold half a Korean syllable when 보내기/추가/우선 is pressed; a rebuilt field has nothing to put the sent words
    // back into (the owner: "작업 중 입력창 보내기 눌러도 글씨가 안 사라진다").
    var fieldEpoch by remember { mutableStateOf(0) }
    LaunchedEffect(focusRequest) {
        if (focusRequest > 0) {
            runCatching { focus.requestFocus() }
            // v0.0.89: restart the IME once more AFTER the rebuilt field has taken focus — Samsung Keyboard's leftover
            // composing syllable is dropped on the new connection instead of landing back in the empty field.
            delay(60)
            imeReset()
        }
    }
    // The wake word ("오픈폰") opens the app for an order: the cursor goes in the composer with the keyboard up,
    // so saying the phrase and then typing (or tapping the mic) is all it takes. Taken once, so a chat opened later
    // does not pop the keyboard on its own.
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        if (!AppGraph.takeComposerFocus()) return@LaunchedEffect
        // The activity's window takes focus a moment after it opens; the field follows it.
        delay(180)
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }

    val home = current == null && messages.isEmpty()
    val listState = paneState.listState(current)
    // Newest content is item 0 of the reversed list. The list keeps its position by item key, so a new
    // message would land below the screen: follow new messages and the start/end of a live answer.
    // Only for a change: coming back from flex mode keeps the position the user scrolled to.
    val followKey = Triple(current, messages.lastOrNull()?.id, live)
    val reveal = paneState.reveal
    LaunchedEffect(followKey, reveal) {
        if (paneState.follow.shouldFollow(followKey) && !home) listState.animateScrollToItem(0)
        // Opened from a result notification: once that conversation's answer is here, show it from its start.
        val newest = messages.lastOrNull()
        if (reveal != null && reveal == current && !live && newest?.conversationId == reveal && newest.role == MessageRole.ASSISTANT) {
            paneState.reveal = null
            withFrameNanos { }
            revealNewestStart(listState)
        }
    }

    /** The words left the field: it is emptied, rebuilt, and keeps the caret (and the keyboard) where they were. */
    fun clearSent() {
        // v0.0.89: a value that comes back as exactly the words just sent is the keyboard's echo — ignored for a moment.
        echoGuard.arm(input.text, android.os.SystemClock.uptimeMillis())
        onInput(FieldSend.CLEARED_FIELD)
        fieldEpoch++
        imeReset()
        attachOpen = false
        focusRequest++
    }

    /** v0.0.89: every change the field reports passes the echo guard (a sent message must not come back). */
    val onFieldChange: (TextFieldValue) -> Unit = { v ->
        if (echoGuard.allow(v, android.os.SystemClock.uptimeMillis())) onInput(v)
    }

    fun submit() {
        val t = input.text
        if (t.isBlank() && pending.isEmpty()) return
        // 사진·파일만 보내는 경우: 빈 글은 보낼 것이 없을 수도 있으니 러너의 답을 그대로 따른다.
        if (t.isBlank()) {
            if (vm.send("")) {
                clearSent()
            } else {
                Toast.makeText(context, tr("You can send photos and files when the current task finishes", "사진과 파일은 지금 작업이 끝나면 보낼 수 있어요"), Toast.LENGTH_SHORT).show()
            }
            return
        }
        // One rule for every commit button (FieldSend): the words are taken (the field empties now) or they stay.
        when (FieldSend.commit(t) { vm.send(it) }) {
            FieldSend.Outcome.CLEARED -> clearSent()
            FieldSend.Outcome.EMPTY -> Unit
            FieldSend.Outcome.KEPT -> when {
                pending.isNotEmpty() && (running || card != null) ->
                    Toast.makeText(context, tr("You can send photos and files when the current task finishes", "사진과 파일은 지금 작업이 끝나면 보낼 수 있어요"), Toast.LENGTH_SHORT).show()
                // Text is only kept here when the run just ended, or when another chat's question is waiting to be answered.
                anyCard != null && card == null ->
                    Toast.makeText(context, tr("A question is waiting in another chat — answer it there", "다른 대화에서 답을 기다리고 있어요. 그 대화에서 답해 주세요"), Toast.LENGTH_SHORT).show()
                else ->
                    Toast.makeText(context, tr("Your instruction is still here. Try Send again.", "지시가 입력창에 남아 있어요. 다시 한 번 보내 주세요."), Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 우선: the same words as a task in front of the one running; the run in progress is held and comes back after it.
    // Falls through to a normal send when nothing is running (the run just ended) or a card elsewhere owns the words.
    fun priority() {
        val t = input.text
        if (t.isBlank()) return
        when (FieldSend.commit(t) { vm.prioritize(it) }) {
            FieldSend.Outcome.CLEARED -> clearSent()
            FieldSend.Outcome.EMPTY -> Unit
            // Nothing held it as an urgent task: it goes as an ordinary send (and empties there if it is taken).
            FieldSend.Outcome.KEPT -> submit()
        }
    }

    val progress = layout == ChatPaneLayout.PROGRESS
    Column(modifier.fillMaxSize().background(c.bg)) {
        if (progress) {
            ProgressHeader(onStop = { vm.stop() })
        } else {
            TopBar(
                model, fast, showMenuButton, onMenu, onModelChip,
                onNewChat = { vm.newChat() }, onCall = onCall, callActive = callActive, effort = effort,
                busy = runningHere && !home,
                pipOn = pipOn, onTogglePip = onTogglePip, hotwordOn = hotwordOn, onToggleHotword = onToggleHotword,
            )
        }

        if (home && !progress && !callActive) {
            androidx.compose.material3.FilledTonalButton(
                onClick = { context.startActivity(com.phoneuse.voice.JoyrideSession.intent(context)) },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) { Text(tr("Go live", "라이브 시작")) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (home) {
                val notifications = remember { NotificationStore.get(context) }
                val notificationVersion by notifications.changes.collectAsState()
                // Board Main "오늘 챙길 것": read again whenever a notification arrives or the home is shown.
                // A burst of notifications reads once: each arrival restarts this, and only the first read is
                // immediate (the loader queries SMS, the calendar and the notification store).
                val tilesLoaded = remember { booleanArrayOf(false) }
                val tiles by produceState(emptyList<TodayTile>(), notificationVersion) {
                    if (tilesLoaded[0]) kotlinx.coroutines.delay(TILES_DEBOUNCE_MS)
                    tilesLoaded[0] = true
                    value = try {
                        val now = ZonedDateTime.now()
                        TodaySummary.build(now, TodayLoader.load(context, now))
                    } catch (e: Exception) {
                        emptyList()
                    }
                }
                val proactive = remember { ProactiveSystem.get(context) }
                val nudgeLog by proactive.log.entries.collectAsState()
                HomeContent(
                    latest = conversations.firstOrNull(),
                    onQuickAction = { qa ->
                        onInput(TextFieldValue(qa.prompt, TextRange(qa.prompt.length)))
                        focusRequest++
                    },
                    onContinue = { vm.select(it) },
                    modifier = Modifier.fillMaxSize(),
                    tiles = tiles,
                    tileActions = TodayTileActions(
                        onParcel = {
                            onInput(TextFieldValue(TodaySummary.PARCEL_PROMPT, TextRange(TodaySummary.PARCEL_PROMPT.length)))
                            focusRequest++
                        },
                        onDigest = onOpenDigest,
                        // The event by its time only (its title may come from someone else's invitation).
                        onEvent = { item ->
                            if (!vm.sendPrompt(tr("Show my ${item.time} event today as a card", "오늘 ${item.time} 일정 카드로 보여줘"))) {
                                Toast.makeText(context, tr("Answer the question waiting in the chat first", "대화에서 기다리는 질문에 먼저 답해 주세요"), Toast.LENGTH_SHORT).show()
                            }
                        },
                    ),
                    nudgeLog = nudgeLog,
                    onNudgeAction = { sent, action -> runNudgeAction(context, sent.dedupeKey, action) { vm.sendPrompt(it) } },
                    onNudgeClose = { proactive.ignored(it.dedupeKey) },
                )
            } else {
                MessageList(
                    if (progress) FoldLayoutPolicy.latestExchange(messages) else messages,
                    live, streaming, liveSteps, listState, Modifier.fillMaxSize(),
                    liveSearches = liveSearches,
                    liveShots = liveShots,
                    memoryIds = memoryIds,
                    onForgetMemory = onForgetMemory,
                    memoryTexts = memoryTexts,
                    onRestoreMemory = onRestoreMemory,
                    onOpenMemory = onOpenMemory,
                    paneCardKey = if (layout == ChatPaneLayout.BESIDE_RESULT) FoldLayoutPolicy.resultCard(messages)?.key else null,
                    // A card button that needs the agent sends its text as the next message here.
                    onCardPrompt = { text ->
                        if (!vm.sendCardPrompt(text)) Toast.makeText(context, tr("You can do that when the current task finishes", "지금 작업이 끝나면 할 수 있어요"), Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    if (reserveNavBar) {
                        WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom)
                    } else {
                        WindowInsets.ime.only(WindowInsetsSides.Bottom)
                    },
                )
                .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(
                visible = card != null,
                enter = fadeIn() + slideInVertically { it / 3 },
                exit = fadeOut() + slideOutVertically { it / 3 },
            ) {
                // Keep showing the last card while it animates out.
                var shown by remember { mutableStateOf<ChatCard?>(null) }
                card?.let { shown = it }
                shown?.let { ChatCardView(it, onAnswer = { id, text -> vm.answer(id, text) }) }
            }
            if (running && !runningHere) {
                OtherRunBanner(asking = anyCard != null && card == null, onShow = { active?.let { vm.select(it) } })
            }
            // v0.0.85: parallel web tasks (기본 5 · 최대 8) running beside the phone run.
            val activeParallel = parallelSessions.filter { it.active }
            if (activeParallel.isNotEmpty() || parallelAttention != null) {
                ParallelBanner(
                    sessions = activeParallel,
                    attention = parallelAttention,
                    onSelect = { cid -> vm.select(cid); vm.clearParallelAttention() },
                    onDismissAttention = { vm.clearParallelAttention() },
                    onCancel = { id -> vm.cancelParallel(id) },
                )
            }
            if (pending.isNotEmpty() || attach.busy()) {
                PendingAttachments(
                    pending,
                    busy = attach.busy(),
                    onRemove = { a ->
                        vm.detach(a)
                        scope.launch { store.discard(listOf(a)) }
                    },
                )
            }
            AnimatedVisibility(
                visible = attachOpen,
                enter = fadeIn() + slideInVertically { it / 3 },
                exit = fadeOut() + slideOutVertically { it / 3 },
            ) {
                AttachSheet(attach)
            }
            Composer(
                conversationId = current,
                value = input,
                fieldEpoch = fieldEpoch,
                onValueChange = onFieldChange,
                onAppendSpeech = onAppendSpeech,
                placeholder = when {
                    card is ChatCard.Confirm -> tr("Say here if you want it different", "다르게 하려면 여기에 말해요")
                    card is ChatCard.Ask -> tr("You can type another answer", "다른 답을 써도 돼요")
                    progress && runningHere -> tr("Instruct differently", "다르게 지시")
                    runningHere -> tr("You can instruct while I work", "작업 중에도 지시할 수 있어요")
                    attachOpen || pending.isNotEmpty() -> tr("Ask with the photo", "사진과 함께 물어보기")
                    home -> tr("Ask me anything", "무엇이든 말해 주세요")
                    else -> tr("Message or task", "메시지 또는 할 일")
                },
                // Stop and steering belong to the run shown here; another conversation's run has the banner.
                running = runningHere,
                // The mic stays while a task runs (and while it asks to confirm): a correction can be spoken too.
                showMic = true,
                onSend = { submit() },
                onPriority = { priority() },
                onStop = { vm.stop() },
                focusRequester = focus,
                attachOpen = attachOpen,
                onAttach = { attachOpen = !attachOpen },
                hasAttachments = pending.isNotEmpty(),
                onRefineSpeech = onRefineSpeech,
                onParallel = {
                    val t = input.text
                    if (vm.parallelWeb(t)) clearSent()
                    else Toast.makeText(context, tr("Couldn't start a parallel web task", "병렬 웹 작업을 시작하지 못했어요"), Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
}

@Composable
private fun TopBar(
    model: String,
    fast: Boolean,
    showMenuButton: Boolean,
    onMenu: () -> Unit,
    onModelChip: () -> Unit,
    onNewChat: () -> Unit,
    onCall: () -> Unit = {},
    callActive: Boolean = false,
    effort: com.phoneuse.app.ReasoningEffort = com.phoneuse.app.ReasoningEffort.DEFAULT,
    busy: Boolean = false,
    pipOn: Boolean = false,
    onTogglePip: () -> Unit = {},
    hotwordOn: Boolean = false,
    onToggleHotword: () -> Unit = {},
) {
    val c = pu
    DaisyTopBar(
        onLeft = onMenu,
        leftLabel = tr("Conversations", "대화 목록"),
        leftIcon = PuIcons.Menu,
        // The pill is the app's identity and, on the chat, the way to the model and reasoning-level sheet
        // (v0.0.77): it shows the step now set, and one tap opens the sheet with the five steps at the top.
        // v0.0.83: the daisy on the pill turns its petals while a task works, the same breath as the floating button.
        onCenter = onModelChip,
        centerLabel = tr("Daisy", "데이지") + " · " + com.phoneuse.ui.chat.effortLabel(effort),
        centerBusy = busy,
        right = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                // v0.0.85: one tap [화면] — open/close the background screen preview (system overlay PIP outside Daisy).
                TopToggleButton(
                    PuIcons.Screen,
                    if (pipOn) tr("Hide the background screen", "화면 미리보기 끄기") else tr("Show the background screen", "화면 미리보기"),
                    on = pipOn,
                    onClick = onTogglePip,
                )
                // v0.0.85: one tap [음성호출] — the "데이지야" wake word on/off (ON state shown with the aqua ring + dot).
                TopToggleButton(
                    PuIcons.Mic,
                    if (hotwordOn) tr("Turn off the \"Daisy\" wake word", "음성호출 끄기 (${com.phoneuse.voice.Hotword.SPOKEN})") else tr("Turn on the \"Daisy\" wake word", "음성호출 켜기 (${com.phoneuse.voice.Hotword.SPOKEN})"),
                    on = hotwordOn,
                    onClick = onToggleHotword,
                )
                // A call is one tap from the conversation itself: the same agent, spoken instead of typed. v0.0.91:
                // the one-tap [음성] button opens the real-time call directly (APIMaster hybrid, OpenAI Realtime or
                // Gemini Live — the engine saved in Settings).
                RoundGlassButton(
                    PuIcons.Phone,
                    if (callActive) tr("Call in progress · open the call", "통화 중 · 통화 화면 열기") else tr("Voice call with Daisy (real-time)", "데이지와 음성 통화 (실시간)"),
                    onCall,
                    tint = if (callActive) c.accentText else c.text,
                )
                RoundGlassButton(PuIcons.Plus, tr("New chat", "새 대화"), onNewChat)
            }
        },
    )
}

/** A top-bar one-tap toggle (v0.0.85): aqua ring, tinted fill and a corner dot while on. */
@Composable
private fun TopToggleButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val c = pu
    Box(
        Modifier
            .size(44.dp)
            .shadow(6.dp, androidx.compose.foundation.shape.CircleShape, ambientColor = c.text.copy(alpha = 0.06f), spotColor = c.text.copy(alpha = 0.08f))
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(if (on) c.accentSoft else c.surface)
            .border(1.dp, if (on) c.accent else if (c.dark) c.line else c.line.copy(alpha = 0.8f), androidx.compose.foundation.shape.CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics {
                contentDescription = label
                stateDescription = if (on) tr("On", "켜짐") else tr("Off", "꺼짐")
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = if (on) c.accentText else c.text, modifier = Modifier.size(18.dp))
        if (on) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 4.dp)
                    .size(6.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(c.accent),
            )
        }
    }
}

/** v0.0.85: the parallel web tasks banner — one line per running session, a tap opens its chat, ✕ stops it. */
@Composable
private fun ParallelBanner(
    sessions: List<com.phoneuse.parallel.ParallelSession>,
    attention: com.phoneuse.parallel.ParallelSessionManager.Attention?,
    onSelect: (Long) -> Unit,
    onDismissAttention: () -> Unit,
    onCancel: (Long) -> Unit,
) {
    val c = pu
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.accentSoft)
            .border(1.dp, c.accentBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.accent))
            Text(
                tr("Parallel web · ${sessions.size} running", "병렬 웹 작업 · ${sessions.size}개 진행 중"),
                Modifier.weight(1f),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.accentText,
                maxLines = 1,
            )
            if (attention != null) {
                Text(
                    tr("Clear", "지움"),
                    Modifier.clickable(role = Role.Button, onClick = onDismissAttention).padding(horizontal = 6.dp, vertical = 2.dp),
                    fontSize = 11.sp,
                    color = c.textSub,
                )
            }
        }
        if (attention != null && sessions.isEmpty()) {
            Text(
                attention.bannerText(),
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onDismissAttention() },
                fontSize = 11.5.sp,
                color = c.text2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        for (s in sessions.take(3)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    s.title,
                    Modifier.weight(1f).clickable(role = Role.Button) { s.conversationId?.let(onSelect) },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    s.step.ifBlank { if (s.state == com.phoneuse.parallel.ParallelState.QUEUED) tr("Waiting", "대기 중") else tr("Working", "작업 중") },
                    fontSize = 10.5.sp,
                    color = c.textSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(110.dp),
                )
                IconBtn(PuIcons.Close, tr("Stop this web task", "이 웹 작업 중지"), { onCancel(s.id) }, size = 26.dp, iconSize = 13.dp, tint = c.textSub)
            }
        }
        if (sessions.size > 3) {
            Text(tr("+${sessions.size - 3} more", "+${sessions.size - 3}개 더"), fontSize = 10.5.sp, color = c.textSub)
        }
    }
}

/** Board UnfoldedSplit: "● 다른 앱 조작 중 [■ 중단]" in place of the top bar. */
@Composable
private fun ProgressHeader(onStop: () -> Unit) {
    val c = pu
    Row(
        Modifier.fillMaxWidth().height(60.dp).padding(start = 18.dp, end = 14.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(12.dp)).background(c.liveBg),
            contentAlignment = Alignment.Center,
        ) {
            com.phoneuse.ui.theme.DaisyLogo(size = 22.dp, description = null, spinning = true)
        }
        Spacer(Modifier.width(11.dp))
        Text(tr("Operating another app", "다른 앱 조작 중"), Modifier.weight(1f), fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp, color = c.text, maxLines = 1)
        Row(
            Modifier
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(c.dangerSoft)
                .border(1.dp, c.dangerBorder, RoundedCornerShape(22.dp))
                .clickable(role = Role.Button, onClickLabel = tr("Stop task", "작업 중단"), onClick = onStop)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.5.dp)).background(c.danger))
            Text(tr("Stop", "중단"), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = c.danger)
        }
    }
}

/** Shown when the agent is working in a different conversation than the one on screen. */
@Composable
private fun OtherRunBanner(asking: Boolean, onShow: () -> Unit) {
    val c = pu
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.liveBg)
            .border(1.dp, c.liveBorder, shape)
            .clickable(role = Role.Button, onClick = onShow)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AgentDot()
        Spacer(Modifier.width(10.dp))
        Text(
            if (asking) tr("A question is waiting in another chat", "다른 대화에서 답을 기다리고 있어요") else tr("Working in another chat", "다른 대화에서 작업 중이에요"),
            Modifier.weight(1f),
            fontSize = 13.5.sp,
            color = c.liveText,
        )
        Text(tr("View", "보기"), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = c.liveText)
    }
}

/**
 * Scrolls the reversed message list so the newest item (index 0) shows from its top: an answer taller than the
 * list would otherwise show only its end. A short answer is left where it is.
 */
private suspend fun revealNewestStart(state: LazyListState) {
    val info = state.layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == 0 } ?: return
    val viewport = info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding
    if (viewport <= 0 || item.size <= viewport) return
    state.scrollToItem(0, item.size - viewport)
}

/** Notifications arriving within this of each other re-read the home tiles once. */
private const val TILES_DEBOUNCE_MS = 2_000L
