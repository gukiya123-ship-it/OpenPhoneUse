package com.phoneuse.ui.explore

import com.phoneuse.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.chat.Conversation
import com.phoneuse.routine.RoutineTemplates
import com.phoneuse.ui.chat.QUICK_ACTIONS
import com.phoneuse.ui.theme.DaisyAvatar
import com.phoneuse.ui.theme.DaisyBrand
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import java.time.ZoneId

/**
 * What Explore shows: the phone's everyday errands (the chat's quick actions, so the two never drift apart), the
 * routine templates the app already knows how to build, and the tasks the user ran last.
 */
object ExploreCatalog {

    /** One card of the screen: what it says, and the sentence it puts in the chat. */
    data class Card(
        val id: String,
        val title: String,
        val detail: String,
        /** The words the tap puts in the composer. */
        val prompt: String,
        /** True for a routine template: the words ask for a routine, as the routines screen's own box does. */
        val routine: Boolean = false,
    )

    /** 바로 해보기: the same six quick actions the home screen offers. */
    fun now(): List<Card> = QUICK_ACTIONS.map { qa ->
        Card(id = "now:" + qa.label, title = qa.label, detail = qa.prompt, prompt = qa.prompt)
    }

    /** 추천 자동화: the routine templates, as the routine builder would make them. */
    fun automations(): List<Card> = RoutineTemplates.all.map { template ->
        Card(
            id = "routine:" + template.draft.title,
            title = template.title,
            detail = template.description,
            prompt = template.draft.prompt,
            routine = true,
        )
    }

    /** 최근 작업: the newest conversations, one per topic, without the empty ones. */
    fun recent(conversations: List<Conversation>, limit: Int = 5): List<Conversation> =
        conversations
            .filter { it.title.isNotBlank() }
            .distinctBy { it.title.trim().lowercase() }
            .take(limit)

    /** The sentence a tapped template puts in the composer: the routines screen's own phrasing. */
    fun routineSentence(prompt: String): String = tr("Make a routine: $prompt", "루틴 만들어줘: $prompt")
}

/** A card's small icon tile: aqua for the everyday errands, quiet ink for the routine templates. */
private fun cardIcon(card: ExploreCatalog.Card): ImageVector =
    if (card.routine) PuIcons.Bolt else PuIcons.Spark

/**
 * Board Explore: the Daisy avatar and a hello, "지금 바로" quick actions, "추천 자동화" routine templates, and the
 * user's recent tasks. Every card ends in the chat (or the routines builder) with one tap — nothing here is a
 * dead end.
 */
@Composable
fun ExploreScreen(
    conversations: List<Conversation>,
    onCard: (ExploreCatalog.Card) -> Unit,
    onRecent: (Long) -> Unit,
    onOpenRoutines: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = pu
    val now = ExploreCatalog.now()
    val automations = ExploreCatalog.automations()
    val recent = ExploreCatalog.recent(conversations)
    val zone = java.time.ZoneId.systemDefault()
    LazyColumn(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header") {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                DaisyAvatar(size = 42.dp)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(
                        DaisyBrand.exploreTitle(),
                        fontSize = 24.sp,
                        lineHeight = 30.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp,
                        color = c.text,
                    )
                    Text(DaisyBrand.exploreSubtitle(), fontSize = 13.sp, color = c.textSub)
                }
                IconBtn(PuIcons.Gear, tr("Settings", "설정"), onOpenSettings)
            }
        }

        item(key = "now-label") { SectionLabel(tr("Try it now", "지금 바로")) }
        for (row in now.chunked(2)) {
            item(key = "now:" + row.first().id) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (card in row) NowCard(card, Modifier.weight(1f).fillMaxHeight()) { onCard(card) }
                    // An odd last card keeps the column width of the others.
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        item(key = "automation-label") {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel(tr("Routines to try", "추천 자동화"), Modifier.weight(1f))
                Text(
                    tr("All routines", "루틴 전체"),
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onOpenRoutines)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.accentText,
                )
            }
        }
        items(automations, key = { it.id }) { card ->
            AutomationCard(card) { onCard(card) }
        }

        if (recent.isNotEmpty()) {
            item(key = "recent-label") { SectionLabel(tr("Recent tasks", "최근 작업"), Modifier.padding(top = 8.dp)) }
            items(recent, key = { "recent:" + it.id }) { conv ->
                RecentRow(conv, zone = zone) { onRecent(conv.id) }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.3.sp,
        color = pu.textSub,
    )
}

/** 바로 해보기 card: an aqua icon tile and the sentence it will ask. */
@Composable
private fun NowCard(card: ExploreCatalog.Card, modifier: Modifier, onClick: () -> Unit) {
    val c = pu
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .heightIn(min = 92.dp)
            .shadow(6.dp, shape, ambientColor = c.text.copy(alpha = 0.05f), spotColor = c.text.copy(alpha = 0.08f))
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape)
            .clickable(role = Role.Button, onClickLabel = tr("Put it in the chat", "채팅에 넣기"), onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(c.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(PuIcons.Spark, null, tint = c.accentText, modifier = Modifier.size(16.dp))
        }
        Text(card.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        Text(
            card.detail,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = c.textSub,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 추천 자동화 card: the template's name and when it would run. */
@Composable
private fun AutomationCard(card: ExploreCatalog.Card, onClick: () -> Unit) {
    val c = pu
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(c.sunken),
            contentAlignment = Alignment.Center,
        ) {
            Icon(cardIcon(card), null, tint = c.text2, modifier = Modifier.size(17.dp))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(card.title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(card.detail, fontSize = 12.sp, lineHeight = 16.sp, color = c.textSub, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(PuIcons.ChevronRight, null, tint = c.textSub, modifier = Modifier.size(16.dp))
    }
}

/** 최근 작업 row: the conversation's title, opened in the chat. */
@Composable
private fun RecentRow(conv: Conversation, zone: ZoneId, onClick: () -> Unit) {
    val c = pu
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PuIcons.Chat, null, tint = c.accentText, modifier = Modifier.size(18.dp))
        Text(
            conv.title.ifBlank { tr("New chat", "새 대화") },
            Modifier.weight(1f).padding(horizontal = 10.dp),
            fontSize = 14.sp,
            color = c.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(dayLabel(conv.updatedAt, zone), fontSize = 12.sp, color = c.textSub, style = com.phoneuse.ui.theme.MonoStyle)
    }
}

/** The day a task was last touched: today, yesterday, or its date — short, the same in both languages. */
private fun dayLabel(at: Long, zone: ZoneId): String {
    val day = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = java.time.LocalDate.now(zone)
    return when (day) {
        today -> tr("Today", "오늘")
        today.minusDays(1) -> tr("Yesterday", "어제")
        else -> "${day.monthValue}/${day.dayOfMonth}"
    }
}
