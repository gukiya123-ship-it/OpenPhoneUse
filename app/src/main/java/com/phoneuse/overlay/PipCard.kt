package com.phoneuse.overlay

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
            .then(gestureModifier),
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
        // 2. Corner chip — always there, tiny: ⌄ (fold / controls) and × (minimise — the task keeps running).
        Row(
            Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = if (controls) 0.45f else 0.3f))
                .padding(1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PipChipIcon(PuIcons.ChevronDown, foldLabel, onFold)
            PipChipIcon(PuIcons.Close, tr("Minimize (the task keeps running)", "최소화 (작업은 계속 실행돼요)"), onClose)
        }
        // 3. Floating controls, revealed by a tap and hidden by themselves after a few seconds.
        if (controls) {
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
        // 4. Bottom-right handle: drag diagonally to resize (aspect kept).
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(32.dp)
                .pointerInput(Unit) {
                    detectDragGestures(onDragEnd = { onResizeEnd() }, onDragCancel = { onResizeEnd() }) { change, drag ->
                        change.consume()
                        // v0.0.85: diagonal drag — right widens, down lengthens the portrait window (its height is
                        // width / aspect, so a vertical move of dy widens it by dy * aspect).
                        val deltaDp = with(density) { drag.x.toDp().value + drag.y.toDp().value * aspect }
                        onResize(deltaDp)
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
