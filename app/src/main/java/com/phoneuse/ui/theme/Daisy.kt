package com.phoneuse.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.phoneuse.i18n.tr
import kotlin.math.cos

/**
 * The app's name and its voice: Daisy (데이지), the flower that does the phone's errands. Every screen reads its
 * name from here, so one place renames the app instead of a hunt through the strings.
 */
object DaisyBrand {
    /** The brand aqua (#00CEC8) the app keeps from the fork's identity: buttons, switches, the working light. */
    val AQUA = Color(0xFF00CEC8)

    /** The name the app shows for itself, in the launcher's language. */
    fun name(): String = tr("Daisy", "데이지")

    /** One line under the name: what this flower is for. */
    fun tagline(): String = tr("A friend who does the phone's errands", "폰에서 일을 대신 해 주는 친구")

    /** The greeting on the home screen. */
    fun greeting(): String = tr("Hi, I'm Daisy", "안녕하세요, 데이지예요")

    /** The line under the greeting. */
    fun homeLine(): String = tr("Tell me what to handle — I'll do it on the phone", "무엇을 챙길지 말해 주세요. 폰에서 제가 할게요")

    fun drawerTitle(): String = name()

    fun drawerSubtitle(): String = tagline()

    fun exploreTitle(): String = tr("Explore", "둘러보기")

    fun exploreSubtitle(): String = tr("Things Daisy does well", "데이지가 잘하는 일들")

    fun mineTitle(): String = tr("My Daisy", "나의 데이지")
}

/**
 * The daisy mark: eight rounded aqua petals around a pale-yellow face with two eyes and a smile, drawn as
 * vectors so it stays crisp from the 20dp floating button to a full-width hero.
 *
 * Everything is a share of the canvas side, so one drawing serves every size; [Geometry] keeps those shares in
 * one place (and in unit tests). The petals are light at the top and take the deeper brand aqua toward the
 * bottom, as the reference drawing does; the outline is the dark teal that keeps the shape readable on aqua,
 * white and near-black alike.
 */
object DaisyMark {
    const val PETAL_COUNT = 8

    /** The dark teal outline of the reference drawing (#007974). */
    val OUTLINE = Color(0xFF007974)

    /** The pale-yellow face (#FCE883). */
    val FACE = Color(0xFFFCE883)

    /** The eyes and the smile: a deep teal that reads on the yellow face. */
    val EYE = Color(0xFF0E7A73)

    /** The lightest petal (#5CE1DB) and the brand aqua the petals deepen into (#00CEC8). */
    val PETAL_LIGHT = Color(0xFF5CE1DB)
    val PETAL_DEEP = Color(0xFF00CEC8)

    /** Every shape of the mark, as a share of the shorter side of the canvas. */
    data class Geometry(
        val faceRadius: Float = 0.2f,
        val outline: Float = 0.022f,
        val petalInner: Float = 0.16f,
        val petalLength: Float = 0.265f,
        val petalWidth: Float = 0.25f,
        val eyeX: Float = 0.078f,
        val eyeY: Float = -0.025f,
        val eyeRx: Float = 0.027f,
        val eyeRy: Float = 0.045f,
        val smileY: Float = 0.062f,
        val smileHalfWidth: Float = 0.058f,
        val smileDip: Float = 0.036f,
        val smileWidth: Float = 0.02f,
    )

    val GEO = Geometry()

    /** Clockwise from the top of the flower. */
    fun petalAngle(index: Int): Float = index * (360f / PETAL_COUNT)

    /** Lighter at the top, the deeper brand aqua at the bottom: the same tilt as the reference drawing. */
    fun petalColor(index: Int): Color {
        val angle = Math.toRadians(petalAngle(index).toDouble())
        val down = ((1.0 - cos(angle)) / 2.0).toFloat()
        // The two ends are the brand colours exactly; only the petals between them are mixed.
        return when {
            down <= 0f -> PETAL_LIGHT
            down >= 1f -> PETAL_DEEP
            else -> lerp(PETAL_LIGHT, PETAL_DEEP, down)
        }
    }

    /** How far the petals reach from the centre, outline included (0.447 of the canvas: never clipped). */
    fun outerRadius(): Float = GEO.petalInner + GEO.petalLength + GEO.outline

    /** Petal and face outlines, never thinner than a pixel whatever the size. */
    fun strokeWidth(size: Float): Float = (size * GEO.outline).coerceAtLeast(1f)

    /** The mark fits the canvas when its reach, outline included, stays inside half the side. */
    fun fitsCanvas(): Boolean = outerRadius() <= 0.5f
}

/** Draws the daisy into this scope: petals, then the face on top (the eyes and smile only with [face]). */
internal fun DrawScope.drawDaisy(face: Boolean = true) {
    val side = size.minDimension
    if (side <= 0f) return
    val center = Offset(size.width / 2f, size.height / 2f)
    val stroke = DaisyMark.strokeWidth(side)
    val g = DaisyMark.GEO
    // A petal is a round-capped bar reaching out from under the face: the rounded end is what makes the flower
    // read as a daisy at 20dp as much as at 96dp.
    val halfWidth = side * g.petalWidth / 2f
    val corner = CornerRadius(halfWidth, halfWidth)
    val petalSize = Size(halfWidth * 2f, side * g.petalLength)
    val petalTop = center.y - side * (g.petalInner + g.petalLength)
    for (i in 0 until DaisyMark.PETAL_COUNT) {
        rotate(DaisyMark.petalAngle(i), pivot = center) {
            drawRoundRect(
                color = DaisyMark.petalColor(i),
                topLeft = Offset(center.x - halfWidth, petalTop),
                size = petalSize,
                cornerRadius = corner,
            )
            drawRoundRect(
                color = DaisyMark.OUTLINE,
                topLeft = Offset(center.x - halfWidth, petalTop),
                size = petalSize,
                cornerRadius = corner,
                style = Stroke(width = stroke),
            )
        }
    }
    val faceRadius = side * g.faceRadius
    drawCircle(DaisyMark.FACE, radius = faceRadius, center = center)
    drawCircle(DaisyMark.OUTLINE, radius = faceRadius, center = center, style = Stroke(width = stroke))
    if (!face) return
    // Two eyes and a smile: the whole character of the mark, so they are drawn from the same shares.
    for (side_ in listOf(-1f, 1f)) {
        val eyeCenter = Offset(center.x + side_ * side * g.eyeX, center.y + side * g.eyeY)
        drawOval(
            DaisyMark.EYE,
            topLeft = Offset(eyeCenter.x - side * g.eyeRx, eyeCenter.y - side * g.eyeRy),
            size = Size(side * g.eyeRx * 2f, side * g.eyeRy * 2f),
        )
    }
    val smile = Path().apply {
        moveTo(center.x - side * g.smileHalfWidth, center.y + side * g.smileY)
        quadraticTo(
            center.x, center.y + side * (g.smileY + g.smileDip * 2f),
            center.x + side * g.smileHalfWidth, center.y + side * g.smileY,
        )
    }
    drawPath(
        smile,
        DaisyMark.EYE,
        style = Stroke(width = side * g.smileWidth, cap = StrokeCap.Round),
    )
}

/** The daisy mark. Pass [description] where it is the only label (a button); leave it null when a name is beside it. */
@Composable
fun DaisyLogo(
    size: Dp = 26.dp,
    modifier: Modifier = Modifier,
    description: String? = null,
    face: Boolean = true,
) {
    Canvas(
        modifier
            .size(size)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
    ) {
        drawDaisy(face)
    }
}

/**
 * The mark in its own circle: the app's avatar on the home screen, at the top of the menu and on the profile
 * card. A soft aqua shadow lifts it off the page in both themes.
 */
@Composable
fun DaisyAvatar(size: Dp = 44.dp, modifier: Modifier = Modifier) {
    val c = pu
    Box(
        modifier
            .size(size)
            .shadow(
                size / 5,
                CircleShape,
                ambientColor = c.accent.copy(alpha = 0.28f),
                spotColor = c.accent.copy(alpha = 0.22f),
            )
            .clip(CircleShape)
            .background(c.surface)
            .border(1.dp, c.accentBorder, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        DaisyLogo(size = size * 0.74f)
    }
}
