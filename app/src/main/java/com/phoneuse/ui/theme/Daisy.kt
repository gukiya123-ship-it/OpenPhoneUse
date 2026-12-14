package com.phoneuse.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The app's name and its voice: Daisy (데이지), the flower that does the phone's errands. Every screen reads its
 * name from here, so one place renames the app instead of a hunt through the strings.
 */
object DaisyBrand {
    /** The brand aqua (#00CEC8) the app keeps for its buttons, switches and the working light. */
    // The pastel aqua of this design: the point colour of the whole app (#45C4C0).
    val AQUA = Color(0xFF45C4C0)

    /** The name the app shows for itself, in the launcher's language. */
    fun name(): String = tr("Daisy", "데이지")

    /** One line under the name: what this flower is for. */
    fun tagline(): String = tr("The quiet friend in your phone who keeps your day in order", "당신의 하루를 조용히 챙기는 폰 속 친구")

    /** The greeting on the home screen. */
    fun greeting(): String = tr("Hello, I'm Daisy", "오늘도 곁에 있을게요, 데이지예요")

    /** The line under the greeting. */
    fun homeLine(): String = tr("Just say it — finding, booking and tidying are mine to do on the phone", "말씀만 해 주세요. 찾고, 예약하고, 정리하는 건 제가 폰에서 할게요")

    fun drawerTitle(): String = name()

    fun drawerSubtitle(): String = tagline()

    /** The third tab: ready-made things to have Daisy do, each one a tap from running. */
    fun exploreTitle(): String = tr("Explore", "둘러보기")

    fun exploreSubtitle(): String = tr("One tap: Daisy handles it and shows you the result", "누르면 알아서, 끝나면 결과만 보여드려요")

    fun mineTitle(): String = tr("Me", "마이")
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

    drawDaisyFace(r, center, face)
}

/**
 * The same flower while a task runs. Each of the seven petals is a shape of its own, hinged at its own base (not at
 * the flower's centre), so every petal turns on its own axis: as the wave reaches it, it leans around its base and
 * turns edge-on (its width narrows the way a petal turned away from you does), then falls back. The seven are a
 * seventh of the loop apart, so the flower ripples petal by petal instead of turning as one piece. The face is drawn
 * last and covers the bases, so nothing of the hinges shows.
 *
 * [phase] is the loop's position in radians (any value; a full turn repeats the effect).
 */
internal fun DrawScope.drawDaisyTurning(phase: Float, face: Boolean = true) {
    val side = size.minDimension
    if (side <= 0f) return
    val center = Offset(size.width / 2f, size.height / 2f)
    val r = side * DaisyMark.GEO.faceRadius
    for (p in 0 until DaisyMark.PETAL_COUNT) {
        // The petal's own outline, placed: a rounded curve through its edge points, closed at its base, so a petal
        // turned edge-on reads as a narrow petal instead of a spike.
        val points = DaisyPetals.outline(p).map { DaisyPetals.place(it, p, phase, center, r) }
        val petal = Path()
        petal.moveTo(points.first().x, points.first().y)
        for (i in 1 until points.size) {
            val at = points[i]
            val next = points.getOrElse(i + 1) { points.first() }
            val mid = midpoint(at, next)
            petal.quadraticTo(at.x, at.y, mid.x, mid.y)
        }
        petal.close()
        drawPath(petal, DaisyMark.PETAL)
    }
    drawDaisyFace(r, center, face)
}

/**
 * How the seven petals move while a task runs, as arithmetic apart from the canvas so it can be checked without a
 * device. Every petal has the same shape (its own slice of [DaisyMark.OUTLINE], in the flower's own coordinates),
 * a hinge at [PIVOT] face radii from the centre along the middle of its slice, and a place in the wave
 * ([offset] = a seventh of the loop per petal). Its lean and its turn come from the same angle, so a petal that is
 * leaning furthest is also the one turned most edge-on — a petal twisting about its own axis.
 */
internal object DaisyPetals {

    /** Where a petal is hinged, in face radii from the flower's centre along the petal's middle: just inside the
     *  face's edge, so every petal turns from its root and the face still covers where the roots meet. */
    const val PIVOT = 0.95f

    /** The furthest a petal leans around its hinge, either side, in radians (about 19°). */
    const val LEAN = 0.34f

    /** How narrow a petal looks when it is turned furthest away (share of its width). */
    const val NARROW = 0.55f

    /** The angle a petal's middle points at, counterclockwise from 3 o'clock, in degrees: a seventh of a turn each. */
    fun middle(index: Int): Float = (index + 0.5f) * 360f / DaisyMark.PETAL_COUNT

    /** About how many outline samples a petal takes (the last one may take one more). */
    fun slice(): Int = DaisyMark.OUTLINE.size / DaisyMark.PETAL_COUNT

    /**
     * The sample indices of petal [index], first to last: the slices tile the outline, and their ends are shared so
     * neighbouring petals meet at the edge instead of leaving a hairline gap.
     */
    fun samples(index: Int): IntRange {
        val n = DaisyMark.OUTLINE.size
        val start = index * n / DaisyMark.PETAL_COUNT
        val end = minOf(n, (index + 1) * n / DaisyMark.PETAL_COUNT)
        return start..end
    }

    /** This petal's share of the loop: the seven offsets are a seventh of a turn apart. */
    fun offset(index: Int): Float = index * TWO_PI / DaisyMark.PETAL_COUNT

    /** How far petal [index] leans around its hinge at [phase], in radians. */
    fun lean(index: Int, phase: Float): Float = sin(phase + offset(index)) * LEAN

    /** How wide petal [index] looks at [phase]: full when it faces you, [NARROW] when it is turned edge-on. */
    fun width(index: Int, phase: Float): Float = NARROW + (1f - NARROW) * abs(cos(phase + offset(index)))

    /**
     * Petal [index]'s outline in the flower's own coordinates (the centre at 0, +y down): its hinge at the origin,
     * the slice's edge points, and back to the hinge to close it.
     */
    fun outline(index: Int): List<Offset> {
        val r = 1f
        val a = Math.toRadians(middle(index).toDouble())
        val u = Offset(cos(a).toFloat(), -sin(a).toFloat())
        val v = Offset(sin(a).toFloat(), cos(a).toFloat())
        val pivot = Offset(u.x * PIVOT * r, u.y * PIVOT * r)
        val points = ArrayList<Offset>(slice() + 2)
        points.add(pivot)
        for (i in samples(index)) {
            val angle = Math.toRadians((i % DaisyMark.OUTLINE.size) * 360.0 / DaisyMark.OUTLINE.size)
            val d = DaisyMark.edge(i) * r
            points.add(Offset((d * cos(angle)).toFloat(), -(d * sin(angle)).toFloat()))
        }
        return points
    }

    /**
     * Where [point] (in the flower's own coordinates) lands on a canvas whose centre is [center] and whose face
     * radius is [r]: petal [index]'s lean and turn at [phase] applied around its hinge, then scaled out.
     */
    fun place(point: Offset, index: Int, phase: Float, center: Offset, r: Float): Offset {
        val a = Math.toRadians(middle(index).toDouble())
        val u = Offset(cos(a).toFloat(), -sin(a).toFloat())
        val v = Offset(sin(a).toFloat(), cos(a).toFloat())
        // The point in the petal's own frame: along its middle, and across it.
        val along = point.x * u.x + point.y * u.y
        val across = (point.x * v.x + point.y * v.y) * width(index, phase)
        val dx = along - PIVOT
        val angle = lean(index, phase).toDouble()
        val turnedAlong = (dx * cos(angle) - across * sin(angle) + PIVOT).toFloat()
        val turnedAcross = (dx * sin(angle) + across * cos(angle)).toFloat()
        return Offset(
            center.x + (u.x * turnedAlong + v.x * turnedAcross) * r,
            center.y + (u.y * turnedAlong + v.y * turnedAcross) * r,
        )
    }
}

/** The cream face with its eyes and smile, or just the disc when [face] is false. */
private fun DrawScope.drawDaisyFace(r: Float, center: Offset, face: Boolean) {
    val g = DaisyMark.GEO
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

/** One slow ripple of the petals; see [DaisyPetals] for how far each one leans. */
private const val TWO_PI = (2 * Math.PI).toFloat()

private fun midpoint(a: Offset, b: Offset): Offset = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)

/**
 * The daisy mark. Pass [description] where it is the only label (a button); leave it null when a name is beside it.
 *
 * [spinning] makes the petals turn while a task runs: each of the seven leans around its own hinge and turns
 * edge-on as the wave reaches it ([DaisyPetals]), a seventh of the loop apart; still, the drawing is exactly the
 * mark. It is the effect on the floating button while Daisy works — idle, the flower does not move.
 */
@Composable
fun DaisyLogo(
    size: Dp = 26.dp,
    modifier: Modifier = Modifier,
    description: String? = null,
    face: Boolean = true,
    spinning: Boolean = false,
) {
    val canvas = modifier
        .size(size)
        .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
    if (!spinning) {
        Canvas(canvas) { drawDaisy(face) }
        return
    }
    val turn = rememberInfiniteTransition(label = "daisy-petals")
    val phase by turn.animateFloat(
        initialValue = 0f,
        targetValue = TWO_PI,
        animationSpec = infiniteRepeatable(tween(PETAL_WAVE_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "petals",
    )
    Canvas(canvas) { drawDaisyTurning(phase, face) }
}

/** One whole wave around the flower; slow enough to read as a breath, not a spinner. */
private const val PETAL_WAVE_MS = 2400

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
