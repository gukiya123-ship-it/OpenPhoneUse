package com.phoneuse.ui.explore

import com.phoneuse.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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

    /** The id of the chip that shows everything; every other id is an app's or a situation's. */
    const val ALL = "all"

    /** One app's page of the screen: its name on a chip, and the errands this phone's owner asks it for. */
    data class AppGroup(val id: String, val label: String, val cards: List<Card>)

    /**
     * 앱별 아이디어: the apps a Korean phone is actually used through, each with the errands people really ask
     * them — a taxi home, the parcel that is on its way, the unread messages. Every card is a whole order that runs
     * on its tap (no blank to fill, no composer in between).
     */
    fun apps(): List<AppGroup> = rawApps().map { group ->
        group.copy(cards = group.cards.map { scoped(group, it) })
    }

    private fun rawApps(): List<AppGroup> = listOf(
        AppGroup(
            id = "kakao",
            label = tr("KakaoTalk", "카카오톡"),
            cards = listOf(
                card("kakao:unread", tr("Sum up my unread messages", "안 읽은 카톡 확인하고 요약해 줘"), tr("Unread chats, shortened into what needs you", "안 읽은 대화를 먼저 봐야 할 것부터 정리해요")),
                card("kakao:reply", tr("Draft a reply to the last message", "마지막으로 온 카톡에 답장 초안 써 줘"), tr("A polite reply, not sent until you say so", "보내지 않은 초안으로 채워 둬요")),
                card("kakao:mention", tr("Find where I was mentioned", "단체방에서 나를 부른 메시지 찾아 줘"), tr("The messages that named you, in one list", "나를 부른 메시지만 모아요")),
            ),
        ),
        AppGroup(
            id = "kakaot",
            label = tr("Kakao T", "카카오 T"),
            cards = listOf(
                card("kakaot:home", tr("Call me a taxi home", "집으로 가는 택시 불러줘"), tr("Home as the destination, the fare shown first", "집을 도착지로 잡고 요금을 먼저 보여 줘요")),
                card("kakaot:fare", tr("Check the fare to my destination", "목적지 예상 요금 확인해 줘"), tr("The estimate and the time it takes", "예상 요금과 걸리는 시간을 알려 줘요")),
                card("kakaot:where", tr("Where is my taxi?", "도착 예정인 택시 위치 확인해 줘"), tr("How far away the driver is", "기사님이 어디쯤인지 확인해요")),
            ),
        ),
        AppGroup(
            id = "baemin",
            label = tr("Baemin", "배달의민족"),
            cards = listOf(
                card("baemin:again", tr("Show my last order again", "최근 시킨 메뉴 다시 확인해 줘"), tr("The shop, the menu and what it cost", "어디서 무엇을 시켰는지 그대로 보여 줘요")),
                card("baemin:chicken", tr("Find a chicken place that delivers now", "지금 배달되는 치킨집 찾아 줘"), tr("Open now, delivering here, sorted by rating", "지금 배달되는 곳만 골라요")),
                card("baemin:track", tr("Where is my delivery?", "주문한 배달 어디쯤인지 확인해 줘"), tr("The rider's progress on the order that is out", "배달 중인 주문의 진행 상황을 봐요")),
            ),
        ),
        AppGroup(
            id = "coupang",
            label = tr("Coupang", "쿠팡"),
            cards = listOf(
                card("coupang:parcel", tr("Where is my delivery?", "배송 중인 주문 어디 왔는지 확인해 줘"), tr("Every parcel still on its way", "배송 중인 주문의 위치를 모아요")),
                card("coupang:cart", tr("Check if my cart got cheaper", "장바구니에 담아 둔 것 가격 내려갔는지 봐줘"), tr("The items and whether the price moved", "담아 둔 것의 가격 변화를 봐요")),
                card("coupang:again", tr("Buy last week's order again", "지난주에 산 물건 다시 주문해 줘"), tr("The same items, the pay button left to you", "같은 상품을 장바구니까지 담아요")),
            ),
        ),
        AppGroup(
            id = "navermap",
            label = tr("Naver Map", "네이버지도"),
            cards = listOf(
                card("navermap:food", tr("Find food and cafés nearby", "주변 맛집·카페 찾아줘"), tr("Around where you are now, by rating", "지금 있는 곳 주변에서 골라요")),
                card("navermap:route", tr("How do I get to school?", "집에서 학교까지 가는 길 알려줘"), tr("The fastest route and when to leave", "가장 빠른 길과 출발 시간을 알려 줘요")),
                card("navermap:parking", tr("Find parking near me", "지금 근처 주차장 찾아줘"), tr("Open lots with space, close by", "가까운 주차장을 찾아요")),
            ),
        ),
        AppGroup(
            id = "youtube",
            label = tr("YouTube", "유튜브"),
            cards = listOf(
                card("youtube:trending", tr("Play what is trending", "인기 급상승 영상 틀어 줘"), tr("Today's trending list, playing", "오늘의 급상승 영상을 재생해요")),
                card("youtube:subs", tr("Sum up my subscriptions' new videos", "구독 중인 채널 새 영상 요약해 줘"), tr("What went up since you last looked", "새로 올라온 영상을 정리해요")),
                card("youtube:night", tr("Play something for the evening", "밤에 듣기 좋은 플레이리스트 틀어 줘"), tr("Quiet music, playing in the background", "듣기 좋은 목록을 틀어요")),
            ),
        ),
        AppGroup(
            id = "danggeun",
            label = tr("Danggeun", "당근"),
            cards = listOf(
                card("danggeun:keyword", tr("Anything new in my keywords?", "관심 키워드 새 글 올라왔는지 봐줘"), tr("New listings for what you saved", "관심 키워드의 새 글을 봐요")),
                card("danggeun:chat", tr("Check the chats on my listings", "내가 올린 물건 채팅 온 거 확인해 줘"), tr("Buyers waiting for an answer", "답장 기다리는 채팅을 확인해요")),
                card("danggeun:price", tr("What do used iPhones go for?", "근처 아이폰 15 매물 시세 봐줘"), tr("Asking prices around you, compared", "주변 시세를 비교해요")),
            ),
        ),
        AppGroup(
            id = "naverpay",
            label = tr("Naver Pay", "네이버페이"),
            cards = listOf(
                card("naverpay:point", tr("How many points do I have?", "네이버페이 포인트 얼마 있는지 봐줘"), tr("Points and cash, one line", "포인트와 캐시를 한 줄로 보여 줘요")),
                card("naverpay:attendance", tr("Do today's attendance check", "네이버페이 출석 체크 해 줘"), tr("The daily check, done", "오늘 출석 체크를 대신 눌러요")),
                card("naverpay:pay", tr("Get my payment barcode ready", "네이버페이 결제 바코드 띄워 줘"), tr("The barcode, ready to show", "결제할 바코드를 띄워 둬요")),
            ),
        ),
        AppGroup(
            id = "toss",
            label = tr("Toss", "토스"),
            cards = listOf(
                card("toss:balance", tr("How much is in my account?", "토스 잔액 얼마인지 확인해 줘"), tr("Balance and recent spending", "잔액과 최근 쓴 돈을 봐요")),
                card("toss:send", tr("Send money — I'll say who and how much", "토스로 송금할 준비만 해 줘"), tr("The transfer filled in, the password is yours", "보낼 곳과 금액만 채워 두고 비밀번호는 직접 넣어요")),
                card("toss:card", tr("Where did this month's card go?", "이번 달 카드 쓴 곳 정리해 줘"), tr("Spending by place, this month", "이번 달 결제처를 정리해요")),
            ),
        ),
        AppGroup(
            id = "melon",
            label = tr("Melon", "멜론"),
            cards = listOf(
                card("melon:chart", tr("Play today's chart", "멜론 최신 차트 틀어 줘"), tr("The top songs, playing now", "오늘 차트를 바로 재생해요")),
                card("melon:my", tr("Play my playlist", "내 플레이리스트 틀어 줘"), tr("Your own list, from the first song", "내 목록을 처음부터 틀어요")),
                card("melon:commute", tr("Something calm for the commute", "출근길에 들을 잔잔한 노래 틀어 줘"), tr("A quiet list for the way", "이동하는 동안 들을 곡을 골라요")),
            ),
        ),
        AppGroup(
            id = "instagram",
            label = tr("Instagram", "인스타그램"),
            cards = listOf(
                card("instagram:dm", tr("Sum up the DMs I haven't read", "안 읽은 인스타 DM 정리해 줘"), tr("Unread messages, shortest first", "안 읽은 메시지를 짧게 정리해요")),
                card("instagram:post", tr("Post this photo with a caption", "이 사진 인스타에 올릴 문구랑 같이 준비해 줘"), tr("The caption drafted, you press share", "문구를 써 두고 올리기는 직접 눌러요")),
                card("instagram:save", tr("Save this post's place and price", "이 게시물 장소랑 가격 저장해 줘"), tr("Where and how much, kept", "장소와 가격을 적어 둬요")),
            ),
        ),
        AppGroup(
            id = "calendar",
            label = tr("Calendar and alarm", "캘린더·알람"),
            cards = listOf(
                card("calendar:tomorrow", tr("What's tomorrow look like?", "내일 일정 정리해 줘"), tr("Tomorrow, in time order, with the gaps", "내일 일정을 시간순으로 보여 줘요")),
                card("calendar:add", tr("Put this on my calendar", "이 일정 캘린더에 넣어 줘"), tr("The event and a reminder, drafted", "일정과 알림을 초안으로 잡아요")),
                card("calendar:alarm", tr("Wake me at seven tomorrow", "내일 아침 7시 알람 맞춰 줘"), tr("The alarm, set and shown", "알람을 맞추고 확인해요")),
            ),
        ),
    )

    /** One everyday situation: its name on a chip, and the errands that fit it, whatever app they run in. */
    data class Situation(val id: String, val label: String, val cards: List<Card>)

    /**
     * 상황별: the same one-tap ideas grouped the way a day is lived — the morning routine, getting somewhere, food
     * and groceries, buying and selling second-hand, and the messages and plans that pile up. Every card is a whole
     * order that runs on its tap and names no blank.
     */
    fun situations(): List<Situation> = listOf(
        Situation(
            id = "daily",
            label = tr("Daily routine", "생활 루틴"),
            cards = listOf(
                card("daily:morning", tr("Brief me: today's schedule, weather and air", "오늘 일정·날씨·미세먼지 한 번에 알려줘"), tr("One short brief, in time order", "일정과 날씨, 공기질을 한 번에 정리해요")),
                card("daily:assignments", tr("Line up this week's assignments and exams", "이번 주 남은 과제랑 시험 정리해 줘"), tr("From the school site and the calendar, by date", "학교 사이트와 캘린더에서 날짜순으로 모아요")),
                card("daily:tonight", tr("Get me ready for tomorrow tonight", "자기 전에 내일 준비할 것 챙겨 줘"), tr("The bag list and the alarm, from tomorrow's plan", "내일 일정으로 준비물과 알람을 맞춰요")),
                card("daily:focus", tr("Keep notifications quiet for 30 minutes", "30분 동안 알림 조용히 해 줘"), tr("Do Not Disturb for a stretch of focus", "집중하는 동안 방해 금지를 켜요")),
            ),
        ),
        Situation(
            id = "transit",
            label = tr("Getting around", "교통·길찾기"),
            cards = listOf(
                card("transit:fastest", tr("Fastest way home right now", "지금 집까지 가장 빠른 길 알려줘"), tr("Naver Map's own route and time", "네이버지도 기준 경로와 걸리는 시간")),
                card("transit:last", tr("When is the last train home?", "집에 가는 막차 시간 확인해 줘"), tr("The last subway and bus tonight", "오늘 밤 마지막 지하철·버스 시간을 봐요")),
                card("transit:rain", tr("It's raining — call me a taxi", "비 오니까 택시 잡아 줘"), tr("A taxi to home, the fare shown first", "집으로 가는 택시를 요금부터 보여 주고 불러요")),
                card("transit:parking", tr("Find parking near where I'm going", "갈 곳 근처 주차장 찾아줘"), tr("Lots nearby with space, and the price", "근처 주차장과 요금을 찾아요")),
            ),
        ),
        Situation(
            id = "food",
            label = tr("Food and groceries", "배달·장보기"),
            cards = listOf(
                card("food:dinner", tr("Pick me a dinner that delivers here", "배달되는 저녁 메뉴 골라 줘"), tr("Open now, delivers here, not what I had lately", "지금 배달되는 곳에서 최근에 안 먹은 걸로")),
                card("food:cart", tr("Put milk, eggs and water in the cart", "우유·계란·생수 장바구니에 담아 줘"), tr("The cheapest delivery option, paid by me", "가장 싼 배송 상품으로 담아 두고 결제는 내가")),
                card("food:delivery", tr("Where is my food order?", "주문한 배달 어디쯤인지 확인해 줘"), tr("The rider's progress on the order out", "배달 중인 주문의 진행 상황을 봐요")),
            ),
        ),
        Situation(
            id = "used",
            label = tr("Second-hand", "중고거래"),
            cards = listOf(
                card("used:price", tr("What should I ask for this used item?", "이 중고 물건 얼마에 올리면 좋을지 알려줘"), tr("Nearby asking prices for the same thing", "주변에 올라온 같은 물건 시세로")),
                card("used:new", tr("Any new listings in my keywords?", "관심 키워드에 새 매물 올라왔는지 봐줘"), tr("New posts for what I saved, newest first", "저장한 키워드의 새 글을 최신순으로")),
                card("used:reply", tr("Draft a reply to my buyers", "내 물건 채팅 답장 초안 써 줘"), tr("A polite answer, sent only if I say so", "보내지 않은 초안으로 채워 둬요")),
            ),
        ),
        Situation(
            id = "plans",
            label = tr("Messages and plans", "메신저·일정"),
            cards = listOf(
                card("plans:unread", tr("Which unread messages need an answer?", "안 읽은 메시지 중 답장 필요한 것만 정리해 줘"), tr("Only the ones waiting on me, by person", "나를 기다리는 것만 사람별로 모아요")),
                card("plans:week", tr("Put this week's plans on the calendar", "이번 주 약속 캘린더에 정리해 줘"), tr("From the chats, with day, time and place", "대화에서 날짜·시간·장소를 뽑아 등록해요")),
                card("plans:taken", tr("Promises I made in chats", "카톡에서 내가 한 약속 찾아 줘"), tr("What I said I'd do, and to whom", "내가 하겠다고 한 일과 상대를 모아요")),
                card("plans:alarm", tr("Set my alarm from tomorrow's first thing", "내일 첫 일정에 맞춰 알람 맞춰 줘"), tr("The alarm, plus when to leave", "알람과 집에서 나설 시간까지")),
            ),
        ),
    )

    private fun card(id: String, title: String, detail: String): Card =
        Card(id = "app:$id", title = title, detail = detail, prompt = title)

    /** The card's order, said with the app it belongs to, so the run knows which app to open. */
    private fun scoped(group: AppGroup, card: Card): Card =
        card.copy(prompt = tr("${group.label}: ${card.prompt}", "${group.label}에서 ${card.prompt}"))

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

/** A card's small icon tile: aqua for the everyday errands, quiet ink for the routine templates. */
private fun cardIcon(card: ExploreCatalog.Card): ImageVector =
    if (card.routine) PuIcons.Bolt else PuIcons.Spark

/** One rounded category of the ideas page: a name and the app groups and situations it gathers. */
private data class IdeaCategory(val id: String, val label: String, val groups: List<String>, val situations: List<String>)

private val CATEGORIES = listOf(
    IdeaCategory("pick", "🍀 추천", emptyList(), emptyList()),
    IdeaCategory("benefit", "🧡 혜택", listOf("coupang", "baemin", "naverpay", "toss"), listOf("food")),
    IdeaCategory("relation", "💐 관계", listOf("kakao", "kakaot", "instagram"), emptyList()),
    IdeaCategory("life", "🏠 생활", listOf("navermap", "danggeun", "youtube", "melon", "calendar"), listOf("daily", "transit", "used")),
    IdeaCategory("work", "💼 일", emptyList(), listOf("plans")),
)

/** The package of the app a card works in, when the card names one of the 30 Korean apps. */
private val EXTRA_APPS = listOf(
    "네이버페이" to ("com.naverfin.payapp" to "네이버페이"),
    "멜론" to ("com.iloen.melon" to "멜론"),
    "인스타그램" to ("com.instagram.android" to "인스타그램"),
    "캘린더" to ("com.google.android.calendar" to "캘린더"),
    "알람" to ("com.google.android.deskclock" to "시계"),
)

private fun packageOf(card: ExploreCatalog.Card): String? {
    val words = (card.title + " " + card.prompt).lowercase()
    EXTRA_APPS.firstOrNull { it.first in words }?.let { return it.second.first }
    return com.phoneuse.playbook.KoreaApps.apps.firstOrNull { app ->
        app.names.any { it.isNotBlank() && it in words }
    }?.packageName
}

/** The three app icons a card wears: the apps of its request, or the category's own. */
private fun iconsFor(card: ExploreCatalog.Card, category: IdeaCategory): List<Pair<String, String>> {
    val own = packageOf(card)?.let { pkg ->
        com.phoneuse.playbook.KoreaApps.apps.firstOrNull { it.packageName == pkg }?.let { it.packageName to it.label }
    }
    val extra = EXTRA_APPS.map { it.second }
    val pool = extra + com.phoneuse.playbook.KoreaApps.apps.map { it.packageName to it.label }
    return (listOfNotNull(own) + pool).distinctBy { it.first }.take(3)
}

/**
 * 아이디어, board Ideas: one page of things this phone can be asked to do, in the same soft cards as the rest of the
 * app. A category chip narrows the page, every card carries the real icons of the apps it works in and one charcoal
 * 부탁하기 pill that runs the request, and the routes already saved for one tap sit above them, ready to run again
 * without a model call.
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
) {
    val c = pu
    val now = ExploreCatalog.now()
    val automations = ExploreCatalog.automations()
    val recent = ExploreCatalog.recent(conversations)
    val groups = ExploreCatalog.apps()
    val situations = ExploreCatalog.situations()
    val zone = java.time.ZoneId.systemDefault()
    var selectedCategory by rememberSaveable { mutableStateOf(CATEGORIES.first().id) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    val category = CATEGORIES.firstOrNull { it.id == selectedCategory } ?: CATEGORIES.first()

    // The page's cards: everything for 추천, else the picked category's apps and situations in their own order.
    val ideas: List<ExploreCatalog.Card> = if (category.id == "pick") {
        situations.flatMap { it.cards }.take(6) + groups.flatMap { it.cards }.take(2)
    } else {
        situations.filter { it.id in category.situations }.flatMap { it.cards } +
            groups.filter { it.id in category.groups }.flatMap { it.cards }
    }
    val shown = if (showAll) ideas else ideas.take(4)

    LazyColumn(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            com.phoneuse.ui.theme.DaisyTopBar(
                onLeft = onMenu,
                leftLabel = tr("Menu", "메뉴"),
                right = {
                    com.phoneuse.ui.theme.RoundGlassButton(PuIcons.Gear, tr("Settings", "설정"), onOpenSettings)
                },
            )
        }

        item(key = "hero") {
            com.phoneuse.ui.theme.DaisyCard(padding = 20.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            tr("Leave it to Daisy", "데이지에게 맡겨 보세요"),
                            fontSize = 21.sp,
                            lineHeight = 27.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.4).sp,
                            color = c.text,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            tr("Open the app, find it, tap it — say it once and it is done.", "앱 열고 찾아서 누르는 일, 말 한 번이면 끝나요."),
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = c.textSub,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    DaisyAvatar(size = 46.dp)
                }
            }
        }

        item(key = "categories") {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (cat in CATEGORIES) {
                    com.phoneuse.ui.theme.DaisyChip(cat.label, selected = cat.id == category.id) {
                        selectedCategory = cat.id
                        showAll = false
                    }
                }
            }
        }

        item(key = "ideas-title") {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tr("What Daisy is good at", "데이지가 잘 하는 일"),
                    Modifier.weight(1f),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.2).sp,
                    color = c.text,
                )
                Text(
                    tr("See all ›", "더보기 ›"),
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button) { showAll = !showAll }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.accentText,
                )
            }
        }

        items(shown, key = { it.id }) { card ->
            IdeaCard(
                card = card,
                category = category,
                macros = macros.filter { it.title.contains(card.title.take(6)) || (packageOf(card) != null && it.packageName == packageOf(card)) },
                onRun = { onCard(card) },
                onMacro = onMacro,
            )
        }

        if (macros.isNotEmpty()) {
            item(key = "macros-title") {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("One tap again", "한 번 더, 원탭"), Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.text)
                    Text(tr("saved routes", "저장된 순서"), fontSize = 12.sp, color = c.textSub)
                }
            }
            items(macros.take(6), key = { "macro:" + it.id }) { macro ->
                MacroRow(macro) { onMacro(macro) }
            }
        }

        item(key = "automation-title") {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Routines to try", "추천 자동화"), Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.text)
                Text(
                    tr("All routines ›", "루틴 전체 ›"),
                    Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onOpenRoutines)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.accentText,
                )
            }
        }
        items(automations.take(3), key = { it.id }) { card ->
            AutomationCard(card) { onCard(card) }
        }

        if (recent.isNotEmpty()) {
            item(key = "recent-title") {
                Text(tr("Recent tasks", "최근 작업"), Modifier.padding(start = 4.dp, top = 10.dp), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.text)
            }
            items(recent.take(3), key = { "recent:" + it.id }) { conv ->
                RecentRow(conv, zone = zone) { onRecent(conv.id) }
            }
        }
    }
}

/** A card of the ideas page: what to ask, the apps' real icons and one charcoal 부탁하기 pill. */
@Composable
private fun IdeaCard(
    card: ExploreCatalog.Card,
    category: IdeaCategory,
    macros: List<com.phoneuse.macro.Macro>,
    onRun: () -> Unit,
    onMacro: (com.phoneuse.macro.Macro) -> Unit,
) {
    val c = pu
    com.phoneuse.ui.theme.DaisyCard(padding = 0.dp) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                val pkg = packageOf(card)
                if (pkg != null) {
                    com.phoneuse.ui.theme.AppIconTile(pkg, card.title, size = 42.dp)
                } else {
                    Box(
                        Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(c.accentSoft),
                        contentAlignment = Alignment.Center,
                    ) { Icon(cardIcon(card), null, tint = c.accentText, modifier = Modifier.size(20.dp)) }
                }
                Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(card.title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                    Text(card.detail, fontSize = 12.5.sp, lineHeight = 17.sp, color = c.textSub, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((pkg, label) in iconsFor(card, category)) {
                        com.phoneuse.ui.theme.AppIconTile(pkg, label, size = 22.dp)
                    }
                }
                Spacer(Modifier.weight(1f))
                val shape = RoundedCornerShape(com.phoneuse.ui.theme.DaisyStyle.Pill)
                Text(
                    tr("Ask", "부탁하기"),
                    Modifier
                        .clip(shape)
                        .background(c.primary)
                        .clickable(role = Role.Button, onClickLabel = tr("Ask Daisy", "데이지에게 부탁하기"), onClick = onRun)
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.onPrimary,
                )
            }
            if (macros.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in macros.take(2)) {
                        com.phoneuse.ui.theme.DaisyChip("⚡ " + m.shortTitle(14)) { onMacro(m) }
                    }
                }
            }
        }
    }
}

/** A saved route as one row: the app's icon, its name, how fast it ran, and one tap to run it again. */
@Composable
private fun MacroRow(macro: com.phoneuse.macro.Macro, onRun: () -> Unit) {
    val c = pu
    com.phoneuse.ui.theme.DaisyCard(padded = false, onClick = onRun) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            com.phoneuse.ui.theme.AppIconTile(macro.packageName, macro.appLabel.ifBlank { macro.title }, size = 38.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("⚡ " + macro.shortTitle(22), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (macro.runs > 0) tr("${macro.runs} runs · one tap, no AI", "${macro.runs}번 실행 · AI 없이 원탭") else tr("One tap, no AI call", "AI 없이 원탭"),
                    fontSize = 11.5.sp, color = c.textSub,
                )
            }
            Text(tr("Run", "실행"), Modifier.clip(RoundedCornerShape(com.phoneuse.ui.theme.DaisyStyle.Pill)).background(c.accentSoft).padding(horizontal = 14.dp, vertical = 7.dp), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = c.accentText)
        }
    }
}

/** 추천 자동화 card: the template's name and when it would run. */
@Composable
private fun AutomationCard(card: ExploreCatalog.Card, onClick: () -> Unit) {
    val c = pu
    com.phoneuse.ui.theme.DaisyCard(padded = false, onClick = onClick) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(c.sunken), contentAlignment = Alignment.Center) {
                Icon(cardIcon(card), null, tint = c.text2, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(card.title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(card.detail, fontSize = 12.sp, lineHeight = 16.sp, color = c.textSub, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(PuIcons.ChevronRight, null, tint = c.textSub, modifier = Modifier.size(16.dp))
        }
    }
}

/** 최근 작업 row: the conversation's title, opened in the chat. */
@Composable
private fun RecentRow(conv: Conversation, zone: ZoneId, onClick: () -> Unit) {
    val c = pu
    com.phoneuse.ui.theme.DaisyCard(padded = false, radius = 16.dp, onClick = onClick) {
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
