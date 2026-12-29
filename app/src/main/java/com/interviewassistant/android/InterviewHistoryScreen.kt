package com.interviewassistant.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import android.widget.Toast
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * AI-156: pure filter-key mapping shared by the History tab and its offline state tests.
 */
internal fun historyKindFilterFor(key: String): InterviewSessionKind? = when (key) {
    "live" -> InterviewSessionKind.LIVE
    "mock" -> InterviewSessionKind.MOCK
    else -> null
}

internal fun historySearchMatches(
    sessions: List<InterviewHistorySession>,
    query: String,
    kindFilterKey: String,
): List<HistorySearchMatch> = InterviewHistorySearch.search(
    sessions = sessions,
    query = query,
    kindFilter = historyKindFilterFor(kindFilterKey),
)

/** Bounded visible-window model for LazyColumn; used by 0/100/500-session benchmark tests. */
internal data class HistoryLazyWindow(
    val startIndex: Int,
    val endIndexExclusive: Int,
    val renderedCount: Int,
    val totalCount: Int,
)

internal fun historyLazyWindow(
    totalCount: Int,
    firstVisibleItemIndex: Int,
    visibleItemCount: Int,
): HistoryLazyWindow {
    if (totalCount <= 0) return HistoryLazyWindow(0, 0, 0, 0)
    val first = firstVisibleItemIndex.coerceIn(0, totalCount - 1)
    val count = visibleItemCount.coerceAtLeast(1)
    val end = (first + count).coerceAtMost(totalCount)
    return HistoryLazyWindow(first, end, end - first, totalCount)
}

/**
 * Tab 3 ("History") main content inside Scheme B InterviewScreen.
 * Covers HIS-01 (session list across restarts), HIS-02 (quick edit active session metadata),
 * HIS-03/10 (status pills + entry to Privacy & Backup), and HIS-07 (full-text search & filtering).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HistoryTabContent(
    historyController: InterviewHistoryController,
    liveSessionBusy: Boolean,
    onStartNewLiveSession: () -> Unit,
    onOpenSession: (String) -> Unit,
    onOpenSettings: () -> Unit,
    noticeText: String,
    modifier: Modifier = Modifier,
) {
    val palette = schemeBColors()
    val historyState by historyController.state.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var kindFilterKey by rememberSaveable { mutableStateOf("all") }
    var editingActiveMeta by rememberSaveable { mutableStateOf(false) }
    var activeMetaDialogError by rememberSaveable { mutableStateOf<String?>(null) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = searchExpanded) { searchExpanded = false }

    val matches = remember(historyState.sessions, query, kindFilterKey) {
        historySearchMatches(historyState.sessions, query, kindFilterKey)
    }
    val listState = rememberLazyListState()

    if (editingActiveMeta) {
        val active = historyState.activeLiveSession
        SessionMetadataEditDialog(
            initialCompany = active?.company.orEmpty(),
            initialPosition = active?.position.orEmpty(),
            initialRound = active?.round.orEmpty(),
            errorMessage = activeMetaDialogError ?: historyState.lastError,
            onDismiss = {
                activeMetaDialogError = null
                editingActiveMeta = false
            },
            onSave = { company, position, round ->
                val result = if (active != null) {
                    historyController.updateSessionMetadata(active.id, company, position, round)
                } else {
                    historyController.startNewLiveSessionDetailed(
                        company = company,
                        position = position,
                        round = round,
                        persistImmediately = true,
                    )
                }
                if (result.isFailure) {
                    activeMetaDialogError = result.exceptionOrNull()?.message
                        ?: historyController.state.value.lastError
                        ?: "保存场次信息失败，请检查存储后重试"
                    return@SessionMetadataEditDialog
                }
                activeMetaDialogError = null
                editingActiveMeta = false
            },
        )
    }

    val searchTitleDesc = stringResource(R.string.history_search_section_title)
    val searchSummaryDesc = stringResource(R.string.history_search_section_summary)
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. Slim search input
        item(key = "history-search") {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .semantics {
                    contentDescription = searchTitleDesc
                    stateDescription = searchSummaryDesc
                },
            shape = RoundedCornerShape(12.dp),
            color = palette.surfaceCard,
            border = BorderStroke(1.dp, palette.borderHairline),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        color = palette.inkPrimary,
                    ),
                    cursorBrush = SolidColor(palette.accentIris),
                    modifier = Modifier.weight(1f),
                    decorationBox = { innerTextField ->
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (query.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.history_search_placeholder),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                                    color = palette.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            innerTextField()
                        }
                    },
                )
                if (query.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.history_search_clear),
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                        color = palette.accentIris,
                        modifier = Modifier
                            .clickable { query = "" }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                }
            }
        }
        }

        // 2. Filter chips: All (N) / Live / Mock
        item(key = "history-filters") {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HistoryFilterPill(
                label = stringResource(R.string.history_filter_all_count, historyState.sessions.size),
                selected = kindFilterKey == "all",
                onClick = { kindFilterKey = "all" },
            )
            HistoryFilterPill(
                label = stringResource(R.string.history_filter_live),
                selected = kindFilterKey == "live",
                onClick = { kindFilterKey = "live" },
            )
            HistoryFilterPill(
                label = stringResource(R.string.history_filter_mock),
                selected = kindFilterKey == "mock",
                onClick = { kindFilterKey = "mock" },
            )
        }
        }

        // Compact entry points for active-session metadata and new live session
        item(key = "history-actions") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HistoryCompactAction(
                label = stringResource(R.string.history_action_edit_meta),
                enabled = historyState.recordingEnabled,
                onClick = { editingActiveMeta = true },
            )
            Spacer(modifier = Modifier.width(6.dp))
            HistoryCompactAction(
                label = stringResource(R.string.history_action_new_session),
                enabled = !liveSessionBusy,
                onClick = onStartNewLiveSession,
            )
        }
        }

        // 3. Lightweight warnings only when needed
        if (!historyState.recordingEnabled) {
            item(key = "history-recording-off") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = palette.semanticWarningBg,
                border = BorderStroke(1.dp, palette.semanticWarningBorder),
            ) {
                Text(
                    text = stringResource(R.string.history_recording_off_banner),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.semanticWarning,
                    modifier = Modifier.padding(10.dp),
                )
            }
            }
        }
        val needsRecoveryBar = historyState.historyLoadFailed ||
            historyState.restoreRecoveryPending ||
            historyState.hasPendingCleanup ||
            !historyState.lastError.isNullOrBlank()
        if (needsRecoveryBar) {
            item(key = "history-recovery") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = palette.semanticDangerBg,
                border = BorderStroke(1.dp, palette.semanticDangerBorder),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!historyState.lastError.isNullOrBlank()) {
                        Text(
                            text = runtimeMessage(historyState.lastError!!),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.semanticDangerInk,
                        )
                    }
                    if (historyState.historyLoadFailed) {
                        HistoryCompactLink(
                            label = stringResource(R.string.history_action_retry_load_history),
                            onClick = { historyController.retryLoadHistory() },
                        )
                    }
                    if (historyState.restoreRecoveryPending) {
                        HistoryCompactLink(
                            label = stringResource(R.string.history_action_retry_restore_recovery),
                            onClick = { historyController.retryInterruptedRestoreRecovery() },
                        )
                    }
                    if (historyState.hasPendingCleanup && !historyState.restoreRecoveryPending) {
                        HistoryCompactLink(
                            label = stringResource(R.string.history_action_retry_pending_cleanup),
                            onClick = { historyController.retryPendingCleanup() },
                        )
                    }
                }
            }
            }
        }

        // 4. Clean session card stream (lazy with stable keys so 500 sessions stay bounded)
        if (matches.isEmpty()) {
            item(key = "history-empty") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(
                        if (query.isNotBlank()) R.string.history_search_empty else R.string.history_empty_list,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.inkSecondary,
                )
            }
            }
        } else {
            items(
                items = matches,
                key = { match -> "history-session:${match.session.id}" },
            ) { match ->
                HistorySessionListCard(
                    match = match,
                    isActiveLive = match.session.id == historyState.activeLiveSessionId,
                    onClick = { onOpenSession(match.session.id) },
                )
            }
        }

        val combinedNotice = historyState.lastError ?: historyState.lastNotice ?: noticeText.takeIf(String::isNotBlank)
        if (!combinedNotice.isNullOrBlank() && !needsRecoveryBar) {
            item(key = "history-notice") {
            Surface(
                color = if (historyState.lastError != null) palette.semanticDangerBg else palette.accentIrisSoft,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    1.dp,
                    if (historyState.lastError != null) palette.semanticDangerBorder else palette.accentIrisBorder,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = runtimeMessage(combinedNotice),
                    modifier = Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (historyState.lastError != null) palette.semanticDangerInk else palette.inkPrimary,
                )
            }
            }
        }
        item(key = "history-bottom-spacer") {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun HistoryFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = schemeBColors()
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = if (selected) palette.inkPrimary else palette.surfaceCard,
        border = BorderStroke(1.dp, if (selected) palette.inkPrimary else palette.borderHairline),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
            fontWeight = FontWeight.Bold,
            color = if (selected) palette.onCta else palette.inkSecondary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun HistoryCompactAction(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val palette = schemeBColors()
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = palette.surfaceCard.copy(alpha = if (enabled) 1f else 0.5f),
        border = BorderStroke(1.dp, palette.borderHairline),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) palette.inkSecondary else palette.inkMuted,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun HistoryCompactLink(
    label: String,
    onClick: () -> Unit,
) {
    val palette = schemeBColors()
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = palette.accentIris,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistorySessionListCard(
    match: HistorySearchMatch,
    isActiveLive: Boolean,
    onClick: () -> Unit,
) {
    val palette = schemeBColors()
    val session = match.session
    val title = session.displayTitle(
        defaultLiveTitle = stringResource(R.string.history_default_live_title),
        defaultMockTitle = stringResource(R.string.history_default_mock_title),
    )
    val dateText = remember(session.startedAtEpochMs) {
        InterviewHistoryExporter.formatTimestamp(session.startedAtEpochMs, "yyyy-MM-dd HH:mm")
    }
    val preview = session.turns.firstOrNull()?.let { turn ->
        turn.question.ifBlank { turn.aiSuggestedAnswer.ifBlank { turn.candidateActualAnswer } }
    }.orEmpty()
    val isMock = session.kind == InterviewSessionKind.MOCK
    val tagBg = if (isMock) palette.semanticSuccessBg else palette.accentIrisSoft
    val tagColor = if (isMock) palette.semanticSuccess else palette.accentIris

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(15.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(15.dp),
        color = palette.surfaceCard,
        border = BorderStroke(1.dp, palette.borderHairline),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = tagBg,
                ) {
                    Text(
                        text = stringResource(if (isMock) R.string.history_kind_mock else R.string.history_kind_live),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontWeight = FontWeight.Bold,
                        color = tagColor,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                Text(
                    text = "$dateText · ${stringResource(R.string.history_card_q_count, session.turns.size)}",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = palette.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isActiveLive) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(palette.accentIris, RoundedCornerShape(999.dp)),
                    )
                }
            }
            if (preview.isNotBlank()) {
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = palette.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (match.matchCount > 0) {
                val fieldLabels = match.matchedFields.map { field ->
                    when (field) {
                        HistorySearchField.METADATA -> stringResource(R.string.history_field_metadata)
                        HistorySearchField.QUESTION -> stringResource(R.string.history_field_question)
                        HistorySearchField.AI_SUGGESTION -> stringResource(R.string.history_field_ai_suggestion)
                        HistorySearchField.CANDIDATE_ANSWER -> stringResource(R.string.history_field_candidate_answer)
                        HistorySearchField.TRANSCRIPT -> stringResource(R.string.history_field_transcript)
                        HistorySearchField.AI_REVIEW -> stringResource(R.string.history_field_ai_review)
                    }
                }.joinToString(" · ")
                Text(
                    text = "${stringResource(R.string.history_match_hits, match.matchCount)} · $fieldLabels",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = palette.accentIris,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (match.snippet.isNotBlank()) {
                    Text(
                        text = match.snippet,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = palette.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Full-screen Session Detail & Post-Interview Review screen (HIS-02, HIS-03, HIS-04, HIS-05, HIS-06, HIS-08, HIS-10).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HistorySessionDetailScreen(
    sessionId: String,
    historyController: InterviewHistoryController,
    credentials: Credentials,
    onExportSession: (InterviewHistorySession, HistoryExportFormat) -> Unit,
    onOpenPrivacySettings: () -> Unit,
    onBack: () -> Unit,
    studyBookController: StudyBookController? = null,
) {
    BackHandler(onBack = onBack)
    val palette = schemeBColors()
    val historyState by historyController.state.collectAsState()
    val session = historyState.sessions.firstOrNull { it.id == sessionId }

    if (session == null) {
        if (sessionId in historyState.deletedSessionTombstones && historyState.lastError != null) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(historyState.lastError.orEmpty(), color = schemeBColors().semanticDangerInk)
                SchemeBSecondaryButton(
                    text = stringResource(R.string.history_delete_confirm),
                    onClick = { historyController.deleteSession(sessionId) },
                )
                SchemeBSecondaryButton(text = stringResource(R.string.action_cancel), onClick = onBack)
            }
        } else {
            onBack()
        }
        return
    }

    var activeTab by rememberSaveable(sessionId) { mutableStateOf("questions") }
    var currentQuestionIndex by rememberSaveable(sessionId) { mutableIntStateOf(0) }
    var showEditMeta by rememberSaveable(sessionId) { mutableStateOf(false) }
    var showExportDialog by rememberSaveable(sessionId) { mutableStateOf(false) }
    var showDeleteConfirm by rememberSaveable(sessionId) { mutableStateOf(false) }
    var editingTurnId by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }

    val safeIndex = currentQuestionIndex.coerceIn(0, (session.turns.size - 1).coerceAtLeast(0))
    val title = session.displayTitle(
        defaultLiveTitle = stringResource(R.string.history_default_live_title),
        defaultMockTitle = stringResource(R.string.history_default_mock_title),
    )

    if (showEditMeta) {
        var detailMetaError by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
        SessionMetadataEditDialog(
            initialCompany = session.company,
            initialPosition = session.position,
            initialRound = session.round,
            errorMessage = detailMetaError ?: historyState.lastError,
            onDismiss = {
                detailMetaError = null
                showEditMeta = false
            },
            onSave = { company, position, round ->
                val result = historyController.updateSessionMetadata(session.id, company, position, round)
                if (result.isSuccess) {
                    detailMetaError = null
                    showEditMeta = false
                } else {
                    detailMetaError = result.exceptionOrNull()?.message
                        ?: historyController.state.value.lastError
                        ?: "场次信息保存失败，请重试"
                }
            },
        )
    }

    editingTurnId?.let { turnId ->
        val turn = session.turns.firstOrNull { it.id == turnId }
        if (turn != null) {
            CandidateAnswerEditDialog(
                question = turn.question,
                initialAnswer = turn.candidateActualAnswer,
                errorMessage = historyState.lastError,
                onDismiss = { editingTurnId = null },
                onSave = { updatedAnswer ->
                    if (historyController.updateCandidateActualAnswer(session.id, turn.id, updatedAnswer).isSuccess) editingTurnId = null
                },
            )
        } else {
            editingTurnId = null
        }
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text(stringResource(R.string.history_export_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.history_export_privacy_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkSecondary,
                    )
                    SchemeBSecondaryButton(
                        text = stringResource(R.string.history_export_markdown),
                        irisTint = true,
                        onClick = {
                            showExportDialog = false
                            onExportSession(session, HistoryExportFormat.MARKDOWN)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SchemeBSecondaryButton(
                        text = stringResource(R.string.history_export_pdf),
                        irisTint = true,
                        onClick = {
                            showExportDialog = false
                            onExportSession(session, HistoryExportFormat.PDF)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SchemeBSecondaryButton(
                        text = stringResource(R.string.history_export_json),
                        onClick = {
                            showExportDialog = false
                            onExportSession(session, HistoryExportFormat.JSON)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showExportDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.history_delete_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(text = stringResource(R.string.history_delete_dialog_text, title), style = MaterialTheme.typography.bodyMedium)
                    historyState.lastError?.let { Text(it, color = palette.semanticDangerInk, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (historyController.deleteSession(session.id)) {
                            showDeleteConfirm = false
                            onBack()
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.history_delete_confirm), color = palette.semanticDangerInk)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bgCanvas)
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        historyState.lastError?.let { error ->
            Text(error, color = palette.semanticDangerInk, style = MaterialTheme.typography.bodySmall)
        }
        SchemeBSubPageTopBar(
            title = title,
            backLabel = stringResource(R.string.history_detail_back),
            onBack = onBack,
            onTitleClick = { showEditMeta = true },
            trailing = {
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { showExportDialog = true },
                    shape = RoundedCornerShape(999.dp),
                    color = palette.surfaceCard,
                    border = BorderStroke(1.dp, palette.borderHairline),
                ) {
                    Text(
                        text = stringResource(R.string.history_action_export),
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                        fontWeight = FontWeight.Bold,
                        color = palette.inkPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            },
        )

        val detailDateLine = buildString {
            append(InterviewHistoryExporter.formatTimestamp(session.startedAtEpochMs, "MM-dd HH:mm"))
            append(" · ")
            append(stringResource(if (session.kind == InterviewSessionKind.MOCK) R.string.history_kind_mock else R.string.history_kind_live))
            append(" · ")
            append(stringResource(R.string.history_detail_qa_count, session.turns.size))
            append(" · ")
            append(stringResource(R.string.history_detail_meta_hint))
        }
        Text(
            text = detailDateLine,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
            color = palette.inkMuted,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showEditMeta = true }
                .padding(bottom = 2.dp),
        )
        val endedLine = session.endedAtEpochMs?.let { endedAt ->
            val parts = mutableListOf(
                stringResource(
                    R.string.history_detail_ended_at,
                    InterviewHistoryExporter.formatTimestamp(endedAt, "HH:mm"),
                ),
            )
            session.durationMs?.let { durationMs ->
                parts += stringResource(
                    R.string.history_duration_value,
                    InterviewHistoryExporter.formatDuration(durationMs),
                )
            }
            parts.joinToString(" · ")
        }
        if (!endedLine.isNullOrBlank()) {
            Text(
                text = endedLine,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = palette.inkMuted,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        } else {
            Spacer(modifier = Modifier.height(4.dp))
        }
        HorizontalDivider(color = palette.borderHairline)

        SchemeBSegmentedControl(
            options = listOf(
                "questions" to stringResource(R.string.history_detail_tab_questions),
                "review" to stringResource(R.string.history_detail_tab_review),
                "timeline" to stringResource(R.string.history_detail_tab_timeline),
            ),
            selected = activeTab,
            onSelect = { activeTab = it },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (activeTab) {
                "questions" -> QuestionByQuestionSection(
                    session = session,
                    currentIndex = safeIndex,
                    onSelectIndex = { currentQuestionIndex = it },
                    onEditCandidateAnswer = { turnId -> editingTurnId = turnId },
                    studyBookController = studyBookController,
                )
                "review" -> WholeSessionReviewSection(
                    session = session,
                    credentials = credentials,
                    isReviewing = historyState.reviewingSessionId == session.id,
                    reviewError = historyState.reviewErrorBySessionId[session.id],
                    onTriggerReview = { historyController.triggerAiReview(session.id, credentials) },
                    onCancelReview = { historyController.cancelAiReview() },
                )
                else -> TranscriptTimelineSection(
                    session = session,
                    timelineAuthorized = historyState.transcriptTimelineAuthorized,
                    onOpenSettings = onOpenPrivacySettings,
                )
            }

            SchemeBDangerButton(
                text = stringResource(R.string.history_action_delete_session),
                onClick = { showDeleteConfirm = true },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionByQuestionSection(
    session: InterviewHistorySession,
    currentIndex: Int,
    onSelectIndex: (Int) -> Unit,
    onEditCandidateAnswer: (String) -> Unit,
    studyBookController: StudyBookController?,
) {
    val palette = schemeBColors()
    if (session.turns.isEmpty()) {
        SchemeBCard {
            Text(
                text = stringResource(R.string.history_q_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary,
            )
        }
        return
    }

    val turn = session.turns[currentIndex]
    val qReview = session.aiReview?.questionReviews?.firstOrNull { it.turnId == turn.id }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val copyText = turn.aiSuggestedAnswer.ifBlank { turn.candidateActualAnswer }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.history_q_progress, currentIndex + 1, session.turns.size),
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
            fontWeight = FontWeight.Bold,
            color = palette.inkMuted,
        )
        if (session.turns.size > 1) {
            SchemeBResponsiveTwoButtons(
                first = { mod ->
                    SchemeBSecondaryButton(
                        text = stringResource(R.string.history_q_prev),
                        enabled = currentIndex > 0,
                        onClick = { onSelectIndex(currentIndex - 1) },
                        modifier = mod,
                    )
                },
                second = { mod ->
                    SchemeBSecondaryButton(
                        text = stringResource(R.string.history_q_next),
                        enabled = currentIndex < session.turns.lastIndex,
                        onClick = { onSelectIndex(currentIndex + 1) },
                        modifier = mod,
                    )
                },
            )
        }

        // Question header
        Text(
            text = turn.question,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = palette.inkPrimary,
        )
        if (turn.questionTranslation.isNotBlank()) {
            Text(
                text = stringResource(R.string.asr_bilingual_translation_inline, turn.questionTranslation),
                style = MaterialTheme.typography.bodySmall,
                color = palette.accentIris,
            )
        }
        if (turn.rawQuestion.isNotBlank() && turn.rawQuestion != turn.question) {
            Text(
                text = stringResource(R.string.asr_raw_transcript_inline, turn.rawQuestion),
                style = MaterialTheme.typography.bodySmall,
                color = palette.inkMuted,
            )
        }

        HorizontalDivider(color = palette.borderHairline)

        // 1. AI Suggested Answer (strictly badged as AI suggestion, NOT candidate's actual answer)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = palette.surfaceSubtle,
            border = BorderStroke(1.dp, palette.borderHairline),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.history_ai_suggestion_heading),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.inkPrimary,
                    )
                    SchemeBStatusPill(
                        label = stringResource(R.string.history_ai_suggestion_badge),
                        tone = SchemeBStatusTone.IRIS,
                    )
                    val styleRes = when (turn.englishSpokenStyle) {
                        EnglishSpokenStyle.SIMPLE_SPOKEN.wireValue -> R.string.bil_style_simple_spoken
                        EnglishSpokenStyle.NATURAL.wireValue -> R.string.bil_style_natural
                        EnglishSpokenStyle.PROFESSIONAL.wireValue -> R.string.bil_style_professional
                        else -> null
                    }
                    if (styleRes != null) {
                        SchemeBStatusPill(
                            label = stringResource(styleRes),
                            tone = SchemeBStatusTone.MUTED_DASHED,
                        )
                    }
                }
                if (turn.aiSuggestedAnswer.isNotBlank()) {
                    if (turn.aiSuggestedAnswerChinese.isNotBlank()) {
                        Text(
                            text = stringResource(R.string.bil_history_english_ai_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.accentIris,
                        )
                    }
                    SchemeBFormattedAnswer(text = turn.aiSuggestedAnswer)
                    if (turn.aiSuggestedAnswerChinese.isNotBlank()) {
                        HorizontalDivider(color = palette.borderHairline)
                        Text(
                            text = stringResource(R.string.bil_history_chinese_ai_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.inkSecondary,
                        )
                        SchemeBFormattedAnswer(text = turn.aiSuggestedAnswerChinese)
                    }
                } else {
                    Text(
                        text = stringResource(R.string.history_ai_suggestion_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkMuted,
                    )
                }
            }
        }

        if (turn.localKnowledgeSources.isNotEmpty()) {
            HorizontalDivider(color = palette.borderHairline)
            Text(
                text = stringResource(R.string.local_kb_live_sources_title),
                style = MaterialTheme.typography.labelMedium,
                color = palette.inkSecondary,
            )
            localKnowledgeSourceDisplayEntries(turn.localKnowledgeSources).forEach { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkMuted,
                )
            }
        }

        // 2. Candidate Actual Answer (strictly separated with evidence badge + manual supplement action)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = if (turn.hasCandidateAnswerEvidence) palette.semanticSuccessBg else palette.semanticWarningBg,
            border = BorderStroke(
                1.dp,
                if (turn.hasCandidateAnswerEvidence) palette.semanticSuccessBorder else palette.semanticWarningBorder,
            ),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.history_candidate_answer_heading),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.inkPrimary,
                    )
                    SchemeBStatusPill(
                        label = stringResource(
                            if (turn.hasCandidateAnswerEvidence) R.string.history_candidate_badge_recorded
                            else R.string.history_candidate_badge_missing,
                        ),
                        tone = if (turn.hasCandidateAnswerEvidence) SchemeBStatusTone.SUCCESS else SchemeBStatusTone.WARNING,
                    )
                }
                if (turn.hasCandidateAnswerEvidence) {
                    val sourceLabel = when (turn.candidateAnswerSource) {
                        CandidateAnswerSource.MANUAL_SUPPLEMENT -> stringResource(R.string.history_candidate_source_manual)
                        CandidateAnswerSource.MOCK_USER_ANSWER -> stringResource(R.string.history_candidate_source_mock)
                        CandidateAnswerSource.VERIFIED_SELF_TRANSCRIPT -> stringResource(R.string.history_candidate_source_transcript)
                        CandidateAnswerSource.NONE -> ""
                    }
                    if (sourceLabel.isNotBlank()) {
                        Text(
                            text = sourceLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.semanticSuccess,
                        )
                    }
                    Text(
                        text = turn.candidateActualAnswer,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkPrimary,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.history_candidate_answer_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.semanticWarning,
                    )
                }
                SchemeBSecondaryButton(
                    text = stringResource(
                        if (turn.hasCandidateAnswerEvidence) R.string.history_action_edit_candidate_answer
                        else R.string.history_action_add_candidate_answer,
                    ),
                    irisTint = !turn.hasCandidateAnswerEvidence,
                    onClick = { onEditCandidateAnswer(turn.id) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            studyBookController?.let { controller ->
                StudyFavoriteButton(
                    controller = controller,
                    question = turn.question,
                    answer = copyText,
                    sourceType = StudySourceType.HISTORY,
                    sourceId = "${session.id}:${turn.id}",
                    sourceTitle = stringResource(R.string.study_book_source_history_title),
                    modifier = Modifier.weight(1f),
                )
            }
            SchemeBSecondaryButton(
                text = stringResource(R.string.history_copy_answer),
                enabled = copyText.isNotBlank(),
                onClick = {
                    if (copyText.isBlank()) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.history_copy_answer_empty),
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        clipboard.setText(AnnotatedString(copyText))
                        Toast.makeText(
                            context,
                            context.getString(R.string.history_copy_answer_success),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                modifier = if (studyBookController != null) Modifier.weight(1f) else Modifier.fillMaxWidth(),
            )
        }

        // 3. Per-question AI review feedback (if generated)
        if (qReview != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = palette.accentIrisSoft,
                border = BorderStroke(1.dp, palette.accentIrisBorder),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.history_q_review_heading),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.inkPrimary,
                        )
                        SchemeBStatusPill(
                            label = stringResource(
                                if (qReview.evidenceStatus == AnswerEvidenceStatus.RECORDED) {
                                    R.string.history_q_review_evidence_recorded
                                } else {
                                    R.string.history_q_review_evidence_missing
                                },
                            ),
                            tone = if (qReview.evidenceStatus == AnswerEvidenceStatus.RECORDED) {
                                SchemeBStatusTone.SUCCESS
                            } else {
                                SchemeBStatusTone.WARNING
                            },
                        )
                    }
                    Text(
                        text = qReview.assessment,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkPrimary,
                    )
                    if (qReview.improvementSuggestions.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.history_q_review_improvements),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accentIris,
                        )
                        qReview.improvementSuggestions.forEach { tip ->
                            Text("• $tip", style = MaterialTheme.typography.bodySmall, color = palette.inkPrimary)
                        }
                    }
                    if (qReview.followUpRecommendations.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.history_q_review_followups),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accentIris,
                        )
                        qReview.followUpRecommendations.forEach { follow ->
                            Text("• $follow", style = MaterialTheme.typography.bodySmall, color = palette.inkPrimary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WholeSessionReviewSection(
    session: InterviewHistorySession,
    credentials: Credentials,
    isReviewing: Boolean,
    reviewError: String?,
    onTriggerReview: () -> Unit,
    onCancelReview: () -> Unit,
) {
    val palette = schemeBColors()
    val provider = selectedTextProvider(credentials)
    val missingCount = session.turns.size - session.recordedCandidateAnswerCount

    SchemeBCard(
        title = stringResource(R.string.history_review_card_title),
        subtitle = stringResource(R.string.history_review_card_subtitle),
    ) {
        Text(
            text = if (provider != null) {
                stringResource(R.string.history_review_provider_label, "${provider.name} · ${provider.model}")
            } else {
                stringResource(R.string.history_review_provider_missing)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (provider != null) palette.accentIris else palette.semanticDangerInk,
        )

        if (session.turns.isNotEmpty() && missingCount > 0) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = palette.semanticWarningBg,
                border = BorderStroke(1.dp, palette.semanticWarningBorder),
            ) {
                Text(
                    text = stringResource(R.string.history_review_no_evidence_warning, missingCount, session.turns.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.semanticWarning,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }

        if (isReviewing) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(
                text = stringResource(R.string.history_review_generating),
                style = MaterialTheme.typography.bodySmall,
                color = palette.accentIris,
            )
            SchemeBDangerButton(
                text = stringResource(R.string.history_review_action_cancel),
                onClick = onCancelReview,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            SchemeBPrimaryButton(
                text = stringResource(
                    if (session.aiReview == null) R.string.history_review_action_generate
                    else R.string.history_review_action_regenerate,
                ),
                enabled = provider != null && session.turns.isNotEmpty(),
                onClick = onTriggerReview,
            )
        }

        if (!reviewError.isNullOrBlank()) {
            Text(
                text = runtimeMessage(reviewError),
                style = MaterialTheme.typography.bodySmall,
                color = palette.semanticDangerInk,
            )
        }
    }

    val review = session.aiReview
    if (review == null) {
        SchemeBCard {
            Text(
                text = stringResource(R.string.history_review_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary,
            )
        }
    } else {
        SchemeBCard(title = stringResource(R.string.history_review_summary_heading)) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = palette.accentIrisSoft,
                border = BorderStroke(1.dp, palette.accentIrisBorder),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.history_review_evidence_heading),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accentIris,
                    )
                    Text(
                        text = review.evidenceNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkPrimary,
                    )
                }
            }

            Text(
                text = review.overallSummary,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkPrimary,
            )

            if (review.strengths.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.history_review_strengths_heading),
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.semanticSuccess,
                )
                review.strengths.forEach { item ->
                    Text("• $item", style = MaterialTheme.typography.bodyMedium, color = palette.inkPrimary)
                }
            }
            if (review.gapsAndRisks.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.history_review_gaps_heading),
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.semanticWarning,
                )
                review.gapsAndRisks.forEach { item ->
                    Text("• $item", style = MaterialTheme.typography.bodyMedium, color = palette.inkPrimary)
                }
            }
            if (review.actionItems.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.history_review_actions_heading),
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.accentIris,
                )
                review.actionItems.forEach { item ->
                    Text("• $item", style = MaterialTheme.typography.bodyMedium, color = palette.inkPrimary)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranscriptTimelineSection(
    session: InterviewHistorySession,
    timelineAuthorized: Boolean,
    onOpenSettings: () -> Unit,
) {
    val palette = schemeBColors()
    SchemeBCard(title = stringResource(R.string.history_timeline_card_title)) {
        if (session.transcriptTimeline.isEmpty()) {
            Text(
                text = stringResource(
                    if (timelineAuthorized) R.string.history_timeline_empty_authorized
                    else R.string.history_timeline_unauthorized_notice,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary,
            )
            SchemeBSecondaryButton(
                text = stringResource(R.string.history_timeline_open_settings),
                irisTint = true,
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            session.transcriptTimeline.forEachIndexed { idx, entry ->
                if (idx > 0) HorizontalDivider(color = palette.borderHairline)
                val ts = InterviewHistoryExporter.formatTimestamp(entry.timestampEpochMs, "HH:mm:ss")
                val sourceLabel = when (entry.source) {
                    TranscriptEntrySource.LOCAL_ASR -> stringResource(R.string.history_source_local_asr)
                    TranscriptEntrySource.DOUBAO_ASR -> stringResource(R.string.history_source_doubao_asr)
                    TranscriptEntrySource.DEEPSEEK_ASR -> stringResource(R.string.history_source_deepseek_asr)
                    TranscriptEntrySource.QWEN_ASR -> stringResource(R.string.history_source_qwen_asr)
                    TranscriptEntrySource.FUN_ASR -> stringResource(R.string.history_source_fun_asr)
                    TranscriptEntrySource.TENCENT_ASR -> stringResource(R.string.history_source_tencent_asr)
                    TranscriptEntrySource.MANUAL_INPUT -> stringResource(R.string.history_source_manual)
                    TranscriptEntrySource.MOCK_MIC -> stringResource(R.string.history_source_mock_mic)
                }
                val speakerLabel = when (entry.speaker) {
                    SpeakerIdentity.SELF -> stringResource(R.string.history_speaker_self)
                    SpeakerIdentity.OTHER -> stringResource(R.string.history_speaker_other)
                    SpeakerIdentity.UNCERTAIN -> stringResource(R.string.history_speaker_uncertain)
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = ts,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.accentIris,
                        )
                        Text(
                            text = "$sourceLabel · $speakerLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.inkSecondary,
                        )
                    }
                    Text(
                        text = entry.correctedText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkPrimary,
                    )
                    if (entry.rawText.isNotBlank() && entry.rawText != entry.correctedText) {
                        Text(
                            text = stringResource(R.string.asr_raw_transcript_inline, entry.rawText),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkMuted,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Full-screen History Privacy, Retention & Cross-Device Backup Settings screen (HIS-03, HIS-09, HIS-10).
 */
@Composable
internal fun HistorySettingsScreen(
    historyController: InterviewHistoryController,
    pendingRestorePreview: HistoryBackupPreview?,
    backupFeedback: String?,
    onRequestBackupExport: () -> Unit,
    onRequestBackupImport: () -> Unit,
    onConfirmBackupRestore: () -> Unit,
    onDismissBackupRestore: () -> Unit,
    onBack: () -> Unit,
    restoreInProgress: Boolean = false,
) {
    BackHandler(onBack = onBack)
    val palette = schemeBColors()
    val state by historyController.state.collectAsState()
    var showExportPrivacyConfirm by rememberSaveable { mutableStateOf(false) }
    var retentionNotice by rememberSaveable { mutableStateOf("") }
    var overviewExpanded by rememberSaveable { mutableStateOf(false) }
    var privacyExpanded by rememberSaveable { mutableStateOf(false) }
    var retentionExpanded by rememberSaveable { mutableStateOf(false) }
    var backupExpanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = overviewExpanded || privacyExpanded || retentionExpanded || backupExpanded) {
        overviewExpanded = false
        privacyExpanded = false
        retentionExpanded = false
        backupExpanded = false
    }

    if (showExportPrivacyConfirm) {
        AlertDialog(
            onDismissRequest = { showExportPrivacyConfirm = false },
            title = { Text(stringResource(R.string.history_backup_export_confirm_title)) },
            text = {
                Text(
                    text = stringResource(R.string.history_backup_export_confirm_body, state.sessions.size),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !restoreInProgress && !state.restoreRecoveryPending && !state.historyLoadFailed,
                    onClick = {
                        showExportPrivacyConfirm = false
                        onRequestBackupExport()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.history_backup_export_confirm_action), color = palette.accentIris)
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportPrivacyConfirm = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (pendingRestorePreview != null) {
        AlertDialog(
            onDismissRequest = { if (!restoreInProgress) onDismissBackupRestore() },
            title = { Text(stringResource(R.string.history_backup_import_preview_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(
                            R.string.history_backup_import_preview_body,
                            pendingRestorePreview.sourceAppVersion,
                            pendingRestorePreview.incomingCount,
                            pendingRestorePreview.addedCount,
                            pendingRestorePreview.mergedCount,
                            pendingRestorePreview.unchangedCount,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (pendingRestorePreview.warnings.isNotEmpty()) {
                        Text(
                            text = pendingRestorePreview.warnings.joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.semanticWarning,
                        )
                    }
                    if (restoreInProgress) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = stringResource(R.string.history_backup_restoring),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accentIris,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = onConfirmBackupRestore,
                    enabled = !restoreInProgress,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.history_backup_import_confirm_action), color = palette.accentIris)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onDismissBackupRestore,
                    enabled = !restoreInProgress,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bgCanvas)
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SchemeBSubPageTopBar(
            title = stringResource(R.string.history_settings_title),
            backLabel = stringResource(R.string.history_detail_back),
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Explicit error banner + recovery/cleanup retry controls (P1-1, P1-2, P1-4, P2-3)
            if (!state.lastError.isNullOrBlank() || state.restoreRecoveryPending || state.historyLoadFailed || state.hasPendingCleanup) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = palette.semanticDangerBg,
                    border = BorderStroke(1.dp, palette.semanticDangerBorder),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!state.lastError.isNullOrBlank()) {
                            Text(
                                text = runtimeMessage(state.lastError!!),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.semanticDangerInk,
                            )
                        }
                        if (state.historyLoadFailed) {
                            SchemeBSecondaryButton(
                                text = stringResource(R.string.history_action_retry_load_history),
                                irisTint = true,
                                onClick = { historyController.retryLoadHistory() },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (state.restoreRecoveryPending) {
                            SchemeBSecondaryButton(
                                text = stringResource(R.string.history_action_retry_restore_recovery),
                                irisTint = true,
                                onClick = { historyController.retryInterruptedRestoreRecovery() },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (state.hasPendingCleanup && !state.restoreRecoveryPending) {
                            SchemeBSecondaryButton(
                                text = stringResource(R.string.history_action_retry_pending_cleanup),
                                irisTint = true,
                                onClick = { historyController.retryPendingCleanup() },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            // Lightweight overview of local history records
            val liveCount = state.sessions.count { it.kind == InterviewSessionKind.LIVE }
            val mockCount = state.sessions.count { it.kind == InterviewSessionKind.MOCK }
            SchemeBCollapsibleCard(
                title = stringResource(R.string.history_settings_overview_title),
                subtitle = stringResource(R.string.history_settings_overview_summary, state.sessions.size),
                expanded = overviewExpanded,
                onToggle = { overviewExpanded = !overviewExpanded },
            ) {
                Text(
                    text = stringResource(R.string.history_settings_overview_body, liveCount, mockCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
            }

            // Recording & Transcript Timeline Authorization (HIS-03 & HIS-10)
            val privacyStatusSummary = stringResource(
                if (state.recordingEnabled) R.string.history_status_recording_on
                else R.string.history_status_recording_off,
            ) + " · " + stringResource(
                if (state.transcriptTimelineAuthorized) R.string.history_status_timeline_on
                else R.string.history_status_timeline_off,
            )
            SchemeBCollapsibleCard(
                title = stringResource(R.string.history_settings_privacy_section_title),
                subtitle = privacyStatusSummary,
                expanded = privacyExpanded,
                onToggle = { privacyExpanded = !privacyExpanded },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.history_settings_recording_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.inkPrimary,
                        )
                        Text(
                            text = stringResource(R.string.history_settings_recording_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                        )
                    }
                    Switch(
                        checked = state.recordingEnabled,
                        onCheckedChange = { historyController.setRecordingEnabled(it) },
                    )
                }

                HorizontalDivider(color = palette.borderHairline)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.history_settings_timeline_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.inkPrimary,
                        )
                        Text(
                            text = stringResource(R.string.history_settings_timeline_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                        )
                    }
                    Switch(
                        checked = state.transcriptTimelineAuthorized,
                        enabled = state.recordingEnabled,
                        onCheckedChange = { historyController.setTranscriptTimelineAuthorized(it) },
                    )
                }
                if (state.hasPendingPrivacySettingsSync) {
                    SchemeBSecondaryButton(
                        text = stringResource(R.string.history_action_retry_privacy_sync),
                        onClick = { historyController.retryPendingPrivacySettingsSync() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // Retention Policy (HIS-10, P2-3)
            val purgedMsgTemplate = stringResource(R.string.history_retention_purged_notice, 0)
            val updatedMsg = stringResource(R.string.history_retention_updated_notice)
            var retentionNoticeIsError by rememberSaveable { mutableStateOf(false) }
            val currentRetentionLabel = stringResource(
                when (state.retentionPolicy) {
                    HistoryRetentionPolicy.DAYS_7 -> R.string.history_retention_7d
                    HistoryRetentionPolicy.DAYS_30 -> R.string.history_retention_30d
                    HistoryRetentionPolicy.DAYS_90 -> R.string.history_retention_90d
                    HistoryRetentionPolicy.FOREVER -> R.string.history_retention_forever
                },
            )
            SchemeBCollapsibleCard(
                title = stringResource(R.string.history_settings_retention_title),
                subtitle = stringResource(R.string.history_retention_current, currentRetentionLabel),
                expanded = retentionExpanded,
                onToggle = { retentionExpanded = !retentionExpanded },
            ) {
                Text(
                    text = stringResource(R.string.history_settings_retention_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
                SchemeBSegmentedControl(
                    options = listOf(
                        HistoryRetentionPolicy.DAYS_7.wireValue to stringResource(R.string.history_retention_7d),
                        HistoryRetentionPolicy.DAYS_30.wireValue to stringResource(R.string.history_retention_30d),
                        HistoryRetentionPolicy.DAYS_90.wireValue to stringResource(R.string.history_retention_90d),
                        HistoryRetentionPolicy.FOREVER.wireValue to stringResource(R.string.history_retention_forever),
                    ),
                    selected = state.retentionPolicy.wireValue,
                    onSelect = { wire ->
                        val policy = HistoryRetentionPolicy.fromWire(wire)
                        val outcome = historyController.setRetentionPolicy(policy)
                        if (!outcome.isCompleteSuccess) {
                            retentionNoticeIsError = true
                            retentionNotice = outcome.errorMessage ?: "保留期限应用失败，请重试"
                        } else {
                            retentionNoticeIsError = false
                            retentionNotice = if (outcome.purgedCount > 0) {
                                purgedMsgTemplate.replace("0", outcome.purgedCount.toString())
                            } else {
                                updatedMsg
                            }
                        }
                    },
                )
                if (retentionNotice.isNotBlank()) {
                    Text(
                        text = retentionNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (retentionNoticeIsError) palette.semanticDangerInk else palette.accentIris,
                    )
                }
            }

            // Cross-device Backup & Restore (HIS-09)
            SchemeBCollapsibleCard(
                title = stringResource(R.string.history_backup_card_title),
                subtitle = stringResource(R.string.history_backup_collapsed_hint),
                expanded = backupExpanded,
                onToggle = { backupExpanded = !backupExpanded },
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = palette.semanticWarningBg,
                    border = BorderStroke(1.dp, palette.semanticWarningBorder),
                ) {
                    Text(
                        text = stringResource(R.string.history_backup_privacy_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.semanticWarning,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                SchemeBResponsiveTwoButtons(
                    first = { mod ->
                        SchemeBSecondaryButton(
                            text = stringResource(R.string.history_backup_action_export),
                            enabled = !restoreInProgress && !state.restoreRecoveryPending && !state.historyLoadFailed,
                            irisTint = true,
                            onClick = { showExportPrivacyConfirm = true },
                            modifier = mod,
                        )
                    },
                    second = { mod ->
                        SchemeBSecondaryButton(
                            text = stringResource(R.string.history_backup_action_import),
                            enabled = !restoreInProgress && !state.restoreRecoveryPending && !state.historyLoadFailed,
                            onClick = onRequestBackupImport,
                            modifier = mod,
                        )
                    },
                )
                if (!backupFeedback.isNullOrBlank()) {
                    Text(
                        text = backupFeedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkPrimary,
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SessionMetadataEditDialog(
    initialCompany: String,
    initialPosition: String,
    initialRound: String,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSave: (company: String, position: String, round: String) -> Unit,
) {
    var company by remember { mutableStateOf(initialCompany) }
    var position by remember { mutableStateOf(initialPosition) }
    var round by remember { mutableStateOf(initialRound) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_meta_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                errorMessage?.let { Text(it, color = schemeBColors().semanticDangerInk, style = MaterialTheme.typography.bodySmall) }
                OutlinedTextField(
                    value = company,
                    onValueChange = { company = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.history_meta_company_label)) },
                )
                OutlinedTextField(
                    value = position,
                    onValueChange = { position = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.history_meta_position_label)) },
                )
                OutlinedTextField(
                    value = round,
                    onValueChange = { round = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.history_meta_round_label)) },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(company, position, round) },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.history_meta_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun CandidateAnswerEditDialog(
    question: String,
    initialAnswer: String,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draft by remember { mutableStateOf(initialAnswer) }
    val palette = schemeBColors()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_candidate_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = question,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.inkPrimary,
                )
                Text(
                    text = stringResource(R.string.history_candidate_dialog_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
                errorMessage?.let { Text(it, color = palette.semanticDangerInk, style = MaterialTheme.typography.bodySmall) }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    maxLines = 8,
                    label = { Text(stringResource(R.string.history_candidate_dialog_field)) },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(draft) },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.history_meta_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
