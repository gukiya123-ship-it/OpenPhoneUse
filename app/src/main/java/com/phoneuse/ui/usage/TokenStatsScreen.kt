package com.phoneuse.ui.usage

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.ButtonKind
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.MonoStyle
import com.phoneuse.ui.theme.PuButton
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import com.phoneuse.usage.TokenRow
import com.phoneuse.usage.TokenStore
import com.phoneuse.usage.TokenSummary
import com.phoneuse.usage.tokenCount
import kotlinx.coroutines.launch

/**
 * Settings › 토큰 통계: what each model call cost, kept on the phone only. Today's use, all of it so far, how much of
 * the input came from the prompt cache, and the split by model and by the task that was asked — all cleared at once
 * from here.
 */
@Composable
fun TokenStatsScreen(
    tokens: TokenStore,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = pu
    val scope = rememberCoroutineScope()
    val version by tokens.version.collectAsState()
    val summary by produceState(TokenSummary(), version) { value = tokens.summary() }
    var confirmClear by remember { mutableStateOf(false) }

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
            Text(tr("Token usage", "토큰 통계"), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, textAlign = TextAlign.Center)
            Spacer(Modifier.width(44.dp))
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TotalsCard(
                    label = tr("Today", "오늘"),
                    calls = summary.todayCalls,
                    input = summary.todayInput,
                    cached = summary.todayCached,
                    output = summary.todayOutput,
                )
                TotalsCard(
                    label = tr("All time", "전체 누적"),
                    calls = summary.calls,
                    input = summary.input,
                    cached = summary.cached,
                    output = summary.output,
                    share = summary.cacheShare,
                )
            }
            if (summary.all.isNotEmpty()) {
                BreakdownCard(
                    title = tr("By model", "모델별"),
                    rows = summary.byModel(),
                    valueOf = { it.input + it.output },
                )
                val tasks = summary.byTask()
                if (tasks.isNotEmpty()) {
                    BreakdownCard(
                        title = tr("By task", "작업별"),
                        rows = tasks,
                        valueOf = { it.input + it.output },
                        showModel = true,
                    )
                }
            } else {
                Text(
                    tr(
                        "Nothing counted yet. The next answer adds its tokens here.",
                        "아직 쌓인 기록이 없어요. 다음 답변부터 토큰이 여기에 쌓여요.",
                    ),
                    Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = c.textSub,
                )
            }
            PuButton(
                tr("Clear token statistics", "토큰 통계 비우기"),
                { confirmClear = true },
                kind = ButtonKind.OUTLINE,
                height = 44.dp,
                radius = 12.dp,
                fontSize = 14,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                tr(
                    "Counts stay on this phone (the provider's own report). Clearing removes the history; the current chats are not touched.",
                    "모든 숫자는 이 폰에만 남아요(모델 제공자가 알려준 값). 비우면 지금까지의 기록만 사라지고 대화는 그대로예요.",
                ),
                Modifier.padding(horizontal = 6.dp),
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = c.textSub,
            )
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = c.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text(tr("Clear token statistics?", "토큰 통계를 비울까요?"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
            text = {
                Text(
                    tr("The token history kept on this phone is deleted. This can't be undone.", "이 폰에 쌓인 토큰 기록이 지워져요. 되돌릴 수 없어요."),
                    fontSize = 14.sp, lineHeight = 20.sp, color = c.textSub,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch { tokens.clear() }
                }) { Text(tr("Clear", "비우기"), color = c.danger, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(tr("Cancel", "취소"), color = c.text, fontSize = 15.sp) }
            },
        )
    }
}

@Composable
private fun TotalsCard(label: String, calls: Int, input: Long, cached: Long, output: Long, share: Double? = null) {
    val c = pu
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textSub)
            Text(tr("$calls calls", "${calls}회"), style = MonoStyle, fontSize = 12.5.sp, color = c.textSub)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat(tr("Input", "입력"), tokenCount(input), Modifier.weight(1f))
            Stat(tr("Cached", "캐시"), tokenCount(cached), Modifier.weight(1f), sub = share?.let { (it * 100).toInt().toString() + "%" })
            Stat(tr("Output", "출력"), tokenCount(output), Modifier.weight(1f))
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier, sub: String? = null) {
    val c = pu
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, fontSize = 11.5.sp, color = c.textSub)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = MonoStyle, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = c.text)
            if (sub != null) {
                Spacer(Modifier.width(4.dp))
                Text(sub, fontSize = 11.sp, color = c.accentText, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
    }
}

@Composable
private fun BreakdownCard(
    title: String,
    rows: List<TokenRow>,
    valueOf: (TokenRow) -> Long,
    showModel: Boolean = false,
) {
    val c = pu
    val shape = RoundedCornerShape(20.dp)
    val top = valueOf(rows.firstOrNull() ?: return)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textSub)
        for (row in rows) {
            val value = valueOf(row)
            val share = if (top <= 0) 0f else (value.toFloat() / top).coerceIn(0f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (showModel) row.task else row.model,
                            fontSize = 13.5.sp,
                            color = c.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (showModel && row.model.isNotBlank()) {
                            Text(row.model, fontSize = 11.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(tokenCount(value), style = MonoStyle, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.text)
                }
                Bar(share)
                Text(
                    tr(
                        "${row.calls} calls · in ${tokenCount(row.input)} · cached ${tokenCount(row.cached)} · out ${tokenCount(row.output)}",
                        "${row.calls}회 · 입력 ${tokenCount(row.input)} · 캐시 ${tokenCount(row.cached)} · 출력 ${tokenCount(row.output)}",
                    ),
                    fontSize = 11.sp,
                    color = c.textSub,
                )
            }
        }
    }
}

@Composable
private fun Bar(share: Float) {
    val c = pu
    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(c.sunken)) {
        Box(Modifier.fillMaxWidth(share.coerceIn(0.02f, 1f)).height(5.dp).background(accentBar(c.accent)))
    }
}

private fun accentBar(color: Color): Color = color
