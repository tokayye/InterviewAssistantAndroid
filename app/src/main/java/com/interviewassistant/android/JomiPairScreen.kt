package com.interviewassistant.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Native phone-side Jomi pairing screen: scan the desktop QR, poll the incremental state
 * protocol, render question/answer first and translations only when present, send commands
 * and manage reconnect. The pairing token and packet contents are kept in memory only and
 * never persisted or logged.
 *
 * 0.2.0 Liquid Glass Minimal: light ice-blue glass landing with "Computer listens, phone reads"
 * steps, then a deep-focus dark reading canvas while the computer is connected.
 */
@Composable
internal fun JomiPairScreen(
    controller: JomiPairController,
    onBack: () -> Unit,
) {
    val state by controller.state.collectAsState()
    val palette = schemeBColors()
    val displaySettings = jomiDisplaySettings()
    val context = LocalContext.current
    var showScanner by rememberSaveable { mutableStateOf(false) }
    var invalidQr by rememberSaveable { mutableStateOf(false) }
    var showEndDialog by rememberSaveable { mutableStateOf(false) }
    var showHelp by rememberSaveable { mutableStateOf(false) }

    val leavePage: () -> Unit = {
        if (state.isActive) controller.disconnect()
        onBack()
    }

    BackHandler {
        when {
            showScanner -> showScanner = false
            showHelp -> showHelp = false
            showEndDialog -> showEndDialog = false
            else -> leavePage()
        }
    }

    if (showScanner) {
        InAppQrScannerOverlay(
            title = stringResource(R.string.jomi_pair_scan_title),
            hint = stringResource(R.string.jomi_pair_scan_hint),
            hintTitle = stringResource(R.string.jomi_pair_scan_hint_title),
            tip = stringResource(R.string.jomi_pair_scan_tip),
            permissionMessage = stringResource(R.string.jomi_pair_camera_permission),
            unavailableMessage = stringResource(R.string.jomi_pair_camera_unavailable),
            onDetected = { raw ->
                when (val parsed = parseJomiPairing(raw)) {
                    is JomiPairingResult.Success -> {
                        invalidQr = false
                        showScanner = false
                        controller.start(parsed.pairing)
                    }
                    is JomiPairingResult.Failure -> {
                        invalidQr = true
                        showScanner = false
                    }
                }
            },
            onClose = { showScanner = false },
        )
        return
    }

    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text(stringResource(R.string.jomi_pair_help_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.jomi_pair_help_body),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { showHelp = false },
                ) {
                    Text(stringResource(R.string.jomi_pair_help_dismiss), color = palette.accentIris)
                }
            },
        )
    }

    if (showEndDialog) {
        AlertDialog(
            onDismissRequest = { showEndDialog = false },
            title = { Text(stringResource(R.string.jomi_pair_end_dialog_title)) },
            text = { Text(stringResource(R.string.jomi_pair_end_dialog_body)) },
            confirmButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        showEndDialog = false
                        controller.endSession()
                    },
                ) {
                    Text(stringResource(R.string.jomi_pair_confirm_end), color = palette.semanticDangerInk)
                }
            },
            dismissButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { showEndDialog = false },
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                when {
                    state.isActive && displaySettings.darkLive -> Modifier.jomiDarkFocusBackground()
                    state.isActive -> Modifier.jomiLightLiquidBackground()
                    else -> Modifier.jomiLiquidBackground()
                },
            ),
    ) {
        if (!state.isActive) {
            CompositionLocalProvider(LocalSchemeBColors provides palette) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeDrawingPadding()
                        .imePadding()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SchemeBSubPageTopBar(
                        title = stringResource(R.string.jomi_pair_page_title),
                        backLabel = stringResource(R.string.jomi_pair_back),
                        onBack = leavePage,
                    )
                    JomiPairLanding(
                        state = state,
                        invalidQr = invalidQr,
                        onScan = {
                            invalidQr = false
                            showScanner = true
                        },
                        onHelp = { showHelp = true },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            val activePalette = if (displaySettings.darkLive) SchemeBDarkPalette else SchemeBLightPalette
            CompositionLocalProvider(LocalSchemeBColors provides activePalette) {
                val paper = livePaperColors()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeDrawingPadding()
                        .imePadding()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(paper.surface.copy(alpha = 0.78f))
                                .border(1.dp, paper.hairline, CircleShape)
                                .clickable(role = Role.Button, onClick = leavePage),
                            contentAlignment = Alignment.Center,
                        ) {
                            SchemeBChevronLeftIcon(tint = paper.ink, size = 20.dp)
                        }
                        val statusTextRes = when (state.connection) {
                            JomiConnectionState.CONNECTING -> R.string.jomi_pair_status_connecting
                            JomiConnectionState.CONNECTED -> R.string.jomi_live_status_computer_connected
                            else -> R.string.jomi_pair_status_reconnecting
                        }
                        val statusDot = when (state.connection) {
                            JomiConnectionState.CONNECTED -> paper.success
                            JomiConnectionState.CONNECTING -> paper.amber
                            else -> paper.danger
                        }
                        JomiStatusCapsule(
                            text = stringResource(statusTextRes),
                            dotColor = statusDot,
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = stringResource(R.string.jomi_pair_page_title),
                            style = MaterialTheme.typography.labelMedium,
                            color = paper.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    JomiPairSessionContent(
                        state = state,
                        onRequestLatestAnswer = controller::requestLatestAnswer,
                        onSelectAudioMode = controller::selectAudioMode,
                        onRequestEnd = { showEndDialog = true },
                        onDisconnect = controller::disconnect,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun JomiLandingStep(
    number: String,
    text: String,
) {
    val palette = schemeBColors()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(JomiLiquidTokens.LightTint),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = palette.accentIris,
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            color = palette.inkPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun JomiPairLanding(
    state: JomiPairUiState,
    invalidQr: Boolean,
    onScan: () -> Unit,
    onHelp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = schemeBColors()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        JomiGlassCard(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            JomiHeroArt()
            Text(
                text = stringResource(R.string.jomi_pair_landing_title),
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 25.sp, lineHeight = 31.sp),
                fontWeight = FontWeight.Bold,
                color = palette.inkPrimary,
            )
            Text(
                text = stringResource(R.string.jomi_pair_landing_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary,
            )
        }
        JomiGlassCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            JomiLandingStep(number = "1", text = stringResource(R.string.jomi_pair_step_one))
            HorizontalDivider(color = JomiLiquidTokens.LightLine)
            JomiLandingStep(number = "2", text = stringResource(R.string.jomi_pair_step_two))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button, onClick = onHelp)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = stringResource(R.string.jomi_pair_help_link),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = palette.accentIris,
            )
        }
        val notice = when (state.statusNotice) {
            JomiStatusNotice.PAIRING_EXPIRED -> stringResource(R.string.jomi_pair_auth_expired_detail)
            JomiStatusNotice.DISCONNECTED -> stringResource(R.string.jomi_pair_disconnected)
            JomiStatusNotice.SESSION_ENDED -> stringResource(R.string.jomi_pair_ended)
            JomiStatusNotice.SESSION_ENDED_OFFLINE -> stringResource(R.string.jomi_pair_ended_offline)
            null -> null
        }
        if (notice != null) {
            val noticeBg = when (state.statusNotice) {
                JomiStatusNotice.SESSION_ENDED -> palette.semanticSuccessBg
                JomiStatusNotice.SESSION_ENDED_OFFLINE -> palette.semanticWarningBg
                JomiStatusNotice.PAIRING_EXPIRED -> palette.semanticDangerBg
                else -> palette.surfaceSubtle
            }
            val noticeBorder = when (state.statusNotice) {
                JomiStatusNotice.SESSION_ENDED -> palette.semanticSuccessBorder
                JomiStatusNotice.SESSION_ENDED_OFFLINE -> palette.semanticWarningBorder
                JomiStatusNotice.PAIRING_EXPIRED -> palette.semanticDangerBorder
                else -> palette.borderHairline
            }
            val noticeInk = when (state.statusNotice) {
                JomiStatusNotice.SESSION_ENDED -> palette.semanticSuccess
                JomiStatusNotice.SESSION_ENDED_OFFLINE -> palette.semanticWarning
                JomiStatusNotice.PAIRING_EXPIRED -> palette.semanticDangerInk
                else -> palette.inkPrimary
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = noticeBg,
                border = BorderStroke(1.dp, noticeBorder),
            ) {
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = noticeInk,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }
        if (invalidQr) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = palette.semanticDangerBg,
                border = BorderStroke(1.dp, palette.semanticDangerBorder),
            ) {
                Text(
                    text = stringResource(R.string.jomi_pair_invalid_qr),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.semanticDangerInk,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }
        Text(
            text = stringResource(R.string.jomi_pair_intro),
            style = MaterialTheme.typography.bodySmall,
            color = palette.inkSecondary,
        )
        JomiPrimaryButton(
            text = stringResource(R.string.jomi_pair_scan_button),
            onClick = onScan,
            heightDp = 54,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(R.string.jomi_pair_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = palette.inkMuted,
        )
    }
}

@Composable
private fun JomiPairSessionContent(
    state: JomiPairUiState,
    onRequestLatestAnswer: () -> Unit,
    onSelectAudioMode: (String) -> Unit,
    onRequestEnd: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = schemeBColors()
    val paper = livePaperColors()
    val displaySettings = jomiDisplaySettings()
    val followNewContent = displaySettings.followScroll
    val answerFontScale = JomiDisplayPrefs.answerFontScale(displaySettings.font)
    val conversation = state.conversation
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val stackControls = jomiStacksControlsFor(configuration.screenWidthDp, density.fontScale)
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    var lastSeenQuestionSequence by rememberSaveable { mutableStateOf(0L) }
    var hasUnseenNewQuestion by rememberSaveable { mutableStateOf(false) }

    // A new question scrolls to the question top only while the user is already at the top and
    // "Follow new content" is enabled. Otherwise keep the reading position and show "Back to latest".
    LaunchedEffect(conversation.latestQuestionSequence, conversation.question, followNewContent) {
        val sequence = conversation.latestQuestionSequence
        if (sequence <= 0L || sequence == lastSeenQuestionSequence) return@LaunchedEffect
        val isFirstQuestion = lastSeenQuestionSequence == 0L
        lastSeenQuestionSequence = sequence
        val nearTop = shouldAutoScrollToNewQuestion(scrollState.value)
        if (pairShouldAutoFollowNewQuestion(followNewContent, isFirstQuestion, nearTop)) {
            scrollState.scrollTo(0)
            hasUnseenNewQuestion = false
        } else {
            hasUnseenNewQuestion = true
        }
    }
    LaunchedEffect(scrollState.value) {
        if (shouldAutoScrollToNewQuestion(scrollState.value)) {
            hasUnseenNewQuestion = false
        }
    }

    val questionTranslation = jomiQuestionTranslationDisplay(conversation)
    val answerTranslation = jomiAnswerTranslationDisplay(conversation)
    val answerUnavailable = jomiAnswerUnavailableReason(state)
    val audioUnavailable = jomiAudioUnavailableReason(state)
    val showJumpToLatest = shouldShowJumpToLatest(hasUnseenNewQuestion, scrollState.value)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.jomi_pair_connected_to, state.host, state.port),
                style = MaterialTheme.typography.labelMedium,
                color = paper.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (state.connection == JomiConnectionState.CONNECTED) {
                Text(
                    text = stringResource(
                        if (conversation.hostBoardOpen) R.string.jomi_pair_host_board_open
                        else R.string.jomi_pair_host_board_closed,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (conversation.hostBoardOpen) paper.success else paper.inkMuted,
                    maxLines = 1,
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                JomiContentCard(
                    label = stringResource(R.string.jomi_pair_question_label),
                    body = if (conversation.question.isNotBlank()) {
                        conversation.question
                    } else {
                        stringResource(R.string.jomi_pair_waiting_question)
                    },
                    placeholder = conversation.question.isBlank(),
                    formatted = conversation.question.isNotBlank(),
                    prominent = true,
                    fontScale = answerFontScale,
                )
                val answerBody = when {
                    conversation.answer.isNotBlank() -> conversation.answer
                    conversation.isThinking -> stringResource(R.string.jomi_pair_thinking_answer)
                    else -> stringResource(R.string.jomi_pair_waiting_answer)
                }
                JomiContentCard(
                    label = stringResource(R.string.jomi_pair_answer_label),
                    body = answerBody,
                    placeholder = conversation.answer.isBlank(),
                    formatted = conversation.answer.isNotBlank(),
                    prominent = true,
                    fontScale = answerFontScale,
                )
                if (questionTranslation.visible) {
                    JomiTranslationCard(
                        label = stringResource(R.string.jomi_pair_question_translation_label),
                        display = questionTranslation,
                    )
                }
                if (answerTranslation.visible) {
                    JomiTranslationCard(
                        label = stringResource(R.string.jomi_pair_answer_translation_label),
                        display = answerTranslation,
                    )
                }
                if (conversation.notice.isNotBlank()) {
                    JomiContentCard(
                        label = stringResource(R.string.jomi_pair_notice_label),
                        body = conversation.notice,
                    )
                }
                if (conversation.preview.isNotBlank()) {
                    JomiContentCard(
                        label = stringResource(R.string.jomi_pair_preview_label),
                        body = conversation.preview,
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
            }
            if (showJumpToLatest) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button) {
                            hasUnseenNewQuestion = false
                            coroutineScope.launch { scrollState.animateScrollTo(0) }
                        },
                    shape = RoundedCornerShape(999.dp),
                    color = palette.ctaGraphite,
                    shadowElevation = 0.dp,
                    tonalElevation = 0.dp,
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.jomi_pair_jump_to_latest),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                }
            }
        }

        val commandErrorText = when (state.commandError) {
            JomiCommandError.NETWORK -> stringResource(R.string.jomi_pair_error_network)
            JomiCommandError.HTTP -> stringResource(R.string.jomi_pair_error_http)
            JomiCommandError.INVALID_RESPONSE -> stringResource(R.string.jomi_pair_error_invalid_response)
            JomiCommandError.GENERIC -> stringResource(R.string.jomi_pair_command_failed)
            null -> null
        }
        if (commandErrorText != null) {
            Text(
                text = commandErrorText,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = paper.danger,
            )
        }
        val unavailableReasonText = when (answerUnavailable) {
            JomiRemoteUnavailableReason.CONNECTING -> stringResource(R.string.jomi_pair_status_connecting)
            JomiRemoteUnavailableReason.RECONNECTING -> stringResource(R.string.jomi_pair_status_reconnecting)
            JomiRemoteUnavailableReason.NOT_CONNECTED -> stringResource(R.string.jomi_pair_not_connected)
            JomiRemoteUnavailableReason.SUBMITTING -> stringResource(R.string.jomi_pair_answer_submitting)
            JomiRemoteUnavailableReason.GENERATING -> stringResource(R.string.jomi_pair_generating)
            JomiRemoteUnavailableReason.COMMAND_IN_FLIGHT -> stringResource(R.string.jomi_pair_command_busy)
            JomiRemoteUnavailableReason.NO_QUESTION -> stringResource(R.string.jomi_pair_waiting_question)
            JomiRemoteUnavailableReason.SUBMITTED -> stringResource(R.string.jomi_pair_answer_submitted)
            null -> null
        }
        if (unavailableReasonText != null) {
            Text(
                text = unavailableReasonText,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = when (answerUnavailable) {
                    JomiRemoteUnavailableReason.CONNECTING,
                    JomiRemoteUnavailableReason.RECONNECTING -> paper.amber
                    JomiRemoteUnavailableReason.SUBMITTING,
                    JomiRemoteUnavailableReason.GENERATING,
                    JomiRemoteUnavailableReason.COMMAND_IN_FLIGHT -> paper.blue
                    JomiRemoteUnavailableReason.SUBMITTED -> paper.success
                    else -> paper.inkSecondary
                },
            )
        }

        val answerLabel = when {
            state.answerSubmitting -> stringResource(R.string.jomi_pair_answer_submitting)
            conversation.isThinking -> stringResource(R.string.jomi_pair_answer_thinking)
            state.latestAnswerSubmitted -> stringResource(R.string.jomi_pair_answer_submitted)
            else -> stringResource(R.string.jomi_pair_answer_latest)
        }
        Button(
            onClick = onRequestLatestAnswer,
            enabled = state.canRequestLatestAnswer,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp),
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.ctaGraphite,
                contentColor = Color.White,
                disabledContainerColor = palette.surfaceTrack,
                disabledContentColor = palette.inkMuted,
            ),
        ) {
            Text(
                text = answerLabel,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Text(
            text = stringResource(R.string.jomi_pair_audio_source_label),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = paper.inkMuted,
        )
        val audioEnabled = audioUnavailable == null
        val audioOptions = listOf(
            "microphone" to stringResource(R.string.jomi_pair_audio_microphone),
            "system" to stringResource(R.string.jomi_pair_audio_system),
            "mute" to stringResource(R.string.jomi_pair_audio_mute),
        )
        if (stackControls) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                audioOptions.forEach { (mode, label) ->
                    JomiAudioOption(
                        label = label,
                        selected = conversation.audioMode == mode,
                        enabled = audioEnabled,
                        onClick = { onSelectAudioMode(mode) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                audioOptions.forEach { (mode, label) ->
                    JomiAudioOption(
                        label = label,
                        selected = conversation.audioMode == mode,
                        enabled = audioEnabled,
                        onClick = { onSelectAudioMode(mode) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        val endInFlight = state.commandInFlight == JomiPairController.COMMAND_SESSION_EXIT
        if (stackControls) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SchemeBSecondaryButton(
                    text = stringResource(R.string.jomi_pair_disconnect),
                    onClick = onDisconnect,
                    modifier = Modifier.fillMaxWidth(),
                )
                SchemeBDangerButton(
                    text = stringResource(R.string.jomi_pair_end_session),
                    onClick = onRequestEnd,
                    enabled = !endInFlight,
                    filled = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SchemeBSecondaryButton(
                    text = stringResource(R.string.jomi_pair_disconnect),
                    onClick = onDisconnect,
                    modifier = Modifier.weight(1f),
                )
                SchemeBDangerButton(
                    text = stringResource(R.string.jomi_pair_end_session),
                    onClick = onRequestEnd,
                    enabled = !endInFlight,
                    filled = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Text(
            text = stringResource(R.string.jomi_pair_action_distinction),
            style = MaterialTheme.typography.bodySmall,
            color = paper.inkMuted,
        )
        Spacer(modifier = Modifier.height(2.dp))
    }
}

@Composable
private fun JomiContentCard(
    label: String,
    body: String,
    modifier: Modifier = Modifier,
    placeholder: Boolean = false,
    formatted: Boolean = false,
    prominent: Boolean = false,
    accentBar: Boolean = false,
    stateLabel: String? = null,
    stateTone: SchemeBStatusTone = SchemeBStatusTone.IRIS,
    bodyColor: Color? = null,
    fontScale: Float? = null,
) {
    val palette = schemeBColors()
    val resolvedFontScale = fontScale ?: JomiDisplayPrefs.answerFontScale(jomiDisplaySettings().font)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = palette.surfaceCard.copy(alpha = 0.86f),
        border = BorderStroke(1.dp, palette.borderHairline),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.accentIris,
                    modifier = Modifier.weight(1f),
                )
                if (stateLabel != null) {
                    SchemeBStatusPill(label = stateLabel, tone = stateTone)
                }
            }
            val bodyContent: @Composable () -> Unit = {
                if (formatted && !placeholder) {
                    SchemeBFormattedAnswer(text = body)
                } else {
                    Text(
                        text = body,
                        style = if (prominent && !placeholder) {
                            MaterialTheme.typography.titleMedium.copy(
                                fontSize = 19.sp * resolvedFontScale,
                                lineHeight = 29.sp * resolvedFontScale,
                            )
                        } else {
                            MaterialTheme.typography.bodyMedium
                        },
                        fontWeight = if (prominent && !placeholder) FontWeight.SemiBold else FontWeight.Normal,
                        color = bodyColor ?: if (placeholder) palette.inkMuted else palette.inkPrimary,
                    )
                }
            }
            if (accentBar) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(palette.accentIris.copy(alpha = 0.78f), RoundedCornerShape(1.dp)),
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        bodyContent()
                    }
                }
            } else {
                bodyContent()
            }
        }
    }
}

@Composable
private fun JomiTranslationCard(
    label: String,
    display: JomiTranslationDisplay,
    modifier: Modifier = Modifier,
) {
    val palette = schemeBColors()
    when (display.status) {
        JomiTranslationStatus.READY -> JomiContentCard(
            label = label,
            body = display.text,
            formatted = true,
            accentBar = true,
            modifier = modifier,
        )
        JomiTranslationStatus.LOADING -> JomiContentCard(
            label = label,
            body = stringResource(R.string.jomi_pair_translation_loading_hint),
            placeholder = true,
            stateLabel = stringResource(R.string.jomi_pair_translation_loading),
            stateTone = SchemeBStatusTone.IRIS,
            bodyColor = palette.inkSecondary,
            modifier = modifier,
        )
        JomiTranslationStatus.FAILED -> JomiContentCard(
            label = label,
            body = stringResource(R.string.jomi_pair_translation_failed_hint),
            placeholder = true,
            stateLabel = stringResource(R.string.jomi_pair_translation_failed),
            stateTone = SchemeBStatusTone.DANGER,
            bodyColor = palette.semanticDangerInk,
            modifier = modifier,
        )
        JomiTranslationStatus.DISABLED -> JomiContentCard(
            label = label,
            body = stringResource(R.string.jomi_pair_translation_disabled_hint),
            placeholder = true,
            stateLabel = stringResource(R.string.jomi_pair_translation_disabled),
            stateTone = SchemeBStatusTone.MUTED_DASHED,
            bodyColor = palette.inkMuted,
            modifier = modifier,
        )
        JomiTranslationStatus.NONE -> Unit
    }
}

@Composable
private fun JomiAudioOption(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = schemeBColors()
    val shape = RoundedCornerShape(14.dp)
    val background = when {
        selected -> palette.accentIrisSoft
        palette.isDark -> Color.White.copy(alpha = 0.07f)
        else -> palette.surfaceCard
    }
    val foreground = when {
        !enabled -> palette.inkMuted
        selected -> palette.accentIris
        else -> palette.inkPrimary
    }
    val border = if (selected) palette.accentIrisBorder else palette.borderHairline
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = shape,
        color = if (enabled) background else palette.surfaceSubtle,
        border = BorderStroke(1.dp, border),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (selected) {
                SchemeBCheckIcon(tint = foreground, size = 13.dp)
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = foreground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
