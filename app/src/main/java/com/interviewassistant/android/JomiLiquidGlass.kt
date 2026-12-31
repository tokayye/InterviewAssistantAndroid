package com.interviewassistant.android

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Jomi 0.2.0 · Liquid Glass Minimal design system.
 * Light ice-blue aurora canvas, white glass cards, bright blue primary actions;
 * deep navy-black focus surface for live assist.
 */
internal object JomiLiquidTokens {
    val LightBgTop = Color(0xFFF4F8FF)
    val LightBgMid = Color(0xFFEBF1F8)
    val LightBgBottom = Color(0xFFDDE9F8)
    val LightInk = Color(0xFF0B1220)
    val LightMute = Color(0xFF566780)
    val LightMuted = Color(0xFF7B8BA3)
    val LightAccent = Color(0xFF0A74FF)
    val LightAccentTop = Color(0xFF1E88FF)
    val LightGlass = Color(0xC7FFFFFF)
    val LightGlassSolid = Color(0xFFFFFFFF)
    val LightLine = Color(0x140F172A)
    val LightRim = Color(0xEBFFFFFF)
    val LightTint = Color(0x1C0A74FF)
    val LightShadow = Color(0x140F172A)

    val DarkBg = Color(0xFF060B14)
    val DarkBgAlt = Color(0xFF070D19)
    val DarkGlass = Color(0xBD121D30)
    val DarkGlassSolid = Color(0xFF0F192A)
    val DarkInk = Color(0xFFF4F9FF)
    val DarkMute = Color(0xFF8FA7C4)
    val DarkLine = Color(0x267DD3FC)
    val DarkRim = Color(0x2EFFFFFF)
    val DarkAccent = Color(0xFF0A84FF)
    val DarkAccentAlt = Color(0xFF5AC8FA)
    val DarkTint = Color(0x245AC8FA)

    val LightCardShape = RoundedCornerShape(22.dp)
    val ButtonShape = RoundedCornerShape(14.dp)
}

internal fun Modifier.jomiLightLiquidBackground(): Modifier = background(
    Brush.linearGradient(
        colors = listOf(
            JomiLiquidTokens.LightBgTop,
            JomiLiquidTokens.LightBgMid,
            JomiLiquidTokens.LightBgBottom,
        ),
        start = Offset(0f, 0f),
        end = Offset(900f, 1700f),
    ),
)

internal fun Modifier.jomiDarkLiquidBackground(): Modifier = background(
    Brush.linearGradient(
        colors = listOf(
            Color(0xFF0A1628),
            JomiLiquidTokens.DarkBg,
            JomiLiquidTokens.DarkBgAlt,
            Color(0xFF04070E),
        ),
        start = Offset(0f, 0f),
        end = Offset(900f, 1700f),
    ),
)

/** Appearance-aware liquid-glass canvas: light ice-blue or deep navy according to prefs. */
@Composable
internal fun Modifier.jomiLiquidBackground(): Modifier {
    val dark = JomiDisplayPrefs.resolveDarkTheme(
        jomiDisplaySettings().appearance,
        isSystemInDarkTheme(),
    )
    return if (dark) jomiDarkLiquidBackground() else jomiLightLiquidBackground()
}

internal fun Modifier.jomiDarkFocusBackground(): Modifier = background(
    Brush.linearGradient(
        colors = listOf(
            Color(0xFF0A1628),
            JomiLiquidTokens.DarkBg,
            JomiLiquidTokens.DarkBgAlt,
            Color(0xFF04070E),
        ),
        start = Offset(200f, 0f),
        end = Offset(600f, 1800f),
    ),
)

/**
 * White liquid-glass card: 22dp radius, translucent white vertical gradient, bright rim and
 * soft low shadow. Dark focus cards use [topHighlight] = white 10% and [containerColor] = dark glass.
 */
@Composable
internal fun JomiGlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: RoundedCornerShape = JomiLiquidTokens.LightCardShape,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    containerColor: Color = Color.Unspecified,
    topHighlight: Color = Color.Unspecified,
    borderColor: Color = Color.Unspecified,
    shadowElevation: Dp = 0.dp,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(12.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = schemeBColors()
    val resolvedContainer = if (containerColor == Color.Unspecified) {
        if (palette.isDark) JomiLiquidTokens.DarkGlass else JomiLiquidTokens.LightGlass
    } else {
        containerColor
    }
    val resolvedHighlight = if (topHighlight == Color.Unspecified) {
        if (palette.isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.94f)
    } else {
        topHighlight
    }
    val resolvedBorder = if (borderColor == Color.Unspecified) {
        if (palette.isDark) JomiLiquidTokens.DarkRim else JomiLiquidTokens.LightRim
    } else {
        borderColor
    }
    val clickModifier = if (onClick != null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .then(clickModifier),
        shape = shape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, resolvedBorder),
        shadowElevation = shadowElevation,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(resolvedHighlight, resolvedContainer),
                    ),
                    shape,
                )
                .padding(contentPadding),
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
}

/**
 * Titled liquid-glass section card: 22dp glass surface with a bold heading and optional subtitle.
 */
@Composable
internal fun JomiSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = schemeBColors()
    JomiGlassCard(modifier = modifier) {
        if (title.isNotBlank() || subtitle.isNotBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (title.isNotBlank()) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.inkPrimary,
                    )
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkSecondary,
                    )
                }
            }
        }
        content()
    }
}

@Composable
internal fun JomiPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    heightDp: Int = 52,
    leadingIcon: (@Composable (Color) -> Unit)? = null,
) {
    val shape = JomiLiquidTokens.ButtonShape
    val brush = if (enabled) {
        Brush.verticalGradient(listOf(Color(0xFF1E88FF), Color(0xFF0A74FF)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFB8C9DE), Color(0xFFA8BCD4)))
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = heightDp.dp)
            .clip(shape)
            .background(brush, shape)
            .border(1.dp, Color.White.copy(alpha = if (enabled) 0.38f else 0.18f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (leadingIcon != null) {
                leadingIcon(Color.White)
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun JomiSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    irisTint: Boolean = false,
    heightDp: Int = 48,
    leadingIcon: (@Composable (Color) -> Unit)? = null,
) {
    val shape = JomiLiquidTokens.ButtonShape
    val palette = schemeBColors()
    val contentColor = when {
        !enabled -> palette.inkMuted
        irisTint -> palette.accentIris
        else -> palette.inkPrimary
    }
    val container = when {
        !enabled -> palette.surfaceSubtle
        irisTint -> palette.accentIrisSoft
        palette.isDark -> JomiLiquidTokens.DarkGlass
        else -> Color.White.copy(alpha = 0.80f)
    }
    val rim = when {
        !enabled -> palette.borderHairline
        irisTint -> palette.accentIrisBorder
        palette.isDark -> JomiLiquidTokens.DarkRim
        else -> Color.White.copy(alpha = 0.94f)
    }
    Surface(
        modifier = modifier
            .heightIn(min = heightDp.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = shape,
        color = container,
        border = BorderStroke(1.dp, rim),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = heightDp.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            if (leadingIcon != null) {
                leadingIcon(contentColor)
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun JomiTag(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = JomiLiquidTokens.LightTint,
    contentColor: Color = JomiLiquidTokens.LightAccent,
) {
    val dark = schemeBColors().isDark
    val resolvedContainer = if (dark && containerColor == JomiLiquidTokens.LightTint) {
        JomiLiquidTokens.DarkTint
    } else {
        containerColor
    }
    val resolvedContent = if (dark && contentColor == JomiLiquidTokens.LightAccent) {
        JomiLiquidTokens.DarkAccentAlt
    } else {
        contentColor
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(resolvedContainer)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = resolvedContent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun JomiSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val palette = schemeBColors()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = palette.inkPrimary,
            modifier = Modifier.weight(1f),
        )
        if (actionText != null && onAction != null) {
            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = actionText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.accentIris,
                )
                SchemeBChevronRightIcon(tint = palette.accentIris, size = 15.dp)
            }
        }
    }
}

/**
 * Jomi brand top bar: blue-gradient waveform logo, "Jomi" wordmark and a glass settings button.
 */
@Composable
internal fun JomiTopBar(
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    showUpdateDot: Boolean = false,
) {
    val palette = schemeBColors()
    val settingsLabel = stringResource(R.string.nav_settings)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    Brush.linearGradient(listOf(Color(0xFF0A74FF), Color(0xFF5AC8FA))),
                    RoundedCornerShape(10.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            SchemeBWaveformIcon(tint = Color.White, size = 16.dp)
        }
        Text(
            text = "Jomi",
            style = MaterialTheme.typography.headlineMedium.copy(fontSize = 21.sp, lineHeight = 26.sp),
            fontWeight = FontWeight.Bold,
            color = palette.inkPrimary,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onSettings)
                .semantics { contentDescription = settingsLabel },
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = CircleShape,
                color = if (palette.isDark) JomiLiquidTokens.DarkGlass else Color.White.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, if (palette.isDark) JomiLiquidTokens.DarkRim else Color.White.copy(alpha = 0.94f)),
                shadowElevation = 0.dp,
                tonalElevation = 0.dp,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    SchemeBSettingsIcon(tint = palette.inkPrimary, size = 18.dp)
                }
            }
            if (showUpdateDot) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 4.dp, end = 5.dp)
                        .size(8.dp)
                        .background(palette.semanticDanger, CircleShape),
                )
            }
        }
    }
}

internal data class JomiTabSpec(
    val key: String,
    val labelRes: Int,
    val icon: @Composable (Color, Dp) -> Unit,
)

@Composable
internal fun JomiBottomNav(
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = schemeBColors()
    val tabs = listOf(
        JomiTabSpec("prepare", R.string.jomi_tab_home) { tint, size -> JomiHomeIcon(tint = tint, size = size) },
        JomiTabSpec("tools", R.string.jomi_tab_tools) { tint, size -> JomiToolsIcon(tint = tint, size = size) },
        JomiTabSpec("history", R.string.jomi_tab_history) { tint, size -> JomiHistoryIcon(tint = tint, size = size) },
        JomiTabSpec("settings", R.string.jomi_tab_settings) { tint, size -> SchemeBSettingsIcon(tint = tint, size = size) },
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .background(
                if (palette.isDark) JomiLiquidTokens.DarkGlassSolid.copy(alpha = 0.92f)
                else Color.White.copy(alpha = 0.86f),
            ),
    ) {
        HorizontalDivider(color = if (palette.isDark) JomiLiquidTokens.DarkLine else JomiLiquidTokens.LightLine, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                val isSelected = selected == tab.key
                val contentColor = if (isSelected) palette.accentIris else palette.inkSecondary
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .selectable(
                            selected = isSelected,
                            role = Role.Tab,
                            onClick = { onSelect(tab.key) },
                        )
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    Box(
                        modifier = Modifier
                            .width(46.dp)
                            .height(28.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isSelected) {
                                    if (palette.isDark) JomiLiquidTokens.DarkTint else JomiLiquidTokens.LightTint
                                } else {
                                    Color.Transparent
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        tab.icon(contentColor, 19.dp)
                    }
                    Text(
                        text = stringResource(tab.labelRes),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp, lineHeight = 14.sp),
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun JomiGlassRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    done: Boolean = false,
    showNext: Boolean = true,
    trailingText: String? = null,
    icon: (@Composable (Color) -> Unit)? = null,
) {
    val palette = schemeBColors()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (palette.isDark) JomiLiquidTokens.DarkTint else JomiLiquidTokens.LightTint),
            contentAlignment = Alignment.Center,
        ) {
            if (done) {
                SchemeBCheckIcon(tint = palette.accentIris, size = 17.dp)
            } else if (icon != null) {
                icon(palette.accentIris)
            } else {
                SchemeBCheckIcon(tint = palette.accentIris, size = 17.dp)
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.5.sp),
                fontWeight = FontWeight.SemiBold,
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailingText != null) {
            JomiTag(
                text = trailingText,
                containerColor = if (palette.isDark) JomiLiquidTokens.DarkTint else JomiLiquidTokens.LightTint,
                contentColor = palette.accentIris,
            )
        }
        if (showNext) {
            SchemeBChevronRightIcon(tint = palette.inkMuted, size = 17.dp)
        }
    }
}

/**
 * Dark glass status capsule for the focused live page ("Listening · Mic", "Paused",
 * "Computer connected", "Reconnecting").
 */
@Composable
internal fun JomiStatusCapsule(
    text: String,
    dotColor: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(999.dp)
    val palette = schemeBColors()
    val capsuleContainer = if (palette.isDark) JomiLiquidTokens.DarkGlass else Color.White.copy(alpha = 0.86f)
    val capsuleBorder = if (palette.isDark) JomiLiquidTokens.DarkRim else JomiLiquidTokens.LightRim
    val capsuleInk = if (palette.isDark) JomiLiquidTokens.DarkInk else palette.inkPrimary
    val base = modifier
        .heightIn(min = 36.dp)
        .clip(shape)
        .background(capsuleContainer, shape)
        .border(1.dp, capsuleBorder, shape)
        .then(
            if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier,
        )
    Row(
        modifier = base.padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(dotColor, CircleShape),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = capsuleInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailing != null) {
            trailing()
        }
    }
}

@Composable
internal fun JomiWaveform(
    tint: Color,
    modifier: Modifier = Modifier,
    active: Boolean = true,
) {
    val transition = rememberInfiniteTransition(label = "jomi_waveform")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "jomi_waveform_phase",
    )
    Canvas(modifier = modifier) {
        val heights = floatArrayOf(0.32f, 0.68f, 0.96f, 0.62f, 0.38f)
        val stroke = size.minDimension * 0.12f
        val step = size.width / (heights.size + 1)
        val centerY = size.height / 2f
        heights.forEachIndexed { idx, base ->
            val wobble = if (active) {
                0.68f + 0.32f * if (idx % 2 == 0) phase else (1f - phase)
            } else {
                0.8f
            }
            val half = size.height * base * wobble / 2f
            val x = step * (idx + 1)
            drawLine(
                color = tint.copy(alpha = if (active) 1f else 0.5f),
                start = Offset(x, centerY - half),
                end = Offset(x, centerY + half),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
internal fun JomiHomeIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = this.size.minDimension * 0.12f
        val path = Path().apply {
            moveTo(w * 0.12f, h * 0.48f)
            lineTo(w * 0.50f, h * 0.14f)
            lineTo(w * 0.88f, h * 0.48f)
            moveTo(w * 0.22f, h * 0.44f)
            lineTo(w * 0.22f, h * 0.86f)
            lineTo(w * 0.78f, h * 0.86f)
            lineTo(w * 0.78f, h * 0.44f)
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = stroke, join = androidx.compose.ui.graphics.StrokeJoin.Round, cap = StrokeCap.Round),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.42f, h * 0.86f),
            end = Offset(w * 0.42f, h * 0.62f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.58f, h * 0.86f),
            end = Offset(w * 0.58f, h * 0.62f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
internal fun JomiToolsIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val tile = w * 0.30f
        val gap = w * 0.14f
        val radius = CornerRadius(w * 0.09f, w * 0.09f)
        val left = w * 0.13f
        val top = h * 0.13f
        val right = left + tile + gap
        val bottom = top + tile + gap
        listOf(
            Offset(left, top),
            Offset(right, top),
            Offset(left, bottom),
            Offset(right, bottom),
        ).forEach { offset ->
            drawRoundRect(
                color = tint,
                topLeft = offset,
                size = Size(tile, tile),
                cornerRadius = radius,
                style = Stroke(width = w * 0.11f),
            )
        }
    }
}

@Composable
internal fun JomiHistoryIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = this.size.minDimension * 0.12f
        val inset = stroke / 2f + w * 0.10f
        drawArc(
            color = tint,
            startAngle = -70f,
            sweepAngle = 300f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(w - inset * 2f, h - inset * 2f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.30f),
            end = Offset(w * 0.50f, h * 0.52f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.52f),
            end = Offset(w * 0.66f, h * 0.62f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
internal fun JomiToolTile(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: (@Composable (Color) -> Unit)? = null,
) {
    val palette = schemeBColors()
    JomiGlassCard(
        modifier = modifier,
        onClick = onClick,
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (palette.isDark) JomiLiquidTokens.DarkTint else JomiLiquidTokens.LightTint),
            contentAlignment = Alignment.Center,
        ) {
            icon?.invoke(palette.accentIris)
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.5.sp, lineHeight = 19.sp),
            fontWeight = FontWeight.Bold,
            color = palette.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = palette.inkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Small decorative glass hero art: layered translucent circles + waveform.
 */
@Composable
internal fun JomiHeroArt(
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        Color(0x261E88FF),
                        Color(0x1A5AC8FA),
                        Color(0x0AFFFFFF),
                    ),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(118.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(Color(0x331E88FF), Color(0x005AC8FA)),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(listOf(Color(0xFF1E88FF), Color(0xFF5AC8FA))),
                ),
            contentAlignment = Alignment.Center,
        ) {
            JomiWaveform(tint = Color.White, modifier = Modifier.size(28.dp, 22.dp), active = true)
        }
        Spacer(modifier = Modifier.width(1.dp))
    }
}
