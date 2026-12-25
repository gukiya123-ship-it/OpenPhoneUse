package com.phoneuse.ui

import com.phoneuse.app.ReasoningEffort
import com.phoneuse.ui.chat.ConversationDraft

/**
 * v0.0.86: the live values the chat pane shows in its top bar — the model, the [화면] (background screen preview)
 * and [음성호출] (wake word) toggles, the call button — and the three callbacks that act on them.
 *
 * The chat pane is a `movableContentOf` remembered for the whole activity so its state survives the fold layouts.
 * A remembered movable content keeps the values captured where it was created: reading `pipVisible`, `hotwordOn`,
 * `togglePip` … straight from the enclosing composition froze them at the process's first composition, so a tap on
 * [화면] always took the "turn on" branch — it could turn on and never off, and its icon and label never changed
 * (v0.0.85 실기기 버그). They now travel as this parameter, passed fresh on every call ([ChatPaneCall]), so the pane
 * always draws the current state and invokes the current toggle.
 */
internal data class ChatPaneChrome(
    val model: String,
    val fast: Boolean,
    val effort: ReasoningEffort,
    val memoryIds: Set<Long>?,
    val memoryTexts: Set<String>?,
    val callActive: Boolean,
    val pipOn: Boolean,
    val hotwordOn: Boolean,
    val onCall: () -> Unit,
    val onTogglePip: () -> Unit,
    val onToggleHotword: () -> Unit,
)

/** One call of the movable chat pane: which conversation, its draft, the bottom inset, and the live top-bar values. */
internal data class ChatPaneCall(
    val owner: Long?,
    val draft: ConversationDraft,
    val reserveNavBar: Boolean,
    val chrome: ChatPaneChrome,
)
