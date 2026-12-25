package com.phoneuse.ui.split

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.chat.StepLog
import com.phoneuse.i18n.tr
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.service.WorkFrame
import com.phoneuse.service.WorkFrameStore
import com.phoneuse.service.WorkMarker
import com.phoneuse.ui.theme.ButtonKind
import com.phoneuse.ui.theme.DaisyBadge
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.PuButton
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import com.phoneuse.virtual.BackgroundDisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Decodes a live frame off the main thread; null while it is decoding or when the bytes are not a picture. */
@Composable
fun rememberFrameBitmap(frame: WorkFrame?): ImageBitmap? {
    val bmp by produceState<ImageBitmap?>(initialValue = null, frame) {
        value = if (frame == null) null else withContext(Dispatchers.Default) {
            runCatching { BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size)?.asImageBitmap() }.getOrNull()
        }
    }
    return bmp
}

private fun appLabel(packageName: String?, context: android.content.Context): String? {
    val pkg = packageName ?: return null
    return runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)
}

/** The draggable hairline between the chat and the task viewer. [onDrag] gets the drag in pixels. */
@Composable
fun SplitDivider(onDrag: (Float) -> Unit, onDragEnd: () -> Unit = {}, modifier: Modifier = Modifier) {
    val c = pu
    Box(
        modifier
            .fillMaxHeight()
            .width(10.dp)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() },
                ) { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount)
                }
            }
            .semantics { contentDescription = tr("Resize the panes", "화면 너비 조절") },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
        Box(Modifier.size(width = 3.dp, height = 36.dp).clip(RoundedCornerShape(2.dp)).background(c.inputBorder))
    }
}

/**
 * v0.0.84: the right pane of the large-screen split layout — the live work screen.
 *
 * While a task works it shows the newest frame (the Shizuku VirtualDisplay's own compositor frames for a task done in
 * the background, or the task screen stream for work on the phone's own screen) with the agent's last touch / acted-on
 * element drawn on it, the app and step being worked on, the elapsed time, and pause/resume and stop controls. When
 * nothing runs it shows a quiet Daisy empty state and the last completed task's last snapshot.
 */
@Composable
fun WorkViewerPane(
    running: Boolean,
    paused: Boolean,
    startedAt: Long?,
    steps: List<StepLog>,
    backgroundActive: Boolean,
    backgroundPrefer: Boolean,
    backgroundBusy: Boolean,
    shizukuReady: Boolean,
    onToggleBackground: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = pu
    val context = LocalContext.current
    val mainFrame by WorkFrameStore.main.collectAsState()
    val bgFrame by WorkFrameStore.background.collectAsState()
    val pcFrame by WorkFrameStore.pc.collectAsState()
    val lastCompleted by WorkFrameStore.lastCompleted.collectAsState()
    val marker by WorkFrameStore.marker.collectAsState()
    val bgUsed by BackgroundDisplay.usedByRun.collectAsState()
    val bgApp by BackgroundDisplay.runningApp.collectAsState()
    val captureFailed by BackgroundDisplay.captureFailed.collectAsState()
    val pcActive = pcFrame != null && remember(pcFrame) { WorkFrameStore.pcFresh() }
    val mode = SplitLayoutPolicy.viewerMode(
        running = running,
        backgroundActive = backgroundActive,
        backgroundUsedByRun = bgUsed,
        backgroundRunningApp = bgApp != null,
        backgroundCaptureFailed = captureFailed,
        pcActive = pcActive,
    )
    val frame = when (mode) {
        WorkViewerMode.BACKGROUND -> bgFrame
        WorkViewerMode.MIRROR -> mainFrame
        WorkViewerMode.PC -> pcFrame
        WorkViewerMode.IDLE -> null
    }
    // v0.0.88 (Mika's interactive quality): while this pane shows the background display, its frames come at ~30 fps
    // and 720 px short side; a static screen is re-rendered at that size at once.
    DisposableEffect(mode) {
        BackgroundDisplay.setViewerVisible("split_pane", mode == WorkViewerMode.BACKGROUND)
        onDispose { BackgroundDisplay.setViewerVisible("split_pane", false) }
    }
    // The elapsed clock ticks while a task runs.
    var tick by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(running, startedAt) {
        while (running) {
            tick = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    val elapsed = if (running && startedAt != null) (tick - startedAt).coerceAtLeast(0L) else 0L
    // The app the agent is on right now (main screen mirror).
    var currentApp by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(running, mode) {
        if (!running) {
            currentApp = null
            return@LaunchedEffect
        }
        while (running) {
            currentApp = runCatching { PhoneUseAccessibilityService.instance?.controller?.activePackageName() }.getOrNull()
            delay(1000)
        }
    }

    Column(modifier.fillMaxSize().background(c.bg)) {
        // Header: title, mode badge, background toggle, collapse.
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(11.dp)).background(c.accentSoft),
                contentAlignment = Alignment.Center,
            ) { Icon(PuIcons.Screen, null, tint = c.accentText, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(9.dp))
            Text(tr("Task screen", "작업 화면"), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = c.text)
            Spacer(Modifier.width(8.dp))
            DaisyBadge(
                when (mode) {
                    WorkViewerMode.BACKGROUND -> tr("Background virtual display", "백그라운드 가상화면")
                    WorkViewerMode.MIRROR -> tr("Main screen mirror", "메인 화면 미러링")
                    WorkViewerMode.PC -> tr("PC screen", "PC 화면")
                    WorkViewerMode.IDLE -> tr("Idle", "대기")
                },
                tone = when (mode) {
                    WorkViewerMode.BACKGROUND -> "lavender"
                    WorkViewerMode.MIRROR -> "accent"
                    WorkViewerMode.PC -> "peach"
                    WorkViewerMode.IDLE -> "sage"
                },
            )
            Spacer(Modifier.weight(1f))
            BackgroundToggleChip(backgroundActive, backgroundPrefer || shizukuReady, backgroundBusy, onToggleBackground)
            Spacer(Modifier.width(4.dp))
            IconBtn(PuIcons.ChevronRight, tr("Fold the task screen", "분할 접기"), onCollapse, size = 36.dp, tint = c.textSub)
        }
        if (backgroundActive && captureFailed) {
            Text(
                tr(
                    "This app can't be shown in the background → showing the current screen instead",
                    "백그라운드로 표시할 수 없는 앱이에요 → 현재 화면으로 전환",
                ),
                Modifier.padding(horizontal = 18.dp).padding(bottom = 8.dp),
                fontSize = 12.sp,
                color = c.danger,
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            when (mode) {
                WorkViewerMode.IDLE -> ViewerIdle(lastCompleted)
                else -> ViewerLive(
                    frame = frame,
                    marker = marker,
                    elapsed = elapsed,
                    running = running,
                    paused = paused,
                    appLabel = if (mode == WorkViewerMode.PC) tr("PC", "PC") else appLabel(if (mode == WorkViewerMode.BACKGROUND) bgApp else currentApp, context),
                    step = steps.lastOrNull()?.text,
                    onPause = onPause,
                    onResume = onResume,
                    onStop = onStop,
                )
            }
        }
    }
}

@Composable
private fun BackgroundToggleChip(active: Boolean, prefer: Boolean, busy: Boolean, onClick: () -> Unit) {
    val c = pu
    val tone = if (active) c.accentText else if (prefer) c.lavender else c.text2
    val fill = if (active) c.accentSoft else if (prefer) c.lavenderSoft else c.chip
    val edge = if (active) c.accentBorder else if (prefer) c.lavenderBorder else c.line
    Text(
        when {
            busy -> tr("Connecting…", "연결 중…")
            active -> tr("Background ON", "백그라운드 ON")
            prefer -> tr("Background on", "백그라운드 켜기")
            else -> tr("Background off", "백그라운드 끄기")
        },
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(fill)
            .border(1.dp, edge, RoundedCornerShape(16.dp))
            .clickable(enabled = !busy, role = Role.Switch, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = tone,
        maxLines = 1,
    )
}

@Composable
private fun ViewerIdle(lastCompleted: WorkFrame?) {
    val c = pu
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(34.dp))
        Box(
            Modifier.size(76.dp).clip(CircleShape).background(c.accentSoft).border(1.dp, c.accentBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(PuIcons.Screen, null, tint = c.accentText, modifier = Modifier.size(32.dp)) }
        Spacer(Modifier.height(16.dp))
        Text(
            tr("When a task starts, Daisy's work screen appears here live.", "작업이 시작되면 여기에서 데이지의 작업 화면을 실시간으로 볼 수 있어요"),
            Modifier.padding(horizontal = 28.dp),
            fontSize = 15.5.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = c.text,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            tr(
                "Touches, the app in work and the step in progress show on the picture.",
                "터치 위치와 작업 중인 앱, 진행 단계가 화면 위에 함께 표시돼요.",
            ),
            Modifier.padding(horizontal = 32.dp),
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = c.textSub,
            textAlign = TextAlign.Center,
        )
        if (lastCompleted != null) {
            Spacer(Modifier.height(24.dp))
            LastSnapshotCard(lastCompleted)
        }
    }
}

@Composable
private fun LastSnapshotCard(frame: WorkFrame) {
    val c = pu
    val bmp = rememberFrameBitmap(frame)
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(10.dp, RoundedCornerShape(22.dp), ambientColor = c.text.copy(alpha = 0.05f), spotColor = c.text.copy(alpha = 0.07f))
            .clip(RoundedCornerShape(22.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(22.dp))
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Last task screen", "최근 작업 화면"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.textSub)
            Spacer(Modifier.weight(1f))
            Text(
                SplitLayoutPolicy.agoText(SystemClock.uptimeMillis() - frame.at),
                fontSize = 12.sp,
                color = c.textSub,
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 320.dp).clip(RoundedCornerShape(14.dp)).background(c.sunken),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(
                    bmp,
                    contentDescription = tr("Last task screen", "최근 작업 화면"),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                )
            } else {
                CircularProgressIndicator(Modifier.size(22.dp), color = c.accentText, strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun ViewerLive(
    frame: WorkFrame?,
    marker: WorkMarker?,
    elapsed: Long,
    running: Boolean,
    paused: Boolean,
    appLabel: String?,
    step: String?,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
) {
    val c = pu
    Column(
        Modifier
            .fillMaxSize()
            .shadow(12.dp, RoundedCornerShape(24.dp), ambientColor = c.text.copy(alpha = 0.06f), spotColor = c.text.copy(alpha = 0.08f))
            .clip(RoundedCornerShape(24.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(24.dp)),
    ) {
        // The picture: ContentScale.Fit with the agent's last touch / element drawn over it in display coordinates.
        var viewSize by remember { mutableStateOf(IntSize.Zero) }
        val bmp = rememberFrameBitmap(frame)
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(10.dp).clip(RoundedCornerShape(16.dp)).background(c.sunken)
                .onSizeChanged { viewSize = it },
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null && frame != null) {
                Image(
                    bmp,
                    contentDescription = tr("Live task screen", "실시간 작업 화면"),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                Canvas(Modifier.fillMaxSize()) {
                    val m = marker ?: return@Canvas
                    val box = SplitLayoutPolicy.fitTransform(frame.displayWidth, frame.displayHeight, size.width, size.height)
                    if (box.scale <= 0f) return@Canvas
                    val teal = Color(0xFF00CEC8)
                    val ink = Color(0xCC062E2D)
                    m.rect?.let { r ->
                        val left = box.x(r[0])
                        val top = box.y(r[1])
                        val w = (r[2] - r[0]) * box.scale
                        val h = (r[3] - r[1]) * box.scale
                        drawRoundRect(
                            color = teal,
                            topLeft = Offset(left, top),
                            size = Size(w, h),
                            cornerRadius = CornerRadius(8.dp.toPx()),
                            style = Stroke(2.5.dp.toPx()),
                        )
                    }
                    val x = box.x(m.x)
                    val y = box.y(m.y)
                    m.x2?.let { x2 ->
                        val y2 = m.y2 ?: y
                        drawLine(
                            color = teal,
                            start = Offset(x, y),
                            end = Offset(box.x(x2), box.y(y2)),
                            strokeWidth = 3.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                    drawCircle(color = teal.copy(alpha = 0.28f), radius = 16.dp.toPx(), center = Offset(x, y))
                    drawCircle(color = Color.White, radius = 8.dp.toPx(), center = Offset(x, y))
                    drawCircle(color = teal, radius = 8.dp.toPx(), center = Offset(x, y), style = Stroke(2.5.dp.toPx()))
                    drawCircle(color = ink.copy(alpha = 0.5f), radius = 8.dp.toPx(), center = Offset(x, y), style = Stroke(1.dp.toPx()))
                    if (viewSize.width == 0) return@Canvas
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(Modifier.size(26.dp), color = c.accentText, strokeWidth = 2.5.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        tr("Waiting for the first screen…", "첫 화면을 기다리는 중…"),
                        fontSize = 13.5.sp,
                        color = c.textSub,
                    )
                }
            }
        }
        // Info and controls.
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (running) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (paused) c.peach else c.agentDot))
                    Spacer(Modifier.width(7.dp))
                    Text(
                        if (paused) tr("Paused", "일시정지") else tr("Working", "작업 중"),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (paused) c.peach else c.accentText,
                    )
                    Spacer(Modifier.width(10.dp))
                }
                appLabel?.let {
                    Text(it, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(8.dp))
                }
                if (running) {
                    Text(SplitLayoutPolicy.elapsedText(elapsed), fontSize = 12.5.sp, color = c.textSub)
                }
                Spacer(Modifier.weight(1f))
                if (running) {
                    PuButton(
                        if (paused) tr("Resume", "계속") else tr("Pause", "일시정지"),
                        if (paused) onResume else onPause,
                        height = 38.dp,
                        radius = 12.dp,
                        fontSize = 13,
                        kind = ButtonKind.OUTLINE,
                    )
                    Spacer(Modifier.width(6.dp))
                    PuButton(tr("Stop", "중단"), onStop, height = 38.dp, radius = 12.dp, fontSize = 13, kind = ButtonKind.DANGER)
                }
            }
            step?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, fontSize = 12.5.sp, lineHeight = 17.sp, color = c.textSub, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * v0.0.84: the phone-layout floating background window (Mika-style). When the background display is on and a task is
 * working there (or an app is still open on it) a small picture of that screen floats over the chat.
 *
 * - **Drag anywhere** on the card (the header in the expanded card, the whole card when collapsed) to move it smoothly;
 *   it is clamped to the room it sits in, so it never leaves the screen.
 * - **Tap** opens it larger; **pinch** on the picture or drag the **bottom-right resize handle** changes its size live
 *   (aspect kept, clamped to a minimum / maximum and to the room), with presets 작게 / 보통 / 크게 in the header.
 * - The position and width are saved in [WorkspacePrefs] (SharedPreferences) and restored on the next launch.
 * - Expanded, it also carries pause/resume and stop while a task runs.
 */
@Composable
fun PhoneMiniViewer(
    running: Boolean,
    paused: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = pu
    val context = LocalContext.current
    val active by BackgroundDisplay.active.collectAsState()
    val used by BackgroundDisplay.usedByRun.collectAsState()
    val app by BackgroundDisplay.runningApp.collectAsState()
    val captureFailed by BackgroundDisplay.captureFailed.collectAsState()
    val frame by WorkFrameStore.background.collectAsState()
    val mainFrame by WorkFrameStore.main.collectAsState()
    val deviceActive by com.phoneuse.app.AppGraph.runner.deviceActive.collectAsState()
    val pcFrame by WorkFrameStore.pc.collectAsState()
    val pcActive = pcFrame != null && remember(pcFrame) { WorkFrameStore.pcFresh() }
    val showBg = active && !captureFailed && ((running && used) || app != null)
    // v0.0.87 steering: a phone-operation task on the ordinary screen (accessibility fallback) shows its live task
    // frame (TaskScreenStream → WorkFrameStore.main) here too, so every phone task can be watched in the mini card.
    val showMain = running && deviceActive && mainFrame != null
    val pipWanted by com.phoneuse.overlay.SystemPip.wanted.collectAsState()
    // v0.0.85 fix: a manual close hides the card even while a background screen or a PC frame exists.
    val pipDismissed by com.phoneuse.overlay.SystemPip.dismissed.collectAsState()
    // v0.0.85: the top bar [화면] toggle opens this card even before an app sits on the background screen
    // ("백그라운드 화면 대기 중").
    val show = com.phoneuse.overlay.SystemPipPolicy.inAppVisible(pipWanted, showBg, pcActive, pipDismissed, showMain)
    // v0.0.88: the mini card showing the background display makes its frames interactive-quality (720 px, ~30 fps).
    DisposableEffect(show, showBg) {
        BackgroundDisplay.setViewerVisible("mini_card", show && showBg)
        onDispose { BackgroundDisplay.setViewerVisible("mini_card", false) }
    }
    if (!show) return
    val shownFrame = when {
        pcActive -> pcFrame
        showBg -> frame
        showMain -> mainFrame
        else -> null
    }
    val density = LocalDensity.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    var widthDp by remember { mutableFloatStateOf(WorkspacePrefs.miniWidthDp(context)) }
    val saved = remember { WorkspacePrefs.miniPosition(context) }
    var anchorX by remember { mutableStateOf<Float?>(null) }
    var anchorY by remember { mutableStateOf<Float?>(null) }
    val bmp = rememberFrameBitmap(shownFrame)
    val title = when {
        pcActive -> tr("PC screen", "PC 화면")
        showBg -> appLabel(app, context) ?: tr("Background screen", "백그라운드 화면")
        else -> tr("Task screen", "작업 화면")
    }
    val aspect = if (shownFrame != null && shownFrame.displayWidth > 0 && shownFrame.displayHeight > 0) {
        shownFrame.displayWidth.toFloat() / shownFrame.displayHeight.toFloat()
    } else 720f / 1600f

    BoxWithConstraints(modifier) {
        val roomW = constraints.maxWidth.toFloat()
        val roomH = constraints.maxHeight.toFloat()
        if (roomW <= 0f || roomH <= 0f) return@BoxWithConstraints
        val availDp = with(density) { roomW.toDp().value }
        val collapsedW = with(density) { WorkspacePrefs.MINI_COLLAPSED_W_DP.dp.toPx() }
        val expandedW = with(density) { WorkspacePrefs.clampMiniWidth(widthDp, availDp - 16f).dp.toPx() }
        val cardW = if (expanded) expandedW else collapsedW
        val headerH = with(density) { 28.dp.toPx() }
        val presetsH = with(density) { 26.dp.toPx() }
        val controlsH = with(density) { if (running) 48.dp.toPx() else 0f }
        val padPx = with(density) { 8.dp.toPx() }
        val maxCardH = roomH * 0.9f
        val minImgH = with(density) { 110.dp.toPx() }
        val imgH = if (expanded) {
            minOf(cardW / aspect, (maxCardH - headerH - presetsH - controlsH - padPx * 2f).coerceAtLeast(minImgH))
        } else {
            cardW / aspect
        }
        val cardH = if (expanded) imgH + headerH + presetsH + controlsH + padPx * 2f else imgH
        val maxX = (roomW - cardW).coerceAtLeast(0f)
        val maxY = (roomH - cardH).coerceAtLeast(0f)
        val x = (anchorX ?: WorkspacePrefs.placeIn(saved.first, roomW, cardW)).coerceIn(0f, maxX)
        val y = (anchorY ?: WorkspacePrefs.placeIn(saved.second, roomH, cardH)).coerceIn(0f, maxY)
        val persistPos = rememberUpdatedState {
            WorkspacePrefs.setMiniPosition(
                context,
                WorkspacePrefs.fractionOf(x, roomW, cardW),
                WorkspacePrefs.fractionOf(y, roomH, cardH),
            )
        }
        val dragMod = Modifier.pointerInput(maxX, maxY) {
            detectDragGestures(
                onDragEnd = { persistPos.value() },
                onDragCancel = { persistPos.value() },
            ) { change, drag ->
                change.consume()
                anchorX = ((anchorX ?: x) + drag.x).coerceIn(0f, maxX)
                anchorY = ((anchorY ?: y) + drag.y).coerceIn(0f, maxY)
            }
        }
        val resizeMod = Modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragEnd = { WorkspacePrefs.setMiniWidthDp(context, widthDp) },
                onDragCancel = { WorkspacePrefs.setMiniWidthDp(context, widthDp) },
            ) { change, drag ->
                change.consume()
                // v0.0.85: diagonal drag — moving down lengthens the portrait card, which widens it by dy * aspect.
                val deltaDp = with(density) { drag.x.toDp().value + drag.y.toDp().value * aspect }
                widthDp = WorkspacePrefs.clampMiniWidth(widthDp + deltaDp, availDp - 16f)
            }
        }
        val pinchMod = Modifier.pointerInput(Unit) {
            detectTransformGestures { _, _, zoom, _ ->
                widthDp = WorkspacePrefs.clampMiniWidth(widthDp * zoom, availDp - 16f)
            }
        }
        val corner = if (expanded) 22.dp else 16.dp
        val shape = RoundedCornerShape(corner)
        Box(
            Modifier
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                .width(with(density) { cardW.toDp() })
                .height(with(density) { cardH.toDp() })
                .shadow(12.dp, shape, ambientColor = c.text.copy(alpha = 0.18f), spotColor = c.text.copy(alpha = 0.22f))
                .clip(shape)
                .background(c.surface)
                .border(1.dp, if (expanded) c.line else c.accentBorder, shape),
        ) {
            if (!expanded) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures(onTap = { expanded = true }) }
                        .then(dragMod),
                ) {
                    if (bmp != null) {
                        Image(bmp, contentDescription = tr("Background screen", "백그라운드 화면"), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Column(
                            Modifier.fillMaxSize().padding(4.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            if (running) CircularProgressIndicator(Modifier.size(18.dp), color = c.accentText, strokeWidth = 2.dp)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                com.phoneuse.overlay.SystemPipPolicy.waitingText(),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.accentText,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                            )
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().padding(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth().height(28.dp).then(dragMod),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(c.agentDot))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            title,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconBtn(PuIcons.ChevronDown, tr("Fold the window", "접기"), { expanded = false }, size = 28.dp, iconSize = 16.dp, tint = c.textSub)
                        // v0.0.85 fix ("데이지 앱에서는 백그라운드 화면 못끄는데?"): close from inside the app — sets
                        // the manual-close flag, so the card stays gone until [화면] is turned on again.
                        IconBtn(PuIcons.Close, tr("Close the background screen viewer", "백그라운드 화면 닫기"), { com.phoneuse.overlay.SystemPip.setWanted(context, false) }, size = 28.dp, iconSize = 16.dp, tint = c.textSub)
                    }
                    Row(
                        Modifier.fillMaxWidth().height(26.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        for ((label, w) in listOf(
                            tr("Small", "작게") to WorkspacePrefs.MINI_SMALL_W_DP,
                            tr("Medium", "보통") to WorkspacePrefs.MINI_W_DP,
                            tr("Large", "크게") to WorkspacePrefs.MINI_LARGE_W_DP,
                        )) {
                            val selected = kotlin.math.abs(widthDp - w) < 1f
                            Text(
                                label,
                                Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) c.accentSoft else c.chip)
                                    .border(1.dp, if (selected) c.accentBorder else c.line, RoundedCornerShape(10.dp))
                                    .clickable(role = Role.Button) {
                                        widthDp = WorkspacePrefs.clampMiniWidth(w, availDp - 16f)
                                        WorkspacePrefs.setMiniWidthDp(context, widthDp)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) c.accentText else c.text2,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(tr("Drag to move", "끌어서 이동"), fontSize = 10.sp, color = c.textSub, maxLines = 1)
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.sunken).then(pinchMod),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bmp != null) {
                            Image(bmp, contentDescription = tr("Background screen", "백그라운드 화면"), contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                if (running) CircularProgressIndicator(Modifier.size(22.dp), color = c.accentText, strokeWidth = 2.dp)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    com.phoneuse.overlay.SystemPipPolicy.waitingText(),
                                    fontSize = 12.sp,
                                    color = c.textSub,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                    if (running) {
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PuButton(
                                if (paused) tr("Resume", "계속") else tr("Pause", "일시정지"),
                                if (paused) onResume else onPause,
                                Modifier.weight(1f), height = 38.dp, radius = 12.dp, fontSize = 13, kind = ButtonKind.OUTLINE,
                            )
                            PuButton(tr("Stop", "중단"), onStop, Modifier.weight(1f), height = 38.dp, radius = 12.dp, fontSize = 13, kind = ButtonKind.DANGER)
                        }
                    }
                }
                // Bottom-right resize handle: drag to change the size (the aspect ratio stays).
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(24.dp)
                        .then(resizeMod)
                        .semantics { contentDescription = tr("Drag to resize", "끌어서 크기 조절") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(PuIcons.Expand, null, tint = c.accentText, modifier = Modifier.size(13.dp))
                }
            }
        }
    }
}

/** The small pill that brings the folded split view back. */
@Composable
fun ExpandSplitPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = pu
    Row(
        modifier
            .shadow(8.dp, RoundedCornerShape(20.dp), ambientColor = c.text.copy(alpha = 0.14f), spotColor = c.text.copy(alpha = 0.16f))
            .clip(RoundedCornerShape(20.dp))
            .background(c.surface)
            .border(1.dp, c.accentBorder, RoundedCornerShape(20.dp))
            .clickable(role = Role.Button, onClickLabel = tr("Show the task screen", "작업 화면 펼치기"), onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PuIcons.Screen, null, tint = c.accentText, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(tr("Task screen", "작업 화면"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text)
    }
}

/** Shared icon helper for callers that want the viewer's screen glyph. */
@Suppress("unused")
val ScreenIcon: ImageVector get() = PuIcons.Screen
