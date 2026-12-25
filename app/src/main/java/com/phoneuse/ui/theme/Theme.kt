package com.phoneuse.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.phoneuse.R
import com.phoneuse.app.ThemeMode

/**
 * Design tokens — "Daisy Bloom" (v0.0.83).
 *
 * A warm cream page with white cards floating on it, deep teal ink for the one committing action and for text, the
 * daisy's own aqua as the brand glow, and four soft pastel tones (lavender, peach, sage, pink) to tell kinds of
 * things apart: the user's own bubble and memories are lavender, money is peach, done/connected is sage, and
 * danger is a soft pink-red. Every screen draws from the same palette, so light and dark keep one identity.
 */
@Immutable
data class PuColors(
    val dark: Boolean,
    val bg: Color,
    val surface: Color,
    /** Cards and sheets that sit one step above [surface] (dark mode needs the lift). */
    val elevated: Color,
    val line: Color,
    val lineSoft: Color,
    val inputBorder: Color,
    val text: Color,
    val textSub: Color,
    /** Secondary body text (step lines, card bodies). */
    val text2: Color,
    val bubble: Color,
    /** Hairline of the user's own bubble. */
    val bubbleBorder: Color,
    /** Fill of primary buttons, send/stop and switches: the deep ink (light) or brand aqua (dark). */
    val primary: Color,
    val onPrimary: Color,
    val accent: Color,
    val accentText: Color,
    val accentSoft: Color,
    val accentBorder: Color,
    /** Lavender pastel: the user's bubble, memory chips, quiet highlights. */
    val lavender: Color,
    val lavenderSoft: Color,
    val lavenderBorder: Color,
    /** Peach pastel: money, warm highlights. */
    val peach: Color,
    val peachSoft: Color,
    val peachBorder: Color,
    /** Sage pastel: done, connected, healthy. */
    val sage: Color,
    val sageSoft: Color,
    val sageBorder: Color,
    /** Soft pink-red: danger, alerts, stop. */
    val pink: Color,
    val pinkSoft: Color,
    val pinkBorder: Color,
    val danger: Color,
    val dangerSoft: Color,
    val dangerBorder: Color,
    val money: Color,
    val moneySoft: Color,
    val moneyBorder: Color,
    val secure: Color,
    val secureSoft: Color,
    val secureBorder: Color,
    val success: Color,
    /** Sunken boxes inside cards (search fields, file lists, quoted content). */
    val sunken: Color,
    val chip: Color,
    val segmentBg: Color,
    val segmentOn: Color,
    val switchOff: Color,
    val radioOff: Color,
    val scrim: Color,
    val glow: Color,
    val agentDot: Color,
    val liveBg: Color,
    val liveBorder: Color,
    val liveText: Color,
    /** Memory lavender: used-memory chips, the "기억했어요" line. */
    val memory: Color,
    val memorySoft: Color,
    val memoryText: Color,
    /** Background of a memory the app is not sure about ("맞나요?"). */
    val guessBg: Color,
)

/** Light: soft cream page, white cards, deep teal ink, pastel points. */
val LightPu = PuColors(
    dark = false,
    bg = Color(0xFFFAF8F4),
    surface = Color(0xFFFFFFFF),
    elevated = Color(0xFFFFFFFF),
    line = Color(0xFFEFE9E0),
    lineSoft = Color(0xFFF4F0E8),
    inputBorder = Color(0xFFE5DFD4),
    text = Color(0xFF13201F),
    text2 = Color(0xFF3B4847),
    textSub = Color(0xFF66736F),
    bubble = Color(0xFFEEEBFF),
    bubbleBorder = Color(0xFFDBD5FF),
    primary = Color(0xFF0E3B3A),
    onPrimary = Color(0xFFFFFFFF),
    accent = Color(0xFF2FD8CC),
    accentText = Color(0xFF04726D),
    accentSoft = Color(0xFFE3F8F6),
    accentBorder = Color(0xFFBEEFEA),
    lavender = Color(0xFF6656D9),
    lavenderSoft = Color(0xFFEFECFF),
    lavenderBorder = Color(0xFFDAD3FF),
    peach = Color(0xFFA9582F),
    peachSoft = Color(0xFFFFF0E4),
    peachBorder = Color(0xFFFFD9BF),
    sage = Color(0xFF3C7854),
    sageSoft = Color(0xFFE8F3EA),
    sageBorder = Color(0xFFC9E5D2),
    pink = Color(0xFFC2476B),
    pinkSoft = Color(0xFFFFEAF0),
    pinkBorder = Color(0xFFFFD2DE),
    danger = Color(0xFFBF3B50),
    dangerSoft = Color(0xFFFFEAEE),
    dangerBorder = Color(0xFFFFD0DA),
    money = Color(0xFFA9582F),
    moneySoft = Color(0xFFFFF0E4),
    moneyBorder = Color(0xFFFFD9BF),
    secure = Color(0xFF13201F),
    secureSoft = Color(0xFFF3F0EA),
    secureBorder = Color(0xFFEFE9E0),
    success = Color(0xFF2F7D57),
    sunken = Color(0xFFF4F1EB),
    chip = Color(0xFFF4F1EB),
    segmentBg = Color(0xFFF1EEE7),
    segmentOn = Color(0xFFFFFFFF),
    switchOff = Color(0xFFD9D3C9),
    radioOff = Color(0xFFB6B1A7),
    scrim = Color(0x6113201F),
    glow = Color(0xFF43EBD9),
    agentDot = Color(0xFF2FD8CC),
    liveBg = Color(0xFFE3F8F6),
    liveBorder = Color(0xFFBEEFEA),
    liveText = Color(0xFF04726D),
    memory = Color(0xFF6656D9),
    memorySoft = Color(0xFFEFECFF),
    memoryText = Color(0xFF2B2258),
    guessBg = Color(0xFFFBF9FF),
)

/** Dark: warm near-black, warm charcoal cards, aqua leads. */
val DarkPu = PuColors(
    dark = true,
    bg = Color(0xFF100F0D),
    surface = Color(0xFF1A1916),
    elevated = Color(0xFF211F1B),
    line = Color(0xFF2D2925),
    lineSoft = Color(0xFF23201D),
    inputBorder = Color(0xFF3A352F),
    text = Color(0xFFF6F2EC),
    textSub = Color(0xFF9C958C),
    text2 = Color(0xFFD3CDC5),
    bubble = Color(0xFF2B2650),
    bubbleBorder = Color(0xFF413A73),
    primary = Color(0xFF4FE3D6),
    onPrimary = Color(0xFF06211F),
    accent = Color(0xFF43EBD9),
    accentText = Color(0xFF7BF1E7),
    accentSoft = Color(0xFF0E2C2A),
    accentBorder = Color(0xFF1C4C49),
    lavender = Color(0xFFC4B9FF),
    lavenderSoft = Color(0xFF221E3D),
    lavenderBorder = Color(0xFF37315F),
    peach = Color(0xFFFFC49B),
    peachSoft = Color(0xFF2E2118),
    peachBorder = Color(0xFF4B3625),
    sage = Color(0xFF9BD8AE),
    sageSoft = Color(0xFF15271B),
    sageBorder = Color(0xFF26412F),
    pink = Color(0xFFFF9FB8),
    pinkSoft = Color(0xFF2F1822),
    pinkBorder = Color(0xFF4C2533),
    danger = Color(0xFFFF8E9B),
    dangerSoft = Color(0xFF35181D),
    dangerBorder = Color(0xFF57272F),
    money = Color(0xFFFFC49B),
    moneySoft = Color(0xFF2E2118),
    moneyBorder = Color(0xFF4B3625),
    secure = Color(0xFFEAF4F2),
    secureSoft = Color(0xFF162222),
    secureBorder = Color(0xFF22302F),
    success = Color(0xFF7ADFA0),
    sunken = Color(0xFF23211D),
    chip = Color(0xFF23211D),
    segmentBg = Color(0xFF201E1A),
    segmentOn = Color(0xFF302C27),
    switchOff = Color(0xFF3B3630),
    radioOff = Color(0xFF605A51),
    scrim = Color(0x99000000),
    glow = Color(0xFF43EBD9),
    agentDot = Color(0xFF43EBD9),
    liveBg = Color(0xFF0E2C2A),
    liveBorder = Color(0xFF1C4C49),
    liveText = Color(0xFF7BF1E7),
    memory = Color(0xFFC4B9FF),
    memorySoft = Color(0xFF221E3D),
    memoryText = Color(0xFFEDE9FF),
    guessBg = Color(0xFF17142A),
)

val LocalPu = staticCompositionLocalOf { LightPu }

/** Shorthand for the current palette. */
val pu: PuColors
    @Composable get() = LocalPu.current

/**
 * Pretendard, bundled in the APK so the typography is the same on every phone and needs no network.
 * [PlexSans] keeps its old name (every screen imports it) and now resolves to Pretendard.
 */
val PlexSans = FontFamily(
    Font(R.font.pretendard_regular, FontWeight.Normal),
    Font(R.font.pretendard_medium, FontWeight.Medium),
    Font(R.font.pretendard_semibold, FontWeight.SemiBold),
    Font(R.font.pretendard_bold, FontWeight.Bold),
)

/** Figures for times, distances and counts: Pretendard's tabular figures. */
val PlexMono = PlexSans

/** Tabular figures, as the boards' `.mono` class. */
val MonoStyle = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")

/**
 * The type scale (v0.0.83): Pretendard with a clear hierarchy — a 24sp page title, 17sp section titles, one 15.5sp
 * body for messages and cards, 13sp captions for step lines and metadata, and Hangul tracking a hair tight so a line
 * of Korean does not read as spaced out.
 */
private val BaseText = TextStyle(
    fontFamily = PlexSans,
    fontSize = 15.5.sp,
    lineHeight = 23.5.sp,
    letterSpacing = (-0.15).sp,
)

/** Step lines, timestamps, counts: small but still a comfortable line for Hangul. */
private val CaptionText = TextStyle(
    fontFamily = PlexSans,
    fontSize = 13.sp,
    lineHeight = 18.5.sp,
    letterSpacing = (-0.05).sp,
)

/** A button or a chip label: 14.5sp medium, so it reads as a control and not as body text. */
private val ControlText = TextStyle(
    fontFamily = PlexSans,
    fontSize = 14.5.sp,
    lineHeight = 20.sp,
    fontWeight = FontWeight.Medium,
    letterSpacing = (-0.1).sp,
)

private val PuTypography = Typography().let { t ->
    Typography(
        displayLarge = t.displayLarge.copy(fontFamily = PlexSans),
        displayMedium = t.displayMedium.copy(fontFamily = PlexSans),
        displaySmall = t.displaySmall.copy(fontFamily = PlexSans),
        headlineLarge = t.headlineLarge.copy(fontFamily = PlexSans, fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineMedium = t.headlineMedium.copy(fontFamily = PlexSans, fontSize = 24.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
        headlineSmall = t.headlineSmall.copy(fontFamily = PlexSans, fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.35).sp),
        titleLarge = t.titleLarge.copy(fontFamily = PlexSans, fontSize = 19.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        titleMedium = t.titleMedium.copy(fontFamily = PlexSans, fontSize = 16.5.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleSmall = t.titleSmall.copy(fontFamily = PlexSans, fontSize = 14.5.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = BaseText,
        bodyMedium = BaseText,
        bodySmall = CaptionText,
        labelLarge = ControlText,
        labelMedium = t.labelMedium.copy(fontFamily = PlexSans, fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
        labelSmall = t.labelSmall.copy(fontFamily = PlexSans, fontSize = 11.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    )
}

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/** [fontScale]: Settings "글자 크기", on top of the system font size. */
@Composable
fun PhoneUseTheme(dark: Boolean, fontScale: Float = 1f, content: @Composable () -> Unit) {
    val c = if (dark) DarkPu else LightPu
    val scheme = if (dark) {
        darkColorScheme(
            primary = c.primary, onPrimary = c.onPrimary, background = c.bg, onBackground = c.text,
            surface = c.surface, onSurface = c.text, onSurfaceVariant = c.textSub, outline = c.inputBorder,
            outlineVariant = c.line, error = c.danger, surfaceContainerLow = c.surface, surfaceContainer = c.elevated,
            surfaceContainerHigh = c.elevated, surfaceContainerHighest = c.elevated, scrim = Color.Black,
        )
    } else {
        lightColorScheme(
            primary = c.primary, onPrimary = c.onPrimary, background = c.bg, onBackground = c.text,
            surface = c.surface, onSurface = c.text, onSurfaceVariant = c.textSub, outline = c.inputBorder,
            outlineVariant = c.line, error = c.danger, surfaceContainerLow = c.surface, surfaceContainer = c.surface,
            surfaceContainerHigh = c.surface, surfaceContainerHighest = c.surface, scrim = Color.Black,
        )
    }
    val selection = TextSelectionColors(handleColor = c.accent, backgroundColor = c.accent.copy(alpha = 0.3f))
    MaterialTheme(colorScheme = scheme, typography = PuTypography) {
        CompositionLocalProvider(
            LocalPu provides c,
            androidx.compose.foundation.text.selection.LocalTextSelectionColors provides selection,
        ) {
            if (fontScale == 1f) {
                content()
            } else {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale * fontScale), content = content)
            }
        }
    }
}
