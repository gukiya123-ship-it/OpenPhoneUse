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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.unit.sp
import com.phoneuse.R
import com.phoneuse.app.ThemeMode

/** Design tokens for the light and dark themes. */
@Immutable
data class PuColors(
    val dark: Boolean,
    val bg: Color,
    val surface: Color,
    val line: Color,
    val lineSoft: Color,
    val inputBorder: Color,
    val text: Color,
    val textSub: Color,
    /** Secondary body text (step lines, card bodies). */
    val text2: Color,
    val bubble: Color,
    /** Fill of primary buttons, send/stop and switches: the text colour. */
    val primary: Color,
    val onPrimary: Color,
    val accent: Color,
    val accentText: Color,
    val accentSoft: Color,
    val accentBorder: Color,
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
    /** Sunken boxes inside cards (file lists, quoted content). */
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
    /** Memory purple: used-memory chips, the "기억했어요" line. */
    val memory: Color,
    val memorySoft: Color,
    val memoryText: Color,
    /** Background of a memory the app is not sure about ("맞나요?"). */
    val guessBg: Color,
)

/**
 * The aqua brand: #00CEC8 is the point colour of the whole app (filled buttons, send, switches, live badges,
 * focus rings). On white it is too light for text, so text and icons on the surface use [accentText]
 * (#00706E, AA on white) and the fills use [accentSoft].
 */
val LightPu = PuColors(
    dark = false,
    // Warm porcelain: white cards on a quiet off-white page, never a cold material grey.
    bg = Color(0xFFF7F8FA),
    surface = Color(0xFFFFFFFF),
    line = Color(0xFFECEEF2),
    lineSoft = Color(0xFFF1F3F6),
    inputBorder = Color(0xFFE3E6EC),
    text = Color(0xFF181A1F),
    textSub = Color(0xFF6B7280),
    text2 = Color(0xFF3A3F47),
    // The user's own message: the pastel aqua tint, deep ink on top.
    bubble = Color(0xFFDDF4F2),
    // The call-to-action ink: a deep charcoal pill, the one dark accent of the light screen.
    primary = Color(0xFF181A1F),
    onPrimary = Color(0xFFFFFFFF),
    accent = Color(0xFF45C4C0),
    accentText = Color(0xFF1B8A86),
    accentSoft = Color(0xFFE8F8F7),
    accentBorder = Color(0xFFC9EDEA),
    danger = Color(0xFFC0392B),
    dangerSoft = Color(0xFFFDEEEC),
    dangerBorder = Color(0xFFF3D2CD),
    money = Color(0xFF8A5A0B),
    moneySoft = Color(0xFFFBF4E8),
    moneyBorder = Color(0xFFEEDFC4),
    secure = Color(0xFF181A1F),
    secureSoft = Color(0xFFF4F5F8),
    secureBorder = Color(0xFFECEEF2),
    success = Color(0xFF12897F),
    sunken = Color(0xFFF4F6F8),
    chip = Color(0xFFF4F6F8),
    segmentBg = Color(0xFFEFF2F5),
    segmentOn = Color(0xFFFFFFFF),
    switchOff = Color(0xFFCFD5DD),
    radioOff = Color(0xFFAAB1BC),
    scrim = Color(0x52181A1F),
    glow = Color(0xFF45C4C0),
    agentDot = Color(0xFF45C4C0),
    liveBg = Color(0xFFE8F8F7),
    liveBorder = Color(0xFFC9EDEA),
    liveText = Color(0xFF1B8A86),
    memory = Color(0xFF6B4FA8),
    memorySoft = Color(0xFFF3F0FB),
    memoryText = Color(0xFF2A1E45),
    guessBg = Color(0xFFFBF9FF),
)

/** The same brand at night: aqua still leads, so the app keeps one identity in both modes. */
val DarkPu = PuColors(
    dark = true,
    bg = Color(0xFF0E1013),
    surface = Color(0xFF171A1F),
    line = Color(0xFF262B33),
    lineSoft = Color(0xFF1C2026),
    inputBorder = Color(0xFF2C323B),
    text = Color(0xFFF2F4F7),
    textSub = Color(0xFF9AA3AF),
    text2 = Color(0xFFCBD2DA),
    bubble = Color(0xFF133533),
    primary = Color(0xFF45C4C0),
    onPrimary = Color(0xFF0B1B1A),
    accent = Color(0xFF45C4C0),
    accentText = Color(0xFF6FE7E1),
    accentSoft = Color(0xFF0A2A29),
    accentBorder = Color(0xFF17514F),
    danger = Color(0xFFFF8B80),
    dangerSoft = Color(0xFF35191A),
    dangerBorder = Color(0xFF552A28),
    money = Color(0xFFF0C078),
    moneySoft = Color(0xFF2E2415),
    moneyBorder = Color(0xFF4A3A20),
    secure = Color(0xFFEAF2F4),
    secureSoft = Color(0xFF162125),
    secureBorder = Color(0xFF1F2C30),
    success = Color(0xFF5FE7DF),
    sunken = Color(0xFF131F23),
    chip = Color(0xFF142024),
    segmentBg = Color(0xFF162327),
    segmentOn = Color(0xFF22343A),
    switchOff = Color(0xFF2B3B41),
    radioOff = Color(0xFF52676E),
    scrim = Color(0x8C000000),
    glow = Color(0xFF00CEC8),
    agentDot = Color(0xFF00CEC8),
    liveBg = Color(0xFF0A2A29),
    liveBorder = Color(0xFF17514F),
    liveText = Color(0xFF6FE7E1),
    memory = Color(0xFFBFAEF5),
    memorySoft = Color(0xFF201B33),
    memoryText = Color(0xFFEDE8FF),
    guessBg = Color(0xFF171129),
)

val LocalPu = staticCompositionLocalOf { LightPu }

/** Shorthand for the current palette. */
val pu: PuColors
    @Composable get() = LocalPu.current

private val fontProvider = GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = R.array.com_google_android_gms_fonts_certs,
)

/** IBM Plex Sans KR, downloaded on demand; text falls back to the system sans-serif until (or unless) it loads. */
val PlexSans = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { w ->
        Font(GoogleFont("IBM Plex Sans KR"), fontProvider, w)
    },
)

/** IBM Plex Mono for times, distances and counts. */
val PlexMono = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold).map { w ->
        Font(GoogleFont("IBM Plex Mono"), fontProvider, w)
    },
)

/** Tabular figures, as the boards' `.mono` class. */
val MonoStyle = TextStyle(fontFamily = PlexMono, fontFeatureSettings = "tnum")

/**
 * The type scale (v0.0.59): one body size for messages and cards, one caption size for step lines and metadata, and
 * Hangul tracking a hair tight so a line of Korean does not read as spaced out. Everything else is built on these.
 */
private val BaseText = TextStyle(
    fontFamily = PlexSans,
    fontSize = 15.5.sp,
    lineHeight = 23.sp,
    letterSpacing = (-0.1).sp,
)

/** Step lines, timestamps, counts: small but still a comfortable line for Hangul. */
private val CaptionText = TextStyle(
    fontFamily = PlexSans,
    fontSize = 12.5.sp,
    lineHeight = 18.sp,
    letterSpacing = 0.sp,
)

/** A button or a chip label: 14sp medium, so it reads as a control and not as body text. */
private val ControlText = TextStyle(
    fontFamily = PlexSans,
    fontSize = 14.sp,
    lineHeight = 20.sp,
    fontWeight = FontWeight.Medium,
    letterSpacing = 0.sp,
)

private val PuTypography = Typography().let { t ->
    Typography(
        displayLarge = t.displayLarge.copy(fontFamily = PlexSans),
        displayMedium = t.displayMedium.copy(fontFamily = PlexSans),
        displaySmall = t.displaySmall.copy(fontFamily = PlexSans),
        headlineLarge = t.headlineLarge.copy(fontFamily = PlexSans, fontWeight = FontWeight.SemiBold),
        headlineMedium = t.headlineMedium.copy(fontFamily = PlexSans, fontWeight = FontWeight.SemiBold),
        headlineSmall = t.headlineSmall.copy(fontFamily = PlexSans, fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontFamily = PlexSans, fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontFamily = PlexSans, fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
        titleSmall = t.titleSmall.copy(fontFamily = PlexSans, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
        bodyLarge = BaseText,
        bodyMedium = BaseText,
        bodySmall = CaptionText,
        labelLarge = ControlText,
        labelMedium = t.labelMedium.copy(fontFamily = PlexSans, fontSize = 12.5.sp, lineHeight = 17.sp),
        labelSmall = t.labelSmall.copy(fontFamily = PlexSans, fontSize = 11.5.sp, lineHeight = 16.sp),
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
            outlineVariant = c.line, error = c.danger, surfaceContainerLow = c.surface, surfaceContainer = c.surface,
            surfaceContainerHigh = c.surface, surfaceContainerHighest = c.surface, scrim = Color.Black,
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
