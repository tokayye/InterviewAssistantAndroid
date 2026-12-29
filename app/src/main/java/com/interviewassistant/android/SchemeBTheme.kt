package com.interviewassistant.android

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Jomi / Android 0.2.0 · Liquid Glass Minimal design tokens.
 * Light tokens follow the ice-blue liquid glass direction from the reviewed 020 design source;
 * dark tokens are the deep navy-black focus surface used by live assist and dual-phone reading.
 * Legacy symbol names are preserved so every existing screen and test keeps compiling.
 */
@Immutable
internal data class SchemeBColorPalette(
    val bgCanvas: Color,
    val surfaceCard: Color,
    val surfaceSubtle: Color,
    val surfaceTrack: Color,
    val borderHairline: Color,
    val ctaGraphite: Color,
    val onCta: Color,
    val accentIris: Color,
    val accentIrisSoft: Color,
    val accentIrisSoftAlt: Color,
    val accentIrisBorder: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val semanticSuccess: Color,
    val semanticSuccessBg: Color,
    val semanticSuccessBorder: Color,
    val semanticWarning: Color,
    val semanticWarningBg: Color,
    val semanticWarningBorder: Color,
    val semanticDanger: Color,
    val semanticDangerInk: Color,
    val semanticDangerBg: Color,
    val semanticDangerBorder: Color,
    val codeSurface: Color,
    val codeText: Color,
    val codeKeyword: Color,
    val isDark: Boolean,
)

internal val SchemeBLightPalette = SchemeBColorPalette(
    bgCanvas = Color(0xFFEBF1F8),
    surfaceCard = Color(0xFFF8FBFF),
    surfaceSubtle = Color(0xFFEEF4FB),
    surfaceTrack = Color(0xFFDCE8F6),
    borderHairline = Color(0xFFD9E4F2),
    ctaGraphite = Color(0xFF0A74FF),
    onCta = Color(0xFFFFFFFF),
    accentIris = Color(0xFF0A74FF),
    accentIrisSoft = Color(0xFFE6F1FF),
    accentIrisSoftAlt = Color(0xFFD9EBFF),
    accentIrisBorder = Color(0xFFBBD9FF),
    inkPrimary = Color(0xFF0B1220),
    inkSecondary = Color(0xFF566780),
    inkMuted = Color(0xFF7B8BA3),
    semanticSuccess = Color(0xFF16A34A),
    semanticSuccessBg = Color(0xFFE7F8EE),
    semanticSuccessBorder = Color(0xFFB7EBC9),
    semanticWarning = Color(0xFFD97706),
    semanticWarningBg = Color(0xFFFFF7E6),
    semanticWarningBorder = Color(0xFFFDE2A8),
    semanticDanger = Color(0xFFE5484D),
    semanticDangerInk = Color(0xFFC42B31),
    semanticDangerBg = Color(0xFFFFECEC),
    semanticDangerBorder = Color(0xFFFFC9C9),
    codeSurface = Color(0xFF0F192A),
    codeText = Color(0xFFF4F9FF),
    codeKeyword = Color(0xFF5AC8FA),
    isDark = false,
)

internal val SchemeBDarkPalette = SchemeBColorPalette(
    bgCanvas = Color(0xFF060B14),
    surfaceCard = Color(0xFF121D30),
    surfaceSubtle = Color(0xFF0F192A),
    surfaceTrack = Color(0xFF1A2942),
    borderHairline = Color(0xFF24344F),
    ctaGraphite = Color(0xFF0A84FF),
    onCta = Color(0xFFFFFFFF),
    accentIris = Color(0xFF5AC8FA),
    accentIrisSoft = Color(0xFF12263D),
    accentIrisSoftAlt = Color(0xFF16304C),
    accentIrisBorder = Color(0xFF1F4A6E),
    inkPrimary = Color(0xFFF4F9FF),
    inkSecondary = Color(0xFFB9CBE0),
    inkMuted = Color(0xFF8FA7C4),
    semanticSuccess = Color(0xFF32D583),
    semanticSuccessBg = Color(0xFF102A22),
    semanticSuccessBorder = Color(0xFF1F5A45),
    semanticWarning = Color(0xFFFFB547),
    semanticWarningBg = Color(0xFF2A2113),
    semanticWarningBorder = Color(0xFF6B5222),
    semanticDanger = Color(0xFFFF6B6B),
    semanticDangerInk = Color(0xFFFF9B9B),
    semanticDangerBg = Color(0xFF331A20),
    semanticDangerBorder = Color(0xFF6E3038),
    codeSurface = Color(0xFF0A1220),
    codeText = Color(0xFFF4F9FF),
    codeKeyword = Color(0xFF5AC8FA),
    isDark = true,
)

internal val LocalSchemeBColors = staticCompositionLocalOf { SchemeBLightPalette }

/**
 * Deep-focus dark liquid glass palette for the live reading canvas and dual-phone page.
 * Live assist always uses the focused dark surface regardless of the system light/dark mode.
 */
@Immutable
internal data class LivePaperColors(
    val paper: Color,
    val surface: Color,
    val subtle: Color,
    val ink: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val hairline: Color,
    val blue: Color,
    val blueSoft: Color,
    val amber: Color,
    val amberSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val success: Color,
    val neutralDot: Color,
    val isDark: Boolean,
    val purple: Color = Color(0xFF5AC8FA),
    val purpleSoft: Color = Color(0xFF12263D),
    val successSoft: Color = Color(0xFF102A22),
)

internal val LivePaperLight = LivePaperColors(
    paper = Color(0xFF060B14),
    surface = Color(0xFF121D30),
    subtle = Color(0xFF16243A),
    ink = Color(0xFFF4F9FF),
    inkSecondary = Color(0xFFB9CBE0),
    inkMuted = Color(0xFF8FA7C4),
    hairline = Color(0x267DD3FC),
    blue = Color(0xFF0A84FF),
    blueSoft = Color(0xFF12263D),
    amber = Color(0xFFFFB547),
    amberSoft = Color(0xFF2A2113),
    danger = Color(0xFFFF6B6B),
    dangerSoft = Color(0xFF331A20),
    success = Color(0xFF32D583),
    neutralDot = Color(0xFF8FA7C4),
    isDark = true,
    purple = Color(0xFF5AC8FA),
    purpleSoft = Color(0xFF12263D),
    successSoft = Color(0xFF102A22),
)

internal val LivePaperDark = LivePaperColors(
    paper = Color(0xFF060B14),
    surface = Color(0xFF121D30),
    subtle = Color(0xFF16243A),
    ink = Color(0xFFF4F9FF),
    inkSecondary = Color(0xFFB9CBE0),
    inkMuted = Color(0xFF8FA7C4),
    hairline = Color(0x267DD3FC),
    blue = Color(0xFF0A84FF),
    blueSoft = Color(0xFF12263D),
    amber = Color(0xFFFFB547),
    amberSoft = Color(0xFF2A2113),
    danger = Color(0xFFFF6B6B),
    dangerSoft = Color(0xFF331A20),
    success = Color(0xFF32D583),
    neutralDot = Color(0xFF8FA7C4),
    isDark = true,
    purple = Color(0xFF5AC8FA),
    purpleSoft = Color(0xFF12263D),
    successSoft = Color(0xFF102A22),
)

/**
 * Light liquid-glass reading palette used when the user turns off the dark live focus
 * background. High-contrast dark ink keeps live/pair reading legible on the light canvas.
 */
internal val LivePaperLightGlass = LivePaperColors(
    paper = Color(0xFFEBF1F8),
    surface = Color(0xFFF8FBFF),
    subtle = Color(0xFFEEF4FB),
    ink = Color(0xFF0B1220),
    inkSecondary = Color(0xFF3F5068),
    inkMuted = Color(0xFF64748B),
    hairline = Color(0xFFD9E4F2),
    blue = Color(0xFF0A74FF),
    blueSoft = Color(0xFFE6F1FF),
    amber = Color(0xFFB45309),
    amberSoft = Color(0xFFFFF7E6),
    danger = Color(0xFFC42B31),
    dangerSoft = Color(0xFFFFECEC),
    success = Color(0xFF15803D),
    neutralDot = Color(0xFF64748B),
    isDark = false,
    purple = Color(0xFF0A74FF),
    purpleSoft = Color(0xFFE6F1FF),
    successSoft = Color(0xFFE7F8EE),
)

@Composable
internal fun livePaperColors(): LivePaperColors = livePaperFor(jomiDisplaySettings().darkLive)

internal fun livePaperFor(darkLive: Boolean): LivePaperColors =
    if (darkLive) LivePaperDark else LivePaperLightGlass

/**
 * Jomi typography scale with a hard minimum floor of 12sp across all styles.
 */
internal val SchemeBTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 23.sp,
        lineHeight = 30.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
)

@Composable
internal fun schemeBColors(): SchemeBColorPalette = LocalSchemeBColors.current

@Composable
internal fun SchemeBTheme(
    darkTheme: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val displaySettings = jomiDisplaySettings()
    val resolvedDarkTheme = darkTheme ?: JomiDisplayPrefs.resolveDarkTheme(
        displaySettings.appearance,
        isSystemInDarkTheme(),
    )
    val palette = if (resolvedDarkTheme) SchemeBDarkPalette else SchemeBLightPalette
    val colorScheme = if (resolvedDarkTheme) {
        darkColorScheme(
            primary = palette.accentIris,
            onPrimary = Color(0xFF06121F),
            primaryContainer = palette.accentIrisSoft,
            onPrimaryContainer = palette.inkPrimary,
            secondary = palette.accentIris,
            onSecondary = palette.onCta,
            secondaryContainer = palette.accentIrisSoftAlt,
            onSecondaryContainer = palette.inkPrimary,
            background = palette.bgCanvas,
            onBackground = palette.inkPrimary,
            surface = palette.surfaceCard,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.surfaceSubtle,
            onSurfaceVariant = palette.inkSecondary,
            outline = palette.borderHairline,
            outlineVariant = palette.borderHairline,
            error = palette.semanticDanger,
            onError = Color.White,
            errorContainer = palette.semanticDangerBg,
            onErrorContainer = palette.semanticDangerInk,
        )
    } else {
        lightColorScheme(
            primary = palette.accentIris,
            onPrimary = Color.White,
            primaryContainer = palette.accentIrisSoft,
            onPrimaryContainer = palette.accentIris,
            secondary = palette.accentIris,
            onSecondary = palette.onCta,
            secondaryContainer = palette.accentIrisSoftAlt,
            onSecondaryContainer = palette.inkPrimary,
            background = palette.bgCanvas,
            onBackground = palette.inkPrimary,
            surface = palette.surfaceCard,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.surfaceSubtle,
            onSurfaceVariant = palette.inkSecondary,
            outline = palette.borderHairline,
            outlineVariant = palette.borderHairline,
            error = palette.semanticDanger,
            onError = Color.White,
            errorContainer = palette.semanticDangerBg,
            onErrorContainer = palette.semanticDangerInk,
        )
    }
    CompositionLocalProvider(LocalSchemeBColors provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SchemeBTypography,
            content = content,
        )
    }
}
