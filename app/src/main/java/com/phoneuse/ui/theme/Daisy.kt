package com.phoneuse.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.phoneuse.i18n.tr
import kotlin.math.cos
import kotlin.math.sin

/**
 * The app's name and its voice: Daisy (데이지), the flower that does the phone's errands. Every screen reads its
 * name from here, so one place renames the app instead of a hunt through the strings.
 */
object DaisyBrand {
    /** The brand aqua (#00CEC8) the app keeps for its buttons, switches and the working light. */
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
 * The daisy mark (2026-12-11 drawing): seven flat aqua petals round a cream face with two tilted eyes and a smile,
 * and no outline anywhere. Drawn as vectors so it stays crisp from the 20dp floating button to a full-width hero,
 * and the launcher icon, the monochrome icon and [DaisyLogo] stay one drawing.
 *
 * [OUTLINE] is the petal edge itself: the distance from the face's centre to the flower's edge, sampled every 3°
 * counterclockwise from 3 o'clock, as a share of the face radius. The drawing's own slight unevenness — petals a
 * little wider or shorter than their neighbours — is kept, which is why the numbers are a table and not a formula.
 */
object DaisyMark {
    const val PETAL_COUNT = 7

    /** Every petal, flat, no outline (#43EBD9). */
    val PETAL = Color(0xFF43EBD9)

    /** The cream face (#FCECAE). */
    val FACE = Color(0xFFFCECAE)

    /** The eyes and the smile (#033241): the deep teal the app icon's tile is made of too. */
    val INK = Color(0xFF033241)

    /** The deep teal the mark sits on in [DaisyAvatar] and the launcher icon — one colour with the drawing. */
    val BACKDROP = INK

    /** The petals' edge, every 3° counterclockwise from 3 o'clock, as a share of the face radius. */
    val OUTLINE: FloatArray = floatArrayOf(
        1.960f, 2.148f, 2.309f, 2.433f, 2.518f, 2.572f, 2.597f, 2.596f, 2.569f, 2.513f,
        2.436f, 2.331f, 2.198f, 2.043f, 1.863f, 1.642f, 1.530f, 1.796f, 2.045f, 2.255f,
        2.404f, 2.514f, 2.582f, 2.617f, 2.625f, 2.605f, 2.559f, 2.496f, 2.415f, 2.317f,
        2.201f, 2.062f, 1.904f, 1.715f, 1.499f, 1.597f, 1.765f, 1.936f, 2.084f, 2.217f,
        2.322f, 2.396f, 2.443f, 2.472f, 2.483f, 2.473f, 2.444f, 2.392f, 2.303f, 2.177f,
        2.003f, 1.759f, 1.541f, 1.776f, 1.983f, 2.146f, 2.287f, 2.396f, 2.486f, 2.551f,
        2.596f, 2.607f, 2.593f, 2.545f, 2.470f, 2.357f, 2.204f, 1.979f, 1.568f, 1.525f,
        1.770f, 2.009f, 2.218f, 2.370f, 2.470f, 2.531f, 2.561f, 2.560f, 2.525f, 2.452f,
        2.340f, 2.196f, 2.033f, 1.851f, 1.664f, 1.482f, 1.652f, 1.895f, 2.071f, 2.216f,
        2.327f, 2.404f, 2.454f, 2.473f, 2.464f, 2.434f, 2.372f, 2.285f, 2.170f, 2.018f,
        1.824f, 1.586f, 1.648f, 1.881f, 2.076f, 2.239f, 2.372f, 2.467f, 2.526f, 2.559f,
        2.559f, 2.533f, 2.472f, 2.383f, 2.269f, 2.133f, 1.968f, 1.758f, 1.530f, 1.727f,
    )

    /**
     * The face and what is on it, in share of the face radius, the face's centre at 0 and +y downwards. The right eye
     * sits higher than the left and the smile climbs to the right: the drawing's tilt, kept as it is.
     */
    data class Geometry(
        val faceRadius: Float = 0.175f,
        val eyeLeftX: Float = -0.415f,
        val eyeLeftY: Float = -0.075f,
        val eyeLeftR: Float = 0.168f,
        val eyeRightX: Float = 0.446f,
        val eyeRightY: Float = -0.283f,
        val eyeRightR: Float = 0.160f,
        val smileX: Float = 0.064f,
        val smileY: Float = -0.195f,
        val smileRadius: Float = 0.523f,
        val smileStart: Float = 35.4f,
        val smileSweep: Float = 68.4f,
        val smileStroke: Float = 0.145f,
    )

    val GEO = Geometry()

    /** How far the petals reach from the face's centre, in face radii (2.625 of them at the widest petal). */
    fun reach(): Float = OUTLINE.max()

    /** The petal edge at [index] (wrapping), as a share of the face radius. */
    fun edge(index: Int): Float = OUTLINE[((index % OUTLINE.size) + OUTLINE.size) % OUTLINE.size]

    /** The mark fits its canvas when its reach stays inside half the side. */
    fun fitsCanvas(): Boolean = reach() * GEO.faceRadius <= 0.5f

    /** A petal's angle, counterclockwise from 3 o'clock: [OUTLINE]'s own step. */
    fun step(): Float = 360f / OUTLINE.size
}

/** Draws the daisy into this scope: the petals, then the face on top (the eyes and smile only with [face]). */
internal fun DrawScope.drawDaisy(face: Boolean = true) {
    val side = size.minDimension
    if (side <= 0f) return
    val center = Offset(size.width / 2f, size.height / 2f)
    val g = DaisyMark.GEO
    val r = side * g.faceRadius
    val n = DaisyMark.OUTLINE.size

    fun edgePoint(i: Int): Offset {
        val a = Math.toRadians(i * 360.0 / n)
        val d = DaisyMark.edge(i) * r
        return Offset(center.x + (d * cos(a)).toFloat(), center.y - (d * sin(a)).toFloat())
    }

    // One closed curve through the sampled edge, rounded at every sample: at 20dp as clean as at 96dp, and no
    // outline to thicken at any size.
    val petals = Path()
    val start = midpoint(edgePoint(n - 1), edgePoint(0))
    petals.moveTo(start.x, start.y)
    for (i in 0 until n) {
        val p = edgePoint(i)
        val next = midpoint(p, edgePoint(i + 1))
        petals.quadraticTo(p.x, p.y, next.x, next.y)
    }
    petals.close()
    drawPath(petals, DaisyMark.PETAL)

    drawCircle(DaisyMark.FACE, radius = r, center = center)
    if (!face) return

    for ((ex, ey, er) in listOf(
        Triple(g.eyeLeftX, g.eyeLeftY, g.eyeLeftR),
        Triple(g.eyeRightX, g.eyeRightY, g.eyeRightR),
    )) {
        drawCircle(DaisyMark.INK, radius = er * r, center = Offset(center.x + ex * r, center.y + ey * r))
    }
    val smileRadius = g.smileRadius * r
    val smileCenter = Offset(center.x + g.smileX * r, center.y + g.smileY * r)
    drawArc(
        color = DaisyMark.INK,
        startAngle = g.smileStart,
        sweepAngle = g.smileSweep,
        useCenter = false,
        topLeft = Offset(smileCenter.x - smileRadius, smileCenter.y - smileRadius),
        size = Size(smileRadius * 2f, smileRadius * 2f),
        style = Stroke(width = g.smileStroke * r, cap = StrokeCap.Round),
    )
}

private fun midpoint(a: Offset, b: Offset): Offset = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)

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
 * The mark on its own deep-teal tile, as the launcher icon shows it: the app's avatar on the home screen, at the top
 * of the menu and on the profile card. One colour with the icon's background, so the mark never floats on a tone the
 * drawing was not made for.
 */
@Composable
fun DaisyAvatar(size: Dp = 44.dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .shadow(
                size / 6,
                CircleShape,
                ambientColor = DaisyMark.BACKDROP.copy(alpha = 0.30f),
                spotColor = DaisyMark.BACKDROP.copy(alpha = 0.26f),
            )
            .clip(CircleShape)
            .background(DaisyMark.BACKDROP),
        contentAlignment = Alignment.Center,
    ) {
        DaisyLogo(size = size * 0.74f)
    }
}
