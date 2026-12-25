package com.phoneuse.ui.chat

import com.phoneuse.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.chat.Conversation
import com.phoneuse.proactive.NudgeAction
import com.phoneuse.proactive.NudgeLog
import com.phoneuse.proactive.SentNudge
import com.phoneuse.today.TodayTile
import com.phoneuse.ui.home.NudgeCards
import androidx.compose.ui.draw.shadow
import com.phoneuse.ui.theme.DaisyAvatar
import com.phoneuse.ui.theme.DaisyBrand
import com.phoneuse.ui.theme.MonoStyle
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.delay
import java.time.ZoneId

/** A home quick action: tapping it puts [prompt] into the input. */
data class QuickAction(
    val label: String,
    val prompt: String,
    val icon: () -> ImageVector,
    val accent: Boolean = false,
    /** Board UnfoldedHome's one-row label. */
    val short: String = label,
)

val QUICK_ACTIONS get() = listOf(
    QuickAction(tr("Find nearby", "근처 찾기"), tr("Find a pharmacy that's open nearby", "근처에 문 연 약국 찾아줘"), { PuIcons.Pin }, accent = true, short = tr("Nearby", "근처")),
    QuickAction(tr("When to go?", "언제 나가?"), tr("I'm meeting at Gangnam Station at 7. When should I leave?", "7시에 강남역 약속인데 언제 나가야 돼?"), { PuIcons.Route }, short = tr("Directions", "길찾기")),
    QuickAction(tr("Find photos", "사진 찾기"), tr("Sort today's photos into folders by date", "오늘 찍은 사진 날짜별 폴더로 정리해줘"), { PuIcons.Photo }, short = tr("Photos", "사진")),
    QuickAction(tr("Sum up alerts", "알림 요약"), tr("Summarize my unread notifications", "안 읽은 알림 요약해줘"), { PuIcons.Lines }, short = tr("Alerts", "알림")),
    QuickAction(tr("Add event", "일정 넣기"), tr("Add a dentist appointment tomorrow at 3 PM", "내일 오후 3시 치과 일정 넣어줘"), { PuIcons.Calendar }, short = tr("Events", "일정")),
    QuickAction(tr("Tidy files", "파일 정리"), tr("Tidy up my Downloads folder", "다운로드 폴더 정리해줘"), { PuIcons.Folder }, short = tr("Files", "파일")),
)

/** From this width the home takes board UnfoldedHome's layout (the unfolded two-pane chat column). */
private val WIDE_HOME = 520.dp

/**
 * The home of a new chat (v0.0.83 "Bloom"): a warm greeting with the daisy, the nudge cards, "오늘 챙길 것" tiles, a
 * two-column grid of things to try (each with its example sentence), and the latest conversation.
 */
@Composable
fun HomeContent(
    latest: Conversation?,
    onQuickAction: (QuickAction) -> Unit,
    onContinue: (Long) -> Unit,
    modifier: Modifier = Modifier,
    /** TodaySummary's tiles; empty draws none. */
    tiles: List<TodayTile> = emptyList(),
    tileActions: TodayTileActions = TodayTileActions(),
    /** The nudge log ("알아서 챙기기"); the pending, unexpired ones show as cards above the tiles. */
    nudgeLog: List<SentNudge> = emptyList(),
    onNudgeAction: (SentNudge, NudgeAction) -> Unit = { _, _ -> },
    onNudgeClose: (SentNudge) -> Unit = {},
) {
    val c = pu
    val zone = remember { ZoneId.systemDefault() }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(60_000L - value % 60_000L)
        }
    }
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= WIDE_HOME
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (wide) 20.dp else 24.dp),
        ) {
            // The hero: the daisy, a large friendly greeting, the promise in one line and today's date as a quiet pill.
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    DaisyAvatar(size = 54.dp)
                    Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            DaisyBrand.greeting(),
                            fontSize = 21.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.45).sp,
                            color = c.text,
                        )
                        Text(
                            DaisyBrand.homeLine(),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = c.textSub,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        homeDateLine(now, zone),
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(c.surface)
                            .border(1.dp, c.line, RoundedCornerShape(999.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MonoStyle,
                        fontSize = 12.sp,
                        color = c.textSub,
                    )
                    Text(
                        tr("Today", "오늘 챙길 것"),
                        fontSize = 24.sp,
                        lineHeight = 30.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp,
                        color = c.text,
                    )
                }
            }

            val nudges = remember(nudgeLog, now) { NudgeLog.active(nudgeLog, now) }
            if (nudges.isNotEmpty()) NudgeCards(nudges, now, onNudgeAction, onNudgeClose)

            if (tiles.isNotEmpty()) {
                if (wide) TodayTilesWide(tiles, tileActions) else TodayTiles(tiles, tileActions)
            }

            // "무엇이든 말해 주세요": the things to try, each tile carrying its example sentence so a tap is never a guess.
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr("What shall we do?", "무엇을 도와드릴까요?"),
                    Modifier.padding(horizontal = 4.dp),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.1).sp,
                    color = c.textSub,
                )
                val columns = if (wide) 3 else 2
                for ((ri, row) in QUICK_ACTIONS.chunked(columns).withIndex()) {
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        for ((ci, qa) in row.withIndex()) {
                            QuickTile(
                                qa,
                                tone = ri * columns + ci,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                label = if (wide) qa.short else qa.label,
                            ) { onQuickAction(qa) }
                        }
                        repeat(columns - row.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }

            if (latest != null) {
                val rowShape = RoundedCornerShape(22.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .shadow(10.dp, rowShape, ambientColor = c.text.copy(alpha = 0.04f), spotColor = c.text.copy(alpha = 0.06f))
                        .clip(rowShape)
                        .background(c.surface)
                        .border(1.dp, c.line, rowShape)
                        .clickable(role = Role.Button) { onContinue(latest.id) }
                        .padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(c.lavenderSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(PuIcons.Chat, null, tint = c.lavender, modifier = Modifier.size(18.dp))
                    }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(tr("Continue", "이어서"), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = c.textSub)
                        Text(
                            latest.title.ifBlank { tr("New chat", "새 대화") },
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(relativeDay(latest.updatedAt, now, zone), style = MonoStyle, fontSize = 12.sp, color = c.textSub)
                    Spacer(Modifier.width(4.dp))
                    Icon(PuIcons.ChevronRight, null, tint = c.textSub, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** One of the things to try: a pastel icon tile, a short label and the example sentence in a quiet second line. */
@Composable
private fun QuickTile(qa: QuickAction, tone: Int, modifier: Modifier, label: String = qa.label, onClick: () -> Unit) {
    val c = pu
    val shape = RoundedCornerShape(22.dp)
    val (bg, ink) = when (tone % 6) {
        0 -> c.accentSoft to c.accentText
        1 -> c.lavenderSoft to c.lavender
        2 -> c.peachSoft to c.peach
        3 -> c.sageSoft to c.sage
        4 -> c.pinkSoft to c.pink
        else -> c.accentSoft to c.accentText
    }
    Column(
        modifier
            .heightIn(min = 98.dp)
            .shadow(10.dp, shape, ambientColor = c.text.copy(alpha = if (c.dark) 0.25f else 0.04f), spotColor = c.text.copy(alpha = if (c.dark) 0.3f else 0.07f))
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape)
            .clickable(role = Role.Button, onClickLabel = tr("Put an example in the input", "입력창에 예시 넣기"), onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(bg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(qa.icon(), null, tint = ink, modifier = Modifier.size(20.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                label,
                fontSize = 14.5.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.15).sp,
                color = c.text,
            )
            Text(
                qa.prompt,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = c.textSub,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
