package com.phoneuse.ui.vault

import android.text.InputType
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.app.AppGraph
import com.phoneuse.i18n.tr
import com.phoneuse.security.SecureVault
import com.phoneuse.ui.theme.ButtonKind
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.MonoStyle
import com.phoneuse.ui.theme.PlexSans
import com.phoneuse.ui.theme.PuButton
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu

/**
 * Board Encrypted vault: the device PIN used to unlock the screen for a scheduled task, and the small secrets the
 * user keeps (shown as their names, revealed one at a time). Every value is sealed with the AndroidKeyStore key;
 * the PIN is typed twice when set and can be changed or removed. Nothing is shown in clear until the user asks.
 */
@Composable
fun VaultScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val c = pu
    val context = LocalContext.current
    val vault = AppGraph.vault
    var version by remember { mutableIntStateOf(0) }
    var pinDialog by remember { mutableStateOf(false) }
    var addItem by remember { mutableStateOf(false) }
    var editItem by remember { mutableStateOf<String?>(null) }
    var reveal by remember { mutableStateOf<String?>(null) }
    fun refresh() {
        version++
    }
    val hasPin = remember(version) { vault.hasPin() }
    val names = remember(version) { vault.itemNames() }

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
            Text(tr("Encrypted vault", "암호화 금고"), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, textAlign = TextAlign.Center)
            IconBtn(PuIcons.Plus, tr("Add vault item", "금고 항목 추가"), { addItem = true })
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        ) {
            item(key = "intro") {
                Text(
                    tr(
                        "Values here are encrypted with a key kept by the phone's secure hardware. The app never logs them.",
                        "여기 저장한 값은 폰의 보안 하드웨어가 보관하는 열쇠로 암호화해요. 앱은 값을 기록에 남기지 않아요.",
                    ),
                    Modifier.padding(bottom = 12.dp, start = 4.dp, end = 4.dp),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = c.text2,
                )
            }
            item(key = "pin") {
                Card {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconBtn(PuIcons.Lock, tr("Device PIN", "기기 PIN"), {}, Modifier.size(34.dp), tint = c.textSub, iconSize = 20.dp, enabled = false)
                        Column(Modifier.weight(1f).padding(start = 6.dp)) {
                            Text(tr("Device PIN", "기기 PIN"), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.text)
                            Text(
                                if (hasPin) tr("Saved · used only to unlock a locked screen for a scheduled task", "등록됨 · 예약 작업 때 잠긴 화면을 푸는 데만 써요")
                                else tr("Not saved. A task can't unlock a locked phone without it.", "등록 안 됨. 없으면 잠긴 폰의 잠금을 풀 수 없어요."),
                                Modifier.padding(top = 2.dp),
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = c.textSub,
                            )
                        }
                        if (hasPin) {
                            Text(
                                tr("Change", "변경"),
                                Modifier.clickable { pinDialog = true }.padding(8.dp),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = c.accentText,
                            )
                            Text(
                                tr("Remove", "삭제"),
                                Modifier.clickable {
                                    vault.clearPin()
                                    refresh()
                                    Toast.makeText(context, tr("Device PIN removed", "기기 PIN을 지웠어요"), Toast.LENGTH_SHORT).show()
                                }.padding(8.dp),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = c.danger,
                            )
                        } else {
                            PuButton(
                                tr("Add PIN", "PIN 등록"),
                                { pinDialog = true },
                                Modifier.height(38.dp).width(96.dp),
                                kind = ButtonKind.OUTLINE,
                                height = 38.dp,
                                radius = 10.dp,
                                fontSize = 13,
                            )
                        }
                    }
                }
                Text(
                    tr(
                        "It must be the phone's own lock-screen PIN (4–8 digits). With a wrong PIN the app stops after one try and the phone is never locked out.",
                        "폰의 잠금 화면 PIN(숫자 4~8자리)과 같아야 해요. 틀리면 한 번만 시도하고 멈추므로 폰이 잠기지 않아요.",
                    ),
                    Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 14.dp),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = c.textSub,
                )
            }
            item(key = "itemsHead") {
                Text(
                    tr("Saved items", "저장한 항목"),
                    Modifier.padding(start = 4.dp, bottom = 6.dp),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.textSub,
                )
            }
            if (names.isEmpty()) {
                item(key = "empty") {
                    Text(
                        tr("Nothing saved. Add a code, an account number or a Wi-Fi password.", "저장한 항목이 없어요. 코드, 계좌번호, 와이파이 비밀번호 같은 것을 추가해 보세요."),
                        Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        fontSize = 13.sp,
                        color = c.textSub,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                itemsIndexed(names, key = { _, n -> n }) { i, name ->
                    ItemRow(
                        name,
                        value = if (reveal == name) vault.item(name) else null,
                        first = i == 0,
                        last = i == names.lastIndex,
                        onReveal = { reveal = if (reveal == name) null else name },
                        onEdit = { editItem = name },
                        onDelete = {
                            vault.removeItem(name)
                            if (reveal == name) reveal = null
                            refresh()
                        },
                    )
                }
            }
        }
    }

    if (pinDialog) {
        PinDialog(
            changing = hasPin,
            onSave = { pin ->
                try {
                    vault.setPin(pin)
                    refresh()
                    Toast.makeText(context, tr("Device PIN saved", "기기 PIN을 저장했어요"), Toast.LENGTH_SHORT).show()
                    pinDialog = false
                } catch (e: Exception) {
                    Toast.makeText(context, tr("Use 4–8 digits", "숫자 4~8자리로 입력해 주세요"), Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { pinDialog = false },
        )
    }
    if (addItem || editItem != null) {
        val editing = editItem
        ItemDialog(
            initialName = editing.orEmpty(),
            initialValue = editing?.let { vault.item(it) }.orEmpty(),
            onSave = { name, value ->
                try {
                    if (editing != null && editing != name) {
                        vault.removeItem(editing)
                        if (reveal == editing) reveal = null
                    }
                    vault.putItem(name, value)
                    refresh()
                    addItem = false
                    editItem = null
                } catch (e: Exception) {
                    Toast.makeText(context, tr("Add a name and a value", "이름과 값을 적어 주세요"), Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = {
                addItem = false
                editItem = null
            },
        )
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    val c = pu
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface)) { content() }
}

@Composable
private fun ItemRow(name: String, value: String?, first: Boolean, last: Boolean, onReveal: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val c = pu
    val r = 18.dp
    val shape = RoundedCornerShape(
        topStart = if (first) r else 0.dp, topEnd = if (first) r else 0.dp,
        bottomStart = if (last) r else 0.dp, bottomEnd = if (last) r else 0.dp,
    )
    Column(Modifier.fillMaxWidth().clip(shape).background(c.surface)) {
        if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(c.lineSoft))
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { onReveal() }) {
                Text(name, fontSize = 14.5.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    value ?: "••••••••",
                    Modifier.padding(top = 3.dp),
                    style = if (value != null) MonoStyle else TextStyle(fontSize = 13.sp),
                    fontSize = 13.sp,
                    color = c.textSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                if (value == null) tr("Show", "보기") else tr("Hide", "숨기기"),
                Modifier.clickable { onReveal() }.padding(horizontal = 8.dp, vertical = 6.dp),
                fontSize = 13.sp,
                color = c.accentText,
            )
            Text(
                tr("Edit", "수정"),
                Modifier.clickable { onEdit() }.padding(horizontal = 8.dp, vertical = 6.dp),
                fontSize = 13.sp,
                color = c.accentText,
            )
            Text(
                tr("Delete", "삭제"),
                Modifier.clickable { onDelete() }.padding(horizontal = 8.dp, vertical = 6.dp),
                fontSize = 13.sp,
                color = c.danger,
            )
        }
    }
}

@Composable
private fun PinDialog(changing: Boolean, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val c = pu
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = { Text(if (changing) tr("Change device PIN", "기기 PIN 변경") else tr("Add device PIN", "기기 PIN 등록"), color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr("Type the PIN your phone unlocks with. It is stored encrypted and only used to unlock the screen for a scheduled task.", "폰 잠금을 풀 때 쓰는 PIN을 입력하세요. 암호화해 저장하고 예약 작업 때 화면 잠금을 푸는 데만 써요."),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = c.text2,
                )
                SecretField(tr("PIN", "PIN"), first, { first = it.take(8) })
                SecretField(tr("PIN again", "PIN 다시"), second, { second = it.take(8) })
                message?.let { Text(it, fontSize = 12.sp, color = c.danger) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    !SecureVault.validPin(first) -> message = tr("4 to 8 digits", "숫자 4~8자리로 입력해 주세요")
                    first != second -> message = tr("The two PINs differ", "두 PIN이 달라요")
                    else -> onSave(first)
                }
            }) { Text(tr("Save", "저장"), color = c.accentText, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = c.textSub) } },
    )
}

@Composable
private fun SecretField(label: String, value: String, onChange: (String) -> Unit) {
    val c = pu
    Column {
        Text(label, fontSize = 12.sp, color = c.textSub, modifier = Modifier.padding(bottom = 4.dp))
        Box(
            Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).background(c.sunken)
                .border(1.dp, c.inputBorder, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value,
                onChange,
                textStyle = TextStyle(fontFamily = PlexSans, fontSize = 16.sp, color = c.text),
                cursorBrush = SolidColor(c.accent),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ItemDialog(initialName: String = "", initialValue: String = "", onSave: (String, String) -> Unit, onDismiss: () -> Unit) {
    val c = pu
    var name by remember { mutableStateOf(initialName) }
    var value by remember { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = {
            Text(
                if (initialName.isEmpty()) tr("Add vault item", "금고 항목 추가") else tr("Edit vault item", "금고 항목 수정"),
                color = c.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PlainField(tr("Name", "이름"), name, { name = it.take(40) }, tr("e.g. Wi-Fi password", "예: 와이파이 비밀번호"))
                PlainField(tr("Value", "값"), value, { value = it.take(500) }, tr("The value to keep", "저장할 값"))
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name.trim(), value) }, enabled = name.isNotBlank() && value.isNotEmpty()) {
                Text(tr("Save", "저장"), color = c.accentText, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = c.textSub) } },
    )
}

@Composable
private fun PlainField(label: String, value: String, onChange: (String) -> Unit, hint: String) {
    val c = pu
    Column {
        Text(label, fontSize = 12.sp, color = c.textSub, modifier = Modifier.padding(bottom = 4.dp))
        Box(
            Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).background(c.sunken)
                .border(1.dp, c.inputBorder, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) Text(hint, fontSize = 14.sp, color = c.textSub)
            BasicTextField(
                value,
                onChange,
                textStyle = TextStyle(fontFamily = PlexSans, fontSize = 15.sp, color = c.text),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
