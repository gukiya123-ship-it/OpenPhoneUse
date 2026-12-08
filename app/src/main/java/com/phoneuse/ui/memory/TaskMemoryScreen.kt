package com.phoneuse.ui.memory

import android.widget.Toast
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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.app.AppGraph
import com.phoneuse.i18n.tr
import com.phoneuse.memory.AgentMemory
import com.phoneuse.memory.MemoryScope
import com.phoneuse.memory.MemorySource
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.MonoStyle
import com.phoneuse.ui.theme.PlexSans
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Board Task memory: what the app learned from earlier runs ("쿠팡 장바구니: 검색 → 상품 → 담기") and the standing
 * instructions the user adds for every task. Each line says where it applies; the menu edits or deletes it, and the
 * plus adds one. These are injected into the prompt; they are not the memories about the user ([MemoryScreen]).
 */
@Composable
fun TaskMemoryScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val c = pu
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = AppGraph.memories
    val memories by remember(store) { store.observeAgent() }.collectAsState(emptyList())
    var filter by remember { mutableStateOf<MemoryScope?>(null) }
    var editing by remember { mutableStateOf<AgentMemory?>(null) }
    var adding by remember { mutableStateOf(false) }
    val shown = memories.filter { filter == null || it.scope == filter }

    fun act(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, tr("Couldn't change the memory", "기억을 바꾸지 못했어요"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .background(c.bg)
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom)),
    ) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(start = 6.dp, end = 6.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(PuIcons.Back, tr("Back", "뒤로"), onBack)
            Text(tr("Task memory", "작업 기억"), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, textAlign = TextAlign.Center)
            IconBtn(PuIcons.Plus, tr("Add memory", "기억 추가"), { adding = true })
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        ) {
            item(key = "head") {
                Column(Modifier.padding(bottom = 10.dp, start = 4.dp, end = 4.dp)) {
                    Text("${memories.size}", style = MonoStyle, fontSize = 30.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                    Text(tr("Ways that worked, kept for the next run", "다음 실행에 쓰는 방법 기억"), fontSize = 13.sp, color = c.textSub)
                }
            }
            item(key = "tabs") {
                Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tab(tr("All", "전체"), null, filter == null) { filter = null }
                    Tab(MemoryScope.GLOBAL.label, MemoryScope.GLOBAL, filter == MemoryScope.GLOBAL) { filter = MemoryScope.GLOBAL }
                    Tab(MemoryScope.APP.label, MemoryScope.APP, filter == MemoryScope.APP) { filter = MemoryScope.APP }
                }
            }
            if (shown.isEmpty()) {
                item(key = "empty") {
                    Text(
                        tr(
                            "Nothing learned yet. A successful task that operates an app leaves one line here, and you can add your own — e.g. \"Pay with Kakao Pay when there is a choice\".",
                            "아직 배운 게 없어요. 앱을 조작하는 작업이 성공하면 한 줄이 남고, 직접 추가할 수도 있어요. 예: \"결제 수단을 고를 땐 카카오페이로\"",
                        ),
                        Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = c.textSub,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                itemsIndexed(shown, key = { _, m -> m.id }) { i, m ->
                    MemoryRow(
                        m,
                        first = i == 0,
                        last = i == shown.lastIndex,
                        onEdit = { editing = m },
                        onDelete = { act { store.deleteAgent(m.id) } },
                    )
                }
            }
        }
    }

    if (adding || editing != null) {
        val target = editing
        MemoryDialog(
            initial = target,
            onSave = { text, scopeValue, pkg ->
                act {
                    if (target == null) store.addAgent(scopeValue, pkg, text, MemorySource.USER)
                    else store.updateAgent(target.id, text)
                }
                adding = false
                editing = null
            },
            onDismiss = {
                adding = false
                editing = null
            },
        )
    }
}

@Composable
private fun Tab(label: String, value: MemoryScope?, on: Boolean, onClick: () -> Unit) {
    val c = pu
    Row(
        Modifier.height(34.dp).clip(RoundedCornerShape(17.dp))
            .background(if (on) c.primary else c.surface)
            .border(1.dp, if (on) c.primary else c.inputBorder, RoundedCornerShape(17.dp))
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (on) c.onPrimary else c.text)
    }
}

@Composable
private fun MemoryRow(m: AgentMemory, first: Boolean, last: Boolean, onEdit: () -> Unit, onDelete: () -> Unit) {
    val c = pu
    val r = 18.dp
    val shape = RoundedCornerShape(
        topStart = if (first) r else 0.dp, topEnd = if (first) r else 0.dp,
        bottomStart = if (last) r else 0.dp, bottomEnd = if (last) r else 0.dp,
    )
    Column(Modifier.fillMaxWidth().clip(shape).background(c.surface)) {
        if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(c.lineSoft))
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(m.content, fontSize = 14.5.sp, lineHeight = 21.sp, color = c.text)
                Text(
                    listOfNotNull(
                        if (m.scope == MemoryScope.GLOBAL) tr("Everywhere", "전체") else m.packageName ?: tr("This app", "이 앱"),
                        m.source.label,
                        if (m.hitCount > 0) tr("used ${m.hitCount} times", "${m.hitCount}번 씀") else null,
                    ).joinToString(" · "),
                    Modifier.padding(top = 3.dp),
                    fontSize = 12.sp,
                    color = c.textSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            var menu by remember { mutableStateOf(false) }
            Box {
                IconBtn(PuIcons.More, tr("Edit or delete this memory", "이 기억 고치거나 지우기"), { menu = true }, Modifier.size(38.dp), tint = c.textSub, iconSize = 18.dp)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.surface) {
                    DropdownMenuItem(text = { Text(tr("Edit", "고치기"), color = c.text) }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text(tr("Delete", "지우기"), color = c.danger) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun MemoryDialog(
    initial: AgentMemory?,
    onSave: (String, MemoryScope, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = pu
    var text by remember { mutableStateOf(initial?.content.orEmpty()) }
    var scopeValue by remember { mutableStateOf(initial?.scope ?: MemoryScope.GLOBAL) }
    var pkg by remember { mutableStateOf(initial?.packageName.orEmpty()) }
    var message by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = { Text(if (initial == null) tr("Add task memory", "작업 기억 추가") else tr("Edit task memory", "작업 기억 고치기"), color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr("One short line the app should keep in mind. It is sent to the model with matching runs.", "앱이 기억할 짧은 한 줄이에요. 맞는 작업을 할 때 모델에게 함께 보내요."),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = c.text2,
                )
                Box(
                    Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(12.dp)).background(c.sunken)
                        .border(1.dp, c.inputBorder, RoundedCornerShape(12.dp)).padding(10.dp),
                ) {
                    if (text.isEmpty()) Text(tr("e.g. Choose Kakao Pay when paying", "예: 결제할 땐 카카오페이로"), fontSize = 14.sp, color = c.textSub)
                    BasicTextField(
                        text,
                        { text = it.take(240) },
                        textStyle = TextStyle(fontFamily = PlexSans, fontSize = 15.sp, color = c.text),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (initial == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (s in MemoryScope.entries) {
                            val on = s == scopeValue
                            Box(
                                Modifier.height(32.dp).clip(RoundedCornerShape(16.dp))
                                    .background(if (on) c.primary else c.surface)
                                    .border(1.dp, if (on) c.primary else c.inputBorder, RoundedCornerShape(16.dp))
                                    .clickable(role = Role.RadioButton) { scopeValue = s }
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) { Text(s.label, fontSize = 12.sp, color = if (on) c.onPrimary else c.text) }
                        }
                    }
                    if (scopeValue == MemoryScope.APP) {
                        Box(
                            Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).background(c.sunken)
                                .border(1.dp, c.inputBorder, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (pkg.isEmpty()) Text(tr("App package, e.g. com.android.chrome", "앱 패키지, 예: com.android.chrome"), fontSize = 13.sp, color = c.textSub)
                            BasicTextField(
                                pkg,
                                { pkg = it.take(120) },
                                textStyle = TextStyle(fontFamily = PlexSans, fontSize = 14.sp, color = c.text),
                                cursorBrush = SolidColor(c.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                message?.let { Text(it, fontSize = 12.sp, color = c.danger) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    text.isBlank() -> message = tr("Write the line to remember", "기억할 내용을 적어 주세요")
                    initial == null && scopeValue == MemoryScope.APP && pkg.isBlank() -> message = tr("Give the app's package name", "앱 패키지 이름을 적어 주세요")
                    else -> onSave(text.trim(), scopeValue, if (scopeValue == MemoryScope.APP) pkg.trim() else null)
                }
            }) { Text(tr("Save", "저장"), color = c.accentText, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = c.textSub) } },
    )
}
