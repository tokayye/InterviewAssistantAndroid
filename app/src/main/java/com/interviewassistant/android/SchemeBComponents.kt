package com.interviewassistant.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class SchemeBStatusTone {
    IRIS,
    SUCCESS,
    WARNING,
    DANGER,
    MUTED_DASHED,
}

internal const val LIVE_COMPACT_ACTION_BAR_MIN_HEIGHT_DP = 54
internal const val LIVE_COMPACT_ACTION_BUTTON_MIN_TOUCH_DP = 48

/** AI-154: shared 48dp minimum touch target for live page and overlay controls. */
internal const val LIVE_TOUCH_TARGET_DP = 48
internal const val LIVE_EYEBROW_HEIGHT_DP = 48
internal const val LIVE_DOCK_HEIGHT_DP = 56
internal const val LIVE_DOCK_CIRCLE_TOUCH_DP = 48

/** Adaptive live-page metrics for 360dp widths, 1.0/1.3/1.5x fonts and landscape heights. */
internal data class LiveAdaptiveLayout(
    val compact: Boolean,
    val landscapeCompact: Boolean,
    val minTouchTargetDp: Int,
    val eyebrowHeightDp: Int,
    val eyebrowSpacingDp: Int,
    val eyebrowHorizontalPaddingDp: Int,
    val showOverlayCapsuleLabel: Boolean,
    val dockHeightDp: Int,
    val dockPrimaryHeightDp: Int,
    val dockCircleTouchDp: Int,
    val dockOuterHorizontalPaddingDp: Int,
    val dockInnerHorizontalPaddingDp: Int,
    val dockSpacingDp: Int,
    val dockPrimaryWidthDp: Int,
    val contentHorizontalPaddingDp: Int,
    val contentTopPaddingDp: Int,
    val contentBottomPaddingDp: Int,
    val jumpPillMinHeightDp: Int,
    val stackCompactActions: Boolean,
)

internal fun liveAdaptiveLayoutFor(
    screenWidthDp: Int,
    fontScale: Float,
    screenHeightDp: Int = 800,
): LiveAdaptiveLayout {
    val compact = screenWidthDp <= 360 || fontScale >= 1.25f
    val landscapeCompact = screenHeightDp in 1 until 480
    val outerDockPadding = if (compact) 8 else 14
    val innerDockPadding = if (compact) 4 else 5
    val dockSpacing = if (compact) 4 else 5
    val dockPrimaryWidth = screenWidthDp - outerDockPadding * 2 - innerDockPadding * 2 -
        dockSpacing * 3 - LIVE_DOCK_CIRCLE_TOUCH_DP * 3
    return LiveAdaptiveLayout(
        compact = compact,
        landscapeCompact = landscapeCompact,
        minTouchTargetDp = LIVE_TOUCH_TARGET_DP,
        eyebrowHeightDp = LIVE_EYEBROW_HEIGHT_DP,
        eyebrowSpacingDp = if (compact) 4 else 2,
        eyebrowHorizontalPaddingDp = if (compact) 4 else 6,
        // Narrow / large-font screens keep the 48dp capsule as an icon-only control so the
        // status label and button titles never get squeezed or clipped.
        showOverlayCapsuleLabel = !compact,
        dockHeightDp = LIVE_DOCK_HEIGHT_DP,
        dockPrimaryHeightDp = LIVE_TOUCH_TARGET_DP,
        dockCircleTouchDp = LIVE_DOCK_CIRCLE_TOUCH_DP,
        dockOuterHorizontalPaddingDp = outerDockPadding,
        dockInnerHorizontalPaddingDp = innerDockPadding,
        dockSpacingDp = dockSpacing,
        dockPrimaryWidthDp = dockPrimaryWidth,
        contentHorizontalPaddingDp = if (compact) 16 else 22,
        contentTopPaddingDp = if (compact || landscapeCompact) 8 else 14,
        contentBottomPaddingDp = if (compact || landscapeCompact) 12 else 16,
        jumpPillMinHeightDp = LIVE_TOUCH_TARGET_DP,
        stackCompactActions = shouldStackCompactActionsFor(screenWidthDp, fontScale),
    )
}

internal enum class LiveAnswerScrollAction {
    RESET,
    FOLLOW_LATEST,
    SHOW_JUMP_PILL,
    KEEP,
}

/** Non-stealing long-answer scroll policy: only follow new text while the user is at bottom. */
internal fun liveAnswerIsAtBottom(
    maxValue: Int,
    value: Int,
    thresholdDp: Int = LIVE_TOUCH_TARGET_DP,
): Boolean = maxValue == 0 || (maxValue - value) <= thresholdDp

internal fun liveAnswerScrollAction(
    currentLength: Int,
    lastObservedLength: Int,
    autoFollowEnabled: Boolean,
): LiveAnswerScrollAction = when {
    currentLength <= 0 -> LiveAnswerScrollAction.RESET
    currentLength > lastObservedLength && autoFollowEnabled -> LiveAnswerScrollAction.FOLLOW_LATEST
    currentLength > lastObservedLength -> LiveAnswerScrollAction.SHOW_JUMP_PILL
    else -> LiveAnswerScrollAction.KEEP
}

/**
 * Auto-follow only when both the user is at the bottom and the persisted "Follow new content"
 * display preference is enabled. Turning the preference off preserves the reading position.
 */
internal fun liveAutoFollowEffective(userAtBottom: Boolean, followScroll: Boolean): Boolean =
    userAtBottom && followScroll

/**
 * Pair reading page auto-follow: a new question scrolls to the top only while the persisted
 * "Follow new content" preference is enabled and the user is already near the top.
 */
internal fun pairShouldAutoFollowNewQuestion(
    followScroll: Boolean,
    isFirstQuestion: Boolean,
    nearTop: Boolean,
): Boolean = followScroll && (isFirstQuestion || nearTop)

internal enum class LiveEyebrowStatus {
    LISTENING,
    NO_PEER_SIGNAL,
    DISCONNECTED,
    PAUSED,
    GENERATING,
}

internal fun liveEyebrowStatus(
    generating: Boolean,
    captureDisconnected: Boolean,
    autoAssist: Boolean,
    captureRunning: Boolean,
    silenceWarning: Boolean,
): LiveEyebrowStatus = when {
    generating -> LiveEyebrowStatus.GENERATING
    captureDisconnected -> LiveEyebrowStatus.DISCONNECTED
    autoAssist && captureRunning && silenceWarning -> LiveEyebrowStatus.NO_PEER_SIGNAL
    autoAssist && captureRunning -> LiveEyebrowStatus.LISTENING
    else -> LiveEyebrowStatus.PAUSED
}

internal enum class LiveSmartPrimaryAction {
    ANSWER_NOW,
    STOP_GENERATING,
}

internal fun liveSmartPrimaryAction(generating: Boolean): LiveSmartPrimaryAction =
    if (generating) LiveSmartPrimaryAction.STOP_GENERATING else LiveSmartPrimaryAction.ANSWER_NOW

internal fun shouldStackCompactActionsFor(screenWidthDp: Int, fontScale: Float): Boolean =
    screenWidthDp <= 360 || fontScale >= 1.25f

@Composable
internal fun shouldStackCompactActions(): Boolean {
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    return shouldStackCompactActionsFor(config.screenWidthDp, density.fontScale)
}

internal enum class LiveCompactPauseAction {
    RESUME,
    PAUSE,
    CANCEL_START,
}

internal fun liveCompactPauseAction(autoAssist: Boolean, assistStarting: Boolean): LiveCompactPauseAction = when {
    autoAssist -> LiveCompactPauseAction.PAUSE
    assistStarting -> LiveCompactPauseAction.CANCEL_START
    else -> LiveCompactPauseAction.RESUME
}

/**
 * Standard Scheme B grouped ivory card (18dp radius, 1dp hairline border, 16dp padding).
 */
@Composable
internal fun SchemeBCard(
    modifier: Modifier = Modifier,
    title: String = "",
    subtitle: String = "",
    trailing: (@Composable () -> Unit)? = null,
    containerColor: Color = schemeBColors().surfaceCard,
    borderColor: Color = schemeBColors().borderHairline,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = schemeBColors()
    val isGlass = containerColor == palette.surfaceCard
    val shape = RoundedCornerShape(22.dp)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = if (isGlass) Color.Transparent else containerColor,
        border = BorderStroke(1.dp, if (isGlass) Color.White.copy(alpha = 0.92f) else borderColor),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isGlass) {
                        Modifier.background(
                            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.94f), JomiLiquidTokens.LightGlass)),
                            shape,
                        )
                    } else {
                        Modifier
                    },
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (title.isNotBlank() || trailing != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (title.isNotBlank()) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = palette.inkPrimary,
                                modifier = Modifier.semantics { heading() },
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
                    if (trailing != null) {
                        trailing()
                    }
                }
            } else if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
            }
            content()
        }
    }
}

/**
 * Scheme B collapsible grouped card: compact summary header with a chevron toggle; content is
 * only composed while expanded so long lists and secondary forms stay out of the default view.
 */
@Composable
internal fun SchemeBCollapsibleCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    trailing: (@Composable () -> Unit)? = null,
    containerColor: Color = schemeBColors().surfaceCard,
    borderColor: Color = schemeBColors().borderHairline,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = schemeBColors()
    val stateLabel = stringResource(
        if (expanded) R.string.ui_section_state_expanded else R.string.ui_section_state_collapsed,
    )
    val isGlass = containerColor == palette.surfaceCard
    val shape = RoundedCornerShape(22.dp)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = if (isGlass) Color.Transparent else containerColor,
        border = BorderStroke(1.dp, if (isGlass) Color.White.copy(alpha = 0.92f) else borderColor),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isGlass) {
                        Modifier.background(
                            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.94f), JomiLiquidTokens.LightGlass)),
                            shape,
                        )
                    } else {
                        Modifier
                    },
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onToggle)
                    .semantics { stateDescription = stateLabel }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    if (title.isNotBlank()) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.inkPrimary,
                            modifier = Modifier.semantics { heading() },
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
                if (trailing != null) {
                    trailing()
                }
                SchemeBChevronDownIcon(
                    tint = palette.inkMuted,
                    size = 20.dp,
                    expanded = expanded,
                )
            }
            if (expanded) {
                HorizontalDivider(color = palette.borderHairline)
                content()
            }
        }
    }
}

/**
 * Scheme B segmented control with #EAE6DD track, #22232A graphite active pill,
 * and 48dp minimum touch target height.
 */
@Composable
internal fun SchemeBSegmentedControl(
    options: List<Pair<String, String>>,
    selected: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit,
) {
    val palette = schemeBColors()
    Surface(
        color = Color.White.copy(alpha = 0.62f),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.86f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { (key, label) ->
                val isSelected = selected == key
                Surface(
                    color = if (isSelected) palette.accentIris else Color.Transparent,
                    contentColor = if (isSelected) Color.White else palette.inkSecondary,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .selectable(
                            selected = isSelected,
                            enabled = enabled,
                            role = Role.Tab,
                            onClick = { onSelect(key) },
                        ),
                ) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) Color.White else palette.inkSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Scheme B graphite primary CTA button (52dp height, 14dp radius).
 */
@Composable
internal fun SchemeBPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable (Color) -> Unit)? = null,
) {
    val palette = schemeBColors()
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.ctaGraphite,
            contentColor = palette.onCta,
            disabledContainerColor = palette.surfaceTrack,
            disabledContentColor = palette.inkMuted,
        ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (leadingIcon != null) {
                leadingIcon(if (enabled) palette.onCta else palette.inkMuted)
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * Scheme B secondary / subtle outlined button (48dp minimum height, 12dp radius).
 */
@Composable
internal fun SchemeBSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    irisTint: Boolean = false,
    leadingIcon: (@Composable (Color) -> Unit)? = null,
) {
    val palette = schemeBColors()
    val bg = when {
        irisTint -> palette.accentIrisSoft
        palette.isDark -> Color.White.copy(alpha = 0.09f)
        else -> Color.White.copy(alpha = 0.80f)
    }
    val fg = if (irisTint) palette.accentIris else palette.inkPrimary
    val border = when {
        irisTint -> palette.accentIrisBorder
        palette.isDark -> Color.White.copy(alpha = 0.18f)
        else -> Color.White.copy(alpha = 0.94f)
    }
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        border = BorderStroke(1.dp, if (enabled) border else palette.borderHairline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (enabled) bg else palette.surfaceSubtle,
            contentColor = fg,
            disabledContentColor = palette.inkMuted,
        ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (leadingIcon != null) {
                leadingIcon(if (enabled) fg else palette.inkMuted)
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * Scheme B danger button reserved strictly for Stop Recording, Stop Generating, and real destructive/error actions.
 */
@Composable
internal fun SchemeBDangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    leadingIcon: (@Composable (Color) -> Unit)? = null,
) {
    val palette = schemeBColors()
    if (filled) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.semanticDanger,
                contentColor = Color.White,
                disabledContainerColor = palette.surfaceTrack,
                disabledContentColor = palette.inkMuted,
            ),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (leadingIcon != null) {
                    leadingIcon(if (enabled) Color.White else palette.inkMuted)
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            border = BorderStroke(1.dp, if (enabled) palette.semanticDangerBorder else palette.borderHairline),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = if (enabled) palette.semanticDangerBg else palette.surfaceSubtle,
                contentColor = palette.semanticDangerInk,
                disabledContentColor = palette.inkMuted,
            ),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (leadingIcon != null) {
                    leadingIcon(if (enabled) palette.semanticDangerInk else palette.inkMuted)
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/**
 * Triple-encoded status pill (icon + label + solid/dashed border & semantic surface).
 * Ensures status is never conveyed by color alone.
 */
@Composable
internal fun SchemeBStatusPill(
    label: String,
    tone: SchemeBStatusTone,
    modifier: Modifier = Modifier,
    icon: (@Composable (Color) -> Unit)? = null,
) {
    val palette = schemeBColors()
    val bg: Color
    val fg: Color
    val border: Color
    val dashed = tone == SchemeBStatusTone.MUTED_DASHED
    when (tone) {
        SchemeBStatusTone.IRIS -> {
            bg = palette.accentIrisSoft
            fg = palette.accentIris
            border = palette.accentIrisBorder
        }
        SchemeBStatusTone.SUCCESS -> {
            bg = palette.semanticSuccessBg
            fg = palette.semanticSuccess
            border = palette.semanticSuccessBorder
        }
        SchemeBStatusTone.WARNING -> {
            bg = palette.semanticWarningBg
            fg = palette.semanticWarning
            border = palette.semanticWarningBorder
        }
        SchemeBStatusTone.DANGER -> {
            bg = palette.semanticDangerBg
            fg = palette.semanticDangerInk
            border = palette.semanticDangerBorder
        }
        SchemeBStatusTone.MUTED_DASHED -> {
            bg = palette.surfaceSubtle
            fg = palette.inkSecondary
            border = palette.borderHairline
        }
    }

    val shape = RoundedCornerShape(999.dp)
    val baseModifier = modifier
        .clip(shape)
        .background(bg)
        .then(
            if (dashed) {
                Modifier.drawBehind {
                    val strokePx = 1.25.dp.toPx()
                    drawRoundRect(
                        color = border,
                        topLeft = Offset(strokePx / 2f, strokePx / 2f),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
                        style = Stroke(
                            width = strokePx,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                        ),
                    )
                }
            } else {
                Modifier.border(1.dp, border, shape)
            },
        )

    Row(
        modifier = baseModifier.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            icon(fg)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Secondary navigation list row (>= 56dp height) used on the Home screen to converge
 * complex configuration into dedicated subpages.
 */
@Composable
internal fun SchemeBNavigationRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showDividerBelow: Boolean = false,
) {
    val palette = schemeBColors()
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 4.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (enabled) palette.inkPrimary else palette.inkMuted,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkSecondary,
                    )
                }
            }
            SchemeBChevronRightIcon(tint = palette.inkMuted, size = 18.dp)
        }
        if (showDividerBelow) {
            HorizontalDivider(color = palette.borderHairline, thickness = 1.dp)
        }
    }
}

/**
 * Minimal 44dp secondary-page eyebrow: back chevron + title, optional trailing pill/action.
 */
@Composable
internal fun SchemeBSubPageTopBar(
    title: String,
    backLabel: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onTitleClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = schemeBColors()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onBack)
                .semantics { contentDescription = backLabel },
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.94f)),
                shadowElevation = 0.dp,
                tonalElevation = 0.dp,
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    SchemeBChevronLeftIcon(tint = palette.inkPrimary, size = 19.dp)
                }
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = palette.inkPrimary,
            modifier = Modifier
                .weight(1f)
                .then(if (onTitleClick != null) Modifier.clickable(onClick = onTitleClick) else Modifier)
                .semantics { heading() },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailing != null) {
            trailing()
        }
    }
}

/**
 * Responsive dual-action layout: renders side-by-side on standard screens and
 * stacks vertically when screenWidthDp <= 360dp or fontScale >= 1.25f.
 */
@Composable
internal fun SchemeBResponsiveTwoButtons(
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (shouldStackCompactActions()) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            first(Modifier.fillMaxWidth())
            second(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            first(Modifier.weight(1f))
            second(Modifier.weight(1f))
        }
    }
}

/**
 * Renders structured interview answer text:
 * - Highlights an explicit takeaway/conclusion prefix in a soft iris callout
 * - Renders regular prose/bullets cleanly in 15sp sans-serif
 * - Renders fenced ``` code blocks in #1E1D24 dark monospace containers with horizontal scrolling
 */
@Composable
internal fun SchemeBFormattedAnswer(
    text: String,
    placeholder: String = "",
    modifier: Modifier = Modifier,
) {
    val palette = schemeBColors()
    val answerFontScale = JomiDisplayPrefs.answerFontScale(jomiDisplaySettings().font)
    val answerTextStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = 15.sp * answerFontScale,
        lineHeight = 22.sp * answerFontScale,
    )
    if (text.isBlank()) {
        Text(
            text = placeholder,
            style = answerTextStyle,
            color = palette.inkMuted,
            modifier = modifier,
        )
        return
    }
    val segments = remember(text) { parseAnswerSegments(text) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        segments.forEach { segment ->
            when (segment) {
                is AnswerSegment.Takeaway -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = palette.accentIrisSoft,
                        border = BorderStroke(1.dp, palette.accentIrisBorder),
                    ) {
                        Text(
                            text = segment.content,
                            style = answerTextStyle,
                            fontWeight = FontWeight.Medium,
                            color = palette.inkPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
                is AnswerSegment.Prose -> {
                    Text(
                        text = segment.content,
                        style = answerTextStyle,
                        color = palette.inkPrimary,
                    )
                }
                is AnswerSegment.CodeBlock -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = palette.codeSurface,
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (segment.language.isNotBlank()) {
                                Text(
                                    text = segment.language,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = palette.codeKeyword,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                            ) {
                                Text(
                                    text = segment.code,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.5.sp,
                                    lineHeight = 19.sp,
                                    color = palette.codeText,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private sealed interface AnswerSegment {
    data class Takeaway(val content: String) : AnswerSegment
    data class Prose(val content: String) : AnswerSegment
    data class CodeBlock(val language: String, val code: String) : AnswerSegment
}

private fun parseAnswerSegments(raw: String): List<AnswerSegment> {
    val result = mutableListOf<AnswerSegment>()
    val lines = raw.replace("\r\n", "\n").lines()
    val proseBuffer = StringBuilder()
    var inCode = false
    var codeLang = ""
    val codeBuffer = StringBuilder()
    var takeawayEmitted = false

    fun flushProse() {
        val text = proseBuffer.toString().trim()
        proseBuffer.clear()
        if (text.isBlank()) return
        if (!takeawayEmitted) {
            val firstLine = text.lineSequence().first().trim()
            val isExplicitTakeaway = firstLine.startsWith("结论：") ||
                firstLine.startsWith("结论:") ||
                firstLine.startsWith("一句话结论") ||
                firstLine.startsWith("Conclusion:", ignoreCase = true) ||
                firstLine.startsWith("Summary:", ignoreCase = true) ||
                firstLine.startsWith("Takeaway:", ignoreCase = true)
            if (isExplicitTakeaway) {
                takeawayEmitted = true
                val remaining = text.lineSequence().drop(1).joinToString("\n").trim()
                result += AnswerSegment.Takeaway(firstLine)
                if (remaining.isNotBlank()) {
                    result += AnswerSegment.Prose(remaining)
                }
                return
            }
            takeawayEmitted = true
        }
        result += AnswerSegment.Prose(text)
    }

    for (line in lines) {
        val trimmed = line.trim()
        if (trimmed.startsWith("```")) {
            if (!inCode) {
                flushProse()
                inCode = true
                codeLang = trimmed.removePrefix("```").trim()
                codeBuffer.clear()
            } else {
                result += AnswerSegment.CodeBlock(codeLang, codeBuffer.toString().trimEnd())
                inCode = false
                codeLang = ""
                codeBuffer.clear()
            }
        } else if (inCode) {
            if (codeBuffer.isNotEmpty()) codeBuffer.append('\n')
            codeBuffer.append(line)
        } else {
            if (proseBuffer.isNotEmpty()) proseBuffer.append('\n')
            proseBuffer.append(line)
        }
    }
    if (inCode && codeBuffer.isNotEmpty()) {
        result += AnswerSegment.CodeBlock(codeLang, codeBuffer.toString().trimEnd())
    } else {
        flushProse()
    }
    return result
}

// --- Zero-dependency crisp geometric icons (Canvas, no emoji) ---

@Composable
internal fun SchemeBComputerIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = this.size.minDimension * 0.11f
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.08f, h * 0.16f),
            size = Size(w * 0.60f, h * 0.44f),
            cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.38f, h * 0.60f),
            end = Offset(w * 0.38f, h * 0.76f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.23f, h * 0.78f),
            end = Offset(w * 0.53f, h * 0.78f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.62f, h * 0.42f),
            size = Size(w * 0.30f, h * 0.46f),
            cornerRadius = CornerRadius(w * 0.07f, w * 0.07f),
            style = Stroke(width = stroke),
        )
        drawCircle(
            color = tint,
            radius = w * 0.055f,
            center = Offset(w * 0.69f, h * 0.39f),
        )
    }
}

@Composable
internal fun SchemeBWaveformIcon(
    tint: Color,
    size: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.13f
        val heights = floatArrayOf(0.32f, 0.72f, 0.96f, 0.62f, 0.36f)
        val step = this.size.width / (heights.size + 1)
        val centerY = this.size.height / 2f
        heights.forEachIndexed { idx, ratio ->
            val x = step * (idx + 1)
            val half = (this.size.height * ratio) / 2f
            drawLine(
                color = tint,
                start = Offset(x, centerY - half),
                end = Offset(x, centerY + half),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
internal fun SchemeBTextLinesIcon(
    tint: Color,
    size: Dp = 15.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.13f
        val yPositions = floatArrayOf(0.24f, 0.50f, 0.76f)
        val endFractions = floatArrayOf(0.88f, 0.88f, 0.60f)
        yPositions.forEachIndexed { i, yFrac ->
            drawLine(
                color = tint,
                start = Offset(this.size.width * 0.12f, this.size.height * yFrac),
                end = Offset(this.size.width * endFractions[i], this.size.height * yFrac),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
internal fun SchemeBSpinnerArcIcon(
    tint: Color,
    size: Dp = 15.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.14f
        val inset = stroke / 2f + this.size.minDimension * 0.08f
        drawArc(
            color = tint,
            startAngle = -60f,
            sweepAngle = 260f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(this.size.width - inset * 2, this.size.height - inset * 2),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
}

@Composable
internal fun SchemeBPauseBarsIcon(
    tint: Color,
    size: Dp = 14.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val barWidth = this.size.width * 0.22f
        val barHeight = this.size.height * 0.72f
        val top = (this.size.height - barHeight) / 2f
        val r = CornerRadius(barWidth / 2f, barWidth / 2f)
        drawRoundRect(
            color = tint,
            topLeft = Offset(this.size.width * 0.20f, top),
            size = Size(barWidth, barHeight),
            cornerRadius = r,
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(this.size.width * 0.58f, top),
            size = Size(barWidth, barHeight),
            cornerRadius = r,
        )
    }
}

@Composable
internal fun SchemeBStopSquareIcon(
    tint: Color,
    size: Dp = 14.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val pad = this.size.minDimension * 0.16f
        val side = this.size.minDimension - pad * 2f
        val corner = side * 0.22f
        drawRoundRect(
            color = tint,
            topLeft = Offset(pad, pad),
            size = Size(side, side),
            cornerRadius = CornerRadius(corner, corner),
        )
    }
}

@Composable
internal fun SchemeBPlayIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val path = Path().apply {
            moveTo(this@Canvas.size.width * 0.26f, this@Canvas.size.height * 0.16f)
            lineTo(this@Canvas.size.width * 0.84f, this@Canvas.size.height * 0.50f)
            lineTo(this@Canvas.size.width * 0.26f, this@Canvas.size.height * 0.84f)
            close()
        }
        drawPath(path = path, color = tint)
    }
}

@Composable
internal fun SchemeBCloseIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.13f
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.24f, this.size.height * 0.24f),
            end = Offset(this.size.width * 0.76f, this.size.height * 0.76f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.76f, this.size.height * 0.24f),
            end = Offset(this.size.width * 0.24f, this.size.height * 0.76f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
internal fun SchemeBOverlayIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.11f
        val pad = this.size.minDimension * 0.14f
        drawRoundRect(
            color = tint,
            topLeft = Offset(pad, pad),
            size = Size(this.size.width - pad * 2f, this.size.height - pad * 2f),
            cornerRadius = CornerRadius(this.size.minDimension * 0.18f, this.size.minDimension * 0.18f),
            style = Stroke(width = stroke),
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(this.size.width * 0.48f, this.size.height * 0.50f),
            size = Size(this.size.width * 0.30f, this.size.height * 0.24f),
            cornerRadius = CornerRadius(this.size.minDimension * 0.06f, this.size.minDimension * 0.06f),
        )
    }
}

@Composable
internal fun SchemeBStopAssistIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.12f
        val inset = stroke / 2f + this.size.minDimension * 0.12f
        drawArc(
            color = tint,
            startAngle = -52f,
            sweepAngle = 284f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(this.size.width - inset * 2f, this.size.height - inset * 2f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.50f, this.size.height * 0.12f),
            end = Offset(this.size.width * 0.50f, this.size.height * 0.48f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
internal fun SchemeBAlertTriangleIcon(
    tint: Color,
    size: Dp = 15.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.12f
        val path = Path().apply {
            moveTo(this@Canvas.size.width * 0.50f, this@Canvas.size.height * 0.12f)
            lineTo(this@Canvas.size.width * 0.88f, this@Canvas.size.height * 0.84f)
            lineTo(this@Canvas.size.width * 0.12f, this@Canvas.size.height * 0.84f)
            close()
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = stroke, join = StrokeJoin.Round, cap = StrokeCap.Round),
        )
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.50f, this.size.height * 0.40f),
            end = Offset(this.size.width * 0.50f, this.size.height * 0.62f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = tint,
            radius = stroke * 0.55f,
            center = Offset(this.size.width * 0.50f, this.size.height * 0.73f),
        )
    }
}

@Composable
internal fun SchemeBCheckIcon(
    tint: Color,
    size: Dp = 15.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.15f
        val path = Path().apply {
            moveTo(this@Canvas.size.width * 0.18f, this@Canvas.size.height * 0.52f)
            lineTo(this@Canvas.size.width * 0.42f, this@Canvas.size.height * 0.76f)
            lineTo(this@Canvas.size.width * 0.84f, this@Canvas.size.height * 0.26f)
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
internal fun SchemeBChevronRightIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.12f
        val path = Path().apply {
            moveTo(this@Canvas.size.width * 0.36f, this@Canvas.size.height * 0.22f)
            lineTo(this@Canvas.size.width * 0.66f, this@Canvas.size.height * 0.50f)
            lineTo(this@Canvas.size.width * 0.36f, this@Canvas.size.height * 0.78f)
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
internal fun SchemeBChevronLeftIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.12f
        val path = Path().apply {
            moveTo(this@Canvas.size.width * 0.64f, this@Canvas.size.height * 0.22f)
            lineTo(this@Canvas.size.width * 0.34f, this@Canvas.size.height * 0.50f)
            lineTo(this@Canvas.size.width * 0.64f, this@Canvas.size.height * 0.78f)
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
internal fun SchemeBChevronDownIcon(
    tint: Color,
    size: Dp = 18.dp,
    expanded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.12f
        val path = Path().apply {
            if (expanded) {
                moveTo(this@Canvas.size.width * 0.22f, this@Canvas.size.height * 0.64f)
                lineTo(this@Canvas.size.width * 0.50f, this@Canvas.size.height * 0.34f)
                lineTo(this@Canvas.size.width * 0.78f, this@Canvas.size.height * 0.64f)
            } else {
                moveTo(this@Canvas.size.width * 0.22f, this@Canvas.size.height * 0.36f)
                lineTo(this@Canvas.size.width * 0.50f, this@Canvas.size.height * 0.66f)
                lineTo(this@Canvas.size.width * 0.78f, this@Canvas.size.height * 0.36f)
            }
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
internal fun SchemeBArrowDownIcon(
    tint: Color,
    size: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.13f
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.50f, this.size.height * 0.18f),
            end = Offset(this.size.width * 0.50f, this.size.height * 0.78f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        val path = Path().apply {
            moveTo(this@Canvas.size.width * 0.26f, this@Canvas.size.height * 0.56f)
            lineTo(this@Canvas.size.width * 0.50f, this@Canvas.size.height * 0.80f)
            lineTo(this@Canvas.size.width * 0.74f, this@Canvas.size.height * 0.56f)
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
internal fun SchemeBSettingsIcon(
    tint: Color,
    size: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.12f
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val outerR = this.size.minDimension * 0.34f
        val innerR = this.size.minDimension * 0.16f
        drawCircle(color = tint, radius = outerR, center = center, style = Stroke(width = stroke))
        drawCircle(color = tint, radius = innerR, center = center, style = Stroke(width = stroke * 0.85f))
        val tickInner = outerR * 1.02f
        val tickOuter = this.size.minDimension * 0.46f
        for (i in 0 until 6) {
            val angle = Math.toRadians(i * 60.0)
            val cos = kotlin.math.cos(angle).toFloat()
            val sin = kotlin.math.sin(angle).toFloat()
            drawLine(
                color = tint,
                start = Offset(center.x + cos * tickInner, center.y + sin * tickInner),
                end = Offset(center.x + cos * tickOuter, center.y + sin * tickOuter),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
internal fun SchemeBPracticeIcon(
    tint: Color,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.10f
        val padX = this.size.width * 0.18f
        val padY = this.size.height * 0.14f
        drawRoundRect(
            color = tint,
            topLeft = Offset(padX, padY),
            size = Size(this.size.width - padX * 2, this.size.height - padY * 2),
            cornerRadius = CornerRadius(this.size.minDimension * 0.14f, this.size.minDimension * 0.14f),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.32f, this.size.height * 0.38f),
            end = Offset(this.size.width * 0.68f, this.size.height * 0.38f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.32f, this.size.height * 0.56f),
            end = Offset(this.size.width * 0.68f, this.size.height * 0.56f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.32f, this.size.height * 0.72f),
            end = Offset(this.size.width * 0.54f, this.size.height * 0.72f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
internal fun SchemeBLightningIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val path = Path().apply {
            moveTo(this@Canvas.size.width * 0.56f, this@Canvas.size.height * 0.06f)
            lineTo(this@Canvas.size.width * 0.18f, this@Canvas.size.height * 0.56f)
            lineTo(this@Canvas.size.width * 0.46f, this@Canvas.size.height * 0.56f)
            lineTo(this@Canvas.size.width * 0.38f, this@Canvas.size.height * 0.94f)
            lineTo(this@Canvas.size.width * 0.84f, this@Canvas.size.height * 0.42f)
            lineTo(this@Canvas.size.width * 0.55f, this@Canvas.size.height * 0.42f)
            close()
        }
        drawPath(path = path, color = tint)
    }
}

@Composable
internal fun SchemeBMicIcon(
    tint: Color,
    size: Dp = 40.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.065f
        val bodyWidth = this.size.width * 0.26f
        val bodyLeft = (this.size.width - bodyWidth) / 2f
        val bodyTop = this.size.height * 0.12f
        val bodyHeight = this.size.height * 0.42f
        drawRoundRect(
            color = tint,
            topLeft = Offset(bodyLeft, bodyTop),
            size = Size(bodyWidth, bodyHeight),
            cornerRadius = CornerRadius(bodyWidth / 2f, bodyWidth / 2f),
            style = Stroke(width = stroke),
        )
        val arcPadX = this.size.width * 0.22f
        val arcTop = this.size.height * 0.34f
        val arcBottom = this.size.height * 0.68f
        drawArc(
            color = tint,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(arcPadX, arcTop),
            size = Size(this.size.width - arcPadX * 2f, arcBottom - arcTop),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.5f, arcBottom),
            end = Offset(this.size.width * 0.5f, this.size.height * 0.86f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.34f, this.size.height * 0.88f),
            end = Offset(this.size.width * 0.66f, this.size.height * 0.88f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
internal fun SchemeBEditIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.11f
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.14f, this.size.height * 0.82f),
            end = Offset(this.size.width * 0.86f, this.size.height * 0.82f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.22f, this.size.height * 0.66f),
            end = Offset(this.size.width * 0.62f, this.size.height * 0.26f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.60f, this.size.height * 0.18f),
            end = Offset(this.size.width * 0.78f, this.size.height * 0.36f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
internal fun SchemeBMoreDotsIcon(
    tint: Color,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val radius = this.size.minDimension * 0.08f
        val x = this.size.width / 2f
        listOf(0.2f, 0.5f, 0.8f).forEach { yFrac ->
            drawCircle(
                color = tint,
                radius = radius,
                center = Offset(x, this.size.height * yFrac),
            )
        }
    }
}

@Composable
internal fun SchemeBShieldIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.5f, h * 0.08f)
            lineTo(w * 0.86f, h * 0.22f)
            lineTo(w * 0.86f, h * 0.52f)
            quadraticTo(w * 0.86f, h * 0.78f, w * 0.5f, h * 0.94f)
            quadraticTo(w * 0.14f, h * 0.78f, w * 0.14f, h * 0.52f)
            lineTo(w * 0.14f, h * 0.22f)
            close()
        }
        drawPath(path = path, color = tint, style = Stroke(width = w * 0.09f, join = StrokeJoin.Round))
    }
}

@Composable
internal fun SchemeBImageIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = w * 0.08f
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.14f, h * 0.16f),
            size = Size(w * 0.72f, h * 0.68f),
            cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
            style = Stroke(width = stroke),
        )
        drawCircle(color = tint, radius = w * 0.07f, center = Offset(w * 0.35f, h * 0.36f))
        val path = Path().apply {
            moveTo(w * 0.22f, h * 0.74f)
            lineTo(w * 0.44f, h * 0.52f)
            lineTo(w * 0.57f, h * 0.64f)
            lineTo(w * 0.70f, h * 0.48f)
            lineTo(w * 0.84f, h * 0.68f)
        }
        drawPath(path = path, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun SchemeBDocumentIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = w * 0.08f
        val path = Path().apply {
            moveTo(w * 0.24f, h * 0.10f)
            lineTo(w * 0.58f, h * 0.10f)
            lineTo(w * 0.80f, h * 0.32f)
            lineTo(w * 0.80f, h * 0.90f)
            lineTo(w * 0.24f, h * 0.90f)
            close()
        }
        drawPath(path = path, color = tint, style = Stroke(width = stroke, join = StrokeJoin.Round))
        drawLine(tint, Offset(w * 0.58f, h * 0.10f), Offset(w * 0.58f, h * 0.32f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.58f, h * 0.32f), Offset(w * 0.80f, h * 0.32f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
internal fun SchemeBBookmarkIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = w * 0.08f
        val path = Path().apply {
            moveTo(w * 0.24f, h * 0.90f)
            lineTo(w * 0.24f, h * 0.16f)
            quadraticTo(w * 0.24f, h * 0.10f, w * 0.30f, h * 0.10f)
            lineTo(w * 0.70f, h * 0.10f)
            quadraticTo(w * 0.76f, h * 0.10f, w * 0.76f, h * 0.16f)
            lineTo(w * 0.76f, h * 0.90f)
            lineTo(w * 0.50f, h * 0.72f)
            close()
        }
        drawPath(path = path, color = tint, style = Stroke(width = stroke, join = StrokeJoin.Round))
    }
}
