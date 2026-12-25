package com.phoneuse.overlay

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.i18n.tr
import com.phoneuse.service.WorkFrame
import com.phoneuse.ui.split.rememberFrameBitmap
import com.phoneuse.ui.theme.DaisyLogo
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import com.phoneuse.virtual.PipTouch
import com.phoneuse.virtual.PipTouchPolicy
import com.phoneuse.virtual.PipTouchTracker
import android.os.SystemClock

/**
 * v0.0.89: the one full-bleed background-screen card that both places draw — the system-overlay PIP over other apps
 * ([SystemPip]) and the in-app mini card inside Daisy ([com.phoneuse.ui.split.PhoneMiniViewer]).
 *
 * Before, the in-app card and the overlay window each drew their own layout, so the picture changed shape when it
 * crossed between the app and the home screen ("데이지에서 보는 조작 화면이랑 홈에서 보는 화면이랑 다른데?"). Now both
 * call this composable: edge-to-edge `ContentScale.Crop` inside a 16 dp rounded card, the same translucent floating
 * controls (status dot + title, pause / stop) that a tap reveals and that hide by themselves, the same tiny always-on
 * corner chip (⌄ / ×), and the same bottom-right diagonal resize handle.
 *
 * The gestures themselves (a drag moves the window, two fingers pinch, a tap toggles [controls]) come from the caller
 * through [gestureModifier] — the overlay follows the raw finger travel of its moving window, the in-app card its
 * parent's coordinates.
 */
@Composable
internal fun PipFullCard(
    frame: WorkFrame?,
    title: String,
    running: Boolean,
    paused: Boolean,
    /** True while the floating controls are revealed (a tap toggles; they hide by themselves after a few seconds). */
    controls: Boolean,
    /** The frame's width / height — the diagonal resize handle turns vertical movement into width through it. */
    aspect: Float,
    /** The caller's drag / pinch / tap modifier, applied to the whole card. */
    gestureModifier: Modifier,
    /** What ⌄ does: hide the controls (overlay) or fold to the small card (in-app). */
    foldLabel: String,
    onFold: () -> Unit,
    onClose: () -> Unit,
    onResize: (Float) -> Unit,
    onResizeEnd: () -> Unit,
    onPauseToggle: () -> Unit,
    onStop: () -> Unit,
    /** v0.0.90: the card shows the live background display, so direct-touch mode can be turned on. */
    directTouchAvailable: Boolean = false,
    /** v0.0.90: direct-touch mode is on — touches inside the card go to the virtual display (Mika's PipInput). */
    directTouch: Boolean = false,
    onToggleDirectTouch: (() -> Unit)? = null,
    /** v0.0.90: the caller's touch-forwarding modifier, used instead of [gestureModifier] while [directTouch] is on. */
    touchModifier: Modifier = Modifier,
) {
    val c = pu
    val density = LocalDensity.current
    val shape = RoundedCornerShape(SystemPipPolicy.CORNER_DP.dp)
    Box(
        Modifier
            .fillMaxSize()
            .clip(shape)
            .background(Color.Black)
            .border(1.dp, c.accentBorder.copy(alpha = if (controls) 1f else 0.4f), shape)
            .then(if (directTouch) touchModifier else gestureModifier),
    ) {
        // 1. The screen itself — edge to edge, cropped only by the rounded corners.
        val bmp = rememberFrameBitmap(frame)
        if (bmp != null) {
            Image(
                bmp,
                contentDescription = tr("Background screen", "백그라운드 화면"),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (running) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                else DaisyLogo(size = 28.dp, description = null)
                Spacer(Modifier.height(8.dp))
                Text(
                    SystemPipPolicy.waitingText(),
                    fontSize = 11.5.sp,
                    color = Color.White.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                )
            }
        }
        // 2. Corner chip — always there, tiny: [직접 조작] (v0.0.90 direct-touch), ⌄ (fold / controls), × (minimise).
        Row(
            Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = if (controls || directTouch) 0.45f else 0.3f))
                .padding(1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (directTouchAvailable && onToggleDirectTouch != null) {
                PipModeChip(
                    text = if (directTouch) tr("Touch on", "조작 끄기") else tr("Direct touch", "직접 조작"),
                    active = directTouch,
                    label = if (directTouch) tr("Turn direct touch off", "직접 조작 끄기") else tr("Direct touch: tap and scroll inside the card", "직접 조작: 카드 안에서 바로 탭·스크롤"),
                    onClick = onToggleDirectTouch,
                )
            }
            PipChipIcon(PuIcons.ChevronDown, foldLabel, onFold)
            PipChipIcon(PuIcons.Close, tr("Minimize (the task keeps running)", "최소화 (작업은 계속 실행돼요)"), onClose)
        }
        // 3. Floating controls, revealed by a tap and hidden by themselves after a few seconds. Hidden in direct-touch
        //    mode so no button sits over the picture the user is operating.
        if (controls && !directTouch) {
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (running) c.agentDot else c.accent))
                Spacer(Modifier.size(6.dp))
                Text(
                    title,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 150.dp),
                )
            }
            if (running) {
                Row(
                    Modifier.align(Alignment.BottomStart).padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PipGlassAction(if (paused) tr("Resume", "계속") else tr("Pause", "일시정지"), danger = false, onClick = onPauseToggle)
                    PipGlassAction(tr("Stop", "중단"), danger = true, onClick = onStop)
                }
            }
        } else if (running) {
            // Folded: one quiet dot shows the task is still working on the screen.
            Box(
                Modifier.align(Alignment.TopStart).padding(10.dp).size(8.dp).clip(CircleShape)
                    .background(if (paused) c.peach else c.agentDot)
                    .semantics { contentDescription = tr("Task running", "작업 중") },
            )
        }
        // 4. Bottom-right handle: drag diagonally to resize (aspect kept). Not in direct-touch mode (the corner
        //    would eat the app's touches there).
        if (!directTouch) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(32.dp)
                    .pointerInput(Unit) {
                        detectDragGestures(onDragEnd = { onResizeEnd() }, onDragCancel = { onResizeEnd() }) { change, drag ->
                            change.consume()
                            // v0.0.85: diagonal drag — right widens, down lengthens the portrait window (its height is
                            // width / aspect, so a vertical move of dy widens it by dy * aspect).
                            // v0.0.92: a non-finite delta (NaN aspect) is dropped instead of resizing to NaN.
                            val deltaDp = with(density) { drag.x.toDp().value + drag.y.toDp().value * aspect }
                            if (deltaDp.isFinite()) onResize(deltaDp)
                        }
                    }
                    .semantics { contentDescription = tr("Drag to resize", "끌어서 크기 조절") },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(22.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.32f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(PuIcons.Expand, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(13.dp))
                }
            }
        }
    }
}

/**
 * v0.0.90: the `[직접 조작]` switch chip of the corner row — always on screen, highlighted while direct-touch mode is on.
 */
@Composable
private fun PipModeChip(text: String, active: Boolean, label: String, onClick: () -> Unit) {
    Text(
        text,
        Modifier
            .padding(horizontal = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) pu.accent.copy(alpha = 0.92f) else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 7.dp, vertical = 4.dp),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (active) Color.White else Color.White.copy(alpha = 0.92f),
        maxLines = 1,
    )
}

/**
 * v0.0.90 (Mika's `VirtualScreenTouch`): the PIP card's direct-touch modifier. While [enabled], the fingers on the
 * card become Android touch events on the virtual display — tap, scroll, swipe, pinch — through [PipTouch], so the
 * user can press a captcha, type a password or log in inside the PIP. The card's own corner chips still take their
 * taps (a change a child consumed is not forwarded); the gesture is cancelled on the display when the input stops.
 */
@Composable
internal fun rememberDirectTouchModifier(enabled: Boolean): Modifier = Modifier.pointerInput(enabled) {
    if (!enabled) return@pointerInput
    val tracker = PipTouchTracker()
    try {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.isConsumed) return@awaitEachGesture // a corner chip or a button took it
            val w = size.width.toFloat()
            val h = size.height.toFloat()
            if (w <= 0f || h <= 0f) return@awaitEachGesture
            down.consume()
            fun change(c: androidx.compose.ui.input.pointer.PointerInputChange, wasPressed: Boolean) = PipTouchTracker.Change(
                id = c.id.value,
                nx = PipTouchPolicy.normalize(c.position.x, w),
                ny = PipTouchPolicy.normalize(c.position.y, h),
                pressed = c.pressed,
                wasPressed = wasPressed,
                uptimeMs = c.uptimeMillis,
            )
            tracker.process(listOf(change(down, wasPressed = false))).forEach { PipTouch.send(it) }
            var takenByChild = false
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.isEmpty()) break
                // A child (chip button) took the gesture part-way: stop forwarding and cancel the fingers we pressed.
                if (event.changes.any { it.isConsumed }) {
                    takenByChild = true
                    break
                }
                tracker.process(event.changes.map { change(it, it.previousPressed) }).forEach { PipTouch.send(it) }
                event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) break
            }
            if (takenByChild) tracker.cancel(SystemClock.uptimeMillis())?.let { PipTouch.send(it) }
        }
    } finally {
        // The toggle went off or the card disappeared mid-gesture: lift the fingers on the display.
        tracker.cancel(SystemClock.uptimeMillis())?.let { PipTouch.send(it) }
    }
}

/** v0.0.89: one small white glyph of the always-on corner chip. */
@Composable
private fun PipChipIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(26.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(15.dp)) }
}

/** v0.0.89: a translucent pill for pause / stop floating over the picture. */
@Composable
private fun PipGlassAction(label: String, danger: Boolean, onClick: () -> Unit) {
    Text(
        label,
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .border(1.dp, if (danger) Color(0x66FF8A80) else Color(0x40FFFFFF), RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (danger) Color(0xFFFF8A80) else Color.White,
        maxLines = 1,
    )
}
