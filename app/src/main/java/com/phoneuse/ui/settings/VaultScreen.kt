package com.phoneuse.ui.settings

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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.ButtonKind
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.PlexSans
import com.phoneuse.ui.theme.PuButton
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import com.phoneuse.vault.VaultStore
import com.phoneuse.vault.VaultSummary

/**
 * Settings › 금고: the sign-ins, payment cards and named secrets Daisy fills in for the user. Everything here is
 * sealed with the phone's Keystore key before it is written, and the screen shows only what the agent may see too —
 * a site and its username, a card's name and last four digits. A value is entered here and stays here.
 */
@Composable
fun VaultScreen(
    vault: VaultStore,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = pu
    val version by vault.version.collectAsState()
    val entries = remember(version) { vault.summaries() }
    var dialog by remember { mutableStateOf<VaultDialog?>(null) }
    var deleting by remember { mutableStateOf<VaultSummary?>(null) }

    Column(
        modifier
            .fillMaxSize()
            .background(c.bg)
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
    ) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(start = 6.dp, end = 6.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(PuIcons.Back, tr("Back", "뒤로"), onBack)
            Text(tr("Vault", "금고"), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, textAlign = TextAlign.Center)
            Spacer(Modifier.width(44.dp))
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                tr(
                    "Kept sealed on this phone with the Android Keystore. Daisy fills a password or card into the screen itself; the value is never shown in the chat and never sent to a model.",
                    "안드로이드 키스토어로 이 폰 안에만 암호화해 저장해요. 데이지는 비밀번호·카드를 화면에 직접 채워 넣고, 값은 대화에 보이지도 모델로 가지도 않아요.",
                ),
                Modifier.padding(horizontal = 6.dp),
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = c.textSub,
            )
            GroupCard {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PuButton(tr("Sign-in", "로그인"), { dialog = VaultDialog.LOGIN }, Modifier.weight(1f), kind = ButtonKind.PRIMARY, height = 40.dp, radius = 12.dp, fontSize = 13)
                    PuButton(tr("Card", "카드"), { dialog = VaultDialog.CARD }, Modifier.weight(1f), kind = ButtonKind.OUTLINE, height = 40.dp, radius = 12.dp, fontSize = 13)
                    PuButton(tr("Secret", "비밀값"), { dialog = VaultDialog.SECRET }, Modifier.weight(1f), kind = ButtonKind.OUTLINE, height = 40.dp, radius = 12.dp, fontSize = 13)
                }
            }
            if (entries.isEmpty()) {
                Text(
                    tr("Nothing saved yet.", "아직 저장한 것이 없어요."),
                    Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                    fontSize = 13.sp,
                    color = c.textSub,
                )
            } else {
                for (kind in listOf(VaultSummary.Kind.LOGIN, VaultSummary.Kind.CARD, VaultSummary.Kind.SECRET)) {
                    val group = entries.filter { it.kind == kind }
                    if (group.isEmpty()) continue
                    Text(
                        when (kind) {
                            VaultSummary.Kind.LOGIN -> tr("SIGN-INS", "로그인")
                            VaultSummary.Kind.CARD -> tr("CARDS", "카드")
                            VaultSummary.Kind.SECRET -> tr("SECRETS", "비밀값")
                        },
                        Modifier.padding(start = 6.dp, top = 8.dp),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        color = c.textSub,
                    )
                    GroupCard {
                        group.forEachIndexed { i, entry ->
                            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.lineSoft))
                            VaultRow(entry) { deleting = entry }
                        }
                    }
                }
            }
        }
    }

    dialog?.let { kind ->
        VaultEditDialog(
            kind = kind,
            onDismiss = { dialog = null },
            onSave = { a, b, cc, d ->
                when (kind) {
                    VaultDialog.LOGIN -> vault.saveLogin(a, b, cc, key = a)
                    VaultDialog.CARD -> vault.saveCard(a, b, cc, d)
                    VaultDialog.SECRET -> vault.saveSecret(a, b, cc)
                }
                dialog = null
            },
        )
    }
    deleting?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = c.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text(tr("Delete from the vault?", "금고에서 지울까요?"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
            text = {
                Text(
                    tr("\"${entry.title}\" is deleted from this phone. This can't be undone.", "\"${entry.title}\"을(를) 이 폰에서 지워요. 되돌릴 수 없어요."),
                    fontSize = 14.sp, lineHeight = 20.sp, color = c.textSub,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vault.delete(entry.id)
                    deleting = null
                }) { Text(tr("Delete", "지우기"), color = c.danger, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(tr("Cancel", "취소"), color = c.text, fontSize = 15.sp) }
            },
        )
    }
}

@Composable
private fun GroupCard(content: @Composable () -> Unit) {
    val c = pu
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape),
    ) { content() }
}

@Composable
private fun VaultRow(entry: VaultSummary, onDelete: () -> Unit) {
    val c = pu
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(entry.title, fontSize = 15.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(entry.subtitle.takeIf { it.isNotBlank() }, entry.hint.takeIf { it.isNotBlank() }).joinToString(" · "),
                fontSize = 12.5.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            tr("Delete", "삭제"),
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = onDelete)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            fontSize = 13.sp,
            color = c.danger,
        )
    }
}

private enum class VaultDialog { LOGIN, CARD, SECRET }

/** One small form: the fields differ by kind, the dialog is the same. Never shows a saved value, only takes a new one. */
@Composable
private fun VaultEditDialog(
    kind: VaultDialog,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String) -> Unit,
) {
    val c = pu
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var cc by remember { mutableStateOf("") }
    var d by remember { mutableStateOf("") }
    val title = when (kind) {
        VaultDialog.LOGIN -> tr("Add a sign-in", "로그인 추가")
        VaultDialog.CARD -> tr("Add a card", "카드 추가")
        VaultDialog.SECRET -> tr("Add a secret", "비밀값 추가")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (kind) {
                    VaultDialog.LOGIN -> {
                        DialogInput(tr("App or site", "앱·사이트"), a, { a = it })
                        DialogInput(tr("ID", "아이디"), b, { b = it })
                        DialogInput(tr("Password", "비밀번호"), cc, { cc = it }, secret = true)
                    }
                    VaultDialog.CARD -> {
                        DialogInput(tr("Card name", "카드 이름"), a, { a = it })
                        DialogInput(tr("Card number", "카드 번호"), b, { b = it }, number = true)
                        DialogInput(tr("Expiry (MM/YY)", "유효기간 (MM/YY)"), cc, { cc = it }, number = true)
                        DialogInput("CVC", d, { d = it }, secret = true, number = true)
                    }
                    VaultDialog.SECRET -> {
                        DialogInput(tr("Name", "이름"), a, { a = it })
                        DialogInput(tr("Value", "값"), b, { b = it }, secret = true)
                        DialogInput(tr("Note (optional)", "메모 (선택)"), cc, { cc = it })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(a.trim(), b.trim(), cc.trim(), d.trim()) }) {
                Text(tr("Save", "저장"), color = c.accentText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = c.text, fontSize = 15.sp) }
        },
    )
}

@Composable
private fun DialogInput(label: String, value: String, onChange: (String) -> Unit, secret: Boolean = false, number: Boolean = false) {
    val c = pu
    val shape = RoundedCornerShape(12.dp)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 12.sp, color = c.textSub)
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(shape)
                .border(1.dp, c.inputBorder, shape)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value,
                onChange,
                singleLine = true,
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (number) KeyboardType.Number else KeyboardType.Text,
                    autoCorrectEnabled = false,
                ),
                textStyle = TextStyle(fontFamily = PlexSans, fontSize = 15.sp, color = c.text),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
