package com.phoneuse.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.screen.Bounds
import kotlin.math.roundToInt

/**
 * The element the agent is acting on, drawn on the border layer (which never takes touches): an outline around
 * its bounds and a small chip naming the action and the element ("탭: 검색", "입력: 검색어"). It is what makes a
 * step legible on the app's own screen instead of only in the dock, and it fades out on its own.
 */
data class ActionSpot(
    val id: Long,
    val bounds: Bounds,
    val label: String?,
    val verb: String?,
)

private val SpotEdge = Color(0xFF00CEC8)
private val SpotChip = Color(0xFF16181D)

@Composable
fun ActionSpotLayer(spot: ActionSpot?) {
    if (spot == null) return
    val b = spot.bounds
    if (b.isEmpty) return
    val fade = remember(spot.id) { Animatable(0f) }
    LaunchedEffect(spot.id) {
        fade.animateTo(1f, tween(90))
        fade.animateTo(0f, tween(520, easing = FastOutSlowInEasing, delayMillis = 700))
    }
    val density = LocalDensity.current
    val screenWidth = LocalConfiguration.current.screenWidthDp * density.density
    val text = listOfNotNull(spot.verb?.takeIf { it.isNotBlank() }, spot.label?.takeIf { it.isNotBlank() })
        .joinToString(": ")
    Box(Modifier.fillMaxSize().alpha(fade.value)) {
        // The element's outline, in screen pixels (the window starts at 0,0).
        Box(
            Modifier
                .offset { IntOffset(b.left, b.top) }
                .size(
                    with(density) { (b.right - b.left).toDp() },
                    with(density) { (b.bottom - b.top).toDp() },
                )
                .drawBehind {
                    drawRoundRect(
                        color = SpotEdge,
                        topLeft = Offset.Zero,
                        size = Size(size.width, size.height),
                        cornerRadius = CornerRadius(9.dp.toPx()),
                        style = Stroke(2.5.dp.toPx()),
                    )
                },
        )
        if (text.isNotEmpty()) {
            val chipPx = with(density) { 28.dp.toPx() }
            val x = b.left.coerceAtMost((screenWidth - with(density) { 220.dp.toPx() }).roundToInt()).coerceAtLeast(0)
            // Above the element when the status bar leaves room, else just inside its top edge.
            val y = (if (b.top > chipPx + with(density) { 40.dp.toPx() }) b.top - chipPx else b.top + 2f).toInt().coerceAtLeast(0)
            Box(
                Modifier
                    .offset { IntOffset(x, y) }
                    .background(SpotChip.copy(alpha = 0.92f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
            ) {
                Text(text.take(40), color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
            // v0.0.85 (Joyride-style): a clean live caption at the bottom of the screen says what Daisy is doing now,
            // beside the pointer and the element outline.
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 104.dp)
                    .background(SpotChip.copy(alpha = 0.88f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(SpotEdge))
                Spacer(Modifier.width(7.dp))
                Text("${com.phoneuse.i18n.tr("Daisy", "데이지")} · ${text.take(60)}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}
