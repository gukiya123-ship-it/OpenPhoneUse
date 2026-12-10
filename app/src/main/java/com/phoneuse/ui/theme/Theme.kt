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
    // A calm, cool canvas so white cards read as cards, not as the page.
    bg = Color(0xFFF4F7F8),
    surface = Color(0xFFFFFFFF),
    line = Color(0xFFE3E9EC),
    lineSoft = Color(0xFFEDF2F4),
    inputBorder = Color(0xFFD7DFE4),
    text = Color(0xFF0C1418),
    textSub = Color(0xFF5E6B74),
    text2 = Color(0xFF2F3A41),
    // The user's own message: the brand colour as a tint, dark ink on top.
    bubble = Color(0xFFE2F8F6),
    primary = Color(0xFF00CEC8),
    onPrimary = Color(0xFF032725),
    accent = Color(0xFF00CEC8),
    accentText = Color(0xFF00706C),
    accentSoft = Color(0xFFE4F8F7),
    accentBorder = Color(0xFFA6E7E3),
    danger = Color(0xFFC63030),
    dangerSoft = Color(0xFFFDEDEC),
    dangerBorder = Color(0xFFF4C9C6),
    money = Color(0xFF96600B),
    moneySoft = Color(0xFFFBF3E6),
    moneyBorder = Color(0xFFEBD9BB),
    secure = Color(0xFF0C1418),
    secureSoft = Color(0xFFF1F5F7),
    secureBorder = Color(0xFFE3E9EC),
    success = Color(0xFF0B8F86),
    sunken = Color(0xFFF2F6F7),
    chip = Color(0xFFF7FAFB),
    segmentBg = Color(0xFFEDF2F4),
    segmentOn = Color(0xFFFFFFFF),
    switchOff = Color(0xFFCBD5DA),
    radioOff = Color(0xFFA6B2B9),
    scrim = Color(0x52101618),
    glow = Color(0xFF00CEC8),
    agentDot = Color(0xFF00CEC8),
    liveBg = Color(0xFFE4F8F7),
    liveBorder = Color(0xFFA6E7E3),
    liveText = Color(0xFF00706C),
    memory = Color(0xFF6B4FA8),
    memorySoft = Color(0xFFF3F0FB),
    memoryText = Color(0xFF2A1E45),
    guessBg = Color(0xFFFBF9FF),
)

/** The same brand at night: aqua still leads, so the app keeps one identity in both modes. */
val DarkPu = PuColors(
    dark = true,
    bg = Color(0xFF070C0E),
    surface = Color(0xFF101A1D),
    line = Color(0xFF1F2C30),
    lineSoft = Color(0xFF182327),
    inputBorder = Color(0xFF253338),
    text = Color(0xFFEAF2F4),
    textSub = Color(0xFF8FA2A9),
    text2 = Color(0xFFC3D1D6),
    bubble = Color(0xFF0F3B39),
    primary = Color(0xFF00CEC8),
    onPrimary = Color(0xFF032725),
    accent = Color(0xFF00CEC8),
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

private val BaseText = TextStyle(fontFamily = PlexSans, fontSize = 15.sp, lineHeight = 24.sp)

private val PuTypography = Typography().let { t ->
    Typography(
        displayLarge = t.displayLarge.copy(fontFamily = PlexSans),
        displayMedium = t.displayMedium.copy(fontFamily = PlexSans),
        displaySmall = t.displaySmall.copy(fontFamily = PlexSans),
        headlineLarge = t.headlineLarge.copy(fontFamily = PlexSans),
        headlineMedium = t.headlineMedium.copy(fontFamily = PlexSans),
        headlineSmall = t.headlineSmall.copy(fontFamily = PlexSans),
        titleLarge = t.titleLarge.copy(fontFamily = PlexSans),
        titleMedium = t.titleMedium.copy(fontFamily = PlexSans),
        titleSmall = t.titleSmall.copy(fontFamily = PlexSans),
        bodyLarge = BaseText,
        bodyMedium = BaseText,
        bodySmall = t.bodySmall.copy(fontFamily = PlexSans),
        labelLarge = t.labelLarge.copy(fontFamily = PlexSans),
        labelMedium = t.labelMedium.copy(fontFamily = PlexSans),
        labelSmall = t.labelSmall.copy(fontFamily = PlexSans),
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
