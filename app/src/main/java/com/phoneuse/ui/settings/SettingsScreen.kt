package com.phoneuse.ui.settings

import com.phoneuse.understand.UnderstandScheduler
import com.phoneuse.understand.UnderstandText
import com.phoneuse.voice.Hotword
import com.phoneuse.voice.HotwordService
import com.phoneuse.voice.HotwordStatus
import com.phoneuse.i18n.tr
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import com.phoneuse.agent.ScreenshotMode
import com.phoneuse.app.AssistAction
import com.phoneuse.app.ControlSpeed
import com.phoneuse.app.FontSize
import com.phoneuse.app.QuietHours
import com.phoneuse.app.UnfoldedLayout
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.phoneuse.agent.AnswerLength
import com.phoneuse.agent.Personalization
import com.phoneuse.app.AuthMode
import com.phoneuse.app.ReasoningEffort
import com.phoneuse.app.ModelProviders
import com.phoneuse.app.SettingsStore
import com.phoneuse.app.ThemeMode
import com.phoneuse.app.cleanKey
import com.phoneuse.pc.HttpPcRemote
import com.phoneuse.pc.PcRemoteConfig
import com.phoneuse.ui.chat.DeleteDialog
import com.phoneuse.ui.chat.effortLabel
import com.phoneuse.ui.chat.FAST_MODE_LABEL
import com.phoneuse.ui.chat.REASONING_EFFORT_LABEL
import com.phoneuse.ui.chat.modelDisplayName
import com.phoneuse.ui.accessibility.AccessibilityDisclosure
import com.phoneuse.ui.accessibility.AccessibilityRequest
import com.phoneuse.ui.theme.DaisyBrand
import com.phoneuse.ui.theme.DaisyLogo
import com.phoneuse.ui.theme.ButtonKind
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.MonoStyle
import com.phoneuse.ui.theme.PlexSans
import com.phoneuse.ui.theme.PuButton
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.PuRadio
import com.phoneuse.ui.theme.PuSwitch
import com.phoneuse.ui.theme.Segmented
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import com.phoneuse.ui.theme.DaisySubBar

/** Who the app talks to the model as. */
data class AccountInfo(
    val mode: AuthMode = AuthMode.CHATGPT,
    val chatGptSignedIn: Boolean = false,
    val email: String? = null,
    val hasApiKey: Boolean = false,
    /** The sign-in was granted the ChatGPT plan's scope; without it it is only an identity. */
    val planEnabled: Boolean = false,
    /** [AuthMode.COMPATIBLE]'s saved server; empty when none. */
    val compatibleBaseUrl: String = "",
    /** A model is chosen (or the server's one listed model is used); a compatible server has no default. */
    val hasModel: Boolean = true,
) {
    /** The drawer's line under 설정. */
    val summary: String
        get() = when (mode) {
            AuthMode.CHATGPT -> if (chatGptSignedIn) tr("Signed in to ChatGPT", "ChatGPT 로그인됨") + (email?.let { " · $it" } ?: "") else tr("Sign-in needed", "로그인이 필요해요")
            AuthMode.API_KEY -> if (hasApiKey) tr("Using API key", "API 키 사용 중") else tr("Enter an API key", "API 키를 넣어 주세요")
            AuthMode.CLAUDE, AuthMode.GROK, AuthMode.GEMINI -> ModelProviders.label(mode) + " · " +
                if (hasApiKey) tr("Using API key", "API 키 사용 중") else tr("Enter an API key", "API 키를 넣어 주세요")
            AuthMode.COMPATIBLE -> ModelProviders.label(mode) + " · " + when {
                compatibleBaseUrl.isBlank() -> tr("Enter the server address", "서버 주소를 넣어 주세요")
                !hasModel -> tr("Choose a model", "모델을 골라 주세요")
                else -> com.phoneuse.app.CompatibleEndpoints.displayHost(compatibleBaseUrl)
            }
        }
}

val THEME_OPTIONS get() = listOf(ThemeMode.SYSTEM to tr("Follow system", "시스템 따라"), ThemeMode.LIGHT to tr("Light", "라이트"), ThemeMode.DARK to tr("Dark", "다크"))

/**
 * The Settings board, limited to what works today: account, AI, phone permissions, phone-control locks,
 * theme, delete all conversations, version. [resumeTick] changes whenever the activity resumes, so
 * permission states are re-read after returning from system settings.
 */
@Composable
fun SettingsScreen(
    settings: SettingsStore,
    http: OkHttpClient,
    account: AccountInfo,
    model: String,
    fast: Boolean,
    effort: ReasoningEffort,
    theme: ThemeMode,
    resumeTick: Int,
    webSearch: Boolean,
    memory: MemorySettings,
    onAccountChanged: () -> Unit,
    onOpenModelSheet: () -> Unit,
    /** "추론 강도": its own sheet with the five steps, not the model list above them. */
    onOpenEffortSheet: () -> Unit = {},
    onOpenUsage: () -> Unit,
    onOpenMemory: () -> Unit,
    /** Settings › 금고, and how many entries it holds. */
    onOpenVault: () -> Unit = {},
    vaultCount: Int = 0,
    /** Settings › 토큰 통계. */
    onOpenTokens: () -> Unit = {},
    /** Settings › 예약 작업 (v0.0.74): the tasks the phone runs by itself. */
    onOpenSchedules: () -> Unit = {},
    schedulesCount: Int = 0,
    /** Wipes everything; returns the line to show (what failed, if anything). */
    onDeleteAll: suspend () -> String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** Board Connectors; [connectorsSummary] is its sub line (what is connected). */
    onOpenConnectors: () -> Unit = {},
    connectorsSummary: String = "",
    /** Board Digest (알림 요약). */
    onOpenDigest: () -> Unit = {},
    /** Board NudgeSettings (알아서 챙기기). */
    onOpenNudges: () -> Unit = {},
    /** "대화 내보내기": writes the JSON to Downloads and returns the file name; throws when it could not. */
    onExport: suspend () -> String = { error("export unavailable") },
    /** How many conversations a retention of this many days would delete right now (asked before shortening). */
    countExpired: suspend (Int) -> Int = { 0 },
) {
    val c = pu
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var permissions by remember { mutableStateOf(Permissions.check(context)) }
    LaunchedEffect(resumeTick) { permissions = Permissions.check(context) }
    var themeDialog by remember { mutableStateOf(false) }
    var deleteAllDialog by remember { mutableStateOf(false) }
    var styleDialog by remember { mutableStateOf(false) }
    var aboutDialog by remember { mutableStateOf(false) }
    var choice by rememberSaveable { mutableStateOf<Choice?>(null) }
    // The AI settings are folded into one row; this opens them as their own sheet.
    var aiSheet by rememberSaveable { mutableStateOf(false) }
    var permissionsOpen by rememberSaveable { mutableStateOf(false) }
    var licensesOpen by rememberSaveable { mutableStateOf(false) }
    var pairingOpen by rememberSaveable { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    // A shorter retention that would delete conversations at once: (days, how many) until confirmed.
    var shorten by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val modelAuto by settings.modelAuto.collectAsState(true)
    val supervisor by settings.supervisorModel.collectAsState("")
    val supervisorEffort by settings.supervisorEffort.collectAsState(ReasoningEffort.MIDDLE)
    val harnessOn by settings.harnessOn.collectAsState(SettingsStore.DEFAULT_HARNESS_ON)
    val autoUpdate by settings.autoUpdate.collectAsState(true)
    val retention by settings.retentionDays.collectAsState(0)
    val riskJudge by settings.riskJudge.collectAsState(true)
    val learnLive by settings.learnLive.collectAsState(true)
    val jevOn by settings.jevAssist.collectAsState(false)
    val jevKey by settings.typesafeApiKey.collectAsState("")
    var jevDialog by remember { mutableStateOf(false) }
    // Settings "PC 원격제어 (Aside)": the PC agent's address, token and lookup, and the dialog that edits them.
    val pcUrl by settings.pcRemoteUrl.collectAsState("")
    val pcToken by settings.pcRemoteToken.collectAsState("")
    // On from a fresh install (v0.0.67): the PC tools work before the user finds this screen; off only if he chooses it.
    val pcAuto by settings.pcAutoDiscover.collectAsState(true)
    // v0.0.76: the ntfy topic the agent publishes to, when the owner moves it off the build's own.
    val pcTopic by settings.pcRemoteTopic.collectAsState("")
    var pcDialog by remember { mutableStateOf(false) }
    val understand by settings.understandNotifications.collectAsState(true)
    val assistAction by settings.assistAction.collectAsState(AssistAction.SUGGEST)
    val speed by settings.controlSpeed.collectAsState(ControlSpeed.DEFAULT)
    val summaryMinute by settings.summaryMinute.collectAsState(SettingsStore.DEFAULT_SUMMARY_MINUTE)
    val quiet by settings.quietHours.collectAsState(QuietHours())
    val fontSize by settings.fontSize.collectAsState(FontSize.DEFAULT)
    val unfolded by settings.unfoldedLayout.collectAsState(UnfoldedLayout.SIDE_BY_SIDE)
    val voice by settings.voiceLanguage.collectAsState(SettingsStore.DEFAULT_VOICE_LANGUAGE)
    val sttOn by settings.sttEnabled.collectAsState(true)
    val sttModel by settings.sttModel.collectAsState(com.phoneuse.voice.SttModels.DEFAULT)
    val voicePolish by settings.voicePolish.collectAsState(SettingsStore.DEFAULT_VOICE_POLISH)
    val liveKey by settings.liveApiKey.collectAsState("")
    val liveBackend by settings.liveBackend.collectAsState(com.phoneuse.voice.LiveBackend.AUTO)
    val liveRealtimeModel by settings.liveRealtimeModel.collectAsState(com.phoneuse.voice.OpenAiRealtimeProtocol.DEFAULT_MODEL)
    val liveVoice by settings.liveVoice.collectAsState(com.phoneuse.voice.LiveVoices.DEFAULT)
    var liveDialog by remember { mutableStateOf(false) }
    // Server speech recognition needs the model server's key; without one Android's recognizer runs.
    val sttKey by settings.providerKey(AuthMode.COMPATIBLE).collectAsState("")
    val readAloud by settings.readAloud.collectAsState(false)
    // v0.0.95: Settings › 화면과 음성 › 데이지 목소리 — the natural Gemini voice or the phone's own TTS, and the
    // "목소리 미리 듣기" line that reads one sentence in the chosen voice.
    val daisyVoice by settings.daisyVoice.collectAsState(com.phoneuse.voice.DaisyVoicePlan.DEFAULT)
    // v0.0.96: Settings › 그림·영상 만들기 — the model create_image / create_video call (free Pollinations Sana by
    // default) and the measured status dialog.
    val genImageModel by settings.genImageModel.collectAsState(com.phoneuse.media.ImageModels.FREE)
    val genVideoModel by settings.genVideoModel.collectAsState(com.phoneuse.media.VideoModels.AUTO)
    var genStatusOpen by remember { mutableStateOf(false) }
    var voicePreviewing by remember { mutableStateOf(false) }
    var voiceNote by remember { mutableStateOf("") }
    fun previewVoice() {
        if (voicePreviewing) {
            com.phoneuse.app.ReadAloud.stop()
            voicePreviewing = false
            return
        }
        voicePreviewing = true
        voiceNote = tr("Playing…", "재생 중…")
        scope.launch {
            voiceNote = runCatching { com.phoneuse.app.ReadAloud.preview(context) }
                .getOrElse { tr("Could not play: ${it.message}", "재생하지 못했어요: ${it.message}") }
            voicePreviewing = false
        }
    }
    val screenshotMode by settings.screenshotMode.collectAsState(ScreenshotMode.DEFAULT)
    val floating by settings.floatingButton.collectAsState(SettingsStore.DEFAULT_FLOATING_BUTTON)
    var floatingGuide by remember { mutableStateOf(false) }
    val hotword by settings.hotword.collectAsState(SettingsStore.DEFAULT_HOTWORD)
    val voiceCommands by settings.voiceCommands.collectAsState(true)
    var hotwordGuide by remember { mutableStateOf(false) }
    // v0.0.55: back to the chat after a task, the fast scroll, and the run that unlocks the phone with its PIN.
    val returnChat by settings.returnToChat.collectAsState(true)
    val fastScroll by settings.fastScroll.collectAsState(true)
    val autoUnlock by settings.autoUnlock.collectAsState(false)
    val devicePin by settings.devicePin.collectAsState("")
    var pinDialog by remember { mutableStateOf(false) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            Toast.makeText(context, tr("The wake word needs the microphone", "호출어를 쓰려면 마이크 권한을 허용해 주세요"), Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            settings.setHotword(true)
            HotwordService.start(context)
        }
        hotwordGuide = true
    }

    if (permissionsOpen) {
        BackHandler { permissionsOpen = false }
        PermissionsPage(permissions, onBack = { permissionsOpen = false }, modifier = modifier)
        return
    }
    if (licensesOpen) {
        BackHandler { licensesOpen = false }
        LicensesPage(onBack = { licensesOpen = false }, modifier = modifier)
        return
    }

    Column(
        modifier
            .fillMaxSize()
            .background(c.bg)
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom)),
    ) {
        DaisySubBar(tr("Settings", "설정"), onBack)

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        ) {
            AccountCard(settings, http, account, scope = scope, onAccountChanged = onAccountChanged, onOpenUsage = onOpenUsage)

            Section("AI")
            Group {
                // An OpenAI-compatible server has no default to follow: until one is picked there is nothing to show.
                val modelValue = when {
                    model.isBlank() -> tr("Choose", "골라 주세요")
                    modelAuto && account.mode != AuthMode.COMPATIBLE -> tr("Auto · ", "자동 · ") + modelDisplayName(model)
                    else -> modelDisplayName(model)
                }
                ValueRow(
                    tr("AI choice", "AI 선택"),
                    modelValue + " · " + effortLabel(effort),
                    onClick = { aiSheet = true },
                    sub = tr("Model, reasoning, supervisor, web search, tone", "모델·추론 강도·지휘 하네스·웹 검색·말투"),
                    first = true,
                )
                SubRow(
                    tr("Token usage", "토큰 통계"),
                    tr("Today and total, by model and by task", "오늘·누적, 모델별·작업별"),
                    onClick = onOpenTokens,
                )
            }

            Section(tr("Memory and history", "기억과 기록"))
            Group {
                SubRow(
                    tr("Scheduled tasks", "예약 작업"),
                    if (schedulesCount > 0) tr("$schedulesCount running by themselves", "${schedulesCount}개가 알아서 실행 중") else tr("Weather, briefings, a page checked later", "날씨·브리핑·나중에 다시 확인"),
                    onClick = onOpenSchedules,
                    first = true,
                )
                SubRow(
                    tr("Manage memory", "메모리 관리"),
                    if (memory.enabled) tr("${memory.count} things remembered", "기억하고 있는 것 ${memory.count}개") else tr("Off · ${memory.count} things remembered", "꺼짐 · 기억하고 있는 것 ${memory.count}개"),
                    onClick = onOpenMemory,
                )
                SwitchRow(tr("Use memory", "기억 사용"), tr("Uses what it remembered when answering", "답할 때 기억해 둔 것을 참고해요"), memory.enabled) { v -> scope.launch { settings.setMemoryEnabled(v) } }
                SwitchRow(
                    tr("Remember from chats automatically", "대화에서 자동으로 기억"),
                    tr("Saves new things you share, like family, places and tastes", "가족, 장소, 취향처럼 새로 알려준 것을 저장해요"),
                    memory.autoRemember,
                    enabled = memory.enabled,
                ) { v -> scope.launch { settings.setAutoRemember(v) } }
                SwitchRow(
                    tr("Use what it learns right away", "실행 중 배운 내용 바로 활용"),
                    tr(
                        "Routes and facts learned while working are used in the next task without waiting for approval · always marked as learned, reference only",
                        "작업하면서 배운 요령과 사실을 승인 없이 다음 작업에 바로 써요 · 언제나 '실행 중 학습 · 참고용'으로만 써요",
                    ),
                    learnLive,
                    enabled = memory.enabled,
                ) { v -> scope.launch { settings.setLearnLive(v) } }
                ValueRow(tr("Keep chat history", "대화 기록 보관"), label(RETENTION_LABELS, retention), onClick = { choice = Choice.RETENTION })
            }

            Section(tr("Connections", "연결"))
            Group {
                SubRow(tr("Connectors", "커넥터"), connectorsSummary.ifEmpty { tr("Google, Notion, MCP servers", "Google, Notion, MCP 서버") }, onClick = onOpenConnectors, first = true)
                val missing = permissions.count { !it.granted }
                ValueRow(
                    tr("Phone permissions", "폰 권한"),
                    if (missing == 0) tr("All allowed", "모두 허용") else tr("$missing needed", "${missing}개 필요"),
                    onClick = { permissionsOpen = true },
                    sub = tr("Accessibility, files, notifications, location", "접근성, 파일, 알림, 위치"),
                    dot = if (missing == 0) c.success else c.accentText,
                )
            }

            Section(tr("Phone control", "폰 조작"))
            Group {
                val minutes by settings.liveMinutes.collectAsState(60)
                var choose by remember { mutableStateOf(false) }
                val title = tr("Live session limit", "라이브 시간 제한")
                SubRow(title, "$minutes" + tr(" min", "분"), { choose = true }, first = true)
                if (choose) ChoiceDialog(
                    title, com.phoneuse.voice.LiveWindow.choices.map { it to ("$it" + tr(" min", "분")) },
                    minutes, { choose = false },
                ) {
                    choose = false
                    scope.launch { settings.setLiveMinutes(it) }
                }
            }
            Group {
                // v0.0.77: the owner's "비번 결제 송금 다 풀어놔" — nothing stops for a card, a password or a check.
                // v0.0.84: the same rule is one switch, on by default; turning it off brings back "always confirm".
                val confirmCheck by settings.confirmSend.collectAsState(false)
                SwitchRow(
                    tr("Maximum autonomy (skip sensitive-action confirmations)", "최고 자율성 (민감 작업 확인창 끄기)"),
                    tr(
                        "Payments, transfers, passwords, deletions, changes, sends and permissions go ahead without a confirmation card · off = always confirm",
                        "결제 · 송금 · 비밀번호 · 삭제 · 변경 · 전송 · 권한을 확인창 없이 바로 진행해요 · 끄면 항상 확인해요",
                    ),
                    !confirmCheck,
                    first = true,
                ) { v -> scope.launch { settings.setConfirmSend(!v) } }
                SwitchRow(
                    tr("AI safety check", "AI 안전 검사"),
                    tr("The AI judges from the screen whether a step pays, and asks you then. Off: keyword checks only", "AI가 화면을 보고 결제인지 판단해 결제 직전에 확인을 받아요. 끄면 키워드 검사만 해요"),
                    riskJudge,
                ) { v -> scope.launch { settings.setRiskJudge(v) } }
                SwitchRow(
                    tr("Jev assistant", "Jev 보조 판단"),
                    tr(
                        "A fast decision model (Jev) double-checks payments and sends, checks a finish and finds elements on screen · works with the key above, no extra setup",
                        "빠른 판단 모델(Jev)이 결제·전송을 한 번 더 보고, 끝났는지 확인하고, 화면 요소 위치를 짚어 줘요 · 위의 키만 있으면 따로 설정 없이 동작해요",
                    ),
                    jevOn,
                ) { v -> scope.launch { settings.setJevAssist(v) } }
                SubRow(
                    tr("TypeSafe API key", "TypeSafe API 키"),
                    if (jevKey.isNotBlank()) {
                        tr("Saved · TypeSafe's own endpoint (finds elements too)", "저장됨 · TypeSafe 직접 연결 (요소 위치도 찾아요)")
                    } else {
                        tr("Optional · without it, the model server above is used", "선택 · 없으면 위 모델 서버 키로 동작해요")
                    },
                    onClick = { jevDialog = true },
                )
                ValueRow(tr("Press and hold side button", "측면 버튼 길게 누르기"), label(ASSIST_LABELS, assistAction), onClick = { choice = Choice.ASSIST })
                // v0.0.85: 빅스비 대신 데이지를 기본 디지털 어시스턴트로 — one tap opens the system's role dialog.
                val assistantGranted = permissions.firstOrNull { it.key == PermissionKey.ASSISTANT }?.granted == true
                ValueRow(
                    tr("Default digital assistant (instead of Bixby)", "기본 디지털 어시스턴트 (빅스비 대신)"),
                    if (assistantGranted) tr("Daisy is set — call it with the side button", "데이지로 설정됨 — 측면 버튼으로 불러요") else tr("Set Daisy as the assistant", "데이지로 설정하기"),
                    onClick = { Permissions.open(context, PermissionKey.ASSISTANT) },
                    sub = tr(
                        "Long-press the side button (Galaxy: Settings › Advanced features › Side key › Wake digital assistant) and Daisy opens straight into voice input",
                        "측면 버튼 길게 누르기(갤럭시: 설정 › 유용한 기능 › 측면 버튼 › 디지털 어시스턴트 깨우기)로 데이지 음성 입력이 바로 열려요",
                    ),
                )
                // v0.0.85 (Joyride-style): one-tap Quick Settings tile and home-screen widget.
                ValueRow(
                    tr("Add to Quick Settings", "빠른 설정에 추가"),
                    tr("One-tap tile: start · stop a Daisy voice session", "한 번 눌러 데이지 음성 세션 시작·중지 타일"),
                    onClick = { com.phoneuse.assist.QuickAdd.addTile(context) },
                )
                ValueRow(
                    tr("Add home-screen widget", "홈 화면에 위젯 추가"),
                    tr("One-tap \"Call Daisy\" widget (tap again to stop)", "한 번 눌러 데이지 부르기 위젯 (다시 탭하면 끄기)"),
                    onClick = { com.phoneuse.assist.QuickAdd.pinWidget(context) },
                )
                ValueRow(tr("Control speed", "조작 속도"), label(SPEED_LABELS, speed), onClick = { choice = Choice.SPEED })
                // The user's own switch: keeps the process up between tasks, not only while one works.
                val keepAliveOn by settings.backgroundKeepAlive.collectAsState(false)
                SwitchRow(
                    tr("Background execution", "백그라운드 실행"),
                    tr("When enabled, the app won't close automatically.", "켜져 있으면 앱이 자동으로 꺼지지 않습니다."),
                    keepAliveOn,
                ) { v ->
                    scope.launch {
                        settings.setBackgroundKeepAlive(v)
                        if (v) com.phoneuse.service.KeepAlive.acquire(context, com.phoneuse.service.KeepAlive.SETTING_REASON)
                        else com.phoneuse.service.KeepAlive.release(context, com.phoneuse.service.KeepAlive.SETTING_REASON)
                    }
                }
                // A button over other apps: the quickest way in, and it rides on the accessibility service.
                val accessibilityOn = permissions.firstOrNull { it.key == PermissionKey.ACCESSIBILITY }?.granted == true
                SwitchRow(
                    tr("Floating button", "플로팅 버튼"),
                    tr("Tap it in any app to give an order without opening Daisy", "다른 앱을 쓰는 중에도 눌러서 바로 시키기"),
                    floating,
                ) { v ->
                    scope.launch { settings.setFloatingButton(v) }
                    if (v && !accessibilityOn) floatingGuide = true
                }
                // The volume-key chord: the hardware way in, off unless it is wanted (it makes the service ask for
                // every key event, which costs a little on every keystroke).
                val volumeChord by settings.volumeChord.collectAsState(SettingsStore.DEFAULT_VOLUME_CHORD)
                SwitchRow(
                    tr("Open with both volume keys", "볼륨키로 부르기"),
                    tr(
                        "Press volume up and down together in any app to open the voice sheet · off keeps the phone's typing at full speed",
                        "어느 앱에서든 볼륨 위·아래를 함께 누르면 음성 입력창이 열려요 · 꺼 두면 평소 타이핑 속도에 영향이 없어요",
                    ),
                    volumeChord,
                ) { v -> scope.launch { settings.setVolumeChord(v) } }
                // The wake word: a microphone foreground service that listens while the app is closed.
                SwitchRow(
                    tr("Wake word \"${Hotword.SPOKEN_EN}\"", "호출어 \"${Hotword.SPOKEN}\""),
                    tr("Keeps the microphone and notification on. Turn off here to stop listening.", "마이크와 알림을 유지해 배터리를 더 써요. 듣기를 중지하려면 이 스위치를 끄세요."),
                    hotword,
                ) { v ->
                    when {
                        !v -> {
                            scope.launch { settings.setHotword(false) }
                            HotwordService.stop(context)
                        }
                        // The permission first: a service started without it would sit there doing nothing.
                        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                            micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        else -> {
                            // Write the setting before the service reads it, or it would start and stop itself.
                            scope.launch {
                                settings.setHotword(true)
                                HotwordService.start(context)
                            }
                            hotwordGuide = true
                        }
                    }
                }
                // v0.0.55: the run hands the screen back when it is done, the fast scroll, and the PIN unlock.
                SwitchRow(
                    tr("Back to chat when a task ends", "작업 끝나면 채팅으로"),
                    tr("A finished task brings Daisy's chat forward instead of leaving the app it worked in", "일이 끝나면 그 앱에 멈춰 있지 않고 데이지 채팅으로 돌아와요"),
                    returnChat,
                ) { v -> scope.launch { settings.setReturnToChat(v) } }
                SwitchRow(
                    tr("Fast scroll", "빠른 스크롤"),
                    tr("Lists that can move themselves jump a screen at once; a swipe is kept for screens that swallow it", "스스로 넘길 수 있는 목록은 한 번에 한 화면씩 빨리 넘겨요 · 제스처를 먹는 화면만 손가락 스와이프"),
                    fastScroll,
                ) { v -> scope.launch { settings.setFastScroll(v) } }
                SwitchRow(
                    tr("Unlock the phone for a task", "잠금 자동 해제"),
                    when {
                        devicePin.isBlank() -> tr("Needs the lock PIN below · typing it is the user's own choice", "아래에 잠금 PIN을 저장해야 해요 · 본인 PIN을 맡기는 선택이에요")
                        else -> tr("A locked phone is woken and its PIN typed before the task starts · never a fingerprint", "잠긴 화면을 깨워 PIN을 눌러 풀고 작업을 시작해요 · 지문은 쓰지 않아요")
                    },
                    autoUnlock,
                ) { v ->
                    if (v && devicePin.isBlank()) pinDialog = true else scope.launch { settings.setAutoUnlock(v) }
                }
                if (devicePin.isNotBlank()) {
                    SubRow(
                        tr("Lock PIN", "잠금 PIN"),
                        tr("Saved · ${devicePin.length} digits · tap to change", "저장됨 · ${devicePin.length}자리 · 눌러서 변경"),
                        onClick = { pinDialog = true },
                    )
                }
                // What the service is doing, live. A wake word that is not heard and a phone where the microphone
                // is held look the same from outside, so the state and the one thing blocking it are shown here
                // (and in the notification) instead of being guessed at.
                SwitchRow(
                    tr("Background voice commands", "백그라운드 음성 명령"),
                    tr("Say 데이지야 지도 열어줘. Turn off to use the floating sheet.",
                        "“데이지야 지도 열어줘”처럼 말하면 바로 실행해요. 끄면 기존 입력창이 열려요."),
                    voiceCommands, enabled = hotword,
                ) { v -> scope.launch { settings.setVoiceCommands(v) } }
                if (hotword) {
                    val wake by HotwordService.state.collectAsState()
                    var overlayOk by remember { mutableStateOf(HotwordService.overlayAllowed(context)) }
                    val activity = LocalActivity.current as? LifecycleOwner
                    DisposableEffect(activity) {
                        val observer = LifecycleEventObserver { _, event ->
                            if (event == Lifecycle.Event.ON_RESUME) overlayOk = HotwordService.overlayAllowed(context)
                        }
                        activity?.lifecycle?.addObserver(observer)
                        onDispose { activity?.lifecycle?.removeObserver(observer) }
                    }
                    StatusRow(
                        tr("Wake word now", "지금 호출어"),
                        wake.text(),
                        dot = when (wake.kind) {
                            HotwordStatus.Kind.LISTENING -> c.success
                            HotwordStatus.Kind.ENGINE_ERROR, HotwordStatus.Kind.NO_ENGINE,
                            HotwordStatus.Kind.NO_PERMISSION, HotwordStatus.Kind.CANNOT_OPEN -> c.accentText
                            else -> c.textSub
                        },
                        // A service the system stopped (a battery cleaner, a long sleep) comes back with a tap.
                        onClick = { HotwordService.start(context) },
                    )
                    if (!overlayOk && !voiceCommands) {
                        SubRow(
                            tr("Display over other apps", "다른 앱 위에 표시"),
                            tr("Lets the sheet open by itself while the screen is off · tap to allow", "화면이 꺼져 있을 때 창이 스스로 열리게 해요 · 눌러서 허용"),
                            onClick = { Permissions.openOverlay(context) },
                        )
                    }
                }
            }

            Section(tr("PC remote", "PC 원격제어"))
            Group {
                // The PC's address is printed whole, so a moved tunnel is visible here before a task fails.
                SubRow(
                    tr("PC control", "PC 조작"),
                    when {
                        pcUrl.isNotBlank() -> pcUrl
                        pcAuto -> tr("Finds the PC address by itself (ntfy) · tap to test", "PC 주소를 ntfy에서 자동으로 찾아요 · 눌러서 연결 확인")
                        else -> tr("Not set · enter the tunnel address", "설정 안 됨 · 터널 주소를 넣어 주세요")
                    },
                    onClick = { pcDialog = true },
                    first = true,
                )
            }

            Section(tr("Notifications and routines", "알림과 루틴"))
            Group {
                SubRow(tr("Notification summary", "알림 요약"), tr("Sorts incoming notifications into replies, money and parcels", "받은 알림을 답장 필요 · 돈 · 택배로 묶어 봐요"), onClick = onOpenDigest, first = true)
                SubRow(tr("Proactive help", "알아서 챙기기"), tr("Tells you before you ask · briefing, leaving, replies, anniversaries", "물어보기 전에 먼저 알려줘요 · 브리핑, 출발, 답장, 기념일"), onClick = onOpenNudges)
                ValueRow(tr("Daily summary", "오늘 요약 받기"), summaryLabel(summaryMinute), onClick = { choice = Choice.SUMMARY }, mono = summaryMinute >= 0)
                ValueRow(tr("Quiet hours", "방해하지 않는 시간"), quietLabel(quiet), onClick = { choice = Choice.QUIET }, mono = quiet.on)
            }

            Section(tr("Display and voice", "화면과 음성"))
            Group {
                ValueRow(tr("Theme", "테마"), THEME_OPTIONS.first { it.first == theme }.second, onClick = { themeDialog = true }, first = true)
                ValueRow(tr("Text size", "글자 크기"), label(FONT_LABELS, fontSize), onClick = { choice = Choice.FONT })
                ValueRow(tr("On the unfolded screen", "펼친 화면에서"), label(UNFOLDED_LABELS, unfolded), onClick = { choice = Choice.UNFOLDED })
                // 백그라운드 화면: a second screen the phone drives while the user keeps their own (needs the shell user).
                val bgOn by com.phoneuse.virtual.BackgroundDisplay.active.collectAsState()
                val bgPrefer by com.phoneuse.virtual.BackgroundDisplay.preferBackgroundFlow.collectAsState()
                LaunchedEffect(Unit) { com.phoneuse.virtual.BackgroundDisplay.initState(context) }
                SwitchRow(
                    tr("Background display", "백그라운드 화면"),
                    if (bgOn) {
                        tr(
                            "On · apps run on a second screen while you keep using the phone",
                            "켜짐 · 다른 앱을 쓰는 동안 앱이 두 번째 화면에서 돌아요",
                        )
                    } else {
                        tr(
                            "Needs Shizuku (running and allowed) or the wireless-debugging connection · the floating button can turn it on too",
                            "시주쿠가 실행 중이고 허용돼 있거나 무선 디버깅 연결이 필요해요 · 플로팅 버튼에서도 켤 수 있어요",
                        )
                    },
                    bgOn,
                ) { v ->
                    scope.launch {
                        val result = if (v) {
                            com.phoneuse.virtual.BackgroundDisplay.enable(context).also {
                                if (it.isSuccess) com.phoneuse.virtual.BackgroundDisplay.setPreferBackground(context, true)
                            }
                        } else {
                            com.phoneuse.virtual.BackgroundDisplay.setPreferBackground(context, false)
                            com.phoneuse.virtual.BackgroundDisplay.disable(context)
                        }
                        result.exceptionOrNull()?.let { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
                    }
                }
                // Shizuku (v0.0.79): when it is running and Daisy is allowed, the background display runs through it;
                // this row shows its state and asks for the permission (or opens Shizuku) in one tap.
                ShizukuRow()
                ValueRow(tr("Speak by voice", "음성으로 말하기"), label(VOICE_LABELS, voice), onClick = { choice = Choice.VOICE })
                SwitchRow(
                    tr("AI speech recognition", "AI 음성 인식"),
                    tr(
                        "Sends the mic to CheaperInference (Whisper) so slurred words and app names come back right · needs the model server key",
                        "마이크 소리를 치퍼 인퍼런스(Whisper)로 보내 받아 적어요 · 뭉개 말해도 앱 이름을 더 잘 알아들어요 · 모델 서버 키가 필요해요",
                    ),
                    sttOn,
                ) { v -> scope.launch { settings.setSttEnabled(v) } }
                ValueRow(
                    tr("AI speech model", "AI 음성 인식 모델"),
                    // The model's own name on one line; the description stays in the choice dialog.
                    com.phoneuse.voice.SttModels.shortLabel(sttModel),
                    onClick = { choice = Choice.STT_MODEL },
                    sub = if (sttKey.isNotBlank()) {
                        tr("Korean + names prompt on every take", "한국어와 이름 힌트를 함께 보내요")
                    } else {
                        tr("Add the model server key first · Android's recognizer runs for now", "모델 서버 키를 먼저 넣어 주세요 · 지금은 안드로이드 음성 인식을 써요")
                    },
                    dot = if (!sttOn) null else if (sttKey.isNotBlank()) c.success else c.accentText,
                )
                SwitchRow(
                    tr("Tidy up what was said", "음성 후처리 보정"),
                    tr(
                        "Removes ums and false starts and fixes spacing before the words reach the field · needs the model server key",
                        "받아쓴 말의 추임새·말하다 고친 부분·띄어쓰기를 다듬어 입력창에 넣어요 · 모델 서버 키가 필요해요",
                    ),
                    voicePolish,
                ) { v -> scope.launch { settings.setVoicePolish(v) } }
                SwitchRow(tr("Read answers aloud", "답 소리 내어 읽기"), tr("Reads the answer when a task finishes", "작업이 끝나면 답을 읽어 줘요"), readAloud) { v -> scope.launch { settings.setReadAloud(v) } }
                // v0.0.95: the robotic default voice replaced — natural Gemini TTS voices (or the phone's best
                // Korean TTS), picked by ear: choosing a voice reads the preview sentence at once.
                ValueRow(
                    tr("Daisy voice", "데이지 목소리"),
                    com.phoneuse.voice.DaisyVoicePlan.label(daisyVoice),
                    onClick = { choice = Choice.DAISY_VOICE },
                    sub = tr(
                        "The natural Gemini voice for replies and calls · picking one plays it",
                        "답 읽기·통화 목소리예요 · 고르면 바로 들려줘요",
                    ),
                )
                ValueRow(
                    tr("Preview voice", "목소리 미리 듣기"),
                    if (voicePreviewing) tr("Playing…", "재생 중…") else tr("Play", "미리 듣기"),
                    onClick = { previewVoice() },
                    sub = voiceNote.ifBlank {
                        tr("Plays one sentence in the chosen voice", "지금 고른 목소리로 한 문장 읽어 봐요")
                    },
                )
                ValueRow(
                    tr("Real-time call engine", "실시간 통화 엔진"),
                    label(LIVE_BACKEND_LABELS, liveBackend),
                    onClick = { choice = Choice.LIVE_BACKEND },
                    sub = tr(
                        "APIMaster hybrid (no extra key) · OpenAI Realtime · Gemini Live · a missing key falls back to the next one",
                        "APIMaster 하이브리드(추가 키 없음) · OpenAI 리얼타임 · Gemini Live · 고른 엔진 키가 없으면 다음 엔진으로 이어서 통화해요",
                    ),
                )
                ValueRow(
                    tr("OpenAI Realtime model", "OpenAI 리얼타임 모델"),
                    label(LIVE_MODEL_LABELS, liveRealtimeModel),
                    onClick = { choice = Choice.LIVE_MODEL },
                    sub = tr(
                        "Used when the call runs on OpenAI Realtime · mini is ~3x cheaper with ~0.3 s barge-in",
                        "OpenAI 리얼타임으로 통화할 때 쓰는 모델 · mini가 약 3배 싸고 끼어들기 0.3초대예요",
                    ),
                )
                ValueRow(
                    tr("Real-time call voice", "실시간 통화 목소리"),
                    com.phoneuse.voice.LiveVoices.label(liveVoice),
                    onClick = { choice = Choice.LIVE_VOICE },
                    sub = if (liveKey.isNotBlank()) {
                        tr("The voice Daisy answers in on a call", "통화에서 데이지가 말하는 목소리예요")
                    } else {
                        tr("Used once the Gemini Live key is in", "Gemini Live 키를 넣으면 이 목소리로 말해요")
                    },
                )
                SubRow(
                    tr("Gemini Live API key", "Gemini Live API 키"),
                    if (liveKey.isNotBlank()) {
                        if (com.phoneuse.voice.LiveKeys.count(liveKey) > 1) {
                            tr(
                                "${com.phoneuse.voice.LiveKeys.count(liveKey)} keys · rotates when one runs out",
                                "키 ${com.phoneuse.voice.LiveKeys.count(liveKey)}개 · 한도가 차면 다음 키로",
                            )
                        } else {
                            tr("Saved · calls answer in about half a second", "저장됨 · 통화가 0.5초대에 답해요")
                        }
                    } else {
                        tr("Optional · a Google AI Studio key turns calls real-time", "선택 · 구글 AI 스튜디오 키를 넣으면 통화가 실시간이 돼요")
                    },
                    onClick = { liveDialog = true },
                )
            }

            Section(tr("Image & video", "그림·영상 만들기"))
            Group {
                val imgModel = com.phoneuse.media.ImageModels.of(genImageModel)
                ValueRow(
                    tr("Image model", "이미지 생성 모델"),
                    imgModel.label,
                    onClick = { choice = Choice.GEN_IMAGE_MODEL },
                    first = true,
                    sub = if (imgModel.free) {
                        tr("Free · Sana · one per 45 s · up to 768 px · small watermark", "무료 · Sana · 45초에 1장 · 최대 768px · 작은 워터마크")
                    } else if (imgModel.provider == com.phoneuse.media.GenProvider.GEMINI) {
                        tr("Free tier limit 0 (HTTP 429) · needs a Gemini key with billing", "무료 등급 한도 0(HTTP 429) · 유료 결제를 켠 Gemini 키 필요")
                    } else {
                        tr("Paid per image · needs an APIMaster key allowed for this model (current token: 403)", "장당 유료 · 이 모델이 허용된 APIMaster 키 필요(지금 토큰 403)")
                    },
                    dot = if (imgModel.free) c.success else c.accentText,
                )
                val vidModel = com.phoneuse.media.VideoModels.of(genVideoModel)
                ValueRow(
                    tr("Video model", "영상 생성 모델"),
                    vidModel.label,
                    onClick = { choice = Choice.GEN_VIDEO_MODEL },
                    sub = if (vidModel.id == com.phoneuse.media.VideoModels.AUTO) {
                        tr("No free route — Veo 404 · omni 429 limit 0 · APIMaster 403", "무료 경로 없음 — Veo 404 · Omni 429 한도 0 · APIMaster 403")
                    } else if (vidModel.provider == com.phoneuse.media.GenProvider.GEMINI) {
                        tr("Free tier limit 0 (HTTP 429) · needs a Gemini key with billing", "무료 등급 한도 0(HTTP 429) · 유료 결제를 켠 Gemini 키 필요")
                    } else {
                        tr("Paid per second · needs an APIMaster key allowed for this model (current token: 403)", "초당 유료 · 이 모델이 허용된 APIMaster 키 필요(지금 토큰 403)")
                    },
                    dot = c.accentText,
                )
                SubRow(
                    tr("Generation status", "생성 상태"),
                    tr("Free image ready (Pollinations Sana) · video: no free route · tap for what was measured", "무료 그림 사용 가능(Pollinations Sana) · 영상 무료 경로 없음 · 탭하면 실측 내용"),
                    onClick = { genStatusOpen = true },
                )
            }

            Section(tr("Privacy", "개인정보"))
            Group {
                ValueRow(tr("Screen content sent to the model", "모델에 보내는 화면 내용"), label(SCREEN_LABELS, screenshotMode), onClick = { choice = Choice.SCREEN }, first = true)
                SubRow(
                    tr("Vault", "금고"),
                    if (vaultCount > 0) tr("$vaultCount saved · sign-ins, cards, secrets", "${vaultCount}개 저장됨 · 로그인·카드·비밀값") else tr("Sign-ins and cards Daisy fills in for you", "데이지가 대신 채워 넣는 로그인·카드"),
                    onClick = onOpenVault,
                )
                SwitchRow(UnderstandText.TITLE, UnderstandText.subtitle(account.mode), understand) { v ->
                    scope.launch { UnderstandScheduler.setEnabled(context, v) }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable(role = Role.Button, enabled = !exporting) {
                            exporting = true
                            scope.launch {
                                val message = try {
                                    tr("Saved to Downloads · ${onExport()}", "다운로드 폴더에 저장했어요 · ${onExport()}")
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    tr("Couldn't export", "내보내지 못했어요")
                                } finally {
                                    exporting = false
                                }
                                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("Export chats", "대화 내보내기"), Modifier.weight(1f), fontSize = 15.sp, color = c.text)
                    Text(if (exporting) tr("Saving…", "저장 중…") else "JSON ›", fontSize = 13.5.sp, color = c.textSub)
                }
                RowDivider(false)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable(role = Role.Button) { deleteAllDialog = true }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("Delete all chats and memory", "모든 대화와 기억 삭제"), fontSize = 15.sp, color = c.danger)
                }
            }

            Section(tr("About", "정보"))
            Group {
                // The version, the update button and what it is doing, as one block; the update card carries the
                // version number, so there is no separate "버전" row above it any more.
                UpdateCard(
                    http = http,
                    scope = scope,
                    resumeTick = resumeTick,
                    first = true,
                    autoUpdate = autoUpdate,
                    onAutoUpdate = { v -> scope.launch { settings.setAutoUpdate(v) } },
                )
                SubRow(tr("Open-source licenses", "오픈소스 라이선스"), tr("Libraries bundled in this app", "이 앱에 들어 있는 라이브러리"), onClick = { licensesOpen = true })
            }
        }
    }


    if (aiSheet) {
        AiChoiceSheet(onDismiss = { aiSheet = false }) {

        // An OpenAI-compatible server has no default to follow: until one is picked there is nothing to show.
        val modelValue = when {
            model.isBlank() -> tr("Choose", "골라 주세요")
            modelAuto && account.mode != AuthMode.COMPATIBLE -> tr("Auto · ", "자동 · ") + modelDisplayName(model)
            else -> modelDisplayName(model)
        }
        ValueRow(tr("Model", "모델 선택"), modelValue, onClick = onOpenModelSheet, first = true)
        if (ModelProviders.supportsFast(account.mode)) SwitchRow(FAST_MODE_LABEL, tr("Faster answers, uses your plan or credits faster", "답이 빨라지고 요금제나 크레딧을 더 빨리 써요"), fast) { v -> scope.launch { settings.setFastMode(v) } }
        ValueRow(REASONING_EFFORT_LABEL, effortLabel(effort), onClick = onOpenEffortSheet)
        SwitchRow(
            tr("Supervisor harness", "지휘 하네스"),
            tr(
                "A stronger model plans a long task once, steps in when the fast model gets stuck, and checks the finish",
                "강한 모델이 긴 작업을 한 번 계획하고, 빠른 모델이 헤매면 개입하고, 마무리를 검증해요",
            ),
            harnessOn,
        ) { v -> scope.launch { settings.setHarnessOn(v) } }
        ValueRow(
            tr("Supervisor model", "상위 지휘 모델"),
            if (supervisor.isBlank()) tr("Same model, higher reasoning", "같은 모델 · 추론만 높임") else supervisor,
            onClick = { choice = Choice.SUPERVISOR },
            enabled = harnessOn,
        )
        ValueRow(
            tr("Supervisor reasoning", "지휘관 추론 수준"),
            SUPERVISOR_EFFORT_LABELS.first { it.first == supervisorEffort }.second,
            onClick = { choice = Choice.SUPERVISOR_EFFORT },
            enabled = harnessOn,
        )
        SwitchRow(tr("Web search", "웹 검색"), tr("Looks things up on the web when needed and shows sources", "필요하면 웹에서 찾아보고 출처를 보여줘요"), webSearch) { v -> scope.launch { settings.setWebSearch(v) } }
        SubRow(tr("Tone and name", "말투와 호칭"), styleSummary(memory.personalization), onClick = { styleDialog = true })
        SubRow(
            tr("Tell me about you", "나에 대해 알려주기"),
            memory.personalization.about.trim().ifEmpty { tr("Job, where you live, interests", "직업, 사는 곳, 관심사") },
            onClick = { aboutDialog = true },
        )

        }
    }

    if (pairingOpen) {
        WirelessPairingDialog(onDismiss = { pairingOpen = false })
    }

    if (floatingGuide) {
        AlertDialog(
            onDismissRequest = { floatingGuide = false },
            containerColor = c.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text(tr("Turn on accessibility first", "접근성 서비스를 먼저 켜 주세요"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
            text = {
                Text(
                    tr(
                        "The button sits on the accessibility service, which also draws over other apps. Switch Daisy on in Accessibility, and the button appears right away.",
                        "플로팅 버튼은 접근성이 켜져 있어야 다른 앱 위에 떠요. 설정에서 데이지 접근성을 켜면 바로 나타나요.",
                    ),
                    fontSize = 14.sp, color = c.text2, lineHeight = 21.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    floatingGuide = false
                    Permissions.open(context, PermissionKey.ACCESSIBILITY)
                }) { Text(tr("Open accessibility settings", "접근성 설정 열기"), color = c.accentText) }
            },
            dismissButton = {
                TextButton(onClick = { floatingGuide = false }) { Text(tr("Close", "닫기"), color = c.text) }
            },
        )
    }

    if (hotwordGuide) {
        AlertDialog(
            onDismissRequest = { hotwordGuide = false },
            containerColor = c.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text(tr("Listening for \"${Hotword.SPOKEN_EN}\"", "\"${Hotword.SPOKEN}\"를 듣고 있어요"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
            text = {
                Text(
                    tr(
                        "Say 데이지야 followed by a command, or speak within 7 seconds. With background commands off, the floating sheet opens instead. Turn off the wake word in settings or the notification to stop listening. After restart, open the app once.",
                        "“데이지야” 뒤에 명령을 이어 말하거나 7초 안에 말씀하세요. 백그라운드 음성 명령을 끄면 입력창이 열려요. 듣기를 중지하려면 설정에서 호출어를 끄거나 알림에서 끄기를 누르세요. 재부팅 후에는 앱을 한 번 열어 주세요.",
                    ),
                    fontSize = 14.sp, color = c.text2, lineHeight = 21.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { hotwordGuide = false }) { Text(tr("OK", "확인"), color = c.accentText) }
            },
            dismissButton = {
                TextButton(onClick = {
                    hotwordGuide = false
                    Permissions.open(context, PermissionKey.BATTERY)
                }) { Text(tr("Keep it alive", "배터리 최적화 해제"), color = c.text) }
            },
        )
    }

    if (themeDialog) {
        AlertDialog(
            onDismissRequest = { themeDialog = false },
            containerColor = c.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text(tr("Theme", "테마"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
            text = {
                Column {
                    for ((mode, label) in THEME_OPTIONS) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .selectable(selected = mode == theme, role = Role.RadioButton) {
                                    scope.launch { settings.setThemeMode(mode) }
                                    themeDialog = false
                                }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PuRadio(mode == theme)
                            Spacer(Modifier.width(12.dp))
                            Text(label, fontSize = 15.sp, color = c.text)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { themeDialog = false }) { Text(tr("Close", "닫기"), color = c.text) }
            },
        )
    }
    if (genStatusOpen) {
        AlertDialog(
            onDismissRequest = { genStatusOpen = false },
            containerColor = c.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text(tr("Generation status", "그림·영상 생성 상태"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        tr(
                            "Measured with this phone's keys (2026-12-26):\n\n" +
                                "• Free image — Pollinations Sana (no key): works. Up to 768 px, one picture per 45 seconds per network, small pollinations.ai watermark.\n" +
                                "• Gemini image models (Nano Banana 2 / 2 Lite / Pro / 3) — all 3 Gemini keys answer HTTP 429 'Free Tier limit 0'. Needs a key with billing on.\n" +
                                "• Gemini video — no Veo model is listed (HTTP 404); gemini-omni video answers HTTP 429 limit 0.\n" +
                                "• APIMaster token — no access to any image (Nano Banana, GPT Image) or video (Seedance, Veo) model: HTTP 403.\n\n" +
                                "So pictures can be made for free now; video needs a paid key picked above.",
                            "이 폰의 키로 실측한 결과예요 (2026-12-26):\n\n" +
                                "• 무료 그림 — Pollinations Sana(키 없음): 동작. 최대 768px, 네트워크당 45초에 1장, 작은 pollinations.ai 워터마크.\n" +
                                "• Gemini 이미지 모델(Nano Banana 2 / 2 Lite / Pro / 3) — Gemini 키 3개 모두 HTTP 429 'Free Tier limit 0'. 유료 결제를 켠 키가 필요해요.\n" +
                                "• Gemini 영상 — Veo 모델이 목록에 없음(HTTP 404), gemini-omni 영상은 HTTP 429 한도 0.\n" +
                                "• APIMaster 토큰 — 이미지(Nano Banana, GPT Image)·영상(Seedance, Veo) 모두 권한 없음(HTTP 403).\n\n" +
                                "정리: 그림은 지금 무료로 만들 수 있고, 영상은 위에서 유료 키를 골라야 해요.",
                        ),
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        color = c.text2,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { genStatusOpen = false }) { Text(tr("Close", "닫기"), color = c.accentText) }
            },
        )
    }
    choice?.let { open ->
        val close = { choice = null }
        when (open) {
            Choice.RETENTION -> ChoiceDialog(
                tr("Keep chat history", "대화 기록 보관"), RETENTION_LABELS, retention, close,
                note = tr("Chats older than this, counted from the last message, are cleared every day. Deleted chats can't be restored.", "마지막 대화 뒤로 이 기간이 지난 대화는 매일 정리돼요. 지운 대화는 되돌릴 수 없어요."),
            ) { v ->
                scope.launch {
                    val shorter = v > 0 && (retention <= 0 || v < retention)
                    val count = if (shorter) countExpired(v) else 0
                    if (count > 0) shorten = v to count else settings.setRetentionDays(v)
                }
            }
            Choice.ASSIST -> ChoiceDialog(
                tr("Press and hold side button", "측면 버튼 길게 누르기"), ASSIST_LABELS, assistAction, close,
                note = tr("‘Ideas for this screen’ sends the text on screen to a light model, which suggests things to do. Nothing happens before you press.", "‘이 화면으로 할 일’은 지금 화면의 글자를 가벼운 모델에 보내 할 만한 일을 골라 줘요. 누르기 전에는 아무것도 하지 않아요."),
            ) { v -> scope.launch { settings.setAssistAction(v) } }
            Choice.SPEED -> ChoiceDialog(
                tr("Control speed", "조작 속도"), SPEED_LABELS, speed, close,
                note = tr("How long it waits for the screen to change. If it keeps mis-tapping on a slow phone or app, try ‘Slow’.", "화면이 바뀌기를 기다리는 시간이에요. 느린 폰이나 앱에서 자꾸 헛누르면 ‘천천히’로 바꿔 보세요."),
            ) { v -> scope.launch { settings.setControlSpeed(v) } }
            Choice.SUMMARY -> ChoiceDialog(
                tr("Daily summary", "오늘 요약 받기"), SUMMARY_OPTIONS.map { it to summaryLabel(it) }, summaryMinute, close,
                note = tr("Counts the day's notifications as replies, money and parcels.", "하루 동안 온 알림을 답장 필요 · 돈 · 택배로 세어 알려줘요."),
            ) { v -> scope.launch { settings.setSummaryMinute(v) } }
            Choice.QUIET -> ChoiceDialog(
                tr("Quiet hours", "방해하지 않는 시간"), QUIET_OPTIONS.map { it to quietLabel(it) }, if (quiet.on) quiet else QUIET_OPTIONS.first(), close,
                note = tr("During this time, Daisy notifications arrive without sound or vibration.", "이 시간에는 데이지 알림이 소리와 진동 없이 와요."),
            ) { v -> scope.launch { settings.setQuietHours(v) } }
            Choice.FONT -> ChoiceDialog(tr("Text size", "글자 크기"), FONT_LABELS, fontSize, close) { v -> scope.launch { settings.setFontSize(v) } }
            Choice.UNFOLDED -> ChoiceDialog(tr("On the unfolded screen", "펼친 화면에서"), UNFOLDED_LABELS, unfolded, close) { v -> scope.launch { settings.setUnfoldedLayout(v) } }
            Choice.VOICE -> ChoiceDialog(tr("Speak by voice", "음성으로 말하기"), VOICE_LABELS, voice, close) { v -> scope.launch { settings.setVoiceLanguage(v) } }
            Choice.DAISY_VOICE -> ChoiceDialog(
                tr("Daisy voice", "데이지 목소리"),
                DAISY_VOICE_LABELS,
                daisyVoice,
                close,
                note = tr(
                    "The natural Korean voices of Gemini 3.8 Flash TTS — picking one reads a sentence right away. Phone voice is the offline TTS of this phone (its best Korean voice is chosen for you).",
                    "Gemini 3.8 Flash TTS의 자연스러운 한국어 목소리예요 · 고르면 한 문장을 바로 들려줘요. ‘기기 기본 음성’은 인터넷 없이 이 폰의 TTS로 말해요(엔진에서 가장 좋은 한국어 목소리를 골라요).",
                ),
            ) { v ->
                scope.launch {
                    settings.setDaisyVoice(v)
                    voicePreviewing = true
                    voiceNote = tr("Playing…", "재생 중…")
                    voiceNote = runCatching { com.phoneuse.app.ReadAloud.preview(context) }
                        .getOrElse { tr("Could not play: ${it.message}", "재생하지 못했어요: ${it.message}") }
                    voicePreviewing = false
                }
            }
            Choice.GEN_IMAGE_MODEL -> ChoiceDialog(
                tr("Image model", "이미지 생성 모델"),
                GEN_IMAGE_LABELS,
                genImageModel,
                close,
                note = tr(
                    "Free: Pollinations Sana — no key, one picture per 45 seconds per network, up to 768 px, a small watermark. " +
                        "Gemini image models answer HTTP 429 'Free Tier limit 0' with the free keys, so they need a Gemini key with billing on. " +
                        "APIMaster models are billed per image (Nano Banana 3 1K from \$0.0111) and the current token has no access (HTTP 403).",
                    "무료는 Pollinations Sana예요 — 키 없음, 네트워크당 45초에 1장, 최대 768px, 작은 워터마크. " +
                        "Gemini 이미지 모델은 무료 키로는 HTTP 429 'Free Tier limit 0'이라 유료 결제를 켠 Gemini 키가 필요해요. " +
                        "APIMaster 모델은 장당 과금(Nano Banana 3 1K \$0.0111부터)이고 지금 토큰은 권한이 없어요(HTTP 403).",
                ),
            ) { v -> scope.launch { settings.setGenImageModel(v) } }
            Choice.GEN_VIDEO_MODEL -> ChoiceDialog(
                tr("Video model", "영상 생성 모델"),
                GEN_VIDEO_LABELS,
                genVideoModel,
                close,
                note = tr(
                    "No free video route is open with the keys on this phone: Gemini lists no Veo (HTTP 404), gemini-omni answers 429 limit 0, and the APIMaster token has no access to Seedance or Veo (HTTP 403). " +
                        "A paid model runs only after you pick it here — APIMaster bills per generated second (Seedance 2.0 Mini from \$0.0378/s).",
                    "지금 폰의 키로는 무료 영상 경로가 열려 있지 않아요 — Gemini에 Veo 없음(HTTP 404), gemini-omni 429 한도 0, APIMaster 토큰은 Seedance·Veo 권한 없음(HTTP 403). " +
                        "유료 모델은 여기서 고를 때만 써요 — APIMaster는 생성된 초당 과금(Seedance 2.0 Mini \$0.0378/초부터).",
                ),
            ) { v -> scope.launch { settings.setGenVideoModel(v) } }
            Choice.LIVE_BACKEND -> ChoiceDialog(
                tr("Real-time call engine", "실시간 통화 엔진"),
                LIVE_BACKEND_LABELS,
                liveBackend,
                close,
                note = tr(
                    "APIMaster hybrid (the default): continuous speech recognition, Daisy's own agent works the phone on the background virtual display, and the voice speaks sentence by sentence the moment each sentence is written — no extra key. OpenAI Realtime uses the OpenAI API key from Settings › Model (gpt-realtime-2.1-mini by default). Gemini Live uses the Gemini Live API key below with up to three keys rotating. Any choice whose key is missing falls back to the first engine that has one.",
                    "APIMaster 하이브리드(기본): 연속 음성 인식 → 데이지 에이전트가 백그라운드 가상화면에서 처리 → 문장 단위로 바로 말해요. 추가 키가 없어요. OpenAI 리얼타임은 설정 › 모델의 OpenAI API 키를 쓰고(기본 gpt-realtime-2.1-mini), Gemini Live는 아래 Gemini Live API 키를 최대 3개까지 돌려 써요. 고른 엔진의 키가 없으면 키가 있는 첫 엔진으로 이어서 통화해요.",
                ),
            ) { v -> scope.launch { settings.setLiveBackend(v) } }
            Choice.LIVE_MODEL -> ChoiceDialog(
                tr("OpenAI Realtime model", "OpenAI 리얼타임 모델"),
                LIVE_MODEL_LABELS,
                liveRealtimeModel,
                close,
                note = tr(
                    "gpt-realtime-2.1-mini: audio $10 / $20 per 1M tokens, image $0.80 — the default. gpt-realtime-2.1: audio $32 / $64, image $5 — the full model.",
                    "gpt-realtime-2.1-mini는 오디오 $10/$20, 이미지 $0.80(/1M)으로 기본값이고, gpt-realtime-2.1은 오디오 $32/$64, 이미지 $5의 고성능 모델이에요.",
                ),
            ) { v -> scope.launch { settings.setLiveRealtimeModel(v) } }
            Choice.LIVE_VOICE -> ChoiceDialog(
                tr("Real-time call voice", "실시간 통화 목소리"),
                LIVE_VOICE_LABELS,
                liveVoice,
                close,
                note = tr(
                    "Each voice is Google's own for the live call; the call keeps your tone and rules from above.",
                    "구글 실시간 통화의 목소리예요. 위에서 정한 말투와 지침은 그대로 따라요.",
                ),
            ) { v -> scope.launch { settings.setLiveVoice(v) } }
            Choice.STT_MODEL -> ChoiceDialog(
                tr("AI speech model", "AI 음성 인식 모델"),
                STT_LABELS,
                sttModel,
                close,
                note = tr(
                    "The microphone's audio goes to the transcription endpoint with language=ko and the names you say.",
                    "마이크 소리를 한국어(language=ko)와 이름 힌트와 함께 치퍼 인퍼런스로 보내 받아 적어요.",
                ),
            ) { v -> scope.launch { settings.setSttModel(v) } }
            Choice.SCREEN -> ChoiceDialog(
                tr("Screen content sent to the model", "모델에 보내는 화면 내용"), SCREEN_LABELS, screenshotMode, close,
                note = tr("‘Auto’ and ‘Always on’ both send a screenshot at every step, so the model sees the picture with the element list; the model can also ask to see it. ‘Off’ sends none.", "‘자동’과 ‘항상 켜짐’ 모두 매 단계 화면 캡처를 요소 목록과 함께 보내요. 모델이 직접 보기를 요청할 수도 있어요. ‘끄기’는 캡처를 전혀 보내지 않아요."),
            ) { v -> scope.launch { settings.setScreenshotMode(v) } }
            Choice.SUPERVISOR -> ChoiceDialog(
                tr("Supervisor model", "상위 지휘 모델"),
                supervisorOptions(account.mode, model).let { opts ->
                    // A model saved for another provider is still shown (and can be kept).
                    if (supervisor.isNotBlank() && opts.none { it.first == supervisor }) {
                        opts + (supervisor to supervisor)
                    } else {
                        opts
                    }
                },
                supervisor, close,
                note = tr(
                    "The strong model that plans a long task once, steps in when the fast model is stuck and checks the finish. ‘Same model’ needs no other subscription: it only asks that model for more reasoning.",
                    "긴 작업을 한 번 계획하고, 빠른 모델이 막히면 개입하며, 마무리를 확인하는 강한 모델이에요. ‘같은 모델’은 다른 구독 없이 그 모델에 더 깊은 추론만 요청해요.",
                ),
            ) { v -> scope.launch { settings.setSupervisorModel(v) } }
            Choice.SUPERVISOR_EFFORT -> ChoiceDialog(
                tr("Supervisor reasoning", "지휘관 추론 수준"), SUPERVISOR_EFFORT_LABELS, supervisorEffort, close,
                note = tr(
                    "How hard the supervisor thinks. The plan and the final check run at the chosen level; getting the worker unstuck runs one level higher (XHIGH at least), and re-planning after repeated failures runs at MAX.",
                    "지휘 모델이 얼마나 깊게 생각할지예요. 계획과 최종 검증은 고른 수준으로, 구출은 한 단계 높게(XHIGH 이상), 반복 실패 뒤 재계획은 MAX로 돌려요.",
                ),
            ) { v -> scope.launch { settings.setSupervisorEffort(v) } }
        }
    }
    shorten?.let { (days, count) ->
        AlertDialog(
            onDismissRequest = { shorten = null },
            containerColor = c.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text(tr("Delete $count chats?", "대화 ${count}개를 지울까요?"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
            text = {
                Text(
                    tr("Shortening the retention to ‘${label(RETENTION_LABELS, days)}’ deletes $count older chats right away. This can't be undone.", "보관 기간을 ‘${label(RETENTION_LABELS, days)}’로 줄이면 그보다 오래된 대화 ${count}개가 바로 지워져요. 되돌릴 수 없어요."),
                    fontSize = 14.sp, lineHeight = 20.sp, color = c.textSub,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    shorten = null
                    scope.launch { settings.setRetentionDays(days) }
                }) { Text(tr("Delete and change", "지우고 바꾸기"), color = c.danger, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
            },
            dismissButton = {
                TextButton(onClick = { shorten = null }) { Text(tr("Cancel", "취소"), color = c.text, fontSize = 15.sp) }
            },
        )
    }
    if (deleteAllDialog) {
        DeleteDialog(
            title = tr("Delete all chats and memory?", "모든 대화와 기억을 지울까요?"),
            body = tr("Saved chats and messages, memories, app tips, 'About me', notification history, routines and usage will all be deleted. ", "저장된 대화와 메시지, 기억, 앱 조작 요령, '나에 대해', 알림 기록, 루틴과 사용량이 전부 지워져요. ") +
                tr("This can't be undone. Sign-ins for connected services stay (you can disconnect them on the Connections screen).", "되돌릴 수 없어요. 연결한 서비스의 로그인은 남아요(연결 화면에서 끊을 수 있어요)."),
            confirm = tr("Delete all", "모두 삭제"),
            onConfirm = {
                deleteAllDialog = false
                scope.launch {
                    val line = onDeleteAll()
                    Toast.makeText(context, line, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { deleteAllDialog = false },
        )
    }
    if (styleDialog) {
        StyleDialog(memory.personalization, onSave = { p -> scope.launch { settings.setPersonalization(p) } }, onDismiss = { styleDialog = false })
    }
    if (pcDialog) {
        PcRemoteDialog(
            initialUrl = pcUrl,
            initialToken = pcToken,
            initialAuto = pcAuto,
            initialTopic = pcTopic,
            onSave = { url, token, auto, topic ->
                scope.launch {
                    settings.setPcRemoteUrl(url)
                    settings.setPcRemoteToken(token)
                    settings.setPcAutoDiscover(auto)
                    settings.setPcRemoteTopic(topic)
                }
            },
            onDismiss = { pcDialog = false },
        )
    }
    if (liveDialog) {
        LiveKeyDialog(
            initial = liveKey,
            onSave = { v -> scope.launch { settings.setLiveApiKey(v) } },
            onDismiss = { liveDialog = false },
        )
    }
    if (pinDialog) {
        LockPinDialog(
            saved = devicePin.isNotBlank(),
            onSave = { v ->
                scope.launch {
                    settings.setDevicePin(v)
                    // Saving a PIN is the user saying yes to the unlock; clearing it turns the switch off too.
                    settings.setAutoUnlock(v.isNotBlank())
                }
            },
            onDismiss = { pinDialog = false },
        )
    }
    if (jevDialog) {
        JevKeyDialog(
            initial = jevKey,
            onSave = { v -> scope.launch { settings.setTypesafeApiKey(v) } },
            onDismiss = { jevDialog = false },
        )
    }
    if (aboutDialog) {
        AboutDialog(memory.personalization.about, onSave = { text ->
            scope.launch { settings.setPersonalization(memory.personalization.copy(about = text)) }
        }, onDismiss = { aboutDialog = false })
    }
}

/** What the settings screen shows and changes about memory and personalization. */
data class MemorySettings(
    val enabled: Boolean = true,
    val autoRemember: Boolean = true,
    val count: Int = 0,
    val personalization: Personalization = Personalization(),
)

/** Board Settings' sub line, e.g. "‘지민님’ · 존댓말 · 짧게". */
fun styleSummary(p: Personalization): String =
    listOfNotNull(
        p.callName.trim().takeIf { it.isNotEmpty() }?.let { "‘$it’" },
        if (p.polite) tr("Formal", "존댓말") else tr("Casual", "반말"),
        p.length.label,
    ).joinToString(" · ")

/**
 * A line that only says what is happening (the wake word's state): no chevron, and the value is allowed a second
 * line, because "음성 인식기 오류: Google · network" is the useful part and must not be cut off.
 */
@Composable
private fun StatusRow(title: String, value: String, dot: Color?, onClick: () -> Unit) {
    val c = pu
    RowDivider(false)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(dot))
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.5.sp, lineHeight = 20.sp, color = c.text)
            Text(value, fontSize = 12.5.sp, lineHeight = 17.sp, color = c.textSub, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Shizuku's row in Settings (v0.0.79): its state and the one tap that moves it forward — allow Daisy in Shizuku's
 * dialog, open Shizuku to start it, or its download page when it is not installed. While it is running and allowed
 * the background display runs through it instead of the app's own wireless-debugging connection.
 */
@Composable
private fun ShizukuRow(first: Boolean = false) {
    val c = pu
    val context = LocalContext.current
    var state by remember { mutableStateOf(com.phoneuse.virtual.ShizukuLink.state(context)) }
    val lifecycle = LocalActivity.current as? LifecycleOwner
    DisposableEffect(lifecycle) {
        // Shizuku's dialog and the Shizuku app are other screens: read the state again when we come back, and when
        // the permission answer arrives.
        val answer = rikka.shizuku.Shizuku.OnRequestPermissionResultListener { _, _ ->
            com.phoneuse.virtual.ShizukuLink.invalidate()
            state = com.phoneuse.virtual.ShizukuLink.state(context)
        }
        runCatching { rikka.shizuku.Shizuku.addRequestPermissionResultListener(answer) }
        val binderUp = rikka.shizuku.Shizuku.OnBinderReceivedListener {
            com.phoneuse.virtual.ShizukuLink.invalidate()
            state = com.phoneuse.virtual.ShizukuLink.state(context)
        }
        val binderDown = rikka.shizuku.Shizuku.OnBinderDeadListener {
            com.phoneuse.virtual.ShizukuLink.invalidate()
            state = com.phoneuse.virtual.ShizukuLink.state(context)
        }
        runCatching {
            rikka.shizuku.Shizuku.addBinderReceivedListener(binderUp)
            rikka.shizuku.Shizuku.addBinderDeadListener(binderDown)
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                com.phoneuse.virtual.ShizukuLink.invalidate()
                state = com.phoneuse.virtual.ShizukuLink.state(context)
            }
        }
        lifecycle?.lifecycle?.addObserver(observer)
        onDispose {
            runCatching { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(answer) }
            runCatching {
                rikka.shizuku.Shizuku.removeBinderReceivedListener(binderUp)
                rikka.shizuku.Shizuku.removeBinderDeadListener(binderDown)
            }
            lifecycle?.lifecycle?.removeObserver(observer)
        }
    }
    val (sub, action, dot) = when (state) {
        com.phoneuse.virtual.ShizukuState.READY -> Triple(
            tr("Connected · runs the background display", "연결됨 · 시주쿠로 백그라운드 화면 실행"),
            tr("Open", "열기"),
            c.success,
        )
        com.phoneuse.virtual.ShizukuState.PERMISSION_DENIED -> Triple(
            tr("Needs Shizuku permission · tap to allow", "데이지 시주쿠 권한 필요 · 눌러서 허용"),
            tr("Allow", "허용"),
            c.accentText,
        )
        com.phoneuse.virtual.ShizukuState.NOT_RUNNING -> Triple(
            tr("Not running · tap to open Shizuku", "시주쿠 꺼짐 · 눌러서 열어 실행"),
            tr("Open", "열기"),
            c.accentText,
        )
        com.phoneuse.virtual.ShizukuState.NOT_INSTALLED -> Triple(
            tr("Not installed · tap to install", "없음 · 설치하면 무선 디버깅 없이 동작"),
            tr("Install", "설치"),
            c.textSub,
        )
    }
    ValueRow(
        tr("Shizuku shell", "시주쿠(Shizuku) 셸"),
        action,
        onClick = {
            when (state) {
                com.phoneuse.virtual.ShizukuState.READY,
                com.phoneuse.virtual.ShizukuState.NOT_RUNNING -> {
                    if (!com.phoneuse.virtual.ShizukuLink.openApp(context)) {
                        Toast.makeText(context, tr("Couldn't open Shizuku", "시주쿠를 열 수 없어요"), Toast.LENGTH_SHORT).show()
                    }
                }
                com.phoneuse.virtual.ShizukuState.PERMISSION_DENIED -> {
                    com.phoneuse.virtual.ShizukuLink.invalidate()
                    // v0.0.80: ask in Shizuku's dialog while it can still be shown; after a permanent denial the
                    // Shizuku app's own permission switch is the only way, so it opens there instead.
                    if (com.phoneuse.virtual.ShizukuLink.requestOrOpen(context) == com.phoneuse.virtual.ShizukuStep.REQUEST_PERMISSION) {
                        Toast.makeText(
                            context,
                            tr("Allow Daisy in the Shizuku dialog", "시주쿠 창에서 데이지를 허용해 주세요"),
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        Toast.makeText(
                            context,
                            tr("Turn on Daisy's permission in the Shizuku app", "시주쿠 앱에서 데이지 권한을 허용해 주세요"),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
                com.phoneuse.virtual.ShizukuState.NOT_INSTALLED -> com.phoneuse.virtual.ShizukuLink.openDownloadPage(context)
            }
        },
        first = first,
        sub = sub,
        dot = dot,
    )
}

@Composable
private fun SubRow(title: String, sub: String, onClick: () -> Unit, first: Boolean = false) {
    val c = pu
    RowDivider(first)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.5.sp, lineHeight = 20.sp, letterSpacing = (-0.15).sp, color = c.text)
            Text(sub, fontSize = 12.5.sp, lineHeight = 17.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Icon(PuIcons.ChevronRight, null, tint = c.textSub.copy(alpha = 0.7f), modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun DialogField(value: String, onChange: (String) -> Unit, placeholder: String, minHeight: Dp, singleLine: Boolean, label: String) {
    val c = pu
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .clip(shape)
            .border(1.dp, c.inputBorder, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        if (value.isEmpty()) Text(placeholder, fontSize = 15.sp, color = c.textSub)
        BasicTextField(
            value,
            onChange,
            singleLine = singleLine,
            textStyle = TextStyle(fontFamily = PlexSans, fontSize = 15.sp, lineHeight = 22.sp, color = c.text),
            cursorBrush = SolidColor(c.accent),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        )
    }
}

@Composable
private fun StyleDialog(initial: Personalization, onSave: (Personalization) -> Unit, onDismiss: () -> Unit) {
    val c = pu
    var name by rememberSaveable { mutableStateOf(initial.callName) }
    var polite by rememberSaveable { mutableStateOf(initial.polite) }
    var length by rememberSaveable { mutableStateOf(initial.length) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text(tr("Tone and name", "말투와 호칭"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("Name to call you", "부를 이름"), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textSub)
                DialogField(name, { name = it.take(30) }, tr("e.g. Alex", "예: 지민님"), 48.dp, singleLine = true, label = tr("Name to call you", "부를 이름"))
                Text(tr("Tone", "말투"), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textSub)
                Segmented(listOf(true to tr("Formal", "존댓말"), false to tr("Casual", "반말")), polite, { polite = it })
                Text(tr("Answer length", "답 길이"), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textSub)
                Segmented(AnswerLength.entries.map { it to it.label }, length, { length = it })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(initial.copy(callName = name.trim(), polite = polite, length = length))
                onDismiss()
            }) { Text(tr("Save", "저장"), color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = c.text, fontSize = 15.sp) }
        },
    )
}

/**
 * Settings › 화면과 음성 › Gemini Live API 키: the user's own Google AI Studio key. With it, a call runs over one
 * WebSocket in the model's own voice (a half-second turn); without it, the app's own voice is used as before.
 */
@Composable
private fun LiveKeyDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val c = pu
    var text by rememberSaveable { mutableStateOf(initial) }
    var shown by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text(tr("Gemini Live API key", "Gemini Live API 키"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr(
                        "Optional. A free key from Google AI Studio (aistudio.google.com) makes a call real-time: the model's own voice over one connection, answering in about half a second. Without it the call keeps the app's own voice and recognizer. The key is stored encrypted on this device. Several keys may be pasted here, separated by a comma or a new line: a call moves to the next one when a key runs out of quota.",
                        "선택이에요. 구글 AI 스튜디오(aistudio.google.com)에서 무료 키를 만들면 통화가 실시간이 돼요. 한 연결로 모델 목소리가 바로 오고 0.5초대에 답해요. 키가 없으면 지금처럼 앱 자체 음성·인식으로 통화해요. 키는 기기 안에 암호화해서 저장해요. AIza로 시작하는 키와 새 AQ. 키 둘 다 돼요. 여러 개는 쉼표나 줄바꿈으로 구분해 넣으면, 한 키의 한도가 차면 다음 키로 이어서 통화해요.",
                    ),
                    fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub,
                )
                DialogField(
                    if (shown) text else text.map { if (it == ' ' || it == '\n') it else '•' }.joinToString(""),
                    { text = it },
                    tr("AIza… or AQ.… (one per line)", "AIza… 또는 AQ.… (한 줄에 하나씩)"),
                    96.dp,
                    singleLine = false,
                    label = tr("Gemini Live API key", "Gemini Live API 키"),
                )
                if (com.phoneuse.voice.LiveKeys.invalid(text).isNotEmpty()) {
                    Text(
                        tr(
                            "That doesn't look like a Gemini API key: it should start with AIza or AQ. and be 20-200 characters with no spaces.",
                            "키 형식이 조금 달라요. AIza 또는 AQ.로 시작하는 20~200자 키여야 해요(공백 없음).",
                        ),
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = c.accentText,
                    )
                }
                Text(
                    if (com.phoneuse.voice.LiveKeys.count(text) > 1) {
                        tr(
                            "${com.phoneuse.voice.LiveKeys.count(text)} keys · used in this order",
                            "키 ${com.phoneuse.voice.LiveKeys.count(text)}개 · 이 순서로 써요",
                        )
                    } else {
                        tr("One key is enough to start", "키 하나면 충분해요")
                    },
                    fontSize = 11.5.sp,
                    color = c.textSub,
                )
                Text(
                    if (shown) tr("Hide", "가리기") else tr("Show", "보기"),
                    Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { shown = !shown }.padding(horizontal = 4.dp, vertical = 6.dp),
                    fontSize = 13.sp, color = c.textSub,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(cleanKey(text))
                onDismiss()
            }) { Text(tr("Save", "저장"), color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
        },
        dismissButton = {
            Row {
                if (initial.isNotBlank()) {
                    TextButton(onClick = {
                        onSave("")
                        onDismiss()
                    }) { Text(tr("Clear", "지우기"), color = c.danger, fontSize = 15.sp) }
                }
                TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = c.text, fontSize = 15.sp) }
            }
        },
    )
}

/**
 * Settings › 폰 조작 › TypeSafe API 키: the optional key for TypeSafe's own endpoint (images and boxes). Without it
 * the Jev assistant runs on the model server's key (CheaperInference), which the app already has.
 */
@Composable
private fun JevKeyDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val c = pu
    var text by rememberSaveable { mutableStateOf(initial) }
    var shown by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text(tr("TypeSafe API key", "TypeSafe API 키"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr(
                        "Optional. Jev already runs on the model server's key above; a TypeSafe key adds its own endpoint, which can also find elements on the screen. The key is stored encrypted on this device.",
                        "선택이에요. Jev는 위 모델 서버 키로 이미 동작해요. TypeSafe 키를 넣으면 TypeSafe 직접 연결로 바뀌고, 화면 요소 위치도 찾아요. 키는 기기 안에 암호화해서 저장해요.",
                    ),
                    fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub,
                )
                DialogField(
                    if (shown) text else text.map { if (it == ' ') ' ' else '•' }.joinToString(""),
                    { text = it },
                    "ts_…",
                    48.dp,
                    singleLine = true,
                    label = tr("TypeSafe API key", "TypeSafe API 키"),
                )
                Text(
                    if (shown) tr("Hide", "가리기") else tr("Show", "보기"),
                    Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { shown = !shown }.padding(horizontal = 4.dp, vertical = 6.dp),
                    fontSize = 13.sp, color = c.textSub,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(cleanKey(text))
                onDismiss()
            }) { Text(tr("Save", "저장"), color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
        },
        dismissButton = {
            Row {
                if (initial.isNotBlank()) {
                    TextButton(onClick = {
                        onSave("")
                        onDismiss()
                    }) { Text(tr("Clear", "지우기"), color = c.danger, fontSize = 15.sp) }
                }
                TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = c.text, fontSize = 15.sp) }
            }
        },
    )
}

/**
 * Settings › PC 원격제어 (Aside): the PC agent's tunnel address and token, with a live test.
 *
 * The same agent the PC remote PWA (gukiya123-ship-it/pc-remote) talks to: it publishes its trycloudflare address
 * to a private ntfy topic, so '자동 찾기' fills the address from there and a moved tunnel keeps working. The test
 * reads /health and shows the PC's name, the agent version and whether Aside is installed there.
 */
@Composable
private fun PcRemoteDialog(
    initialUrl: String,
    initialToken: String,
    initialAuto: Boolean,
    initialTopic: String = "",
    onSave: (url: String, token: String, auto: Boolean, topic: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = pu
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf(initialUrl) }
    var token by rememberSaveable { mutableStateOf(initialToken) }
    var auto by rememberSaveable { mutableStateOf(initialAuto) }
    var topic by rememberSaveable { mutableStateOf(initialTopic) }
    var shown by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusOk by remember { mutableStateOf(false) }

    fun probe() {
        if (busy) return
        busy = true
        status = null
        scope.launch {
            val config = PcRemoteConfig(url = url.trim(), token = token.trim(), autoDiscover = auto, topic = topic.trim())
            val remote = HttpPcRemote(config)
            val result = remote.health()
            statusOk = result.isSuccess
            status = result.fold(
                onSuccess = { h ->
                    // The address that answered, not one saved into the field: a saved address would win over the
                    // lookup and stop following the tunnel when it moves.
                    // v0.0.76: whether this call went over the PC's own network (same Wi-Fi) or the tunnel.
                    val at = remote.endpoint.removePrefix("https://") +
                        if (remote.onLan) tr(" (same Wi-Fi)", " (같은 와이파이)") else ""
                    tr("Connected", "연결됨") + " · " + at + " · " + h.summary()
                },
                onFailure = { e -> tr("Couldn't connect", "연결하지 못했어요") + " · " + (e.message ?: e.toString()) },
            )
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text(tr("PC remote", "PC 원격제어"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr(
                        "The agent (pc-agent.py) on the PC lets Daisy see that PC's screen and drive it herself — click, type, keys, windows, files, the browser, one command — while you keep using the phone. Longer jobs can also go to the PC's own Aside.",
                        "PC에서 도는 에이전트(pc-agent.py)가 있으면 데이지가 그 PC 화면을 직접 보고 클릭·입력·단축키·창·파일·브라우저·명령까지 바로 다뤄요. 폰은 그대로 쓸 수 있고, 긴 작업은 PC의 어사이드에 맡길 수도 있어요.",
                    ),
                    fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub,
                )
                Text(tr("Address", "주소 찾기"), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textSub)
                Segmented(
                    listOf(true to tr("Find it by itself (ntfy)", "자동으로 찾기 (ntfy)"), false to tr("Type the address", "주소 직접 입력")),
                    auto,
                    { auto = it },
                )
                DialogField(
                    url,
                    { url = it.take(300) },
                    tr("https://….trycloudflare.com", "https://….trycloudflare.com"),
                    48.dp,
                    singleLine = true,
                    label = tr("PC address", "PC 주소"),
                )
                Text(tr("Topic", "토픽"), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textSub)
                DialogField(
                    topic,
                    { topic = it.take(120) },
                    tr("Empty = this build's own topic", "비우면 이 빌드의 기본 토픽"),
                    48.dp,
                    singleLine = true,
                    label = tr("ntfy topic", "ntfy 토픽"),
                )
                Text(tr("Token", "토큰"), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textSub)
                DialogField(
                    if (shown) token else token.map { if (it == ' ') ' ' else '•' }.joinToString(""),
                    { token = it },
                    tr("Empty = the agent's default token", "비우면 에이전트 기본 토큰"),
                    48.dp,
                    singleLine = true,
                    label = tr("PC token", "PC 토큰"),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (shown) tr("Hide", "가리기") else tr("Show", "보기"),
                        Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { shown = !shown }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        fontSize = 13.sp, color = c.textSub,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        tr("Test connection", "연결 테스트"),
                        Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { probe() }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        fontSize = 13.sp, color = if (busy) c.textSub else c.accentText, fontWeight = FontWeight.SemiBold,
                    )
                    if (busy) {
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(Modifier.size(14.dp), color = c.accentText, strokeWidth = 2.dp)
                    }
                }
                status?.let {
                    Text(
                        it,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = if (statusOk) c.success else c.danger,
                    )
                }
                Text(
                    tr(
                        "The test only reads the agent's /health. Nothing is started on the PC.",
                        "테스트는 에이전트의 /health만 읽어요. PC에서 아무것도 실행하지 않아요.",
                    ),
                    fontSize = 11.5.sp, lineHeight = 16.sp, color = c.textSub,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(url.trim().trimEnd('/'), cleanKey(token), auto, topic.trim())
                onDismiss()
            }) { Text(tr("Save", "저장"), color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = c.text, fontSize = 15.sp) }
        },
    )
}

@Composable
private fun AboutDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val c = pu
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text(tr("Tell me about you", "나에 대해 알려주기"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Always used when answering. Write only what you want me to know, like your job, where you live or your interests.", "답할 때 늘 참고해요. 직업, 사는 곳, 관심사처럼 알려주고 싶은 것만 써 주세요."), fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub)
                DialogField(
                    text,
                    { text = it.take(Personalization.ABOUT_MAX) },
                    tr("e.g. I work as a developer in Seattle. I hike on weekends.", "예: 판교에서 개발자로 일해요. 주말엔 등산을 다녀요."),
                    140.dp,
                    singleLine = false,
                    label = tr("About you", "나에 대해"),
                )
                Text(
                    "${text.length} / ${Personalization.ABOUT_MAX}",
                    Modifier.fillMaxWidth(),
                    style = MonoStyle,
                    fontSize = 12.sp,
                    color = c.textSub,
                    textAlign = TextAlign.End,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(text.trim())
                onDismiss()
            }) { Text(tr("Save", "저장"), color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = c.text, fontSize = 15.sp) }
        },
    )
}


@Composable
private fun AccountCard(
    settings: SettingsStore,
    http: OkHttpClient,
    account: AccountInfo,
    scope: CoroutineScope,
    onAccountChanged: () -> Unit,
    onOpenUsage: () -> Unit,
) {
    val c = pu
    val context = LocalContext.current
    var loginJob by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var keyText by rememberSaveable { mutableStateOf("") }
    var keySaved by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    var planWelcome by rememberSaveable { mutableStateOf(false) }
    val planStore = remember(settings) { com.phoneuse.auth.SettingsPlanStore(settings) }
    val savedAccounts by androidx.compose.runtime.produceState(emptyList<com.phoneuse.auth.PlanRegistration>(), account, loginJob) {
        // Off the main thread: reading them decrypts with the Keystore.
        value = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { planStore.registrations() } }.getOrDefault(value)
    }
    LaunchedEffect(account.mode) {
        keyText = settings.providerKey(account.mode).first()
        keySaved = false
    }
    val openUsage = {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(com.phoneuse.auth.PlanConfig.MANAGE_USAGE_URL))) }
        Unit
    }
    // [chosen] null registers a new account; [consent] asks the signed-in account for the plan permission again.
    val startSignIn: (com.phoneuse.auth.PlanRegistration?, Boolean) -> Unit = { chosen, consent ->
        error = null
        loginJob = scope.launch {
            try {
                val current = if (consent) planStore.load() else null
                val selected = current?.let { com.phoneuse.auth.PlanRegistration(it.clientId, it.subject, it.email) } ?: chosen
                val signed = com.phoneuse.auth.PlanLogin(http, planStore).login(selected, consent, current?.idToken) { url ->
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (e: ActivityNotFoundException) {
                        // Ends the sign-in now; otherwise it waits for a callback that can't come until the loopback times out.
                        throw com.phoneuse.auth.AuthException(tr("Couldn't open the browser", "브라우저를 열 수 없어요"))
                    }
                }
                // A run that started while the browser was up (a routine) doesn't go on under the new sign-in.
                if (account.chatGptSignedIn) com.phoneuse.app.AppGraph.runner.stop()
                onAccountChanged()
                if (signed.canUsePlan && settings.claimPlanWelcome()) planWelcome = true
                Toast.makeText(context, tr("Signed in", "로그인했어요"), Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: com.phoneuse.auth.AuthException) {
                error = e.message ?: tr("Couldn't sign in. Please try again.", "로그인하지 못했어요. 다시 시도해 주세요.")
            } catch (e: Exception) {
                error = tr("Couldn't sign in. Please try again.", "로그인하지 못했어요. 다시 시도해 주세요.")
            } finally {
                loginJob = null
            }
        }
    }

    if (planWelcome) {
        AlertDialog(
            onDismissRequest = { planWelcome = false },
            containerColor = c.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text(tr("You're using your ChatGPT plan", "ChatGPT 요금제를 사용하고 있어요"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
            text = {
                Text(
                    tr("Eligible AI requests in this app use your ChatGPT plan. You can manage usage in ChatGPT settings. ", "이 앱의 AI 요청은 ChatGPT 요금제를 사용해요. 사용량은 ChatGPT 설정에서 관리할 수 있어요. ") + backgroundUseNote(),
                    fontSize = 14.sp, lineHeight = 20.sp, color = c.text2,
                )
            },
            confirmButton = { TextButton(onClick = { planWelcome = false }) { Text(tr("Got it", "확인"), color = c.text, fontSize = 15.sp) } },
            dismissButton = { TextButton(onClick = openUsage) { Text(tr("Manage usage", "사용량 관리"), color = c.textSub, fontSize = 15.sp) } },
        )
    }

    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .shadow(8.dp, shape, ambientColor = c.text.copy(alpha = 0.06f), spotColor = c.text.copy(alpha = 0.10f))
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The agent introduces itself here: its mark and name above the account it is signed in with.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DaisyLogo(size = 34.dp)
            Column(Modifier.weight(1f)) {
                Text(DaisyBrand.name(), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = c.text)
                Text(
                    DaisyBrand.tagline(),
                    fontSize = 12.5.sp,
                    color = c.textSub,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.lineSoft))
        val choose: (AuthMode) -> Unit = { mode ->
            scope.launch {
                settings.setAuthMode(mode)
                onAccountChanged()
            }
        }
        // OpenAI on the first row, the other providers (each with its own API key) on the second.
        Segmented(
            listOf(AuthMode.CHATGPT to tr("ChatGPT subscription", "ChatGPT 구독"), AuthMode.API_KEY to tr("OpenAI API key", "OpenAI API 키")),
            account.mode,
            choose,
        )
        Segmented(
            listOf(AuthMode.CLAUDE, AuthMode.GROK, AuthMode.GEMINI).map { it to ModelProviders.label(it) } +
                (AuthMode.COMPATIBLE to tr("Other", "기타")),
            account.mode,
            choose,
        )
        when (account.mode) {
            AuthMode.CHATGPT -> {
                if (loginJob != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = c.text, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(tr("Finish signing in in your browser", "브라우저에서 로그인을 마쳐 주세요"), Modifier.weight(1f), fontSize = 14.sp, color = c.text2)
                        PuButton(tr("Cancel", "취소"), { loginJob?.cancel() }, kind = ButtonKind.OUTLINE, height = 40.dp, radius = 12.dp, fontSize = 14)
                    }
                } else if (account.chatGptSignedIn) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("ChatGPT account", "ChatGPT 계정"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.text)
                            Text(account.email ?: tr("Signed in", "로그인됨"), fontSize = 12.5.sp, color = c.textSub)
                            if (account.planEnabled) {
                                Text(
                                    tr("Using ChatGPT plan · Manage usage", "ChatGPT 요금제 사용 중 · 사용량 관리"),
                                    Modifier.clickable { openUsage() },
                                    fontSize = 12.5.sp, color = c.textSub, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                                )
                            }
                            Text(
                                tr("Use a different account", "다른 계정 사용"),
                                Modifier
                                    .clickable(enabled = !signingOut, role = Role.Button) {
                                        // Like Sign out, a run holding this sign-in stops. The sign-in itself stays
                                        // until the new one is done, and if that fails or is cancelled (PlanLogin).
                                        com.phoneuse.app.AppGraph.runner.stop()
                                        startSignIn(null, false)
                                    }
                                    .padding(vertical = 6.dp),
                                fontSize = 12.5.sp, color = c.textSub, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                            )
                        }
                        PuButton(tr("Sign out", "로그아웃"), {
                            signingOut = true
                            // Not tied to this screen: the revocation ends in bounded time and its outcome must reach the user.
                            scope.launch(NonCancellable) {
                                // A run still holding the old sign-in stops; its refresh no longer saves back
                                // over an emptied store either (PlanAuth).
                                com.phoneuse.app.AppGraph.runner.stop()
                                // The account's registration stays, so signing in again does not register it again.
                                val confirmed = com.phoneuse.auth.PlanAuth(planStore, com.phoneuse.auth.PlanTokenClient(http)).signOut()
                                signingOut = false
                                onAccountChanged()
                                if (!confirmed) {
                                    val notice = tr(
                                        "Signed out on this phone, but OpenAI didn't confirm it ended the session. You can disconnect the app in ChatGPT Settings.",
                                        "이 폰에서는 로그아웃했지만 OpenAI에서 세션 종료를 확인하지 못했어요. ChatGPT 설정에서 앱 연결을 해제할 수 있어요.",
                                    )
                                    error = notice
                                    Toast.makeText(context, notice, Toast.LENGTH_LONG).show()
                                }
                            }
                        }, kind = ButtonKind.OUTLINE, height = 40.dp, radius = 12.dp, enabled = !signingOut, loading = signingOut, fontSize = 14)
                    }
                    if (!account.planEnabled) {
                        // Declined or not granted: the sign-in stays, and the choice is this or an API key above.
                        Text(
                            tr("ChatGPT plan use isn't allowed for this sign-in. Allow it, or choose an API key above.", "이 로그인은 ChatGPT 요금제 사용이 허용되지 않았어요. 허용하거나 위에서 API 키를 선택해 주세요."),
                            fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub,
                        )
                        PuButton(tr("Allow ChatGPT plan use", "ChatGPT 요금제 사용 허용"), { startSignIn(null, true) }, Modifier.fillMaxWidth(), enabled = !signingOut)
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(tr("ChatGPT account", "ChatGPT 계정"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.text)
                        Text(tr("Use your ChatGPT plan: the AI requests of this app use the usage included in your ChatGPT plan, managed in ChatGPT settings. You sign in in the browser.", "ChatGPT 요금제 사용: 이 앱의 AI 요청은 ChatGPT 요금제에 포함된 사용량을 쓰고, ChatGPT 설정에서 관리해요. 브라우저에서 로그인해요.") + " " + backgroundUseNote(), fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub)
                    }
                    // A saved account signs in under its own registration; any other account registers its own.
                    for (saved in savedAccounts) {
                        PuButton(tr("Continue with ChatGPT", "ChatGPT로 계속하기") + " · " + saved.label(savedAccounts), { startSignIn(saved, false) }, Modifier.fillMaxWidth())
                    }
                    if (savedAccounts.isEmpty()) {
                        PuButton(tr("Continue with ChatGPT", "ChatGPT로 계속하기"), { startSignIn(null, false) }, Modifier.fillMaxWidth())
                    } else {
                        PuButton(tr("Use a different ChatGPT account", "다른 ChatGPT 계정 사용"), { startSignIn(null, false) }, Modifier.fillMaxWidth(), kind = ButtonKind.OUTLINE)
                    }
                    // The consent page says this for every app registered through the open-source flow.
                    Text(
                        tr("This app registers itself with OpenAI the first time you sign in, so OpenAI's consent page may say it hasn't verified this app. Continue only if you trust it.", "이 앱은 처음 로그인할 때 OpenAI에 직접 등록해서, OpenAI 동의 화면에 이 앱이 검증되지 않았다고 나올 수 있어요. 믿을 수 있는 경우에만 계속해 주세요."),
                        fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub,
                    )
                }
                error?.let { Text(it, fontSize = 12.5.sp, color = c.danger) }
            }
            AuthMode.COMPATIBLE -> CompatibleServerFields(settings, account, scope, onAccountChanged)
            AuthMode.API_KEY, AuthMode.CLAUDE, AuthMode.GROK, AuthMode.GEMINI -> {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val title = if (account.mode == AuthMode.API_KEY) tr("OpenAI API key", "OpenAI API 키") else ModelProviders.label(account.mode) + tr(" API key", " API 키")
                    Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.text)
                    Text(tr("The key is stored encrypted on this device.", "키는 기기 안에 암호화해서 저장해요."), fontSize = 12.5.sp, color = c.textSub)
                }
                var keyShown by rememberSaveable(account.mode) { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val fieldShape = RoundedCornerShape(14.dp)
                    Box(
                        Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(fieldShape)
                            .border(1.dp, c.inputBorder, fieldShape)
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (keyText.isEmpty()) Text(ModelProviders.keyHint(account.mode), fontSize = 15.sp, color = c.textSub)
                        BasicTextField(
                            keyText,
                            { keyText = it; keySaved = false },
                            singleLine = true,
                            visualTransformation = if (keyShown) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (keyShown) KeyboardType.Text else KeyboardType.Password,
                                autoCorrectEnabled = false,
                            ),
                            textStyle = TextStyle(fontFamily = PlexSans, fontSize = 15.sp, color = c.text),
                            cursorBrush = SolidColor(c.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    // A masked field hides a stray space or a line break in a pasted key; this shows what was pasted.
                    Text(
                        if (keyShown) tr("Hide", "가리기") else tr("Show", "보기"),
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { keyShown = !keyShown }
                            .padding(horizontal = 4.dp, vertical = 10.dp),
                        fontSize = 13.sp, color = c.textSub,
                    )
                    PuButton(if (keySaved) tr("Saved", "저장됨") else tr("Save", "저장"), {
                        scope.launch {
                            // Spaces and line breaks from a wrapped copy go before the key is sealed and sent.
                            val clean = cleanKey(keyText)
                            settings.setProviderKey(account.mode, clean)
                            keyText = clean
                            // Read it back the way a request will: what the Keystore could not reopen would go out blank.
                            val stored = settings.providerKey(account.mode).first()
                            keySaved = stored == clean
                            Toast.makeText(context, keyReadBackNotice(keySaved, stored), Toast.LENGTH_LONG).show()
                            onAccountChanged()
                        }
                    }, height = 44.dp, radius = 12.dp, fontSize = 14)
                }
            }
        }
        // Board Settings: the way to the Usage screen.
        UsageSummary(onOpenUsage)
    }
}

/** Settings for [AuthMode.COMPATIBLE]: a known server or any address, and its key (none for a local server). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CompatibleServerFields(settings: SettingsStore, account: AccountInfo, scope: CoroutineScope, onAccountChanged: () -> Unit) {
    val c = pu
    val context = LocalContext.current
    var urlText by rememberSaveable { mutableStateOf(account.compatibleBaseUrl) }
    var keyText by rememberSaveable { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    var urlError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        urlText = settings.compatibleBaseUrl.first()
        keyText = settings.providerKey(AuthMode.COMPATIBLE).first()
    }
    val preset = com.phoneuse.app.CompatibleEndpoints.PRESETS.firstOrNull { it.baseUrl == urlText.trim() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tr("OpenAI-compatible API", "OpenAI 호환 API"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.text)
        Text(
            tr(
                "Any server with an OpenAI-style API: CheaperInference, OpenRouter, Groq, Ollama on this phone and more. The model must support tool calling. If it can't read images, set what is sent to the model to text only.",
                "CheaperInference, OpenRouter, Groq, 이 폰의 Ollama처럼 OpenAI 방식 API를 쓰는 곳이면 연결할 수 있어요. 모델이 도구 호출을 지원해야 해요. 이미지를 못 읽는 모델이면 '모델에 보내는 화면 내용'을 텍스트만으로 바꿔 주세요.",
            ),
            fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub,
        )
    }
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (p in com.phoneuse.app.CompatibleEndpoints.PRESETS) {
            val on = p == preset
            val chipShape = RoundedCornerShape(10.dp)
            Text(
                p.name,
                Modifier
                    .clip(chipShape)
                    .background(if (on) c.accentSoft else androidx.compose.ui.graphics.Color.Transparent)
                    .border(1.dp, if (on) c.accentBorder else c.inputBorder, chipShape)
                    .clickable(role = Role.Button) {
                        urlText = p.baseUrl
                        saved = false
                        urlError = null
                        // v0.1.01, the owner's "API 바꿀때 키도 자동으로 바뀌게해줘": the key follows the preset —
                        // that server's saved slot, else the key this personal build carries for it.
                        scope.launch { keyText = settings.compatibleKeyFor(p.baseUrl) }
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                fontSize = 13.5.sp, color = if (on) c.accentText else c.text2,
            )
        }
    }
    CompatibleField(urlText, { urlText = it; saved = false; urlError = null }, "https://…/v1", secret = false)
    CompatibleField(
        keyText, { keyText = it; saved = false },
        if (preset?.needsKey == false) tr("API key (leave empty for a local server)", "API 키 (로컬 서버는 비워 두세요)") else tr("API key", "API 키"),
        secret = true,
    )
    urlError?.let { Text(it, fontSize = 12.5.sp, color = c.danger) }
    PuButton(if (saved) tr("Saved", "저장됨") else tr("Save", "저장"), {
        when (val parsed = com.phoneuse.app.CompatibleEndpoints.parse(urlText)) {
            is com.phoneuse.app.CompatibleEndpoints.Parsed.Ok -> scope.launch {
                val previousBase = settings.compatibleBaseUrl.first()
                val previousKey = settings.providerKey(AuthMode.COMPATIBLE).first()
                val clean = cleanKey(keyText)
                val serverChanged = parsed.baseUrl.trimEnd('/') != previousBase.trimEnd('/')
                // v0.1.01: switching the address files the old server's key under its own slot and brings in the
                // key of the new server (see SettingsStore.setCompatibleBaseUrl).
                settings.setCompatibleBaseUrl(parsed.baseUrl)
                // When only the address changed, the box still holds the key of the server being left; the key saved
                // for the new server takes its place instead of going out to a server it does not belong to.
                val next = if (serverChanged && clean == previousKey) settings.providerKey(AuthMode.COMPATIBLE).first() else clean
                settings.setProviderKey(AuthMode.COMPATIBLE, next)
                keyText = next
                urlText = parsed.baseUrl
                // The read-back is what a request sees: an unreadable Keystore value would go out as no key at all.
                val stored = settings.providerKey(AuthMode.COMPATIBLE).first()
                saved = stored == next
                Toast.makeText(context, keyReadBackNotice(saved, stored), Toast.LENGTH_LONG).show()
                onAccountChanged()
            }
            com.phoneuse.app.CompatibleEndpoints.Parsed.NeedsHttps -> urlError = tr(
                "Plain http works only for a server on this phone (localhost). Use https for other servers.",
                "http 주소는 이 폰 안의 서버(localhost)만 쓸 수 있어요. 다른 서버는 https 주소를 넣어 주세요.",
            )
            com.phoneuse.app.CompatibleEndpoints.Parsed.Invalid -> urlError =
                tr("Enter the server address, e.g. https://openrouter.ai/api/v1", "서버 주소를 넣어 주세요. 예: https://openrouter.ai/api/v1")
        }
    }, Modifier.fillMaxWidth(), height = 44.dp, radius = 12.dp, fontSize = 14)
    if (account.compatibleBaseUrl.isNotBlank() && !account.hasModel) {
        Text(
            tr("Next, choose a model from the model menu on the chat screen.", "이제 대화 화면의 모델 메뉴에서 모델을 골라 주세요."),
            fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub,
        )
    }
}

@Composable
private fun CompatibleField(value: String, onChange: (String) -> Unit, placeholder: String, secret: Boolean) {
    val c = pu
    val fieldShape = RoundedCornerShape(14.dp)
    var shown by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .weight(1f)
                .height(44.dp)
                .clip(fieldShape)
                .border(1.dp, c.inputBorder, fieldShape)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) Text(placeholder, fontSize = 15.sp, color = c.textSub, maxLines = 1)
            BasicTextField(
                value,
                onChange,
                singleLine = true,
                visualTransformation = if (secret && !shown) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (!secret) KeyboardType.Uri else if (shown) KeyboardType.Text else KeyboardType.Password,
                    autoCorrectEnabled = false,
                ),
                textStyle = TextStyle(fontFamily = PlexSans, fontSize = 15.sp, color = c.text),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        // The key is pasted here: this shows what actually went in, spaces and line breaks included.
        if (secret) {
            Text(
                if (shown) tr("Hide", "가리기") else tr("Show", "보기"),
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) { shown = !shown }
                    .padding(horizontal = 4.dp, vertical = 10.dp),
                fontSize = 13.sp, color = c.textSub,
            )
        }
    }
}

/**
 * What the save button reports after storing a key: its first 4 characters and its length, as read back from the
 * device. A key that did not come back is the one case where the save did not take, so it says so.
 */
private fun keyReadBackNotice(readBack: Boolean, stored: String): String = when {
    !readBack -> tr(
        "Saved, but the device could not read the key back. Enter it again.",
        "저장은 했는데 기기에서 다시 읽지 못했어요. 키를 다시 넣어 주세요.",
    )
    stored.isEmpty() -> tr("Key cleared", "키를 비웠어요")
    else -> tr("Saved: ${stored.take(4)}… (${stored.length} chars)", "저장됨: ${stored.take(4)}… (${stored.length}자)")
}

@Composable
private fun UsageSummary(onOpenUsage: () -> Unit) {
    val c = pu
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClickLabel = tr("View usage", "사용량 보기"), onClick = onOpenUsage)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(tr("Usage", "사용량"), Modifier.weight(1f), fontSize = 14.sp, color = c.text)
        Text("›", fontSize = 13.5.sp, color = c.textSub)
    }
}

/**
 * The AI settings, folded away from the board's top: one row ("AI 선택") opens them here. Everything that shapes the
 * model — the model itself, fast mode, reasoning, the supervisor, web search, tone and "about me" — is in one sheet.
 */
@Composable
private fun AiChoiceSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = pu
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 24.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(c.surface)
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom)),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 10.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("AI choice", "AI 선택"), Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = c.text)
                TextButton(onClick = onDismiss) { Text(tr("Done", "완료"), color = c.accentText, fontSize = 15.sp) }
            }
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 10.dp, end = 10.dp, bottom = 14.dp),
            ) {
                Group { content() }
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        Modifier.padding(start = 6.dp, end = 6.dp, top = 24.dp, bottom = 8.dp),
        fontSize = 13.5.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.1).sp,
        color = pu.textSub,
    )
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    val c = pu
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(
                12.dp,
                shape,
                ambientColor = c.text.copy(alpha = if (c.dark) 0.28f else 0.04f),
                spotColor = c.text.copy(alpha = if (c.dark) 0.32f else 0.065f),
            )
            .clip(shape)
            .background(c.surface)
            .border(1.dp, if (c.dark) c.line else c.line.copy(alpha = 0.75f), shape),
        content = content,
    )
}

@Composable
private fun RowDivider(first: Boolean) {
    if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(pu.lineSoft))
}

/** A row with its current value on the right; [sub] goes under the title, [dot] before the value, [mono] for times. */
@Composable
private fun ValueRow(
    title: String,
    value: String,
    onClick: () -> Unit,
    first: Boolean = false,
    sub: String? = null,
    dot: Color? = null,
    mono: Boolean = false,
    /** False while the setting it belongs to is off: still shown, not tappable. */
    enabled: Boolean = true,
) {
    val c = pu
    RowDivider(first)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clickable(role = Role.Button, enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.5.sp, lineHeight = 20.sp, letterSpacing = (-0.15).sp, color = if (enabled) c.text else c.textSub)
            if (sub != null) Text(sub, fontSize = 12.5.sp, lineHeight = 17.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        if (dot != null) {
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(dot))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            value,
            style = if (mono) MonoStyle else TextStyle.Default,
            fontSize = 13.5.sp,
            color = c.textSub,
            // One line beside its setting: a long name must not fold the row into three.
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(2.dp))
        Icon(PuIcons.ChevronRight, null, tint = c.textSub.copy(alpha = 0.7f), modifier = Modifier.size(17.dp))
    }
}

/** Said wherever the ChatGPT plan is offered: a routine runs on its own schedule, with nobody tapping. */
private fun backgroundUseNote(): String =
    tr("Routines can also run in the background and use your plan without you tapping anything.", "루틴은 백그라운드에서도 실행되어 직접 누르지 않아도 요금제를 사용할 수 있어요.")

/** "폰 권한" (board Settings → 연결): each permission with what it is for and the way to grant it. */
/**
 * The one-step wireless debugging wizard: turn wireless debugging on, let the phone's own pairing service be found
 * over mDNS, type the six-digit code, and pair. It writes nothing to the user's accounts; the connection is between
 * this phone and its own ADB service, which is what the shell user (and the background display) need.
 */
@Composable
private fun WirelessPairingDialog(onDismiss: () -> Unit) {
    val c = pu
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val found = remember { mutableStateListOf<com.phoneuse.virtual.PairingWizard.Endpoint>() }
    var code by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    // The pairing port wins over the connect port when both are advertised: it is the only one that takes a code.
    val pairingEndpoint = found.firstOrNull { it.pairing && it.local } ?: found.firstOrNull { it.pairing }
    val typedPort = manualPort.trim().toIntOrNull()?.takeIf { it in 1..65535 }

    val discovery = remember {
        com.phoneuse.virtual.PairingWizard.discover(
            context,
            onFound = { endpoint ->
                main.post {
                    if (found.none { it.address == endpoint.address && it.pairing == endpoint.pairing }) found.add(endpoint)
                }
            },
            // A closed pairing window takes its port with it: a stale port is what a pairing then fails on.
            onLost = { endpoint ->
                main.post { found.removeAll { it.address == endpoint.address && it.pairing == endpoint.pairing } }
            },
        )
    }

    DisposableEffect(discovery) {
        onDispose { discovery.stop() }
    }

    // With accessibility off nothing can read the pairing window, so the reply field is put in the shade right away:
    // the user opens "Pair device with pairing code" and types the digits there, leaving that window open.
    LaunchedEffect(Unit) {
        if (com.phoneuse.service.PhoneUseAccessibilityService.instance == null &&
            !com.phoneuse.virtual.PairingWizard.connected()
        ) {
            com.phoneuse.virtual.PairingNotifier.showInput(context, null)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text(tr("Wireless debugging", "무선 디버깅 연결"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    com.phoneuse.virtual.PairingWizard.instructions(),
                    fontSize = 13.5.sp, color = c.text2, lineHeight = 20.sp,
                )
                Text(
                    when {
                        com.phoneuse.virtual.PairingWizard.connected() -> tr("Connected now.", "지금 연결됨")
                        com.phoneuse.virtual.PairingWizard.paired() -> tr("Paired before. Press Connect.", "페어링 기록이 있어요. '연결'을 눌러 주세요.")
                        else -> tr("Not connected yet.", "아직 연결되지 않았어요.")
                    },
                    fontSize = 13.sp, color = if (com.phoneuse.virtual.PairingWizard.connected()) c.success else c.textSub,
                )
                if (found.isEmpty()) {
                    Text(tr("Looking for the phone's pairing port…", "휴대폰의 페어링 포트를 찾는 중…"), fontSize = 13.sp, color = c.textSub)
                } else {
                    found.forEach { endpoint ->
                        Text(
                            "${endpoint.name} · ${endpoint.address}" +
                                when {
                                    !endpoint.pairing -> tr(" (connect)", " (연결)")
                                    !endpoint.local -> tr(" (another device)", " (다른 기기)")
                                    else -> tr(" (pairing)", " (페어링)")
                                },
                            fontSize = 13.sp,
                            color = if (endpoint.pairing && endpoint.local) c.text else c.textSub,
                        )
                    }
                }
                if (com.phoneuse.service.PhoneUseAccessibilityService.instance != null) {
                    Text(
                        tr(
                            "Accessibility is on: open \"Pair device with pairing code\" and the code is read and paired by itself.",
                            "접근성이 켜져 있어요. \"페어링 코드로 기기 페어링\" 창을 열면 코드를 읽어 알아서 페어링해요.",
                        ),
                        fontSize = 12.5.sp, color = c.success, lineHeight = 18.sp,
                    )
                }
                BasicTextField(
                    value = code,
                    onValueChange = { v -> code = v.filter(Char::isDigit).take(6) },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 16.sp, color = c.text, letterSpacing = 4.sp),
                    singleLine = true,
                    decorationBox = { inner ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .background(c.bg, RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            if (code.isEmpty()) Text(tr("Six-digit pairing code", "6자리 페어링 코드"), fontSize = 15.sp, color = c.textSub)
                            inner()
                        }
                    },
                )
                // The pairing window prints the port ("IP address & Port") even when mDNS does not show it.
                BasicTextField(
                    value = manualPort,
                    onValueChange = { v -> manualPort = v.filter(Char::isDigit).take(5) },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 16.sp, color = c.text, letterSpacing = 2.sp),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    decorationBox = { inner ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .background(c.bg, RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            if (manualPort.isEmpty()) {
                                Text(tr("Port, if the port was not found (optional)", "포트를 못 찾았으면 직접 입력 (선택)"), fontSize = 14.sp, color = c.textSub)
                            }
                            inner()
                        }
                    },
                )
                Text(com.phoneuse.virtual.PairingWizard.portHint(), fontSize = 12.sp, color = c.textSub, lineHeight = 17.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            val port = typedPort ?: pairingEndpoint?.port
                            val shown = com.phoneuse.virtual.PairingNotifier.showInput(context, port)
                            status = if (shown) {
                                tr("Notification sent. Type the six digits there — the pairing window stays open.", "알림을 보냈어요. 페어링 창을 닫지 않고 알림창에 6자리를 넣으세요.")
                            } else {
                                tr("Notifications are off for this app, so the notice cannot be shown.", "이 앱의 알림이 꺼져 있어서 알림을 보낼 수 없어요.")
                            }
                        },
                    ) { Text(tr("Pair from notification", "알림으로 페어링"), color = c.accentText, fontSize = 13.sp) }
                    TextButton(
                        onClick = {
                            // v0.0.55: walk to Wireless debugging and its pairing window instead of sending the user
                            // through four menus. Needs the accessibility service; without it Developer options open.
                            status = tr("Opening the pairing window…", "페어링 창을 여는 중…")
                            scope.launch {
                                val r = com.phoneuse.virtual.WirelessDebugNavigator.open(context, pairing = true)
                                status = r.message
                            }
                        },
                    ) { Text(tr("Open it for me", "알아서 열기"), color = c.accentText, fontSize = 13.sp) }
                    TextButton(
                        onClick = {
                            val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(intent) }.onFailure {
                                status = tr("Developer options could not be opened.", "개발자 옵션을 열지 못했어요.")
                            }
                        },
                    ) { Text(tr("Open Developer options", "개발자 옵션 열기"), color = c.text, fontSize = 13.sp) }
                }
                if (status.isNotEmpty()) Text(status, fontSize = 13.sp, color = c.text2, lineHeight = 18.sp)
                if (working) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val port = typedPort ?: pairingEndpoint?.port
                    if (port == null) {
                        status = tr(
                            "No pairing port yet. Open \"Pair device with pairing code\" and keep it open, or type the port above.",
                            "페어링 포트를 아직 못 찾았어요. \"페어링 코드로 기기 페어링\" 창을 열어 두거나 위에 포트를 넣어 주세요.",
                        )
                        return@TextButton
                    }
                    if (code.length < 6) {
                        status = tr("Type the six-digit code first.", "6자리 코드를 먼저 입력하세요.")
                        return@TextButton
                    }
                    working = true
                    status = ""
                    scope.launch {
                        // The port typed or found first; mDNS ports are tried too when that one is stale.
                        val result = com.phoneuse.virtual.AdbAutoPair.pairAndConnect(context, port, code)
                        status = if (result.ok) result.message else listOfNotNull(result.message, result.detail).joinToString("\n")
                        working = false
                    }
                },
                enabled = !working,
            ) { Text(tr("Pair", "페어링"), color = c.accentText) }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    working = true
                    status = ""
                    scope.launch {
                        status = com.phoneuse.virtual.PairingWizard.connect().fold(
                            { ok -> ok },
                            { e ->
                                listOfNotNull(e.message ?: tr("Could not connect.", "연결하지 못했어요."), com.phoneuse.virtual.PairingWizard.lastError())
                                    .distinct()
                                    .joinToString("\n")
                            },
                        )
                        working = false
                    }
                },
                enabled = !working,
            ) { Text(tr("Connect", "연결"), color = c.text) }
        },
    )
}

@Composable
private fun PermissionsPage(permissions: List<PermissionStatus>, onBack: () -> Unit, modifier: Modifier) {
    val c = pu
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var current by remember(permissions) { mutableStateOf(permissions) }
    var granting by remember { mutableStateOf(false) }
    // Without the app's own ADB connection the switches can only be turned on in Settings, so the missing pages are
    // opened one after another; this is the one still to open when the screen comes back.
    var queue by remember { mutableStateOf<List<PermissionKey>>(emptyList()) }
    // v0.0.77: the app's own gates are part of "모든 권한·제한 풀기" — the button also works when every permission is
    // already on but a confirm / AI check / paused plan is still set, which used to be unreachable.
    val confirmSend by com.phoneuse.app.AppGraph.settings.confirmSend.collectAsState(false)
    val riskJudge by com.phoneuse.app.AppGraph.settings.riskJudge.collectAsState(false)
    val jevAssist by com.phoneuse.app.AppGraph.settings.jevAssist.collectAsState(false)
    val planPausedUntil by com.phoneuse.app.AppGraph.settings.planPausedUntil.collectAsState(0L)
    val limitsOn = confirmSend || riskJudge || jevAssist || planPausedUntil > System.currentTimeMillis()
    val activity = LocalActivity.current as? LifecycleOwner
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && queue.isNotEmpty()) {
                val next = queue.first()
                queue = queue.drop(1)
                current = Permissions.check(context)
                if (!current.first { it.key == next }.granted) Permissions.open(context, next)
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }
    Column(modifier.fillMaxSize().background(c.bg)) {
        DaisySubBar(tr("Phone permissions", "폰 권한"), onBack)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        ) {
            val missingNow = current.filter { !it.granted }
            PuButton(
                if (missingNow.isEmpty() && !limitsOn) tr("Everything is allowed · limits are off", "모든 권한이 켜져 있고 제한도 꺼져 있어요")
                else tr("Allow everything and lift every limit", "모든 권한·제한 한 번에 풀기"),
                {
                    if (missingNow.isEmpty() && !limitsOn) return@PuButton
                    granting = true
                    scope.launch {
                        val still = Permissions.releaseAll(context)
                        granting = false
                        current = Permissions.check(context)
                        val shell = com.phoneuse.virtual.ShellAccess.isShellUser()
                        when {
                            still == null && missingNow.isEmpty() -> Toast.makeText(context, tr("All permissions on · every limit lifted", "권한을 모두 켜고 제한도 모두 풀었어요"), Toast.LENGTH_SHORT).show()
                            still == null -> {
                                queue = missingNow.map { it.key }
                                Permissions.open(context, missingNow.first().key)
                            }
                            shell -> {
                                Toast.makeText(
                                    context,
                                    tr("Granted what the shell can; ${Permissions.status(context, still).title} still needs you", "쉘로 가능한 것만 켰어요. ${Permissions.status(context, still).title}은(는) 직접 켜 주세요"),
                                    Toast.LENGTH_LONG,
                                ).show()
                                Permissions.open(context, still)
                            }
                            else -> {
                                queue = missingNow.map { it.key }.drop(1)
                                Permissions.open(context, missingNow.first().key)
                            }
                        }
                    }
                },
                kind = ButtonKind.PRIMARY,
                height = 48.dp,
                radius = 14.dp,
                fontSize = 15,
                enabled = missingNow.isNotEmpty() || limitsOn,
                loading = granting,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                tr(
                    "With the app's own wireless-debugging connection or a running Shizuku every switch is turned on at once, and the app's own limits (send/payment confirmation, AI safety hold, a paused plan) are put back to off. Without it, the missing Settings pages open one after another, with the accessibility notice first.",
                    "앱 자체 무선 디버깅 연결이나 실행 중인 시주쿠가 있으면 모든 스위치를 한 번에 켜고, 앱 안의 제한(보내기·결제 확인, AI 안전 검사, 멈춘 요금제)도 모두 꺼요. 없으면 꺼진 설정 화면을 차례대로 열어 드려요(접근성 고지가 먼저예요).",
                ),
                Modifier.padding(horizontal = 4.dp),
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = c.textSub,
            )
            Group {
                current.forEachIndexed { i, p ->
                    PermissionRow(p, first = i == 0) { Permissions.open(context, p.key) }
                }
            }
            // Shizuku: the other shell user, beside the app's own wireless-debugging connection (v0.0.79).
            Section(tr("Shell access", "셸 권한"))
            Group {
                ShizukuRow(first = true)
            }
            Text(
                tr(
                    "With Shizuku running and Daisy allowed, the background display and the one-tap permission script run through it. Without Shizuku the app's own wireless-debugging connection is used.",
                    "시주쿠가 실행 중이고 데이지가 허용돼 있으면 백그라운드 화면과 모든 권한 한 번에 켜기가 시주쿠(셸 권한)로 동작해요. 시주쿠가 없으면 앱 자체 무선 디버깅 연결을 씁니다.",
                ),
                Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = c.textSub,
            )
            // The disclosure behind the accessibility row, readable again at any time (and where a Play reviewer
            // looks for it): the same notice, with the same agree/cancel answer.
            Text(
                AccessibilityDisclosure.reviewTitle(),
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { AccessibilityRequest.review(context) }
                    .padding(start = 4.dp, top = 16.dp, bottom = 4.dp),
                fontSize = 12.5.sp,
                color = c.accentText,
            )
        }
    }
}

/** A choice list in a dialog: picking one saves it and closes; [note] explains the setting under the title. */
@Composable
private fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onDismiss: () -> Unit,
    note: String? = null,
    onSelect: (T) -> Unit,
) {
    val c = pu
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (note != null) {
                    Text(note, Modifier.padding(bottom = 8.dp), fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub)
                }
                for ((value, label) in options) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(selected = value == selected, role = Role.RadioButton) {
                                onSelect(value)
                                onDismiss()
                            }
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PuRadio(value == selected)
                        Spacer(Modifier.width(12.dp))
                        Text(label, fontSize = 15.sp, color = c.text)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(tr("Close", "닫기"), color = c.text) }
        },
    )
}

@Composable
private fun SwitchRow(
    title: String,
    sub: String,
    checked: Boolean,
    first: Boolean = false,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    val c = pu
    RowDivider(first)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = (-0.15).sp, color = if (enabled) c.text else c.textSub)
            Text(sub, fontSize = 14.sp, lineHeight = 20.sp, color = c.textSub)
        }
        PuSwitch(checked, onChange, title, enabled = enabled)
    }
}

@Composable
private fun LockRow(title: String, first: Boolean = false, badge: String = "") {
    val c = pu
    RowDivider(first)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), fontSize = 15.sp, lineHeight = 20.sp, color = c.text)
        Spacer(Modifier.width(8.dp))
        Text(
            badge.ifBlank { tr("Always", "항상") },
            Modifier.clip(RoundedCornerShape(999.dp)).background(c.accentSoft).padding(horizontal = 9.dp, vertical = 3.dp),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = c.accentText,
        )
    }
}

@Composable
private fun PermissionRow(p: PermissionStatus, first: Boolean, onOpen: () -> Unit) {
    val c = pu
    RowDivider(first)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (p.granted) PuIcons.Check else PuIcons.Alert,
                contentDescription = if (p.granted) tr("Allowed", "허용됨") else tr("Needed", "필요"),
                tint = if (p.granted) c.success else c.accentText,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(p.title, fontSize = 15.sp, color = c.text)
                Text(
                    if (p.granted) tr("Allowed · ${p.purpose}", "허용됨 · ${p.purpose}") else p.purpose,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = c.textSub,
                )
            }
            Spacer(Modifier.width(8.dp))
            PuButton(tr("Open", "열기"), onOpen, kind = if (p.granted) ButtonKind.OUTLINE else ButtonKind.PRIMARY, height = 36.dp, radius = 12.dp, fontSize = 13)
        }
        val hint = p.hint
        if (hint != null && (!p.granted || p.key == PermissionKey.ASSISTANT)) {
            Text(
                hint,
                Modifier
                    .padding(start = 28.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.sunken)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = c.text2,
            )
        }
    }
}

/**
 * Settings › 잠금 자동 해제 › 잠금 PIN (v0.0.55).
 *
 * The PIN is written to the sealed settings store and never shown again: the field starts empty, and a saved PIN is
 * described only by its length. Saving one turns the unlock on; clearing the field removes both the PIN and the
 * switch, because an unlock with nothing to type cannot happen.
 */
@Composable
private fun LockPinDialog(saved: Boolean, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val c = pu
    var pin by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text(tr("Lock PIN", "잠금 PIN"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr(
                        "The phone's own lock PIN or password, kept sealed on this phone only. A task that needs the " +
                            "screen wakes the phone and presses these digits on its lock screen. It is never sent to " +
                            "a model and never shown again. Leave it empty to remove it.",
                        "휴대폰 잠금에 쓰는 PIN(또는 비밀번호)을 이 폰 안에만 봉인해 저장해요. 화면이 필요한 작업이 시작될 때 " +
                            "폰을 깨워 잠금 화면에 이 숫자를 눌러요. 모델에는 보내지 않고 다시 보여 주지도 않아요. " +
                            "비우고 저장하면 지워져요.",
                    ),
                    fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub,
                )
                if (saved) {
                    Text(
                        tr("A PIN is saved. Type a new one to replace it.", "PIN이 저장돼 있어요. 바꾸려면 새로 입력하세요."),
                        fontSize = 12.5.sp, color = c.success,
                    )
                }
                DialogField(
                    pin,
                    { v -> pin = v.filter(Char::isDigit).take(16) },
                    tr("e.g. 1234", "예: 1234"),
                    48.dp,
                    singleLine = true,
                    label = tr("Lock PIN", "잠금 PIN"),
                )
                if (pin.isNotEmpty()) {
                    Text(
                        tr("${pin.length} digits", "${pin.length}자리"),
                        fontSize = 12.sp, color = c.textSub,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(pin)
                onDismiss()
            }) { Text(tr("Save", "저장"), color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = c.text, fontSize = 15.sp) }
        },
    )
}
