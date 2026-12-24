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
 * Scheme B (Warm-white / Graphite / Low-saturation Iris) design tokens.
 * Directly mapped from docs/design/ui-b/DESIGN-TOKENS.md.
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
    bgCanvas = Color(0xFFFAF9F6),
    surfaceCard = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFF5F3EE),
    surfaceTrack = Color(0xFFEEECE6),
    borderHairline = Color(0xFFE7E5E0),
    ctaGraphite = Color(0xFF141413),
    onCta = Color(0xFFFFFFFF),
    accentIris = Color(0xFF2563EB),
    accentIrisSoft = Color(0xFFEFF6FF),
    accentIrisSoftAlt = Color(0xFFE8F0FE),
    accentIrisBorder = Color(0xFFBFDBFE),
    inkPrimary = Color(0xFF141413),
    inkSecondary = Color(0xFF57534E),
    inkMuted = Color(0xFF78716C),
    semanticSuccess = Color(0xFF16A34A),
    semanticSuccessBg = Color(0xFFDCFCE7),
    semanticSuccessBorder = Color(0xFF86EFAC),
    semanticWarning = Color(0xFFD97706),
    semanticWarningBg = Color(0xFFFEF3C7),
    semanticWarningBorder = Color(0xFFFDE68A),
    semanticDanger = Color(0xFFE11D48),
    semanticDangerInk = Color(0xFFBE123C),
    semanticDangerBg = Color(0xFFFFE4E6),
    semanticDangerBorder = Color(0xFFFECDD3),
    codeSurface = Color(0xFF1E1D24),
    codeText = Color(0xFFF3F0F8),
    codeKeyword = Color(0xFFC4B5FD),
    isDark = false,
)

internal val SchemeBDarkPalette = SchemeBColorPalette(
    bgCanvas = Color(0xFF16151A),
    surfaceCard = Color(0xFF201F26),
    surfaceSubtle = Color(0xFF27252F),
    surfaceTrack = Color(0xFF2F2D38),
    borderHairline = Color(0xFF3A3745),
    ctaGraphite = Color(0xFFF3F0E8),
    onCta = Color(0xFF1C1D22),
    accentIris = Color(0xFF93B4FF),
    accentIrisSoft = Color(0xFF1E2A45),
    accentIrisSoftAlt = Color(0xFF243252),
    accentIrisBorder = Color(0xFF3D5488),
    inkPrimary = Color(0xFFF5F3EF),
    inkSecondary = Color(0xFFC7C4CE),
    inkMuted = Color(0xFFA09CA8),
    semanticSuccess = Color(0xFF7AD6A8),
    semanticSuccessBg = Color(0xFF173126),
    semanticSuccessBorder = Color(0xFF2F6B50),
    semanticWarning = Color(0xFFF5C478),
    semanticWarningBg = Color(0xFF332714),
    semanticWarningBorder = Color(0xFF705226),
    semanticDanger = Color(0xFFE56B76),
    semanticDangerInk = Color(0xFFFFB4BC),
    semanticDangerBg = Color(0xFF381C21),
    semanticDangerBorder = Color(0xFF7D343E),
    codeSurface = Color(0xFF121117),
    codeText = Color(0xFFF3F0F8),
    codeKeyword = Color(0xFFC4B5FD),
    isDark = true,
)

internal val LocalSchemeBColors = staticCompositionLocalOf { SchemeBLightPalette }

/**
 * Borderless warm-white paper palette for the v0.1.0 live reading canvas.
 * Light tokens mirror the approved editorial-paper direction; dark tokens stay readable.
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
    val purple: Color = Color(0xFF7C3AED),
    val purpleSoft: Color = Color(0xFFF3E8FF),
    val successSoft: Color = Color(0xFFDCFCE7),
)

internal val LivePaperLight = LivePaperColors(
    paper = Color(0xFFFAF9F6),
    surface = Color(0xFFFFFFFF),
    subtle = Color(0xFFF2F0EB),
    ink = Color(0xFF141413),
    inkSecondary = Color(0xFF57534E),
    inkMuted = Color(0xFF78716C),
    hairline = Color(0xFFE7E5E0),
    blue = Color(0xFF2563EB),
    blueSoft = Color(0xFFEFF6FF),
    amber = Color(0xFFF59E0B),
    amberSoft = Color(0xFFFFFBEB),
    danger = Color(0xFFE11D48),
    dangerSoft = Color(0xFFFFE4E6),
    success = Color(0xFF16A34A),
    neutralDot = Color(0xFF9CA3AF),
    isDark = false,
    purple = Color(0xFF7C3AED),
    purpleSoft = Color(0xFFF3E8FF),
    successSoft = Color(0xFFDCFCE7),
)

internal val LivePaperDark = LivePaperColors(
    paper = Color(0xFF16151A),
    surface = Color(0xFF201F26),
    subtle = Color(0xFF27252F),
    ink = Color(0xFFF5F3EF),
    inkSecondary = Color(0xFFC7C4CE),
    inkMuted = Color(0xFFA09CA8),
    hairline = Color(0xFF3A3745),
    blue = Color(0xFF93B4FF),
    blueSoft = Color(0xFF1E2A45),
    amber = Color(0xFFF5C478),
    amberSoft = Color(0xFF332714),
    danger = Color(0xFFE56B76),
    dangerSoft = Color(0xFF381C21),
    success = Color(0xFF7AD6A8),
    neutralDot = Color(0xFF8F8C98),
    isDark = true,
    purple = Color(0xFFC4B5FD),
    purpleSoft = Color(0xFF2B2245),
    successSoft = Color(0xFF173126),
)

@Composable
internal fun livePaperColors(): LivePaperColors =
    if (schemeBColors().isDark) LivePaperDark else LivePaperLight

/**
 * Scheme B typography scale with a hard minimum floor of 12sp across all styles.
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
        fontSize = 18.sp,
        lineHeight = 24.sp,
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
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) SchemeBDarkPalette else SchemeBLightPalette
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.accentIris,
            onPrimary = Color(0xFF1C1D22),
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
            secondary = palette.ctaGraphite,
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
