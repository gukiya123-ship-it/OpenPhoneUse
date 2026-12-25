package com.phoneuse.ui.chat

import com.phoneuse.app.AgentRunner
import com.phoneuse.app.ChatCard
import com.phoneuse.app.Source
import com.phoneuse.chat.Attachment
import com.phoneuse.chat.ChatMessage
import com.phoneuse.chat.ChatRepository
import com.phoneuse.chat.Conversation
import com.phoneuse.chat.MessageRole
import com.phoneuse.chat.StepLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the chat screen needs from [AgentRunner]; tests use a fake. */
interface ChatRunner {
    val running: StateFlow<Boolean>
    val activeConversation: StateFlow<Long?>
    val streamingText: StateFlow<String>
    val liveSteps: StateFlow<List<StepLog>>
    val card: StateFlow<ChatCard?>

    /** Web searches of the current run so far. */
    val liveSearches: StateFlow<Int> get() = NO_SEARCHES

    /** The screen each step of the current run was shown, by step number (thumbnails; memory only). */
    val liveShots: StateFlow<Map<Int, ImageBitmap>> get() = NO_SHOTS

    /**
     * Returns true when a run started. A null [conversationId] makes the runner create one. [fromCard] marks text
     * sent by a result-card button, which never authorizes a send by itself and never carries [attachments].
     */
    fun send(
        conversationId: Long?,
        text: String,
        fromCard: Boolean = false,
        attachments: List<Attachment> = emptyList(),
    ): Boolean
    fun steer(text: String): Boolean

    /**
     * The words steer the run in progress, and when its mailbox has just closed they wait for its slot as that
     * conversation's next message instead of being refused (v0.0.72: the composer used to keep them). False only when
     * nothing could take them at all.
     */
    fun steerOrSend(conversationId: Long?, text: String): Boolean = steer(text) || send(conversationId, text)

    /** The user's urgent task while a run is going: that run is held and comes back after it. False if nothing runs. */
    fun prioritize(text: String): Boolean = false
    fun stop()

    /** Stops the run and returns once it has fully ended (its last writes done). */
    suspend fun stopAndWait() = stop()
    fun answer(cardId: Long, text: String): Boolean
}

private val NO_SEARCHES: StateFlow<Int> = MutableStateFlow(0)
private val NO_SHOTS: StateFlow<Map<Int, ImageBitmap>> = MutableStateFlow(emptyMap())

internal class AttachmentDraft {
    val files = MutableStateFlow<List<Attachment>>(emptyList())
    val room: Int get() = Attachment.MAX_PER_MESSAGE - files.value.size
}

fun AgentRunner.asChatRunner(): ChatRunner {
    val runner = this
    return object : ChatRunner {
        override val running = runner.running
        override val activeConversation = runner.activeConversation
        override val streamingText = runner.streamingText
        override val liveSteps = runner.liveSteps
        override val liveSearches = runner.liveSearches
        override val liveShots = runner.liveShots
        override val card = runner.chatGate.card
        override fun send(conversationId: Long?, text: String, fromCard: Boolean, attachments: List<Attachment>) =
            (if (fromCard) Source.CARD else Source.APP).let { source -> runner.send(conversationId, text, source, source.allowed(attachments)) }
        override fun steer(text: String) = runner.steer(text)
        override fun steerOrSend(conversationId: Long?, text: String) =
            runner.sendOrSteer(conversationId, text, Source.APP)
        override fun prioritize(text: String) = runner.prioritize(text, runner.activeConversation.value)
        override fun stop() = runner.stop()
        override suspend fun stopAndWait() = runner.stopAndWait()
        override fun answer(cardId: Long, text: String) = runner.chatGate.answer(cardId, text)
    }
}

/**
 * State of the chat screen: the conversation list, the shown conversation and its messages.
 * A plain class kept by the activity's composition; [scope] bounds its collectors.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val repo: ChatRepository,
    private val runner: ChatRunner,
    private val scope: CoroutineScope,
    private val onTypedAsk: (text: String, conversationId: Long) -> Unit = { _, _ -> },
    /** Conversations the user deleted (their asks.json entries go too). */
    private val onDeleted: (Set<Long>) -> Unit = {},
    private val onDraftMoved: (from: Long?, to: Long) -> Unit = { _, _ -> },
    /** v0.0.85: parallel web tasks (기본 5 · 최대 8 · 열린 세션 12); null in tests that do not use them. */
    private val parallel: com.phoneuse.parallel.ParallelWeb? = null,
) {
    private val _current = MutableStateFlow<Long?>(null)

    /** The parallel web sessions shown in the chat's banner (v0.0.85). */
    val parallelSessions: StateFlow<List<com.phoneuse.parallel.ParallelSession>> =
        parallel?.sessions ?: MutableStateFlow(emptyList())

    /** The latest attention event of a background parallel session. */
    val parallelAttention: StateFlow<com.phoneuse.parallel.ParallelSessionManager.Attention?> =
        parallel?.attention ?: MutableStateFlow(null)

    @Volatile private var followingParallel = -1L

    /** The shown conversation; null is a new, not yet created chat (the home screen). */
    val current: StateFlow<Long?> = _current.asStateFlow()

    val conversations: StateFlow<List<Conversation>> =
        repo.conversations().stateIn(scope, SharingStarted.Eagerly, emptyList())

    val messages: StateFlow<List<ChatMessage>> = _current
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repo.messages(id) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val running: StateFlow<Boolean> get() = runner.running
    val activeConversation: StateFlow<Long?> get() = runner.activeConversation
    val streamingText: StateFlow<String> get() = runner.streamingText
    val liveSteps: StateFlow<List<StepLog>> get() = runner.liveSteps
    val liveSearches: StateFlow<Int> get() = runner.liveSearches
    val liveShots: StateFlow<Map<Int, ImageBitmap>> get() = runner.liveShots
    val card: StateFlow<ChatCard?> get() = runner.card

    /**
     * True while a run of the shown conversation has not stored its reply yet, i.e. the in-progress
     * answer should be drawn. The runner keeps running briefly after saving the reply; that tail is excluded.
     */
    val live: StateFlow<Boolean> =
        combine(runner.running, runner.activeConversation, _current, messages) { running, active, current, msgs ->
            running && current != null && active == current && msgs.lastOrNull()?.role == MessageRole.USER
        }.stateIn(scope, SharingStarted.Eagerly, false)

    private val attachmentDrafts = mutableMapOf<Long?, AttachmentDraft>()

    private fun draftFor(id: Long?) = attachmentDrafts.getOrPut(id, ::AttachmentDraft)

    /** Attachments of the visible draft. Reads during Send use its exact owner even before the UI redraws. */
    val pending = current.flatMapLatest { draftFor(it).files }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** An import holds this draft through navigation and through assignment of a new conversation ID. */
    internal fun attachmentDraft(): AttachmentDraft = draftFor(_current.value)

    internal fun attachTo(draft: AttachmentDraft, list: List<Attachment>): List<Attachment> {
        if (draft !in attachmentDrafts.values) return list // The conversation was deleted while importing.
        val room = draft.room
        draft.files.value += list.take(room)
        return list.drop(room)
    }

    fun attach(list: List<Attachment>): List<Attachment> = attachTo(attachmentDraft(), list)

    fun detach(attachment: Attachment) {
        attachmentDraft().files.value -= attachment
    }

    /** Set when a send started a new conversation; the screen follows it once the runner has created it. */
    private val following = MutableStateFlow(false)
    @Volatile private var staleActive: Long? = null

    /**
     * What the user typed to start the new conversation being followed; handed to [onTypedAsk] with its id once the
     * runner has created it. Card prompts never set it.
     */
    @Volatile private var typedAsk: String? = null

    /** Set while a run is seen running, so its end (and only its end) clears [following]. */
    @Volatile private var sawRunning = false

    /**
     * The conversation a run was sent to from here. When it was gone by then, the runner moves the run to a new
     * conversation; the screen goes along.
     */
    @Volatile private var sentTo: Long? = null

    /**
     * Whether the in-progress run belongs to the shown conversation: it runs there, or this screen is the
     * new chat that started it and its conversation does not exist yet. Stop and steering apply only then.
     */
    val runningHere: StateFlow<Boolean> =
        combine(runner.running, runner.activeConversation, _current, following) { running, active, current, follow ->
            isHere(running, active, current, follow)
        }.stateIn(scope, SharingStarted.Eagerly, false)

    private fun isHere(running: Boolean, active: Long?, current: Long?, follow: Boolean) =
        running && (if (current == null) follow else active == current)

    /**
     * The question card of the run shown here, or null; a card of another conversation's run (or a routine's) is
     * never drawn here or answered from this composer: the "working in another chat" banner leads to it.
     */
    val cardHere: StateFlow<ChatCard?> =
        combine(runner.card, _current) { card, current -> card?.takeIf { it.belongsTo(current) } }
            .stateIn(scope, SharingStarted.Eagerly, null)

    /** Whether the screen is following a new conversation it started (kept across activity recreation). */
    val followingNew: StateFlow<Boolean> = following.asStateFlow()

    /** The run's conversation when [followingNew] was set: not the one to follow. */
    val followStale: Long? get() = staleActive

    /** Only a send from the new-chat composer transfers its draft when the run gets a conversation. */
    var moveDraftOnFollow = false
        private set

    /**
     * Back after activity recreation while a new chat was being followed: follow it again, so its run stays
     * "here" (Stop and steering) and the screen opens its conversation once the runner has created it.
     */
    fun resumeFollowing(stale: Long?, moveDraft: Boolean = false) {
        if (_current.value != null) return
        staleActive = stale
        moveDraftOnFollow = moveDraft
        following.value = true
        follow(runner.activeConversation.value)
        if (!runner.running.value) following.value = false
    }

    init {
        // The shown conversation was deleted (retention, another screen, a restored id that is gone): back to the
        // new chat, never a screen whose messages can no longer be stored.
        scope.launch {
            combine(repo.conversations(), _current) { list, shown -> shown?.takeIf { s -> list.none { it.id == s } } }
                .collect { gone ->
                    if (gone == null || runner.activeConversation.value == gone) return@collect
                    // A run sent from here moves to a new conversation by itself (see [moved]).
                    if (sentTo == gone && runner.running.value) return@collect
                    if (_current.value == gone) newChat()
                }
        }
        scope.launch {
            runner.activeConversation.collect { id ->
                follow(id)
                moved(id)
            }
        }
        scope.launch {
            runner.running.collect { running ->
                if (running) {
                    sawRunning = true
                } else if (sawRunning) {
                    sawRunning = false
                    follow(runner.activeConversation.value)
                    // A run that ended without creating a conversation must not leave a stale follow behind.
                    following.value = false
                    typedAsk = null
                    sentTo = null
                }
            }
        }
        // v0.0.85: the parallel web session follows its new conversation once the worker has created it, and the
        // visible chat tells the manager so a finish here raises no attention banner.
        scope.launch {
            _current.collect { id -> parallel?.setVisible(id) }
        }
        if (parallel != null) {
            scope.launch {
                parallel.sessions.collect { list ->
                    val fid = followingParallel
                    if (fid < 0) return@collect
                    val s = list.firstOrNull { it.id == fid } ?: return@collect
                    val cid = s.conversationId
                    if (cid != null) {
                        followingParallel = -1L
                        if (_current.value == null) _current.value = cid
                    }
                }
            }
        }
    }

    /**
     * v0.0.85: starts a parallel web task with [text] in the shown conversation (a new one when none is shown). The
     * task searches and reads the web on its own while the phone run, a call or other web tasks carry on. False when
     * nothing could start (empty text, the same chat already has one, or the caps are reached).
     */
    fun parallelWeb(text: String): Boolean {
        val p = parallel ?: return false
        val t = text.trim()
        if (t.isEmpty()) return false
        val target = _current.value
        val s = p.start(t, target) ?: return false
        if (target == null) followingParallel = s.id
        return true
    }

    /** Stops a parallel web session (the banner's cancel). */
    fun cancelParallel(id: Long) {
        parallel?.cancel(id)
    }

    fun clearParallelAttention() {
        parallel?.clearAttention()
    }

    private fun moved(active: Long?) {
        val from = sentTo ?: return
        if (active == null || active == from) return
        sentTo = null
        if (_current.value == from) {
            moveDraft(from, active)
            _current.value = active
        }
    }

    private fun moveDraft(from: Long?, to: Long) {
        attachmentDrafts.remove(from)?.let { attachmentDrafts[to] = it }
        onDraftMoved(from, to)
    }

    private fun follow(active: Long?) {
        if (!following.value || active == null || active == staleActive) return
        following.value = false
        typedAsk?.let { text ->
            typedAsk = null
            onTypedAsk(text, active)
        }
        if (_current.value == null) {
            if (moveDraftOnFollow) {
                moveDraft(null, active)
                sentTo = active // The initial id can still be replaced while storing the first message.
            }
            _current.value = active
        }
    }

    /**
     * Text from the composer: answers an open question card, steers a running agent, or starts a run in
     * the shown conversation (a new one when none is shown). Returns false when nothing took the text,
     * so the composer can keep it. With [pending] attachments only a new run takes it (they are sent with it).
     */
    fun send(text: String): Boolean {
        val t = text.trim()
        val draft = attachmentDraft().files
        val files = draft.value
        if (t.isEmpty() && files.isEmpty()) return false
        val open = runner.card.value
        if (files.isNotEmpty() && (open != null || runner.running.value)) return false
        return when {
            // Only a question of the run shown here; elsewhere the text is a steer or stays in the composer.
            open is ChatCard.Ask && open.belongsTo(_current.value) -> runner.answer(open.id, t)
            // A text instruction goes to the run in progress. Seen from another chat or from home it still belongs
            // to that run, so it is delivered there and the screen follows it: typing a correction never means
            // opening the right conversation first. Only a question card waiting elsewhere keeps it in the composer.
            runner.running.value -> {
                if (open != null && !open.belongsTo(_current.value)) {
                    false
                } else {
                    val target = runner.activeConversation.value
                    if (runner.steer(t)) {
                        if (!isHere(true, target, _current.value, following.value) && target != null) select(target)
                        true
                    } else {
                        // The run is already finishing (or was just stopped) and its mailbox is closed: the words wait
                        // for its slot and go on as that conversation's next message, so they are always taken.
                        // v0.0.72: this used to be a bare `runner.send(...)`, which is refused while the ending run
                        // still holds the slot — the composer then kept the words ("추가작업 보내면 입력창에서 내용
                        // 안 사라져"). [steerOrSend] is the same path the floating sheet's field takes.
                        runner.steerOrSend(target, t).also { next ->
                            if (next && target != null && !isHere(true, target, _current.value, following.value)) select(target)
                        }
                    }
                }
            }
            else -> {
                val target = _current.value
                if (target == null) {
                    staleActive = runner.activeConversation.value
                    moveDraftOnFollow = true
                    following.value = true
                    typedAsk = t.takeIf { it.isNotEmpty() }
                }
                if (target != null) sentTo = target
                runner.send(target, t, attachments = files).also { started ->
                    if (started) {
                        draft.value -= files.toSet()
                    } else {
                        sentTo = null
                        following.value = false
                        typedAsk = null
                    }
                }
            }
        }
    }

    /**
     * A result-card button's text, sent as the next message of the shown conversation and marked as card-originated.
     * Refused (false) while any run is going: it must not become a steering instruction.
     */
    fun sendCardPrompt(text: String): Boolean {
        val target = _current.value ?: return false
        if (runner.running.value || runner.card.value != null) return false
        return runner.send(target, text, fromCard = true)
    }

    /**
     * A prompt from a screen outside the chat (알림 요약's buttons), started as a new conversation and marked as
     * card-originated like [sendCardPrompt]. Refused (false) while any run is going.
     */
    fun startCardPrompt(text: String): Boolean {
        if (runner.running.value || runner.card.value != null) return false
        _current.value = null
        staleActive = runner.activeConversation.value
        moveDraftOnFollow = false
        following.value = true
        typedAsk = null
        return runner.send(null, text, fromCard = true).also { started -> if (!started) following.value = false }
    }

    /**
     * The user's own sentence from a screen outside the chat (the routines screen), started as a new conversation:
     * typed, not card-originated, and without the composer's attachments. Refused (false) while a run is going or a
     * question card is open, so it never becomes that card's answer or a steering instruction.
     */
    fun startTyped(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || runner.running.value || runner.card.value != null) return false
        _current.value = null
        staleActive = runner.activeConversation.value
        moveDraftOnFollow = false
        following.value = true
        typedAsk = null
        return runner.send(null, t).also { started -> if (!started) following.value = false }
    }

    /**
     * A prompt from a screen outside the composer (a home tile, a nudge card): while a run is going it joins that
     * run as the user's instruction (and the screen follows it) instead of being refused; otherwise it starts a new
     * conversation, card-originated. Refused only when a question card is waiting to be answered.
     */
    fun sendPrompt(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        if (runner.card.value != null) return false
        return if (runner.running.value) send(t) else startCardPrompt(t)
    }

    /**
     * The composer's 우선 button while a run is going: the text becomes an urgent task, the run in progress is held
     * where it stands, and it comes back by itself once the urgent task has ended. False when nothing is running
     * (the caller then sends the text the usual way) or a question card elsewhere keeps the words in the composer.
     */
    fun prioritize(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        if (!runner.running.value) return false
        val open = runner.card.value
        if (open != null && !open.belongsTo(_current.value)) return false
        val target = runner.activeConversation.value
        val held = runner.prioritize(t)
        if (held && !isHere(true, target, _current.value, following.value) && target != null) select(target)
        return held
    }

    fun answer(cardId: Long, text: String) = runner.answer(cardId, text)

    fun stop() = runner.stop()

    fun newChat() {
        following.value = false
        typedAsk = null
        sentTo = null
        _current.value = null
    }

    fun select(id: Long) {
        following.value = false
        typedAsk = null
        sentTo = null
        _current.value = id
    }

    /** Deletes a conversation; a run inside it is stopped, and the screen falls back to a new chat. */
    fun delete(id: Long) {
        if (runner.running.value && runner.activeConversation.value == id) runner.stop()
        parallel?.cancelForConversation(id)
        if (_current.value == id) newChat()
        attachmentDrafts.remove(id)
        scope.launch {
            repo.delete(id)
            onDeleted(setOf(id))
        }
    }

    fun deleteAll() {
        newChat()
        attachmentDrafts.values.forEach { it.files.value = emptyList() }
        attachmentDrafts.keys.removeAll { it != null }
        scope.launch {
            // The run ends (and makes its last writes) before anything is deleted.
            if (runner.running.value) runner.stopAndWait()
            val ids = repo.conversations().first().map { it.id }
            for (id in ids) repo.delete(id)
            if (ids.isNotEmpty()) onDeleted(ids.toSet())
        }
    }
}
