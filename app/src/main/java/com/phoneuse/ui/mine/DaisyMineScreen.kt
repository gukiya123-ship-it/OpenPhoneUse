package com.phoneuse.ui.mine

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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.ui.theme.DaisyAvatar
import com.phoneuse.ui.theme.DaisyBrand
import com.phoneuse.ui.theme.FastTag
import com.phoneuse.ui.theme.MonoStyle
import com.phoneuse.ui.theme.PuIcons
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

    /** "2/3 켜짐" — the one line above the rows. */
    fun summary(checks: List<DaisyCheck>): String =
        tr("${onCount(checks)} of ${checks.size} on", "${checks.size}개 중 ${onCount(checks)}개 켜짐")

    /** The rows to offer first: the ones that are off. */
    fun needsAttention(checks: List<DaisyCheck>): List<DaisyCheck> = checks.filter { !it.on }

    /** A count with its noun: "12 saved", or the Korean counter right after the number ("12개"). */
    fun count(n: Int, en: String, ko: String): String = tr("$n $en", "$n$ko")

    /** "3개 중 1개" for the routines line (how many are switched on). */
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

    /** The model line: the name the app is set to, plus "빠름" when fast mode is on. */
    fun modelLine(model: String, fast: Boolean): String =
        model.ifBlank { tr("Automatic", "자동") } + if (fast) " · " + tr("Fast", "빠름") else ""
}

/**
 * Board 나의 데이지: the avatar and the model, the three things the phone must allow, what Daisy keeps for the user
 * (memories, routines, scheduled tasks, vault items), and the app's own version and settings. Every row goes
 * somewhere; nothing here is only a number on a card.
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
    /** "한 번에 켜기": turns every missing switch on through the app's own ADB connection. */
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
) {
    val tokenVersion by tokens.version.collectAsState()
    val usage by produceState(TokenSummary(), tokenVersion) { value = tokens.summary() }
    val c = pu
    LazyColumn(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "topbar") {
            com.phoneuse.ui.theme.DaisyTopBar(
                onLeft = onMenu,
                leftLabel = tr("Menu", "메뉴"),
                right = {
                    com.phoneuse.ui.theme.RoundGlassButton(PuIcons.Gear, tr("Settings", "설정"), onOpenSettings)
                },
            )
        }
        if (macros.isNotEmpty()) {
            item(key = "macros-title") {
                SectionLabel(tr("ONE TAP", "원탭 실행"))
            }
            items(macros.take(4), key = { "macro:" + it.id }) { macro ->
                Card {
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { onMacro(macro) }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        com.phoneuse.ui.theme.AppIconTile(macro.packageName, macro.appLabel.ifBlank { macro.title }, size = 36.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text("⚡ " + macro.shortTitle(22), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (macro.runs > 0) tr("${macro.runs} runs · no AI call", "${macro.runs}번 실행 · AI 없이") else tr("One tap, no AI call", "AI 없이 원탭"),
                                fontSize = 11.5.sp, color = c.textSub,
                            )
                        }
                        Text(tr("Run", "실행"), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = c.accentText)
                    }
                }
            }
        }
        item(key = "profile") {
            Card {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    DaisyAvatar(size = 56.dp)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(
                            DaisyBrand.name(),
                            fontSize = 22.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.4).sp,
                            color = c.text,
                        )
                        Text(DaisyBrand.tagline(), fontSize = 12.5.sp, lineHeight = 17.sp, color = c.textSub)
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(c.lineSoft))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = onOpenModel)
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(PuIcons.Bolt, null, tint = c.accentText, modifier = Modifier.size(16.dp))
                    Text(
                        tr("Model", "모델"),
                        Modifier.padding(start = 8.dp),
                        fontSize = 13.sp,
                        color = c.textSub,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        DaisyStatus.modelLine(model, fast),
                        Modifier.weight(1f),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (fast) FastTag(Modifier.padding(end = 6.dp))
                    Text(tr("Change", "변경"), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = c.accentText)
                }
            }
        }

        item(key = "status") {
            Card {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            tr("Ready to work", "일할 준비"),
                            Modifier.weight(1f),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.text,
                        )
                        Text(
                            DaisyStatus.summary(checks),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (DaisyStatus.allOn(checks)) c.accentText else c.textSub,
                        )
                    }
                    for (check in checks) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button, onClick = { onFix(check.key) })
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (check.on) c.primary else c.switchOff),
                            )
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text(check.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.text)
                                Text(check.detail, fontSize = 12.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(
                                if (check.on) tr("On", "켜짐") else tr("Turn on", "켜기"),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (check.on) c.textSub else c.accentText,
                            )
                        }
                    }
                    if (DaisyStatus.needsAttention(checks).isNotEmpty()) {
                        Text(
                            tr("Turn everything on at once", "한 번에 켜기"),
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 42.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(c.accentSoft)
                                .clickable(role = Role.Button, onClickLabel = tr("Allow everything Daisy needs", "데이지에게 필요한 권한을 한 번에 허용"), onClick = onGrantAll)
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.accentText,
                        )
                    }
                }
            }
        }

        item(key = "counts-label") { SectionLabel(tr("What Daisy keeps", "데이지가 기억하는 것")) }
        item(key = "counts") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CountCard(
                        PuIcons.Daisy,
                        tr("Memories", "기억"),
                        DaisyStatus.count(counts.memories, "saved", "개"),
                        Modifier.weight(1f).fillMaxHeight(),
                        onOpenMemory,
                    )
                    CountCard(
                        PuIcons.Bolt,
                        tr("Routines", "루틴"),
                        DaisyStatus.onOf(counts.routinesOn, counts.routines),
                        Modifier.weight(1f).fillMaxHeight(),
                        onOpenRoutines,
                    )
                }
            }
        }

        item(key = "links-label") { SectionLabel(tr("Connections and records", "연결과 기록")) }
        item(key = "links") {
            Card {
                Column {
                    LinkRow(
                        PuIcons.Phone,
                        tr("Default assistant", "기본 어시스턴트"),
                        DaisyStatus.assistantLine(assistantHeld),
                        onOpenAssistant,
                    )
                    Box(Modifier.fillMaxWidth().padding(start = 52.dp).height(1.dp).background(c.lineSoft))
                    LinkRow(
                        PuIcons.Step,
                        tr("Connectors", "커넥터"),
                        DaisyStatus.connectorsLine(connectorsSummary),
                        onOpenConnectors,
                    )
                    Box(Modifier.fillMaxWidth().padding(start = 52.dp).height(1.dp).background(c.lineSoft))
                    LinkRow(
                        PuIcons.Lock,
                        tr("Vault", "금고"),
                        DaisyStatus.vaultLine(vaultCount),
                        onOpenVault,
                    )
                    Box(Modifier.fillMaxWidth().padding(start = 52.dp).height(1.dp).background(c.lineSoft))
                    LinkRow(
                        PuIcons.Lines,
                        tr("Token usage", "토큰 사용량"),
                        DaisyStatus.usageLine(usage.todayCalls, usage.todayInput + usage.todayOutput),
                        onOpenTokens,
                    )
                }
            }
        }

        item(key = "rows") {
            Card {
                Column {
                    LinkRow(
                        PuIcons.Gear,
                        tr("Settings", "설정"),
                        tr("Model, API key, theme, permissions, updates", "모델, API 키, 테마, 권한, 업데이트"),
                        onOpenSettings,
                    )
                    Box(Modifier.fillMaxWidth().padding(start = 52.dp).height(1.dp).background(c.lineSoft))
                    LinkRow(
                        PuIcons.Plus,
                        tr("App update", "앱 업데이트"),
                        "v$versionName",
                        onOpenUpdate,
                    )
                }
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

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.3.sp,
        color = pu.textSub,
    )
}

/** The hub's one card shape: a surface with a hairline, as on the home screen. */
@Composable
private fun Card(content: @Composable () -> Unit) {
    val c = pu
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(8.dp, shape, ambientColor = c.text.copy(alpha = 0.05f), spotColor = c.text.copy(alpha = 0.08f))
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape),
    ) { content() }
}

/** One of the four counts: an icon, its name, and how many. */
@Composable
private fun CountCard(icon: ImageVector, label: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    val c = pu
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .heightIn(min = 82.dp)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = c.accentText, modifier = Modifier.size(17.dp))
        Text(label, fontSize = 12.5.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = MonoStyle, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1)
    }
}

/** A settings-style row that goes somewhere. */
@Composable
private fun LinkRow(icon: ImageVector, title: String, detail: String, onClick: () -> Unit) {
    val c = pu
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c.text2, modifier = Modifier.size(17.dp))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.text)
            Text(detail, fontSize = 12.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(PuIcons.ChevronRight, null, tint = c.textSub, modifier = Modifier.size(16.dp))
    }
}
