package com.phoneuse.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.i18n.tr
import com.phoneuse.schedule.Schedule
import com.phoneuse.schedule.SchedulePlan
import com.phoneuse.schedule.ScheduleSystem
import com.phoneuse.ui.theme.DaisySubBar
import com.phoneuse.ui.theme.PlexSans
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.launch

/** Text of one schedule row; pure so it can be tested. */
object ScheduleLabels {
    /** "매일 08:00 · 다음 12월 18일 (금) 08:00" (off: "꺼짐"). */
    fun sub(s: Schedule): String {
        val whenText = SchedulePlan.describe(s)
        val next = s.nextAt.takeIf { it > 0 && s.enabled }?.let { " · " + tr("next ", "다음 ") + SchedulePlan.stamp(it) }
            ?: (" · " + tr("off", "꺼짐"))
        return whenText + next
    }

    /** "최근: 날씨와 일정 3개 알려 줬어요" or nothing. */
    fun last(s: Schedule): String? = s.lastResult?.takeIf { it.isNotBlank() }?.let { tr("Last: ", "최근: ") + it }
}

/**
 * The user's scheduled tasks (v0.0.74): what runs, when, its next run and last result, with a switch and a delete.
 * The tasks themselves are made by asking Daisy ("매일 8시에 날씨랑 일정 알려 줘"); this screen is where they are
 * seen and turned off, so nothing runs unseen.
 */
@Composable
fun SchedulesScreen(onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = pu
    val context = LocalContext.current
    val system = remember(context) { ScheduleSystem.get(context) }
    val scope = rememberCoroutineScope()
    val schedules by system.store.schedules.collectAsState()

    Column(
        modifier
            .fillMaxSize()
            .background(c.bg)
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
    ) {
        DaisySubBar(tr("Scheduled tasks", "예약 작업"), onBack ?: {})
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (schedules.isEmpty()) {
                item(key = "empty") {
                    Text(
                        tr(
                            "Nothing scheduled yet. Ask in a chat: \"매일 아침 8시에 날씨랑 오늘 일정 알려 줘\".",
                            "아직 예약이 없어요. 채팅으로 말해 보세요: \"매일 아침 8시에 날씨랑 오늘 일정 알려 줘\".",
                        ),
                        Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                        fontFamily = PlexSans,
                        fontSize = 13.5.sp,
                        color = c.textSub,
                    )
                }
            }
            items(schedules, key = { it.id }) { s ->
                val rowShape = RoundedCornerShape(24.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .shadow(
                            12.dp,
                            rowShape,
                            ambientColor = c.text.copy(alpha = if (c.dark) 0.28f else 0.04f),
                            spotColor = c.text.copy(alpha = if (c.dark) 0.32f else 0.065f),
                        )
                        .clip(rowShape)
                        .background(c.surface)
                        .border(1.dp, if (c.dark) c.line else c.line.copy(alpha = 0.75f), rowShape)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.title, fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.text)
                        Text(ScheduleLabels.sub(s), fontFamily = PlexSans, fontSize = 12.5.sp, color = c.textSub)
                        ScheduleLabels.last(s)?.let {
                            Text(it, fontFamily = PlexSans, fontSize = 12.sp, color = c.textSub, maxLines = 2)
                        }
                    }
                    TextButton(onClick = { scope.launch { system.cancel(s.id) } }) {
                        Text(tr("Delete", "삭제"), fontFamily = PlexSans, fontSize = 13.sp, color = c.textSub)
                    }
                    Switch(
                        checked = s.enabled,
                        onCheckedChange = { on -> scope.launch { system.setEnabled(s.id, on) } },
                    )
                }
            }
        }
    }
}
