package com.phoneuse.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.chat.Conversation
import com.phoneuse.i18n.tr
import com.phoneuse.ui.MainTab
import com.phoneuse.ui.theme.DaisyAvatar
import com.phoneuse.ui.theme.DaisyBrand
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.MonoStyle
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import java.time.ZoneId

/**
 * The menu board: who Daisy is and a search over the chats at the top, the four places of the app, the things that
 * wait for the user (routines and a call), then the conversations grouped by day, and settings at the bottom.
 * Long-press a conversation to delete it.
 *
 * [onSearch] narrows the conversation list as the user types; the search field keeps its own text, so the list can be
 * filtered without a second screen.
 */
@Composable
fun DrawerContent(
    conversations: List<Conversation>,
    current: Long?,
    accountLine: String,
    onNewChat: () -> Unit,
    onSelect: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    /** The 예약·할 일 row; [routinesOn] is how many routines are switched on. */
    onRoutines: (() -> Unit)? = null,
    routinesOn: Int = 0,
    /** The four places the app is entered from: 채팅, 둘러보기, 보관함, 마이. */
    onTab: ((MainTab) -> Unit)? = null,
    currentTab: MainTab? = null,
    /** 통화 기록: the last call in one line, and a tap that starts (or returns to) a call. */
    onCall: (() -> Unit)? = null,
    callLine: String = "",
) {
    val c = pu
    var confirmDelete by remember { mutableStateOf<Conversation?>(null) }
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val now = remember(conversations) { System.currentTimeMillis() }
    val zone = remember { ZoneId.systemDefault() }
    val filtered = remember(conversations, query) {
        val q = query.trim()
        if (q.isEmpty()) conversations else conversations.filter {
            it.title.contains(q, ignoreCase = true)
        }
    }
    val groups = remember(filtered, now) { groupConversations(filtered, now, zone) }

    Column(modifier.fillMaxHeight().windowInsetsPadding(WindowInsets.systemBars).background(c.surface)) {
        // Who this is, and one tap to start something new.
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 16.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DaisyAvatar(size = 44.dp)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    DaisyBrand.name(),
                    fontSize = 17.5.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp,
                    color = c.text,
                )
                Text(
                    DaisyBrand.tagline(),
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = c.textSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                Modifier
                    .height(38.dp)
                    .clip(RoundedCornerShape(19.dp))
                    .background(c.primary)
                    .clickable(role = Role.Button, onClickLabel = tr("New chat", "새 대화"), onClick = onNewChat)
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(PuIcons.Plus, null, tint = c.onPrimary, modifier = Modifier.size(16.dp))
                Text(tr("New", "새 대화"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.onPrimary)
            }
        }

        // 대화 검색: the field filters the list under it as it is typed.
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(c.sunken)
                .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PuIcons.Search, null, tint = c.textSub, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(tr("Search chats", "대화 검색"), fontSize = 13.5.sp, color = c.textSub)
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 13.5.sp, color = c.text),
                    cursorBrush = SolidColor(c.accentText),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
            if (query.isNotEmpty()) {
                IconBtn(PuIcons.Close, tr("Clear the search", "검색 지우기"), { query = "" }, tint = c.textSub, iconSize = 15.dp, size = 28.dp)
            }
        }

        if (onTab != null) {
            // The four places, in the bar's own order, in one quiet list: the drawer is the map of the app.
            Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                val entries = listOf(
                    Triple(MainTab.CHAT, PuIcons.Chat, tr("Chat", "채팅")),
                    Triple(MainTab.EXPLORE, PuIcons.Compass, tr("Explore", "둘러보기")),
                    Triple(MainTab.ARCHIVE, PuIcons.Folder, tr("Archive", "보관함")),
                    Triple(MainTab.MINE, PuIcons.Daisy, tr("Me", "마이")),
                )
                for ((tab, icon, label) in entries) {
                    val on = tab == (currentTab ?: MainTab.CHAT)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(if (on) c.accentSoft else Color.Transparent)
                            .clickable(role = Role.Button) { onTab(tab) }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, null, tint = if (on) c.accentText else c.textSub, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            label,
                            Modifier.weight(1f),
                            fontSize = 14.5.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (on) c.accentText else c.text,
                        )
                        if (on) Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(c.accent))
                    }
                }
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(c.lineSoft))
        }

        // What waits for the user: the routines that run on their own, and the last call.
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            if (onRoutines != null) {
                DrawerAction(PuIcons.Bolt, tr("Routines and plans", "예약·할 일"), if (routinesOn > 0) tr("$routinesOn on", "${routinesOn}개 켜짐") else "", onRoutines)
            }
            if (onCall != null) {
                DrawerAction(PuIcons.Phone, tr("Call", "통화"), callLine, onCall)
            }
        }

        if (groups.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp)) {
                Text(
                    if (query.isNotEmpty()) tr("No chat matches that", "그 검색과 맞는 대화가 없어요") else tr("No chats yet", "아직 대화가 없어요"),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.text,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (query.isNotEmpty()) tr("Try another word.", "다른 낱말로 찾아보세요.") else tr("Chats pile up here once you ask for something.", "할 일을 말하면 여기에 쌓여요."),
                    fontSize = 13.sp,
                    color = c.textSub,
                )
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                for ((label, list) in groups) {
                    item(key = "sec-$label") {
                        Text(
                            label,
                            Modifier.padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 4.dp),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.4.sp,
                            color = c.textSub,
                        )
                    }
                    items(list, key = { it.id }) { conv ->
                        ConversationRow(
                            conv,
                            selected = conv.id == current,
                            time = conversationTime(conv.updatedAt, now, zone),
                            onClick = { onSelect(conv.id) },
                            onLongClick = { confirmDelete = conv },
                        )
                    }
                }
            }
        }

        // The floor of the menu: settings where a thumb reaches, and the signed-in account's line beside it.
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.lineSoft))
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 14.dp, top = 10.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val shape = RoundedCornerShape(16.dp)
            Row(
                Modifier
                    .height(46.dp)
                    .shadow(8.dp, shape, ambientColor = c.primary.copy(alpha = 0.22f), spotColor = c.primary.copy(alpha = 0.18f))
                    .clip(shape)
                    .background(c.primary)
                    .clickable(role = Role.Button, onClickLabel = tr("Settings", "설정"), onClick = onSettings)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(PuIcons.Gear, null, tint = c.onPrimary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(tr("Settings", "설정"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.onPrimary)
            }
            Text(
                accountLine,
                Modifier.weight(1f).padding(start = 10.dp),
                fontSize = 11.5.sp,
                color = c.textSub,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    confirmDelete?.let { conv ->
        DeleteDialog(
            title = tr("Delete this chat?", "대화를 지울까요?"),
            body = tr("“${conv.title}” and all its messages will be deleted. This can't be undone.", "‘${conv.title}’ 대화와 메시지가 모두 지워져요. 되돌릴 수 없어요."),
            confirm = tr("Delete", "삭제"),
            onConfirm = {
                onDelete(conv.id)
                confirmDelete = null
            },
            onDismiss = { confirmDelete = null },
        )
    }
}

/** One row of the drawer's own shortcuts (routines, a call): an icon, a name and a quiet value on the right. */
@Composable
private fun DrawerAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    value: String,
    onClick: () -> Unit,
) {
    val c = pu
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(13.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c.accentText, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(12.dp))
        Text(title, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.text)
        if (value.isNotEmpty()) {
            Text(value, fontSize = 12.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(conv: Conversation, selected: Boolean, time: String, onClick: () -> Unit, onLongClick: () -> Unit) {
    val c = pu
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(if (selected) c.accentSoft else Color.Transparent)
            .combinedClickable(
                onClick = onClick,
                onLongClickLabel = tr("Delete chat", "대화 삭제"),
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
            )
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            conv.title.ifBlank { tr("New chat", "새 대화") },
            Modifier.weight(1f),
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) c.text else c.text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Text(time, style = MonoStyle, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = c.textSub)
    }
}

/** A plain confirmation dialog whose confirm action is drawn in the danger colour. */
@Composable
fun DeleteDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val c = pu
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
        text = { Text(body, fontSize = 14.5.sp, lineHeight = 21.sp, color = c.text2) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirm, color = c.danger, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = c.text, fontSize = 15.sp) }
        },
    )
}
