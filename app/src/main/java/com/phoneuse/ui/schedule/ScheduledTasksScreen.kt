package com.phoneuse.ui.schedule

import android.app.AlarmManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.app.AppGraph
import com.phoneuse.i18n.tr
import com.phoneuse.schedule.RepeatType
import com.phoneuse.schedule.ScheduleTime
import com.phoneuse.schedule.ScheduledTask
import com.phoneuse.schedule.ScheduledTaskStore
import com.phoneuse.schedule.ScheduledTaskSystem
import com.phoneuse.schedule.clock
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.MonoStyle
import com.phoneuse.ui.theme.PlexSans
import com.phoneuse.ui.theme.PuButton
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.PuSwitch
import com.phoneuse.ui.theme.ButtonKind
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Board Scheduled tasks: what the app runs by itself at a set time. Each row shows the clock time, the repeat, the
 * last result and a switch; the menu runs it now, edits or deletes it. Adding asks for a title, the prompt, the time,
 * the repeat and whether it may unlock a locked phone with the PIN or pattern saved in the vault.
 */
@Composable
fun ScheduledTasksScreen(onBack: () -> Unit, resumeTick: Int = 0, modifier: Modifier = Modifier) {
    val c = pu
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val system = remember(context) { ScheduledTaskSystem.get(context) }
    val tasks by remember(system) { system.store.observe() }.collectAsState(emptyList())
    var editing by remember { mutableStateOf<ScheduledTask?>(null) }
    var adding by remember { mutableStateOf(false) }
    var exact by remember { mutableStateOf(system.exactAllowed()) }
    var unlock by remember { mutableStateOf(AppGraph.vault.hasUnlock()) }

    fun act(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
                system.changed()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, tr("Couldn't change the scheduled task", "예약 작업을 바꾸지 못했어요"), Toast.LENGTH_SHORT).show()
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
            Text(tr("Scheduled tasks", "예약 작업"), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, textAlign = TextAlign.Center)
            IconBtn(PuIcons.Plus, tr("Add task", "예약 추가"), { adding = true })
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        ) {
            item(key = "head") {
                Column(Modifier.padding(bottom = 12.dp, start = 4.dp, end = 4.dp)) {
                    Text("${tasks.count { it.enabled }}", style = MonoStyle, fontSize = 30.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                    Text(tr("Tasks that run at a set time", "정해진 시각에 실행하는 작업"), fontSize = 13.sp, color = c.textSub)
                }
            }
            if (!exact) {
                item(key = "exact") {
                    Notice(
                        title = tr("Exact alarms are off", "정시 알람이 꺼져 있어요"),
                        body = tr(
                            "Tasks may run a little late. Allow alarms and reminders to have them run on time.",
                            "작업이 조금 늦게 실행될 수 있어요. 정시 실행을 허용하면 정확한 시각에 실행해요.",
                        ),
                        action = tr("Allow", "허용"),
                    ) {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
                        }
                    }
                }
            }
            if (tasks.any { it.unlockBeforeRun } && !unlock) {
                item(key = "unlock") {
                    Notice(
                        title = tr("No device unlock in the vault", "볼트에 잠금 해제 정보가 없어요"),
                        body = tr(
                            "A task that unlocks the screen needs the phone's lock PIN or pattern. Add it under Settings → Encrypted vault.",
                            "화면 잠금을 푸는 작업에는 폰의 잠금 PIN이나 패턴이 필요해요. 설정 → 암호화 금고에서 등록하세요.",
                        ),
                        action = null,
                        onClick = null,
                    )
                }
            }
            if (tasks.isEmpty()) {
                item(key = "empty") {
                    Text(
                        tr("Nothing scheduled yet. Add a task to run a request at a set time.", "아직 예약한 작업이 없어요. 정해진 시각에 실행할 요청을 추가해 보세요."),
                        Modifier.fillMaxWidth().padding(vertical = 28.dp),
                        fontSize = 14.sp,
                        color = c.textSub,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                itemsIndexed(tasks, key = { _, t -> t.id }) { i, task ->
                    TaskRow(
                        task,
                        first = i == 0,
                        last = i == tasks.lastIndex,
                        onToggle = { on -> act { system.store.setEnabled(task.id, on) } },
                        onRun = { system.runNow(task.id) },
                        onEdit = { editing = task },
                        onDelete = {
                            system.cancel(task.id)
                            act { system.store.delete(task.id) }
                        },
                    )
                }
            }
        }
    }

    if (adding || editing != null) {
        val target = editing
        TaskDialog(
            initial = target,
            hasUnlock = unlock,
            onSave = { task ->
                act {
                    if (target == null) system.store.add(task) else system.store.update(task.copy(id = target.id))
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
    BackHandler(enabled = adding || editing != null) {
        adding = false
        editing = null
    }
    // Coming back from the exact-alarm or vault settings (a resume), or after saving: read both again.
    androidx.compose.runtime.LaunchedEffect(tasks, resumeTick) {
        exact = system.exactAllowed()
        unlock = AppGraph.vault.hasUnlock()
    }
}

@Composable
private fun Notice(title: String, body: String, action: String?, onClick: (() -> Unit)?) {
    val c = pu
    Column(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(14.dp)).background(c.accentSoft).padding(14.dp),
    ) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        Text(body, Modifier.padding(top = 3.dp), fontSize = 13.sp, lineHeight = 19.sp, color = c.text2)
        if (action != null && onClick != null) {
            Spacer(Modifier.height(8.dp))
            PuButton(action, onClick, Modifier.height(38.dp).width(120.dp), kind = ButtonKind.OUTLINE, height = 38.dp, radius = 10.dp, fontSize = 13)
        }
    }
}

@Composable
private fun TaskRow(
    task: ScheduledTask,
    first: Boolean,
    last: Boolean,
    onToggle: (Boolean) -> Unit,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = pu
    val r = 18.dp
    val shape = RoundedCornerShape(
        topStart = if (first) r else 0.dp, topEnd = if (first) r else 0.dp,
        bottomStart = if (last) r else 0.dp, bottomEnd = if (last) r else 0.dp,
    )
    Column(Modifier.fillMaxWidth().clip(shape).background(c.surface)) {
        if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(c.lineSoft))
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.width(58.dp)) {
                Text(clock(task.hour, task.minute), style = MonoStyle, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (task.enabled) c.text else c.textSub)
            }
            Column(Modifier.weight(1f).padding(end = 4.dp)) {
                Text(task.title, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = if (task.enabled) c.text else c.textSub, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(ScheduleTime.describe(task), Modifier.padding(top = 2.dp), fontSize = 12.sp, color = c.textSub)
                val status = task.lastRunStatus
                if (!status.isNullOrBlank()) {
                    Text(
                        (if (task.lastRunAt != null) lastRun(task.lastRunAt) + " · " else "") + status,
                        Modifier.padding(top = 4.dp),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = if (status.startsWith(tr("Locked", "잠김")) || task.lastRunStatus == null) c.textSub else c.text2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            var menu by remember { mutableStateOf(false) }
            Box {
                IconBtn(PuIcons.More, tr("Run, edit or delete this task", "이 작업 실행·고치기·지우기"), { menu = true }, Modifier.size(36.dp), tint = c.textSub, iconSize = 18.dp)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.surface) {
                    DropdownMenuItem(text = { Text(tr("Run now", "지금 실행"), color = c.text) }, onClick = { menu = false; onRun() })
                    DropdownMenuItem(text = { Text(tr("Edit", "고치기"), color = c.text) }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text(tr("Delete", "지우기"), color = c.danger) }, onClick = { menu = false; onDelete() })
                }
            }
            PuSwitch(task.enabled, onToggle, tr("Turn ${task.title} on or off", "${task.title} 켜기/끄기"), Modifier.padding(top = 6.dp, end = 6.dp))
        }
    }
}

private fun lastRun(at: Long): String {
    val z = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
    return tr("${z.monthValue}/${z.dayOfMonth} ${clock(z.hour, z.minute)}", "${z.monthValue}월 ${z.dayOfMonth}일 ${clock(z.hour, z.minute)}")
}

@Composable
private fun TaskDialog(initial: ScheduledTask?, hasUnlock: Boolean, onSave: (ScheduledTask) -> Unit, onDismiss: () -> Unit) {
    val c = pu
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    var prompt by remember { mutableStateOf(initial?.prompt.orEmpty()) }
    var time by remember { mutableStateOf(initial?.let { clock(it.hour, it.minute) } ?: "09:00") }
    var repeat by remember { mutableStateOf(initial?.repeat ?: RepeatType.DAILY) }
    var days by remember { mutableStateOf(initial?.daysOfWeek ?: 0) }
    var date by remember { mutableStateOf(initial?.date?.toString() ?: LocalDate.now().toString()) }
    var unlock by remember { mutableStateOf(initial?.unlockBeforeRun ?: false) }
    var error by remember { mutableStateOf<String?>(null) }
    val timeOk = Regex("([01]?\\d|2[0-3]):([0-5]\\d)").matchEntire(time.trim())

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = { Text(if (initial == null) tr("New scheduled task", "예약 작업 추가") else tr("Edit scheduled task", "예약 작업 고치기"), color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(tr("Name", "이름"), title, { title = it.take(60) }, tr("e.g. Morning briefing", "예: 아침 브리핑"))
                Field(tr("What to do", "할 일"), prompt, { prompt = it.take(2000) }, tr("What should it do when it runs?", "실행할 때 무엇을 할까요?"), lines = 3)
                Field(tr("Time (24h)", "시각 (24시간)"), time, { time = it.take(5) }, "09:00", keyboard = KeyboardType.Time)
                ChipRow(
                    tr("Repeat", "반복"),
                    RepeatType.entries.map { it to it.label },
                    repeat,
                ) { repeat = it }
                if (repeat == RepeatType.CUSTOM) {
                    Text(tr("Days", "요일"), fontSize = 12.sp, color = c.textSub)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ScheduleTime.dayNames().forEachIndexed { i, name ->
                            val on = days and (1 shl i) != 0
                            Box(
                                Modifier.size(38.dp).clip(RoundedCornerShape(10.dp))
                                    .background(if (on) c.primary else c.surface)
                                    .border(1.dp, if (on) c.primary else c.inputBorder, RoundedCornerShape(10.dp))
                                    .clickable(role = Role.Checkbox) { days = days xor (1 shl i) },
                                contentAlignment = Alignment.Center,
                            ) { Text(name, fontSize = 12.sp, color = if (on) c.onPrimary else c.text) }
                        }
                    }
                }
                if (repeat == RepeatType.ONCE) {
                    Field(tr("Date", "날짜"), date, { date = it.take(10) }, LocalDate.now().toString())
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Unlock the screen", "화면 잠금 풀기"), fontSize = 14.sp, color = c.text)
                        Text(
                            if (hasUnlock) tr("Uses the device PIN or pattern saved in the vault. One try only.", "볼트에 저장한 기기 PIN이나 패턴으로 한 번만 시도해요.")
                            else tr("Needs a device PIN or pattern in the vault (Settings → Encrypted vault)", "볼트에 기기 PIN이나 패턴이 필요해요 (설정 → 암호화 금고)"),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = c.textSub,
                        )
                    }
                    PuSwitch(unlock, { unlock = it }, tr("Unlock the screen before running", "실행 전 화면 잠금 풀기"))
                }
                error?.let { Text(it, fontSize = 12.sp, color = c.danger) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val h = timeOk?.groupValues?.getOrNull(1)?.toIntOrNull()
                val m = timeOk?.groupValues?.getOrNull(2)?.toIntOrNull()
                val day = runCatching { LocalDate.parse(date.trim()) }.getOrNull()
                when {
                    title.isBlank() -> error = tr("Give it a name", "이름을 적어 주세요")
                    prompt.isBlank() -> error = tr("Say what it should do", "할 일을 적어 주세요")
                    h == null || m == null -> error = tr("Time as HH:mm, e.g. 09:00", "시각을 HH:mm로 적어 주세요. 예: 09:00")
                    repeat == RepeatType.CUSTOM && days and 0x7f == 0 -> error = tr("Choose at least one day", "요일을 하나 이상 골라 주세요")
                    repeat == RepeatType.ONCE && day == null -> error = tr("Date as YYYY-MM-DD", "날짜를 YYYY-MM-DD로 적어 주세요")
                    else -> {
                        val candidate = (initial ?: ScheduledTask(title = "", prompt = "", hour = 0, minute = 0)).copy(
                            title = title.trim(),
                            prompt = prompt.trim(),
                            hour = h,
                            minute = m,
                            repeat = repeat,
                            daysOfWeek = if (repeat == RepeatType.CUSTOM) days and 0x7f else 0,
                            date = if (repeat == RepeatType.ONCE) day else null,
                            enabled = true,
                            unlockBeforeRun = unlock,
                        )
                        if (repeat == RepeatType.ONCE && ScheduleTime.nextRun(candidate, java.time.ZonedDateTime.now()) == null) {
                            error = tr("That time has already passed. Pick a later date or time.", "그 시각은 이미 지났어요. 더 뒤의 날짜나 시각으로 정해 주세요")
                        } else {
                            onSave(candidate)
                        }
                    }
                }
            }) { Text(tr("Save", "저장"), color = c.accentText, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = c.textSub) } },
    )
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, hint: String, lines: Int = 1, keyboard: KeyboardType = KeyboardType.Text) {
    val c = pu
    Column(Modifier.fillMaxWidth()) {
        Text(label, fontSize = 12.sp, color = c.textSub, modifier = Modifier.padding(bottom = 4.dp))
        Box(
            Modifier.fillMaxWidth()
                .height(if (lines > 1) (24 * lines + 20).dp else 44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(c.sunken)
                .border(1.dp, c.inputBorder, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (value.isEmpty()) Text(hint, fontSize = 15.sp, color = c.textSub)
            BasicTextField(
                value,
                onChange,
                textStyle = TextStyle(fontFamily = PlexSans, fontSize = 15.sp, color = c.text),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard),
                maxLines = lines,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun <T> ChipRow(label: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    val c = pu
    Column(Modifier.fillMaxWidth()) {
        Text(label, fontSize = 12.sp, color = c.textSub, modifier = Modifier.padding(bottom = 4.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((value, text) in options) {
                val on = value == selected
                Box(
                    Modifier.height(34.dp).clip(RoundedCornerShape(17.dp))
                        .background(if (on) c.primary else c.surface)
                        .border(1.dp, if (on) c.primary else c.inputBorder, RoundedCornerShape(17.dp))
                        .clickable(role = Role.RadioButton) { onPick(value) }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(text, fontSize = 13.sp, color = if (on) c.onPrimary else c.text) }
            }
        }
    }
}
