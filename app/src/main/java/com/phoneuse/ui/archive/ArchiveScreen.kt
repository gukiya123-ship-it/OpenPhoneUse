package com.phoneuse.ui.archive

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.chat.ArchiveGrouping
import com.phoneuse.chat.ArchivedAttachment
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.DaisyCard
import com.phoneuse.ui.theme.DaisyChip
import com.phoneuse.ui.theme.DaisyEmpty
import com.phoneuse.ui.theme.DaisyStyle
import com.phoneuse.ui.theme.DaisySubBar
import com.phoneuse.ui.theme.DaisyTopBar
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.RoundGlassButton
import com.phoneuse.ui.theme.pu
import java.io.File
import java.time.ZoneId

/** The two shelves of 보관함: files the chat carried, and the photos in it. */
enum class ArchiveShelf { FILE, MEDIA }

/**
 * 보관함: what the conversations kept — the files and the photos that passed through the chat — grouped by the day
 * they came in, with one `+` that starts the next thing (a new task, a document, a tidy-up). The screen is read-only:
 * a row opens the conversation it belongs to, so nothing is deleted from a list the user did not ask to clean.
 */
@Composable
fun ArchiveScreen(
    items: List<ArchivedAttachment>,
    attachmentsDir: File?,
    onOpenConversation: (Long) -> Unit,
    onNewTask: () -> Unit,
    onCompose: (String) -> Unit,
    onMenu: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val c = pu
    val zone = remember { ZoneId.systemDefault() }
    val now = remember(items) { System.currentTimeMillis() }
    var shelf by rememberSaveable { mutableStateOf(ArchiveShelf.FILE.name) }
    var addOpen by rememberSaveable { mutableStateOf(false) }
    val current = ArchiveShelf.entries.firstOrNull { it.name == shelf } ?: ArchiveShelf.FILE
    val shown = remember(items, current) {
        items.filter { if (current == ArchiveShelf.MEDIA) it.isMedia else !it.isMedia }
    }
    val days = remember(shown, now) { ArchiveGrouping.groups(shown, now, zone) }
    val files = items.count { !it.isMedia }
    val media = items.count { it.isMedia }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "top") {
                DaisyTopBar(
                    onLeft = onMenu,
                    leftLabel = tr("Menu", "메뉴"),
                    right = {
                        RoundGlassButton(PuIcons.Plus, tr("Start something new", "새로 시작하기"), onClick = { addOpen = true })
                    },
                )
            }
            item(key = "title") {
                Column(Modifier.padding(start = 4.dp, top = 2.dp)) {
                    Text(
                        tr("Archive", "보관함"),
                        fontSize = 26.sp,
                        lineHeight = 32.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                        color = c.text,
                    )
                    Text(
                        tr("What the chats kept — files and photos", "대화에서 오간 파일과 사진을 모아 두었어요"),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = c.textSub,
                    )
                }
            }
            item(key = "shelves") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DaisyChip(
                        tr("Files $files", "파일 $files"),
                        selected = current == ArchiveShelf.FILE,
                    ) { shelf = ArchiveShelf.FILE.name }
                    DaisyChip(
                        tr("Media $media", "미디어 $media"),
                        selected = current == ArchiveShelf.MEDIA,
                    ) { shelf = ArchiveShelf.MEDIA.name }
                }
            }
            if (days.isEmpty()) {
                item(key = "empty") {
                    DaisyEmpty(
                        icon = if (current == ArchiveShelf.MEDIA) PuIcons.Photo else PuIcons.Folder,
                        title = if (current == ArchiveShelf.MEDIA) {
                            tr("No photos yet", "아직 사진이 없어요")
                        } else {
                            tr("No files yet", "아직 파일이 없어요")
                        },
                        body = tr(
                            "Attach a photo or a document in the chat and it waits here.",
                            "대화에서 사진이나 문서를 보내면 여기에 쌓여요.",
                        ),
                    )
                }
            }
            for (day in days) {
                item(key = "day:${day.items.first().id}") {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            ArchiveGrouping.dayLabel(
                                day.at, now, zone, com.phoneuse.i18n.Lang.korean,
                                tr("Today", "오늘"), tr("Yesterday", "어제"),
                            ),
                            Modifier.weight(1f),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.textSub,
                        )
                        Text(
                            tr("${day.items.size}", "${day.items.size}개"),
                            fontSize = 11.5.sp,
                            color = c.textSub,
                        )
                    }
                }
                items(day.items, key = { it.id }) { item ->
                    ArchiveRow(
                        item = item,
                        dir = attachmentsDir,
                        time = ArchiveGrouping.timeLabel(item.at, zone, com.phoneuse.i18n.Lang.korean),
                        onOpen = { onOpenConversation(item.conversationId) },
                    )
                }
            }
        }

        // The one action of the screen: start something, from the corner the thumb rests on.
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 22.dp)
                .size(56.dp)
                .shadow(14.dp, CircleShape, ambientColor = c.accent.copy(alpha = 0.45f), spotColor = c.accent.copy(alpha = 0.35f))
                .clip(CircleShape)
                .background(c.primary)
                .clickable(role = Role.Button, onClickLabel = tr("Start something new", "새로 시작하기")) { addOpen = true }
                .semantics { contentDescription = tr("Start something new", "새로 시작하기") },
            contentAlignment = Alignment.Center,
        ) {
            Icon(PuIcons.Plus, null, tint = c.onPrimary, modifier = Modifier.size(26.dp))
        }
    }

    if (addOpen) {
        AddSheet(
            onDismiss = { addOpen = false },
            onNewTask = { addOpen = false; onNewTask() },
            onCompose = { prompt -> addOpen = false; onCompose(prompt) },
        )
    }
}

/** One archived thing: a photo's own thumbnail or the kind's tile, its name, the chat it came from and when. */
@Composable
private fun ArchiveRow(item: ArchivedAttachment, dir: File?, time: String, onOpen: () -> Unit) {
    val c = pu
    DaisyCard(padded = false, onClick = onOpen) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            ArchiveThumb(item, dir)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    item.label(tr("Photo", "사진"), tr("File", "파일")),
                    fontSize = 14.5.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    item.conversationTitle.ifBlank { tr("A chat", "대화") },
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = c.textSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.preview != null && !item.isMedia) {
                    Text(
                        item.preview,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        color = c.textSub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(time, fontSize = 11.5.sp, color = c.textSub, maxLines = 1)
        }
    }
}

/** A photo's thumbnail from the app's attachment folder, or the kind's aqua tile when there is no file to draw. */
@Composable
private fun ArchiveThumb(item: ArchivedAttachment, dir: File?) {
    val c = pu
    val bitmap = remember(item.id, dir) { loadThumb(item.file, dir) }
    Box(
        Modifier.size(46.dp).clip(RoundedCornerShape(13.dp)).background(c.accentSoft),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            androidx.compose.foundation.Image(
                bitmap,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                if (item.isMedia) PuIcons.Photo else PuIcons.File,
                null,
                tint = c.accentText,
                modifier = Modifier.size(21.dp),
            )
        }
    }
}

/** Decodes a small square of the stored image off the main thread's cache; null when the file is gone. */
private fun loadThumb(file: String?, dir: File?): ImageBitmap? {
    if (file == null || dir == null) return null
    val name = File(file).name
    val target = File(dir, name)
    if (!target.isFile) return null
    return runCatching {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(target.path, bounds)
        val side = maxOf(1, minOf(bounds.outWidth, bounds.outHeight))
        var sample = 1
        while (side / sample > 160) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        android.graphics.BitmapFactory.decodeFile(target.path, opts)?.asImageBitmap()
    }.getOrNull()
}

/** The `+` sheet: three ways to start, each one a sentence the chat already knows how to handle. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddSheet(onDismiss: () -> Unit, onNewTask: () -> Unit, onCompose: (String) -> Unit) {
    val c = pu
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = c.surface,
        scrimColor = c.scrim,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 10.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(c.inputBorder))
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                tr("Start something", "무엇을 시작할까요"),
                Modifier.padding(start = 4.dp, bottom = 4.dp),
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp,
                color = c.text,
            )
            AddRow(PuIcons.Chat, tr("New task", "새 작업"), tr("Tell Daisy what to do", "데이지에게 할 일을 말해요"), onNewTask)
            AddRow(
                PuIcons.File,
                tr("Write a document", "문서 만들기"),
                tr("A draft to edit, made from what you say", "말한 내용으로 초안을 만들어요"),
            ) { onCompose(tr("Write a document: ", "문서로 만들어 줘: ")) }
            AddRow(
                PuIcons.Lines,
                tr("Tidy up a day", "하루 정리"),
                tr("Today's messages, plans and parcels in one line", "오늘 온 메시지·일정·택배를 한 번에 정리해요"),
            ) { onCompose(tr("Tidy up my day: messages, plans and parcels", "오늘 하루 정리해 줘: 메시지·일정·택배")) }
        }
    }
}

@Composable
private fun AddRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    detail: String,
    onClick: () -> Unit,
) {
    val c = pu
    DaisyCard(padded = false, radius = 18.dp, onClick = onClick) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(c.accentSoft),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = c.accentText, modifier = Modifier.size(19.dp)) }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                Text(detail, fontSize = 12.sp, lineHeight = 16.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(PuIcons.ChevronRight, null, tint = c.textSub, modifier = Modifier.size(16.dp))
        }
    }
}
