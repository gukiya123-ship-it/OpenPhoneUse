package com.phoneuse.ui.explore

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.chat.Conversation
import com.phoneuse.i18n.tr
import com.phoneuse.routine.RoutineTemplates
import com.phoneuse.ui.chat.QUICK_ACTIONS
import com.phoneuse.ui.theme.DaisyAvatar
import com.phoneuse.ui.theme.DaisyCard
import com.phoneuse.ui.theme.DaisyChip
import com.phoneuse.ui.theme.DaisyEmpty
import com.phoneuse.ui.theme.DaisySectionLabel
import com.phoneuse.ui.theme.DaisyStyle
import com.phoneuse.ui.theme.DaisyTopBar
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.RoundGlassButton
import com.phoneuse.ui.theme.pu
import java.time.ZoneId

/**
 * What 둘러보기 shows: one card is one whole order the phone can carry out, sorted the way a day is lived rather than
 * by app. [recommended] is the short list Daisy puts first (the morning brief, the unread messages, the parcel on its
 * way), [forCategory] the rest under its own chip, and every card runs on its tap — no blank to fill, no composer in
 * between.
 */
object ExploreCatalog {

    /** One card: what it says, and the sentence it runs. [category] is the chip it sits under. */
    data class Card(
        val id: String,
        val title: String,
        val detail: String,
        /** The words the tap runs. */
        val prompt: String,
        /** True for a routine template: the words ask for a routine, as the routines screen's own box does. */
        val routine: Boolean = false,
        val category: String = ALL,
    )

    /** The id of the chip that shows everything. */
    const val ALL = "all"

    /** One chip: its id and its name. */
    data class Category(val id: String, val label: String, val hint: String)

    /**
     * The chips, in the bar's reading order: everything first, then the six things people actually ask for. The
     * names are short on purpose — a chip is read at a glance, the hint explains it once under the title.
     */
    fun categories(): List<Category> = listOf(
        Category(ALL, tr("All", "전체"), tr("Everything Daisy can do", "데이지가 할 수 있는 일 전부")),
        Category("benefit", tr("Rewards", "혜택"), tr("Points, cards, the daily check-in", "포인트·카드·출석")),
        Category("shopping", tr("Shopping", "쇼핑"), tr("Parcels, carts, second-hand", "택배·장바구니·중고")),
        Category("travel", tr("Travel", "여행"), tr("Taxis, routes, the last train", "택시·길찾기·막차")),
        Category("plans", tr("Plans and study", "일정·학습"), tr("Calendar, assignments, messages", "캘린더·과제·메시지")),
        Category("life", tr("Daily life", "생활"), tr("Food, music, the evening", "배달·음악·저녁")),
        Category("health", tr("Health", "건강"), tr("Steps, sleep, the pharmacy", "걸음·수면·약국")),
    )

    /** The short list at the top of the screen: a morning, a parcel and an unread chat cover most days. */
    fun recommended(): List<Card> = listOf(
        card("rec:morning", "daily:morning", tr("Brief me on today", "오늘 하루 브리핑해 줘"), tr("Schedule, weather and air in one line", "일정·날씨·공기질을 한 번에"), tr("Show me today's schedule, weather and air", "오늘 일정·날씨·미세먼지 한 번에 알려줘"), "plans"),
        card("rec:parcel", "coupang:parcel", tr("Where is my parcel?", "택배 어디쯤인지 확인해 줘"), tr("Every parcel still on its way", "배송 중인 택배의 위치를 모아요"), tr("Where is my Coupang order?", "쿠팡에서 배송 중인 주문 어디 왔는지 확인해 줘"), "shopping"),
        card("rec:unread", "kakao:unread", tr("Sum up my unread messages", "안 읽은 메시지 요약해 줘"), tr("Only what is waiting on you", "나를 기다리는 것만 정리해요"), tr("Catch me up on KakaoTalk", "카카오톡에서 안 읽은 메시지 확인하고 요약해 줘"), "plans"),
    )

    /** 바로 해보기: the quick actions of the home screen, so the two never drift apart. */
    fun now(): List<Card> = QUICK_ACTIONS.map { qa ->
        Card(id = "now:" + qa.label, title = qa.label, detail = qa.prompt, prompt = qa.prompt, category = "life")
    }

    /** 추천 자동화: the routine templates, as the routine builder would make them. */
    fun automations(): List<Card> = RoutineTemplates.all.map { template ->
        Card(
            id = "routine:" + template.draft.title,
            title = template.title,
            detail = template.description,
            prompt = template.draft.prompt,
            routine = true,
            category = "plans",
        )
    }

    private fun card(scope: String, id: String, title: String, detail: String, prompt: String, category: String) =
        Card(id = "$scope/$id", title = title, detail = detail, prompt = prompt, category = category)

    private fun app(label: String, id: String, title: String, detail: String, prompt: String, category: String) =
        card("app:$label", id, title, detail, tr("$label: $prompt", "${label}에서 $prompt"), category)

    /** Every card, once, with the chip it belongs to. Hidden ids are removed by the screen, not here. */
    fun all(): List<Card> = buildList {
        addAll(recommended())
        // 혜택: points, cards, the daily check-in.
        add(app("네이버페이", "naverpay:point", tr("How many points do I have?", "포인트 얼마 있는지 확인해 줘"), tr("Points and cash, one line", "포인트와 캐시를 한 줄로"), "네이버페이 포인트 얼마 있는지 봐줘", "benefit"))
        add(app("네이버페이", "naverpay:attendance", tr("Do today's check-in", "오늘 출석 체크해 줘"), tr("The daily check, done", "오늘 출석 체크를 대신 눌러요"), "네이버페이 출석 체크 해 줘", "benefit"))
        add(app("토스", "toss:card", tr("Where did this month's card go?", "이번 달 카드 쓴 곳 정리해 줘"), tr("Spending by place, this month", "이번 달 결제처를 정리해요"), "토스에서 이번 달 카드 쓴 곳 정리해 줘", "benefit"))
        add(app("토스", "toss:balance", tr("How much is in my account?", "통장 잔액 확인해 줘"), tr("Balance and recent spending", "잔액과 최근 쓴 돈"), "토스 잔액 얼마인지 확인해 줘", "benefit"))
        add(card("benefit", "card:benefit", tr("Which card gives the most back here?", "여기서 어떤 카드가 혜택이 커?"), tr("The card for this shop, compared", "이 가게에서 유리한 카드를 비교해요"), tr("Compare card rewards for this shop", "지금 사려는 곳에서 카드 혜택 비교해 줘"), "benefit"))
        // 쇼핑: parcels, carts, second-hand.
        add(app("쿠팡", "coupang:parcel", tr("Where is my delivery?", "배송 어디쯤인지 확인해 줘"), tr("Every parcel still on its way", "배송 중인 주문의 위치를 모아요"), "쿠팡에서 배송 중인 주문 어디 왔는지 확인해 줘", "shopping"))
        add(app("쿠팡", "coupang:cart", tr("Check if my cart got cheaper", "장바구니 가격 내렸는지 봐줘"), tr("The items and whether the price moved", "담아 둔 것의 가격 변화"), "쿠팡 장바구니에 담아 둔 것 가격 내려갔는지 봐줘", "shopping"))
        add(app("당근", "danggeun:keyword", tr("Anything new in my keywords?", "관심 키워드 새 글 올라왔어?"), tr("New listings for what you saved", "저장한 키워드의 새 글"), "당근에서 관심 키워드 새 글 올라왔는지 봐줘", "shopping"))
        add(app("당근", "danggeun:price", tr("What do used iPhones go for?", "중고 아이폰 시세 어때?"), tr("Asking prices around you", "주변 시세를 비교해요"), "당근에서 근처 아이폰 15 매물 시세 봐줘", "shopping"))
        // 여행: taxis, routes, the last train.
        add(app("카카오 T", "kakaot:home", tr("Call me a taxi home", "집으로 택시 불러 줘"), tr("Home as the destination, the fare first", "집을 도착지로 잡고 요금 먼저"), "카카오 T에서 집으로 가는 택시 불러줘", "travel"))
        add(app("네이버지도", "navermap:fastest", tr("Fastest way there right now", "지금 가장 빠른 길 알려 줘"), tr("The route and how long it takes", "경로와 걸리는 시간"), "네이버지도에서 지금 가장 빠른 길 알려줘", "travel"))
        add(card("travel", "transit:last", tr("When is the last train?", "막차 몇 시야?"), tr("The last subway and bus tonight", "오늘 밤 마지막 지하철·버스"), tr("When is the last train home?", "집에 가는 막차 시간 확인해 줘"), "travel"))
        add(app("네이버지도", "navermap:parking", tr("Find parking near me", "근처 주차장 찾아 줘"), tr("Open lots with space, close by", "가까운 주차장과 요금"), "네이버지도에서 지금 근처 주차장 찾아줘", "travel"))
        // 일정·학습: calendar, assignments, messages.
        add(card("plans", "daily:assignments", tr("Line up this week's work", "이번 주 과제랑 시험 정리해 줘"), tr("Assignments and exams, by date", "과제와 시험을 날짜순으로"), tr("Line up this week's assignments and exams", "이번 주 남은 과제랑 시험 정리해 줘"), "plans"))
        add(app("캘린더", "calendar:tomorrow", tr("What does tomorrow look like?", "내일 일정 정리해 줘"), tr("Tomorrow in time order, with the gaps", "내일 일정을 시간순으로"), "캘린더에서 내일 일정 정리해 줘", "plans"))
        add(app("캘린더", "calendar:add", tr("Put this on my calendar", "이 일정 캘린더에 넣어 줘"), tr("The event and a reminder, drafted", "일정과 알림을 초안으로"), "이 일정 캘린더에 넣어 줘", "plans"))
        add(card("plans", "plans:unread", tr("Which messages need an answer?", "답장할 메시지 뭐 있어?"), tr("Only the ones waiting on me", "나를 기다리는 것만"), tr("Which unread messages need an answer?", "안 읽은 메시지 중 답장 필요한 것만 정리해 줘"), "plans"))
        // 생활: food, music, the evening.
        add(app("배달의민족", "baemin:dinner", tr("Pick me a dinner that delivers", "배달 저녁 골라 줘"), tr("Open now, delivers here, not what I had lately", "지금 배달되는 곳에서 최근에 안 먹은 걸로"), "배달의민족에서 배달되는 저녁 메뉴 골라 줘", "life"))
        add(app("배달의민족", "baemin:track", tr("Where is my food?", "주문한 배달 어디쯤이야?"), tr("The rider's progress", "배달 진행 상황"), "배달의민족에서 주문한 배달 어디쯤인지 확인해 줘", "life"))
        add(app("유튜브", "youtube:trending", tr("Play what is trending", "급상승 영상 틀어 줘"), tr("Today's list, playing", "오늘의 급상승 영상을 재생"), "유튜브에서 인기 급상승 영상 틀어 줘", "life"))
        add(app("멜론", "melon:chart", tr("Play today's chart", "오늘 차트 틀어 줘"), tr("The top songs, playing now", "오늘 차트를 바로 재생"), "멜론에서 최신 차트 틀어 줘", "life"))
        add(card("life", "daily:focus", tr("Quiet for 30 minutes", "30분만 조용하게 해 줘"), tr("Do Not Disturb for a stretch of focus", "집중하는 동안 방해 금지"), tr("Keep notifications quiet for 30 minutes", "30분 동안 알림 조용히 해 줘"), "life"))
        // 건강: steps, sleep, the pharmacy, a next appointment.
        add(card("health", "health:steps", tr("How many steps today?", "오늘 걸음 수 알려 줘"), tr("Today's count, from the phone", "폰이 센 오늘 걸음을 알려 줘요"), tr("How many steps have I taken today?", "삼성 헬스에서 오늘 걸음 수 알려 줘"), "health"))
        add(card("health", "health:sleep", tr("How did I sleep?", "어젯밤 수면 어땠어?"), tr("Last night's sleep, in one line", "어젯밤 수면을 한 줄로"), tr("How did I sleep last night?", "삼성 헬스에서 어젯밤 수면 기록 알려 줘"), "health"))
        add(card("health", "health:pharmacy", tr("Which pharmacy is open now?", "지금 문 연 약국 찾아 줘"), tr("Open now, walking distance", "지금 문을 연 가까운 약국"), tr("Find a pharmacy open now", "네이버지도에서 지금 문 연 가까운 약국 찾아 줘"), "health"))
        add(card("health", "health:clinic", tr("Any clinic open today?", "오늘 진료하는 병원 찾아 줘"), tr("Nearby clinics with today's hours", "오늘 진료하는 근처 병원"), tr("Find a clinic open today", "네이버지도에서 오늘 진료하는 가까운 내과 찾아 줘"), "health"))
        add(card("health", "health:water", tr("Remind me to drink water", "물 마시라고 알려 줘"), tr("A quiet reminder, not a lecture", "잔소리 없는 알림 하나"), tr("Remind me to drink water", "물 마실 시간 알려 줘"), "health"))
        addAll(now())
        addAll(automations())
    }

    /** What a chip shows: everything, or its own cards. */
    fun cards(category: String, hidden: Set<String> = emptySet()): List<Card> =
        all().filter { it.id !in hidden }.filter { category == ALL || it.category == category }

    /** 최근 작업: the newest conversations, one per topic, without the empty ones. */
    fun recent(conversations: List<Conversation>, limit: Int = 5): List<Conversation> =
        conversations
            .filter { it.title.isNotBlank() }
            .distinctBy { it.title.trim().lowercase() }
            .take(limit)

    /** The sentence a tapped template asks with: the routines screen's own phrasing. */
    fun routineSentence(prompt: String): String = tr("Make a routine: $prompt", "루틴 만들어줘: $prompt")

    /** What a tap on a card does. */
    enum class Tap {
        /** The card is a whole order: it starts running at once, no composer in between. */
        RUN,

        /** The card has a blank only the user can fill: the sentence waits in the composer with the caret at its end. */
        COMPOSE,
    }

    /** The words a card runs with (a routine template asks for a routine, as the routines screen's box does). */
    fun sentenceFor(card: Card): String = if (card.routine) routineSentence(card.prompt) else card.prompt

    /**
     * A blank no model can fill for the user: a template's `{시간}`, `[장소]` or `____`. Only such a card stops in
     * the composer; every other card runs on the tap that chose it.
     */
    fun needsComposer(text: String): Boolean =
        text.contains('{') || text.contains('[') || text.contains("___")

    /** What a tap on [card] does. */
    fun tapAction(card: Card): Tap = if (needsComposer(sentenceFor(card))) Tap.COMPOSE else Tap.RUN
}

/** A card's small icon: aqua for the everyday errands, quiet ink for the routine templates. */
private fun cardIcon(card: ExploreCatalog.Card): ImageVector =
    if (card.routine) PuIcons.Bolt else PuIcons.Spark

/**
 * 둘러보기: what this phone can be asked to do, as cards, under six chips and one list of Daisy's own picks. A card
 * opens its detail sheet (what it does, its exact words, 시작하기, and 지우기 which puts it away for good); the
 * 시작하기 button on the card itself runs it in one tap.
 */
@Composable
fun ExploreScreen(
    conversations: List<Conversation>,
    onCard: (ExploreCatalog.Card) -> Unit,
    onRecent: (Long) -> Unit,
    onOpenRoutines: () -> Unit,
    onOpenSettings: () -> Unit,
    onMenu: () -> Unit = {},
    modifier: Modifier = Modifier,
    macros: List<com.phoneuse.macro.Macro> = emptyList(),
    onMacro: (com.phoneuse.macro.Macro) -> Unit = {},
    /** Cards the user put away (SettingsStore.hiddenIdeas), and the tap that puts one away. */
    hidden: Set<String> = emptySet(),
    onHide: (String) -> Unit = {},
) {
    val c = pu
    val zone = remember { ZoneId.systemDefault() }
    val categories = remember { ExploreCatalog.categories() }
    var selected by rememberSaveable { mutableStateOf(ExploreCatalog.ALL) }
    var detail by remember { mutableStateOf<ExploreCatalog.Card?>(null) }
    val category = categories.firstOrNull { it.id == selected } ?: categories.first()
    val cards = remember(selected, hidden) { ExploreCatalog.cards(selected, hidden) }
    val picks = remember(hidden) { ExploreCatalog.cards(ExploreCatalog.ALL, hidden).filter { it.id.startsWith("rec:") } }
    val recent = ExploreCatalog.recent(conversations)

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header") {
            DaisyTopBar(
                onLeft = onMenu,
                leftLabel = tr("Menu", "메뉴"),
                right = { RoundGlassButton(PuIcons.Gear, tr("Settings", "설정"), onOpenSettings) },
            )
        }
        item(key = "title") {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        tr("Explore", "둘러보기"),
                        fontSize = 24.sp,
                        lineHeight = 30.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                        color = c.text,
                    )
                    Text(
                        category.hint,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = c.textSub,
                    )
                }
                DaisyAvatar(size = 44.dp)
            }
        }
        item(key = "chips") {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (cat in categories) {
                    DaisyChip(cat.label, selected = cat.id == category.id) { selected = cat.id }
                }
            }
        }
        if (selected == ExploreCatalog.ALL && picks.isNotEmpty()) {
            item(key = "picks-label") {
                DaisySectionLabel(tr("Daisy's picks", "데이지의 추천"))
            }
            items(picks, key = { "pick:" + it.id }) { card ->
                PickCard(card, onOpen = { detail = card }, onRun = { onCard(card) })
            }
            item(key = "all-label") {
                DaisySectionLabel(tr("Everything else", "그 밖에 할 수 있는 일"))
            }
        }
        if (cards.isEmpty()) {
            item(key = "empty") {
                DaisyEmpty(
                    icon = PuIcons.Spark,
                    title = tr("Nothing here yet", "여기에는 아직 없어요"),
                    body = tr("Pick another chip, or tell Daisy what you need in the chat.", "다른 칩을 골라 보거나, 채팅에서 데이지에게 말해 보세요."),
                )
            }
        } else {
            items(cards, key = { it.id }) { card ->
                IdeaCard(card, onOpen = { detail = card }, onRun = { onCard(card) })
            }
        }
        if (macros.isNotEmpty()) {
            item(key = "macros-label") { DaisySectionLabel(tr("One tap again", "한 번 더, 원탭")) }
            items(macros.take(6), key = { "macro:" + it.id }) { macro ->
                MacroRow(macro) { onMacro(macro) }
            }
        }
        if (recent.isNotEmpty()) {
            item(key = "recent-label") { DaisySectionLabel(tr("Recent tasks", "최근 작업")) }
            items(recent.take(3), key = { "recent:" + it.id }) { conv ->
                RecentRow(conv, zone = zone) { onRecent(conv.id) }
            }
        }
        item(key = "routines") {
            DaisyCard(padded = false, radius = 18.dp, onClick = onOpenRoutines) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(c.accentSoft),
                        contentAlignment = Alignment.Center,
                    ) { Icon(PuIcons.Bolt, null, tint = c.accentText, modifier = Modifier.size(18.dp)) }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(tr("Routines", "루틴"), fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                        Text(tr("Have it run on its own, every day or every time", "매일, 또는 그때마다 알아서 하게"), fontSize = 12.sp, color = c.textSub)
                    }
                    Icon(PuIcons.ChevronRight, null, tint = c.textSub, modifier = Modifier.size(16.dp))
                }
            }
        }
    }

    detail?.let { card ->
        DetailSheet(
            card = card,
            onDismiss = { detail = null },
            onRun = {
                detail = null
                onCard(card)
            },
            onHide = {
                detail = null
                onHide(card.id)
            },
        )
    }
}

/** One of Daisy's picks: a wide card that runs on its started button. */
@Composable
private fun PickCard(card: ExploreCatalog.Card, onOpen: () -> Unit, onRun: () -> Unit) {
    val c = pu
    DaisyCard(padded = false) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(c.accentSoft),
                    contentAlignment = Alignment.Center,
                ) { Icon(PuIcons.Spark, null, tint = c.accentText, modifier = Modifier.size(19.dp)) }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(card.title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                    Text(card.detail, fontSize = 12.5.sp, lineHeight = 17.sp, color = c.textSub, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Icon(
                    PuIcons.Question,
                    contentDescription = tr("What this does", "이 카드 설명"),
                    tint = c.textSub,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onOpen)
                        .padding(6.dp),
                )
            }
            StartButton(onRun)
        }
    }
}

/** An ordinary idea: the title, the one line, and 시작하기 on the right. The card opens its detail sheet. */
@Composable
private fun IdeaCard(card: ExploreCatalog.Card, onOpen: () -> Unit, onRun: () -> Unit) {
    val c = pu
    DaisyCard(padded = false) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(if (card.routine) c.sunken else c.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(cardIcon(card), null, tint = if (card.routine) c.text2 else c.accentText, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(card.title, fontSize = 14.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(card.detail, fontSize = 12.sp, lineHeight = 16.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            StartButton(onRun, compact = true)
        }
    }
}

/** The one action of a card: 시작하기. Filled ink on a pick, a quiet aqua pill on a row. */
@Composable
private fun StartButton(onRun: () -> Unit, compact: Boolean = false) {
    val c = pu
    val shape = RoundedCornerShape(DaisyStyle.Pill)
    Text(
        tr("Start", "시작하기"),
        Modifier
            .clip(shape)
            .background(if (compact) c.accentSoft else c.primary)
            .clickable(role = Role.Button, onClickLabel = tr("Start this task", "이 작업 시작하기"), onClick = onRun)
            .padding(horizontal = if (compact) 14.dp else 20.dp, vertical = if (compact) 8.dp else 11.dp),
        fontSize = if (compact) 12.5.sp else 13.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (compact) c.accentText else c.onPrimary,
        maxLines = 1,
    )
}

/** The detail sheet: what the card does, its exact words, 시작하기, and 지우기 that puts it away. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailSheet(
    card: ExploreCatalog.Card,
    onDismiss: () -> Unit,
    onRun: () -> Unit,
    onHide: () -> Unit,
) {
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
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(c.accentSoft), contentAlignment = Alignment.Center) {
                    Icon(cardIcon(card), null, tint = c.accentText, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(card.title, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, color = c.text)
                    Text(card.detail, fontSize = 13.sp, lineHeight = 18.sp, color = c.textSub)
                }
            }
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.sunken).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(tr("Daisy will be asked", "데이지에게 이렇게 말해요"), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = c.textSub)
                Text(ExploreCatalog.sentenceFor(card), fontSize = 14.sp, lineHeight = 20.sp, color = c.text)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr("Remove", "지우기"),
                    Modifier
                        .weight(1f)
                        .heightIn(min = 46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.dangerSoft)
                        .clickable(role = Role.Button, onClick = onHide)
                        .padding(vertical = 14.dp),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.danger,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Text(
                    tr("Start", "시작하기"),
                    Modifier
                        .weight(2f)
                        .heightIn(min = 46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.primary)
                        .clickable(role = Role.Button, onClick = onRun)
                        .padding(vertical = 14.dp),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.onPrimary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
            Text(
                tr("Removed cards disappear from this list; the same task can still be asked in the chat.", "지운 카드는 이 목록에서 사라져요. 같은 일은 채팅에서 말해도 돼요."),
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = c.textSub,
            )
        }
    }
}

/** A saved route as one row: the app's icon, its name, how fast it ran, and one tap to run it again. */
@Composable
private fun MacroRow(macro: com.phoneuse.macro.Macro, onRun: () -> Unit) {
    val c = pu
    DaisyCard(padded = false, radius = 18.dp, onClick = onRun) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            com.phoneuse.ui.theme.AppIconTile(macro.packageName, macro.appLabel.ifBlank { macro.title }, size = 38.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("⚡ " + macro.shortTitle(22), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (macro.runs > 0) tr("${macro.runs} runs · one tap, no AI", "${macro.runs}번 실행 · AI 없이 원탭") else tr("One tap, no AI call", "AI 없이 원탭"),
                    fontSize = 11.5.sp, color = c.textSub,
                )
            }
            Text(tr("Run", "실행"), Modifier.clip(RoundedCornerShape(DaisyStyle.Pill)).background(c.accentSoft).padding(horizontal = 14.dp, vertical = 7.dp), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = c.accentText)
        }
    }
}

/** 최근 작업 row: the conversation's title, opened in the chat. */
@Composable
private fun RecentRow(conv: Conversation, zone: ZoneId, onClick: () -> Unit) {
    val c = pu
    DaisyCard(padded = false, radius = 16.dp, onClick = onClick) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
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
