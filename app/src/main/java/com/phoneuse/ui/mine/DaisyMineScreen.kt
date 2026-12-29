package com.phoneuse.ui.mine

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.DaisyAvatar
import com.phoneuse.ui.theme.DaisyBadge
import com.phoneuse.ui.theme.DaisyBrand
import com.phoneuse.ui.theme.DaisyCard
import com.phoneuse.ui.theme.DaisyRow
import com.phoneuse.ui.theme.DaisySectionLabel
import com.phoneuse.ui.theme.DaisyStyle
import com.phoneuse.ui.theme.DaisyTopBar
import com.phoneuse.ui.theme.FastTag
import com.phoneuse.ui.theme.MonoStyle
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.RoundGlassButton
import com.phoneuse.ui.theme.pu
import com.phoneuse.usage.TokenStore
import com.phoneuse.usage.TokenSummary
import com.phoneuse.usage.tokenCount

/** Which permission a status row is about; the tap opens that system screen. */
enum class DaisyCheckKey { ACCESSIBILITY, OVERLAY, NOTIFICATIONS }

/** One row of the hub's status card: what it is, why, and whether it is on. */
data class DaisyCheck(
    val key: DaisyCheckKey,
    val label: String,
    val detail: String,
    val on: Boolean,
)

/** What the hub counts for the user, gathered on the screen and read here for the labels. */
data class DaisyCounts(
    val memories: Int = 0,
    val routines: Int = 0,
    val routinesOn: Int = 0,
)

/**
 * The hub's own rules, kept out of the composables: which checks the phone answers, how the summary reads, and
 * how a count is written. The order is fixed — accessibility first, because without it nothing else works.
 */
object DaisyStatus {
    fun checks(accessibility: Boolean, overlay: Boolean, notifications: Boolean): List<DaisyCheck> = listOf(
        DaisyCheck(
            DaisyCheckKey.ACCESSIBILITY,
            tr("Accessibility", "접근성 서비스"),
            tr("Reads the screen and taps for you", "화면을 읽고 대신 눌러요"),
            accessibility,
        ),
        DaisyCheck(
            DaisyCheckKey.OVERLAY,
            tr("Draw over other apps", "다른 앱 위에 표시"),
            tr("The floating daisy works from any app", "어느 앱에서든 떠 있는 데이지를 눌러요"),
            overlay,
        ),
        DaisyCheck(
            DaisyCheckKey.NOTIFICATIONS,
            tr("Notifications", "알림"),
            tr("The result reaches you with the app closed", "앱을 닫아도 결과를 알려줘요"),
            notifications,
        ),
    )

    fun onCount(checks: List<DaisyCheck>): Int = checks.count { it.on }

    fun allOn(checks: List<DaisyCheck>): Boolean = checks.isNotEmpty() && checks.all { it.on }

    /** \"2/3 켜짐\" — the one line above the rows. */
    fun summary(checks: List<DaisyCheck>): String =
        tr("${onCount(checks)} of ${checks.size} on", "${checks.size}개 중 ${onCount(checks)}개 켜짐")

    /** The rows to offer first: the ones that are off. */
    fun needsAttention(checks: List<DaisyCheck>): List<DaisyCheck> = checks.filter { !it.on }

    /** A count with its noun: \"12 saved\", or the Korean counter right after the number (\"12개\"). */
    fun count(n: Int, en: String, ko: String): String = tr("$n $en", "$n$ko")

    /** \"3개 중 1개\" for the routines line (how many are switched on). */
    fun onOf(on: Int, all: Int): String = tr("$on of $all on", "${all}개 중 ${on}개 켜짐")

    /** The assistant row: whether this app is the phone's default digital assistant. */
    fun assistantLine(held: Boolean): String = if (held) {
        tr("Set · call it with the side button", "지정됨 · 측면 버튼으로 불러요")
    } else {
        tr("Not set · tap to choose Daisy", "지정 안 됨 · 눌러서 데이지를 골라요")
    }

    /** The vault row: how many sign-ins, cards and secrets are kept, or what the vault is for. */
    fun vaultLine(count: Int): String = if (count > 0) {
        tr("$count saved · sign-ins, cards, secrets", "${count}개 저장됨 · 로그인·카드·비밀값")
    } else {
        tr("Sign-ins and cards Daisy fills in for you", "데이지가 대신 채워 넣는 로그인·카드")
    }

    /** The token row: today's calls and tokens, or that nothing has been used yet. */
    fun usageLine(calls: Int, tokens: Long): String = if (calls <= 0) {
        tr("Nothing used today", "오늘 쓴 기록이 없어요")
    } else {
        tr("Today $calls calls · ${tokenCount(tokens)}", "오늘 ${calls}회 · ${tokenCount(tokens)}")
    }

    /** The connectors row: what is connected, or what a connector is. */
    fun connectorsLine(summary: String): String = summary.ifEmpty {
        tr("Google, Notion, MCP servers", "Google, Notion, MCP 서버")
    }

    /** The model line: the name the app is set to, plus \"빠름\" when fast mode is on. */
    fun modelLine(model: String, fast: Boolean): String =
        model.ifBlank { tr("Automatic", "자동") } + if (fast) " · " + tr("Fast", "빠름") else ""
}

/**
 * 마이: today's use at the top, then the daisy itself and the model it answers with, the three things the phone must
 * allow, and one grouped list of everything the user can open — profile, connections, vault, memory, routines,
 * notifications, display and voice, help. Every row goes somewhere; nothing here is only a number on a card.
 */
@Composable
fun DaisyMineScreen(
    model: String,
    fast: Boolean,
    checks: List<DaisyCheck>,
    counts: DaisyCounts,
    versionName: String,
    /** Whether this app is the phone's default digital assistant (side button). */
    assistantHeld: Boolean,
    /** The vault's size and the connectors' one-line summary, as the settings screen shows them. */
    vaultCount: Int,
    connectorsSummary: String,
    /** What each model call cost; the hub shows today's call count and tokens. */
    tokens: TokenStore,
    onFix: (DaisyCheckKey) -> Unit,
    /** \"한 번에 켜기\": turns every missing switch on through the app's own ADB connection. */
    onGrantAll: () -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenVault: () -> Unit,
    onOpenConnectors: () -> Unit,
    onOpenTokens: () -> Unit,
    onOpenModel: () -> Unit,
    onOpenRoutines: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenUpdate: () -> Unit,
    onMenu: () -> Unit = {},
    modifier: Modifier = Modifier,
    /** The routes saved for one tap: the hub is where the user looks for what Daisy has learned to do. */
    macros: List<com.phoneuse.macro.Macro> = emptyList(),
    onMacro: (com.phoneuse.macro.Macro) -> Unit = {},
    /** 알림 설정 (proactive nudges, summaries, quiet hours). */
    onOpenNudges: (() -> Unit)? = null,
    /** 보관함: the files and photos the chats kept. */
    onOpenArchive: (() -> Unit)? = null,
) {
    val tokenVersion by tokens.version.collectAsState()
    val usage by produceState(TokenSummary(), tokenVersion) { value = tokens.todaySummary() }
    val c = pu
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "topbar") {
            DaisyTopBar(
                onLeft = onMenu,
                leftLabel = tr("Menu", "메뉴"),
                right = { RoundGlassButton(PuIcons.Gear, tr("Settings", "설정"), onOpenSettings) },
            )
        }
        item(key = "title") {
            Text(
                tr("Me", "마이"),
                Modifier.padding(start = 4.dp, top = 2.dp),
                fontSize = 26.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                color = c.text,
            )
        }

        // Today, at a glance: what was asked, what it used, and one tap for the detail.
        item(key = "usage") {
            DaisyCard(onClick = onOpenTokens) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            tr("Today", "오늘"),
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(c.peachSoft)
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.peach,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (usage.todayCalls <= 0) tr("Nothing used yet", "아직 쓴 기록이 없어요") else tr("${usage.todayCalls} requests", "${usage.todayCalls}번 요청"),
                            fontSize = 20.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.3).sp,
                            color = c.text,
                        )
                        Text(
                            DaisyStatus.usageLine(usage.todayCalls, usage.todayInput + usage.todayOutput),
                            fontSize = 13.sp,
                            color = c.textSub,
                        )
                    }
                    if (usage.todayCalls > 0) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(tokenCount(usage.todayInput), style = MonoStyle, fontSize = 13.sp, color = c.accentText, fontWeight = FontWeight.SemiBold)
                            Text(tr("in", "입력"), fontSize = 13.sp, color = c.textSub)
                            Spacer(Modifier.height(2.dp))
                            Text(tokenCount(usage.todayOutput), style = MonoStyle, fontSize = 13.sp, color = c.text2, fontWeight = FontWeight.SemiBold)
                            Text(tr("out", "출력"), fontSize = 13.sp, color = c.textSub)
                        }
                        Spacer(Modifier.width(10.dp))
                    }
                    Icon(PuIcons.ChevronRight, null, tint = c.textSub, modifier = Modifier.size(16.dp))
                }
            }
        }

        // Who answers, in what voice, with which model: a pastel hero card that changes the daisy itself.
        item(key = "profile") {
            val shape = RoundedCornerShape(28.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .shadow(
                        14.dp,
                        shape,
                        ambientColor = c.lavender.copy(alpha = if (c.dark) 0.22f else 0.10f),
                        spotColor = c.accent.copy(alpha = if (c.dark) 0.2f else 0.10f),
                    )
                    .clip(shape)
                    .background(Brush.linearGradient(listOf(c.lavenderSoft, c.accentSoft)))
                    .border(1.dp, c.lavenderBorder.copy(alpha = if (c.dark) 0.8f else 0.6f), shape)
                    .clickable(role = Role.Button, onClick = onOpenModel)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(68.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.surface.copy(alpha = 0.72f)),
                        contentAlignment = Alignment.Center,
                    ) { DaisyAvatar(size = 58.dp) }
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                DaisyBrand.name(),
                                fontSize = 22.sp,
                                lineHeight = 28.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.45).sp,
                                color = c.text,
                            )
                            if (fast) {
                                Spacer(Modifier.width(6.dp))
                                FastTag()
                            }
                        }
                        Text(DaisyBrand.tagline(), fontSize = 12.5.sp, lineHeight = 17.sp, color = c.text2)
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.surface.copy(alpha = if (c.dark) 0.55f else 0.7f))
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.accent))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        DaisyStatus.modelLine(model, fast),
                        Modifier.weight(1f),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(tr("Change", "변경"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.accentText)
                    Icon(PuIcons.ChevronRight, null, tint = c.accentText, modifier = Modifier.size(16.dp))
                }
            }
        }

        item(key = "status") {
            DaisyCard(padding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tr("Ready to work", "일할 준비"),
                        Modifier.weight(1f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.text,
                    )
                    DaisyBadge(
                        DaisyStatus.summary(checks),
                        tone = if (DaisyStatus.allOn(checks)) "accent" else "danger",
                    )
                }
                Spacer(Modifier.height(4.dp))
                for (check in checks) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 46.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(9.dp).clip(CircleShape)
                                .background(if (check.on) c.sage else c.switchOff),
                        )
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(check.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.text)
                            Text(check.detail, fontSize = 12.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (!check.on) {
                            Text(
                                tr("Turn on", "켜기"),
                                Modifier
                                    .clip(RoundedCornerShape(DaisyStyle.Pill))
                                    .background(c.accentSoft)
                                    .clickable(role = Role.Button, onClick = { onFix(check.key) })
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.accentText,
                            )
                        } else {
                            Text(tr("On", "켜짐"), fontSize = 12.sp, color = c.textSub)
                        }
                    }
                }
                if (DaisyStatus.needsAttention(checks).isNotEmpty()) {
                    Text(
                        tr("Allow everything · lift every limit", "권한·제한 모두 풀기"),
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(c.accentSoft)
                            .clickable(role = Role.Button, onClick = onGrantAll)
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.accentText,
                    )
                }
            }
        }

        if (macros.isNotEmpty()) {
            item(key = "macros-label") { DaisySectionLabel(tr("One tap", "원탭 실행")) }
            items(macros.take(4), key = { "macro:" + it.id }) { macro ->
                DaisyRow(
                    title = "⚡ " + macro.shortTitle(22),
                    detail = if (macro.runs > 0) tr("${macro.runs} runs · no AI call", "${macro.runs}번 실행 · AI 없이") else tr("One tap, no AI call", "AI 없이 원탭"),
                    icon = PuIcons.Bolt,
                    onClick = { onMacro(macro) },
                    value = tr("Run", "실행"),
                )
            }
        }

        item(key = "account-label") { DaisySectionLabel(tr("My account", "내 정보")) }
        item(key = "account") {
            DaisyCard(padded = false) {
                DaisyRow(
                    tr("Daisy profile", "데이지 프로필"),
                    tr("Name, look, tone, voice and model", "이름·외형·말투·음성·모델"),
                    icon = PuIcons.Daisy,
                    onClick = onOpenModel,
                )
                RowDivider()
                DaisyRow(
                    tr("Default assistant", "기본 어시스턴트"),
                    DaisyStatus.assistantLine(assistantHeld),
                    icon = PuIcons.Phone,
                    onClick = onOpenAssistant,
                )
                RowDivider()
                DaisyRow(
                    tr("Settings", "설정"),
                    tr("Model, API key, theme, permissions, updates", "모델·API 키·테마·권한·업데이트"),
                    icon = PuIcons.Gear,
                    onClick = onOpenSettings,
                )
            }
        }

        item(key = "connect-label") { DaisySectionLabel(tr("Connections", "연결")) }
        item(key = "connect") {
            DaisyCard(padded = false) {
                DaisyRow(
                    tr("Connectors", "커넥터"),
                    DaisyStatus.connectorsLine(connectorsSummary),
                    icon = PuIcons.Step,
                    onClick = onOpenConnectors,
                )
                RowDivider()
                DaisyRow(
                    tr("Vault", "금고"),
                    DaisyStatus.vaultLine(vaultCount),
                    icon = PuIcons.Lock,
                    onClick = onOpenVault,
                )
                if (onOpenArchive != null) {
                    RowDivider()
                    DaisyRow(
                        tr("Archive", "보관함"),
                        tr("Files and photos from the chats", "대화에서 오간 파일과 사진"),
                        icon = PuIcons.Folder,
                        onClick = onOpenArchive,
                    )
                }
            }
        }

        item(key = "keeps-label") { DaisySectionLabel(tr("What Daisy keeps", "데이지가 기억하는 것")) }
        item(key = "keeps") {
            DaisyCard(padded = false) {
                DaisyRow(
                    tr("Memory", "기억"),
                    DaisyStatus.count(counts.memories, "saved", "개"),
                    icon = PuIcons.Lines,
                    onClick = onOpenMemory,
                )
                RowDivider()
                DaisyRow(
                    tr("Routines and automations", "루틴 & 자동화"),
                    DaisyStatus.onOf(counts.routinesOn, counts.routines),
                    icon = PuIcons.Bolt,
                    onClick = onOpenRoutines,
                )
                RowDivider()
                DaisyRow(
                    tr("Token usage", "토큰 사용량"),
                    DaisyStatus.usageLine(usage.todayCalls, usage.todayInput + usage.todayOutput),
                    icon = PuIcons.Lines,
                    onClick = onOpenTokens,
                )
            }
        }

        item(key = "app-label") { DaisySectionLabel(tr("App", "앱")) }
        item(key = "app") {
            DaisyCard(padded = false) {
                if (onOpenNudges != null) {
                    DaisyRow(
                        tr("Notifications", "알림 설정"),
                        tr("What Daisy tells you first, and when it stays quiet", "무엇을 먼저 알려줄지, 언제 조용할지"),
                        icon = PuIcons.Phone,
                        onClick = onOpenNudges,
                    )
                    RowDivider()
                }
                DaisyRow(
                    tr("Display and voice", "화면 및 음성"),
                    tr("Theme, text size, voice and the call voice", "테마·글자 크기·음성·통화 목소리"),
                    icon = PuIcons.Screen,
                    onClick = onOpenSettings,
                )
                RowDivider()
                DaisyRow(
                    tr("App update", "앱 업데이트"),
                    tr("Version $versionName", "버전 $versionName"),
                    icon = PuIcons.Plus,
                    onClick = onOpenUpdate,
                )
                RowDivider()
                DaisyRow(
                    tr("Help and licences", "도움말"),
                    tr("What leaves the phone, open-source licences", "폰을 떠나는 정보, 오픈소스 라이선스"),
                    icon = PuIcons.Question,
                    onClick = onOpenSettings,
                )
            }
        }

        item(key = "footer") {
            Text(
                DaisyBrand.name() + " · " + tr("made for this phone", "이 폰을 위해 만들었어요"),
                Modifier.fillMaxWidth().padding(top = 6.dp),
                fontSize = 11.5.sp,
                color = c.textSub,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/** The hairline between two rows of a group, starting after the icon as on every other list. */
@Composable
private fun RowDivider() {
    Box(Modifier.fillMaxWidth().padding(start = 62.dp).height(1.dp).background(pu.lineSoft))
}
