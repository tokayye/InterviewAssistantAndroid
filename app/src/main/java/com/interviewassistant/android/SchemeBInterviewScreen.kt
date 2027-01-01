package com.interviewassistant.android

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Main Jomi 0.2.0 Interview Screen (Liquid Glass Minimal):
 * - Tab 1 ("prepare"): Jomi home with hero "This interview · Answer language" card,
 *   Start interview + Connect to computer, pre-interview checklist, latest session summary.
 * - Tab 2 ("tools"): 2x2 practice grid + all secondary entries (zero feature loss).
 * - Tab 3 ("history"): Session Q&A history.
 * - Tab 4 ("settings"): Interview preferences, data & services, help & version.
 * - Full-screen "live": Deep-focus dark reading canvas with top status capsule and bottom dual actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InterviewScreen(
    session: InterviewState,
    capture: CaptureState,
    transcript: TranscriptState,
    interview: InterviewViewModel,
    projects: ProjectLibraryState,
    installedMeetingApps: Set<MeetingPlatform>,
    openMeetingLink: (String, String?) -> Unit,
    overlayEnabled: Boolean = false,
    overlayError: String? = null,
    importProject: () -> Unit,
    summarizeProject: (String) -> Unit,
    removeProject: (String) -> Unit,
    importResume: () -> Unit,
    importJdImages: () -> Unit,
    startCapture: () -> Unit,
    connectPhoneCapture: () -> Unit,
    phoneSource: String,
    choosePhoneSource: (String) -> Unit,
    embeddedControls: @Composable () -> Unit,
    openSetup: () -> Unit,
    openUpdates: () -> Unit,
    updateReminder: Boolean,
    shizukuStatus: () -> String,
    openShizuku: () -> Unit,
    openShizukuGuide: () -> Unit,
    requestShizukuPermission: () -> Unit,
    stopCapture: () -> Unit,
    stopAssist: () -> Boolean,
    assistStarting: Boolean,
    assistStartError: String,
    startAssist: (String) -> List<String>?,
    pauseAssist: () -> Unit,
    stopAnswer: () -> Unit,
    changeLanguage: (String) -> Unit,
    toggleOverlay: () -> Unit = {},
    showOverlay: () -> Unit = {},
    uiLanguage: AppLanguage = AppLanguage.SYSTEM,
    changeUiLanguage: (AppLanguage) -> Unit = {},
    openMockInterview: () -> Unit = {},
    openScreenshotQa: () -> Unit = {},
    openJobAnalysis: () -> Unit = {},
    openStudyBook: () -> Unit = {},
    openJomiPair: () -> Unit = {},
    openProviderSettingsRequest: Boolean = false,
    clearProviderSettingsRequest: () -> Unit = {},
    modelStore: OfflineAsrModelStore,
    offlineModelInstalled: Boolean = false,
    captureSetupReady: Boolean = false,
    localAsrSelected: Boolean = false,
    selectLocalAsr: () -> Unit = {},
    requestMicPermission: () -> Unit = {},
    openNotificationSettings: () -> Unit = {},
    openOverlaySettings: () -> Unit = {},
    vocabularyController: TechnicalVocabularyController? = null,
    localKnowledgeController: LocalKnowledgeController? = null,
    historyController: InterviewHistoryController? = null,
    studyBookController: StudyBookController? = null,
    questionBankCardController: QuestionBankCardController? = null,
    pendingRestorePreview: HistoryBackupPreview? = null,
    historyBackupFeedback: String? = null,
    historyRestoreInProgress: Boolean = false,
    onExportHistorySession: (InterviewHistorySession, HistoryExportFormat) -> Unit = { _, _ -> },
    onRequestHistoryBackupExport: () -> Unit = {},
    onRequestHistoryBackupImport: () -> Unit = {},
    onConfirmHistoryBackupRestore: () -> Unit = {},
    onDismissHistoryBackupRestore: () -> Unit = {},
) {
    val palette = schemeBColors()
    var previewResumeId by rememberSaveable { mutableStateOf<String?>(null) }
    var removeResumeId by rememberSaveable { mutableStateOf<String?>(null) }
    var summaryResumeId by rememberSaveable { mutableStateOf<String?>(null) }

    session.resumes.firstOrNull { it.id == summaryResumeId }?.let { document ->
        AlertDialog(
            onDismissRequest = { summaryResumeId = null },
            title = { Text(stringResource(R.string.dialog_resume_summary_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (document.aiSummary.startsWith("## Summary")) {
                        Text(
                            stringResource(R.string.hint_legacy_resume_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                        )
                    }
                    Text(resumeSummaryForDisplay(document.aiSummary), style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { summaryResumeId = null }) {
                    Text(stringResource(R.string.action_done))
                }
            },
        )
    }
    session.resumes.firstOrNull { it.id == previewResumeId }?.let { document ->
        AlertDialog(
            onDismissRequest = { previewResumeId = null },
            title = { Text(document.name) },
            text = { Text(document.text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { previewResumeId = null }) {
                    Text(stringResource(R.string.action_done))
                }
            },
        )
    }
    session.resumes.firstOrNull { it.id == removeResumeId }?.let { document ->
        AlertDialog(
            onDismissRequest = { removeResumeId = null },
            title = { Text(stringResource(R.string.dialog_remove_item_title, document.name)) },
            confirmButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        interview.removeResume(document.id)
                        removeResumeId = null
                    },
                ) {
                    Text(stringResource(R.string.action_remove), color = palette.semanticDangerInk)
                }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { removeResumeId = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    var showSettings by rememberSaveable { mutableStateOf(false) }
    var settingsInitialTabName by rememberSaveable { mutableStateOf(ModelConfigDomainTab.TEXT.name) }
    var settingsInitialShowSync by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(openProviderSettingsRequest) {
        if (openProviderSettingsRequest) {
            settingsInitialTabName = ModelConfigDomainTab.TEXT.name
            settingsInitialShowSync = false
            showSettings = true
            clearProviderSettingsRequest()
        }
    }

    var page by rememberSaveable { mutableStateOf("prepare") }
    var prepareSubPage by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedHistorySessionId by rememberSaveable { mutableStateOf<String?>(null) }
    val historyTabStateHolder = rememberSaveableStateHolder()
    var showHistorySettings by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(page) {
        if (page == "live") {
            interview.cancelJdOcr(preserveDraft = true)
        }
    }

    var mediaSelected by rememberSaveable { mutableStateOf(false) }
    val audioSource = if (mediaSelected) "MEDIA" else phoneSource
    var startNotices by remember { mutableStateOf(emptyList<String>()) }
    var showDetails by rememberSaveable { mutableStateOf(false) }

    SchemeBJdOcrDialogs(
        session = session,
        interview = interview,
        visible = page == "prepare" || page == "tools",
        importJdImages = importJdImages,
        openVisionSettings = {
            settingsInitialTabName = ModelConfigDomainTab.VISION.name
            settingsInitialShowSync = false
            showSettings = true
        },
    )

    if (startNotices.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { startNotices = emptyList() },
            title = { Text(stringResource(R.string.dialog_cannot_start_assist_title)) },
            text = { Text(runtimeMessage(startNotices.joinToString("\n\n")), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        startNotices = emptyList()
                        page = "prepare"
                    },
                ) {
                    Text(stringResource(R.string.action_back_to_prepare))
                }
            },
            dismissButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        startNotices = emptyList()
                        settingsInitialTabName = ModelConfigDomainTab.TEXT.name
                        settingsInitialShowSync = false
                        showSettings = true
                    },
                ) {
                    Text(stringResource(R.string.nav_settings))
                }
            },
        )
    }

    // Full-screen 3-domain Model Configuration & Service Settings
    if (showSettings) {
        SchemeBModelConfigScreen(
            interview = interview,
            initialTab = runCatching { ModelConfigDomainTab.valueOf(settingsInitialTabName) }
                .getOrDefault(ModelConfigDomainTab.TEXT),
            uiLanguage = uiLanguage,
            changeUiLanguage = changeUiLanguage,
            openUpdates = {
                showSettings = false
                openUpdates()
            },
            onDismiss = { showSettings = false },
            onOpenHistorySettings = {
                showSettings = false
                if (historyController != null) showHistorySettings = true
            },
            openSetup = openSetup,
            initialShowConfigSync = settingsInitialShowSync,
        )
        return
    }

    // Full-screen History Privacy & Cross-Device Backup Settings
    if (showHistorySettings && historyController != null) {
        HistorySettingsScreen(
            historyController = historyController,
            pendingRestorePreview = pendingRestorePreview,
            backupFeedback = historyBackupFeedback,
            onRequestBackupExport = onRequestHistoryBackupExport,
            onRequestBackupImport = onRequestHistoryBackupImport,
            onConfirmBackupRestore = onConfirmHistoryBackupRestore,
            onDismissBackupRestore = onDismissHistoryBackupRestore,
            onBack = { showHistorySettings = false },
            restoreInProgress = historyRestoreInProgress,
        )
        return
    }

    // Full-screen History Session Detail & Review
    if (selectedHistorySessionId != null && historyController != null) {
        HistorySessionDetailScreen(
            sessionId = selectedHistorySessionId!!,
            historyController = historyController,
            credentials = interview.credentials(),
            onExportSession = onExportHistorySession,
            onOpenPrivacySettings = { showHistorySettings = true },
            onBack = { selectedHistorySessionId = null },
            studyBookController = studyBookController,
        )
        return
    }

    // Full-screen secondary subpages navigated from Home, Tools or Settings
    if (prepareSubPage != null) {
        when (prepareSubPage) {
            "materials" -> {
                SchemeBMaterialsSubPage(
                    session = session,
                    projects = projects,
                    interview = interview,
                    offlineModelInstalled = offlineModelInstalled,
                    importResume = importResume,
                    importJdImages = importJdImages,
                    importProject = importProject,
                    summarizeProject = summarizeProject,
                    removeProject = removeProject,
                    onPreviewResume = { previewResumeId = it },
                    onSummaryResume = { summaryResumeId = it },
                    onRemoveResume = { removeResumeId = it },
                    onBack = { prepareSubPage = null },
                )
                return
            }
            "capture" -> {
                SchemeBCaptureDiagnosticsSubPage(
                    capture = capture,
                    audioSource = audioSource,
                    phoneSource = phoneSource,
                    assistStarting = assistStarting,
                    autoAssist = session.autoAssist,
                    modelStore = modelStore,
                    localAsrSelected = localAsrSelected,
                    selectLocalAsr = selectLocalAsr,
                    choosePhoneSource = choosePhoneSource,
                    onClearMediaSource = { mediaSelected = false },
                    onSelectMediaSource = {
                        mediaSelected = true
                        if (!capture.running) startCapture()
                    },
                    connectPhoneCapture = connectPhoneCapture,
                    stopCapture = stopCapture,
                    shizukuStatus = shizukuStatus,
                    openShizuku = openShizuku,
                    openShizukuGuide = openShizukuGuide,
                    requestShizukuPermission = requestShizukuPermission,
                    onRequestMicPermission = requestMicPermission,
                    onOpenNotificationSettings = openNotificationSettings,
                    onOpenOverlaySettings = openOverlaySettings,
                    embeddedControls = embeddedControls,
                    onBack = { prepareSubPage = null },
                    onOpenLanguageAndLink = { prepareSubPage = "language_link" },
                )
                return
            }
            "language_link" -> {
                SchemeBLanguageAndLinkSubPage(
                    language = session.language,
                    assistStarting = assistStarting,
                    installedMeetingApps = installedMeetingApps,
                    changeLanguage = changeLanguage,
                    openMeetingLink = openMeetingLink,
                    onBack = { prepareSubPage = null },
                )
                return
            }
            "display" -> {
                JomiDisplaySettingsPage(onBack = { prepareSubPage = null })
                return
            }
            "help" -> {
                JomiHelpPage(
                    onBack = { prepareSubPage = null },
                    onOpenAbout = { prepareSubPage = "about" },
                    onOpenPrivacy = {
                        prepareSubPage = null
                        if (historyController != null) {
                            showHistorySettings = true
                        } else {
                            settingsInitialTabName = ModelConfigDomainTab.TEXT.name
                            settingsInitialShowSync = false
                            showSettings = true
                        }
                    },
                )
                return
            }
            "about" -> {
                JomiAboutPage(
                    onBack = { prepareSubPage = "help" },
                    onCheckUpdates = {
                        prepareSubPage = null
                        openUpdates()
                    },
                )
                return
            }
            "vocabulary" -> {
                vocabularyController?.let { controller ->
                    TechnicalVocabularyScreen(
                        controller = controller,
                        sessionMaterialText = listOf(
                            session.resume,
                            session.jd,
                            projects.documents.joinToString(" ") { it.text },
                        ).filter(String::isNotBlank).joinToString("\n"),
                        onBack = { prepareSubPage = null },
                    )
                    return
                }
            }
            "knowledge" -> {
                localKnowledgeController?.let { controller ->
                    LocalKnowledgeScreen(
                        controller = controller,
                        onBack = { prepareSubPage = null },
                        remoteBaseUrl = session.remoteQuestionBaseUrl,
                        resumeText = session.resume,
                        jdText = session.jd,
                        questionBankCardController = questionBankCardController,
                    )
                    return
                }
            }
        }
    }

    val audioStatus = runtimeMessage(capture.assistAudioStatus(audioSource))
    fun beginAssist() {
        startNotices = startAssist(audioSource) ?: return
        if (startNotices.isEmpty()) page = "live"
    }

    val credentials = interview.credentials()
    val activeModelLabel = selectedTextModelLabel(credentials) ?: stringResource(R.string.status_not_configured)
    val activeLangLabel = stringResource(
        when (InterviewLanguageMode.fromWire(session.language)) {
            InterviewLanguageMode.ZH_CN -> R.string.bil_lang_mode_zh
            InterviewLanguageMode.EN_US -> R.string.bil_lang_mode_en
            InterviewLanguageMode.AUTO -> R.string.bil_lang_mode_auto
        },
    )
    val asrModeLabel = when (selectedSpeechRouteMode(credentials)) {
        SpeechRouteMode.LOCAL_ONLY -> stringResource(R.string.asr_option_local)
        SpeechRouteMode.SMART_HYBRID -> stringResource(R.string.speech_route_smart)
        SpeechRouteMode.DUAL_COMPARE -> stringResource(R.string.speech_route_dual)
        SpeechRouteMode.ONLINE_ONLY -> when (onlineSpeechProviderId(credentials)) {
            DOUBAO_ASR_ID -> stringResource(R.string.asr_option_doubao)
            QWEN_ASR_ID -> stringResource(R.string.asr_option_qwen)
            FUN_ASR_ID -> stringResource(R.string.asr_option_fun)
            TENCENT_ASR_ID -> stringResource(R.string.asr_option_tencent)
            else -> "DeepSeek ASR"
        }
    }

    val speechRoute = selectedSpeechRouteMode(credentials)
    val speechReady = when (speechRoute) {
        SpeechRouteMode.LOCAL_ONLY -> offlineModelInstalled
        SpeechRouteMode.ONLINE_ONLY -> onlineAsrConfigurationError(credentials) == null
        SpeechRouteMode.SMART_HYBRID, SpeechRouteMode.DUAL_COMPARE ->
            offlineModelInstalled || onlineAsrConfigurationError(credentials) == null
    }
    val readyForAssist = captureSetupReady && speechReady
    val missingSteps = listOf(
        captureSetupReady,
        speechReady,
        credentials.let { c ->
            selectedTextProvider(c) != null || c.deepSeekKey.isNotBlank() || c.providers.any { it.apiKey.isNotBlank() }
        },
    ).count { !it }.coerceAtLeast(if (readyForAssist) 0 else 1)
    val selectedResumeName = session.resumes.firstOrNull { it.id == session.selectedResumeId }?.name
    val materialsSummary = when {
        !selectedResumeName.isNullOrBlank() -> selectedResumeName
        session.jd.isNotBlank() || projects.documents.isNotEmpty() ->
            stringResource(R.string.prep_chip_materials_jd_ready)
        else -> stringResource(R.string.prep_chip_value_unset)
    }
    val knowledgeSummary = if (localKnowledgeController != null) {
        val knowledgeState by localKnowledgeController.state.collectAsState()
        if (knowledgeState.libraries.isEmpty()) {
            stringResource(R.string.prep_chip_value_unset)
        } else {
            stringResource(
                R.string.prep_chip_knowledge_count,
                knowledgeState.selectedActiveLibraryCount,
                knowledgeState.totalDocumentCount,
            )
        }
    } else if (vocabularyController != null) {
        val vocabState by vocabularyController.state.collectAsState()
        if (vocabState.pendingCandidateCount > 0) {
            stringResource(R.string.tech_vocab_nav_summary_pending, vocabState.pendingCandidateCount)
        } else {
            stringResource(R.string.tech_vocab_nav_summary)
        }
    } else {
        stringResource(R.string.prep_chip_value_unset)
    }
    val captureSummary = if (captureSetupReady) {
        stringResource(R.string.prep_chip_capture_ready_fmt, activeLangLabel)
    } else {
        stringResource(R.string.prep_chip_capture_unset_fmt, activeLangLabel)
    }
    val openKnowledgeOrVocabulary = {
        when {
            localKnowledgeController != null -> prepareSubPage = "knowledge"
            vocabularyController != null -> prepareSubPage = "vocabulary"
            else -> Unit
        }
    }
    val historyUiState = if (historyController != null) {
        val state by historyController.state.collectAsState()
        state
    } else {
        null
    }
    val latestSession = historyUiState?.sessions?.maxByOrNull { it.updatedAtEpochMs }
    val roleTitle = remember(session.jd) {
        val first = session.jd.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }.orEmpty()
        val stripped = when {
            first.startsWith("\u5c97\u4f4d\u540d\u79f0") || first.startsWith("Job title", ignoreCase = true) ->
                first.substringAfter("\uFF1A").substringAfter(":").trim()
            else -> first
        }
        stripped.take(28)
    }

    val isLivePage = page == "live"
    // System back on Live returns to Prepare instead of leaving the app; an open drawer
    // handles back first inside SchemeBLiveTabContent.
    BackHandler(enabled = isLivePage) { page = "prepare" }
    val livePaper = livePaperColors()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                when {
                    !isLivePage -> Modifier.jomiLiquidBackground()
                    livePaper.isDark -> Modifier.background(livePaper.paper)
                    else -> Modifier.jomiLightLiquidBackground()
                },
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isLivePage && livePaper.isDark) Modifier.background(livePaper.paper) else Modifier)
                .safeDrawingPadding()
                .imePadding()
                .padding(horizontal = if (isLivePage) 0.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (isLivePage) 0.dp else 6.dp),
        ) {
            if (!isLivePage) {
                JomiTopBar(
                    onSettings = {
                        if (page == "history" && historyController != null) {
                            showHistorySettings = true
                        } else {
                            settingsInitialTabName = ModelConfigDomainTab.TEXT.name
                            settingsInitialShowSync = false
                            showSettings = true
                        }
                    },
                    showUpdateDot = updateReminder,
                )
            }

            when (page) {
                "prepare" -> {
                    Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            // 1. Hero card: This interview · Answer language
                            JomiGlassCard(modifier = Modifier.fillMaxWidth()) {
                                JomiHeroArt()
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    JomiTag(text = stringResource(R.string.jomi_home_hero_tag))
                                    Text(
                                        text = activeLangLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.inkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = roleTitle.ifBlank { stringResource(R.string.jomi_home_role_fallback) },
                                    style = MaterialTheme.typography.headlineMedium.copy(fontSize = 26.sp, lineHeight = 32.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = palette.inkPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(R.string.jomi_home_resume_label) + " · " +
                                        (selectedResumeName ?: stringResource(R.string.jomi_home_resume_unset)) +
                                        "   " + stringResource(R.string.jomi_home_audio_label) + " · " + captureSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.inkSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                JomiPrimaryButton(
                                    text = stringResource(
                                        when {
                                            session.autoAssist -> R.string.action_view_live_assist
                                            assistStarting -> R.string.action_starting_assist
                                            else -> R.string.prep_primary_start_title
                                        },
                                    ),
                                    onClick = { if (session.autoAssist) page = "live" else beginAssist() },
                                    enabled = !assistStarting,
                                    heightDp = 54,
                                    leadingIcon = { tint -> SchemeBPlayIcon(tint = tint, size = 18.dp) },
                                )
                                JomiSecondaryButton(
                                    text = stringResource(R.string.jomi_pair_entry_title),
                                    onClick = openJomiPair,
                                    heightDp = 50,
                                    modifier = Modifier.fillMaxWidth(),
                                    leadingIcon = { tint -> SchemeBComputerIcon(tint = tint, size = 18.dp) },
                                )
                                if (!readyForAssist) {
                                    Text(
                                        text = stringResource(R.string.prep_primary_setup_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.inkSecondary,
                                    )
                                }
                            }

                            // 2. Pre-interview checklist
                            JomiSectionHeader(
                                title = stringResource(R.string.jomi_home_prepare_title),
                                actionText = stringResource(R.string.jomi_home_edit_info),
                                onAction = { prepareSubPage = "materials" },
                            )
                            JomiGlassCard(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                JomiGlassRow(
                                    title = stringResource(
                                        if (!selectedResumeName.isNullOrBlank()) R.string.jomi_home_step_resume_done
                                        else R.string.jomi_home_step_resume,
                                    ),
                                    subtitle = materialsSummary,
                                    done = !selectedResumeName.isNullOrBlank(),
                                    onClick = { prepareSubPage = "materials" },
                                    icon = { tint -> SchemeBDocumentIcon(tint = tint, size = 17.dp) },
                                )
                                HorizontalDivider(color = JomiLiquidTokens.LightLine)
                                JomiGlassRow(
                                    title = stringResource(
                                        if (projects.documents.isNotEmpty()) R.string.jomi_home_step_project_done
                                        else R.string.jomi_home_step_project,
                                    ),
                                    subtitle = if (projects.documents.isNotEmpty()) {
                                        stringResource(R.string.jomi_home_step_project_done)
                                    } else {
                                        stringResource(R.string.prep_chip_value_unset)
                                    },
                                    done = projects.documents.isNotEmpty(),
                                    onClick = { prepareSubPage = "materials" },
                                    icon = { tint -> SchemeBBookmarkIcon(tint = tint, size = 17.dp) },
                                )
                                HorizontalDivider(color = JomiLiquidTokens.LightLine)
                                JomiGlassRow(
                                    title = stringResource(
                                        if (readyForAssist) R.string.jomi_home_step_audio_done
                                        else R.string.jomi_home_step_audio,
                                    ),
                                    subtitle = captureSummary,
                                    done = readyForAssist,
                                    trailingText = if (!readyForAssist) {
                                        stringResource(R.string.jomi_home_step_test)
                                    } else {
                                        null
                                    },
                                    onClick = { prepareSubPage = "capture" },
                                    icon = { tint -> SchemeBMicIcon(tint = tint, size = 17.dp) },
                                )
                            }

                            // 3. Offline preview stays one tap away without duplicating the start CTA
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.prep_preview_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.inkMuted,
                                    modifier = Modifier.weight(1f),
                                )
                                JomiSecondaryButton(
                                    text = stringResource(R.string.prep_dock_trial),
                                    onClick = {
                                        interview.preview()
                                        page = "live"
                                    },
                                    heightDp = 48,
                                )
                            }

                            // 4. Latest session
                            JomiSectionHeader(
                                title = stringResource(R.string.jomi_home_latest_title),
                                actionText = stringResource(R.string.jomi_home_all_records),
                                onAction = { page = "history" },
                            )
                            JomiGlassCard(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    if (latestSession != null) {
                                        selectedHistorySessionId = latestSession.id
                                    } else {
                                        page = "history"
                                    }
                                },
                            ) {
                                if (latestSession != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            val latestTitle = listOf(
                                                latestSession.company,
                                                latestSession.position,
                                                latestSession.round,
                                            ).map { it.trim() }.filter { it.isNotBlank() }
                                                .joinToString(" · ")
                                                .ifBlank { stringResource(R.string.jomi_home_latest_title) }
                                            Text(
                                                text = latestTitle,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = palette.inkPrimary,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = stringResource(R.string.jomi_home_latest_turns, latestSession.turns.size),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.inkSecondary,
                                            )
                                        }
                                        JomiTag(text = stringResource(R.string.jomi_home_latest_open))
                                    }
                                } else {
                                    Text(
                                        text = stringResource(R.string.jomi_home_latest_empty),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.inkPrimary,
                                    )
                                    Text(
                                        text = stringResource(R.string.jomi_home_latest_empty_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.inkSecondary,
                                    )
                                }
                            }

                            if (assistStartError.isNotBlank()) {
                                Text(
                                    text = runtimeMessage(assistStartError),
                                    color = palette.semanticDangerInk,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                            if (session.notice.isNotBlank()) {
                                NoticeSurface(runtimeMessage(session.notice))
                            }
                        }
                    }
                }

                "tools" -> {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.jomi_tools_heading),
                            style = MaterialTheme.typography.headlineMedium.copy(fontSize = 22.sp, lineHeight = 28.sp),
                            fontWeight = FontWeight.Bold,
                            color = palette.inkPrimary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            JomiToolTile(
                                title = stringResource(R.string.mock_interview_title),
                                subtitle = stringResource(R.string.jomi_tools_mock_subtitle),
                                icon = { tint -> SchemeBMicIcon(tint = tint, size = 19.dp) },
                                onClick = openMockInterview,
                                modifier = Modifier.weight(1f),
                            )
                            JomiToolTile(
                                title = stringResource(R.string.job_analysis_entry_title),
                                subtitle = stringResource(R.string.jomi_tools_job_subtitle),
                                icon = { tint -> SchemeBDocumentIcon(tint = tint, size = 19.dp) },
                                onClick = openJobAnalysis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            JomiToolTile(
                                title = stringResource(R.string.screenshot_qa_entry_title),
                                subtitle = stringResource(R.string.jomi_tools_screenshot_subtitle),
                                icon = { tint -> SchemeBImageIcon(tint = tint, size = 19.dp) },
                                onClick = openScreenshotQa,
                                modifier = Modifier.weight(1f),
                            )
                            JomiToolTile(
                                title = stringResource(R.string.jomi_tools_question_bank),
                                subtitle = stringResource(R.string.jomi_tools_cards_subtitle),
                                icon = { tint -> SchemeBBookmarkIcon(tint = tint, size = 19.dp) },
                                onClick = openKnowledgeOrVocabulary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(
                            text = stringResource(R.string.jomi_tools_practice_title),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.inkMuted,
                        )
                        JomiGlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_tools_connect_pc),
                                subtitle = stringResource(R.string.jomi_pair_entry_subtitle),
                                icon = { tint -> SchemeBComputerIcon(tint = tint, size = 17.dp) },
                                onClick = openJomiPair,
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_tools_materials),
                                subtitle = materialsSummary,
                                icon = { tint -> SchemeBDocumentIcon(tint = tint, size = 17.dp) },
                                onClick = { prepareSubPage = "materials" },
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_tools_favorites),
                                subtitle = stringResource(R.string.jomi_tools_favorites_subtitle),
                                icon = { tint -> SchemeBBookmarkIcon(tint = tint, size = 17.dp) },
                                onClick = {
                                    if (studyBookController != null) openStudyBook() else openKnowledgeOrVocabulary()
                                },
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_tools_knowledge),
                                subtitle = knowledgeSummary,
                                icon = { tint -> SchemeBTextLinesIcon(tint = tint, size = 17.dp) },
                                onClick = openKnowledgeOrVocabulary,
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_tools_study_book),
                                subtitle = stringResource(R.string.study_book_entry_subtitle),
                                icon = { tint -> SchemeBBookmarkIcon(tint = tint, size = 17.dp) },
                                onClick = openStudyBook,
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_tools_vocabulary),
                                subtitle = stringResource(R.string.tech_vocab_nav_title),
                                icon = { tint -> SchemeBTextLinesIcon(tint = tint, size = 17.dp) },
                                onClick = {
                                    if (vocabularyController != null) prepareSubPage = "vocabulary" else openKnowledgeOrVocabulary()
                                },
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_tools_capture),
                                subtitle = captureSummary,
                                icon = { tint -> SchemeBMicIcon(tint = tint, size = 17.dp) },
                                onClick = { prepareSubPage = "capture" },
                            )
                        }
                        if (assistStartError.isNotBlank()) {
                            Text(
                                text = runtimeMessage(assistStartError),
                                color = palette.semanticDangerInk,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                "settings" -> {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.jomi_settings_preferences_title),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.inkMuted,
                        )
                        JomiGlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_settings_audio),
                                subtitle = captureSummary,
                                icon = { tint -> SchemeBMicIcon(tint = tint, size = 17.dp) },
                                onClick = { prepareSubPage = "capture" },
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_settings_language),
                                subtitle = activeLangLabel,
                                icon = { tint -> SchemeBTextLinesIcon(tint = tint, size = 17.dp) },
                                onClick = { prepareSubPage = "language_link" },
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_settings_overlay),
                                subtitle = stringResource(
                                    if (overlayEnabled) R.string.ui_b_live_overlay_capsule_on
                                    else R.string.ui_b_live_overlay_capsule_off,
                                ),
                                icon = { tint -> SchemeBOverlayIcon(tint = tint, size = 17.dp) },
                                onClick = openOverlaySettings,
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_settings_display),
                                subtitle = stringResource(R.string.jomi_display_appearance_title),
                                icon = { tint -> SchemeBSettingsIcon(tint = tint, size = 17.dp) },
                                onClick = { prepareSubPage = "display" },
                            )
                        }
                        Text(
                            text = stringResource(R.string.jomi_settings_services_title),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.inkMuted,
                        )
                        JomiGlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_settings_answer_service),
                                subtitle = activeModelLabel,
                                icon = { tint -> SchemeBLightningIcon(tint = tint, size = 17.dp) },
                                onClick = {
                                    settingsInitialTabName = ModelConfigDomainTab.TEXT.name
                                    settingsInitialShowSync = false
                                    showSettings = true
                                },
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_settings_sync),
                                subtitle = stringResource(R.string.jomi_sync_select_desc),
                                icon = { tint -> SchemeBComputerIcon(tint = tint, size = 17.dp) },
                                onClick = {
                                    settingsInitialTabName = ModelConfigDomainTab.TEXT.name
                                    settingsInitialShowSync = true
                                    showSettings = true
                                },
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_settings_privacy),
                                subtitle = stringResource(R.string.history_settings_overview_title),
                                icon = { tint -> SchemeBShieldIcon(tint = tint, size = 17.dp) },
                                onClick = {
                                    if (historyController != null) showHistorySettings = true else {
                                        settingsInitialTabName = ModelConfigDomainTab.TEXT.name
                                        settingsInitialShowSync = false
                                        showSettings = true
                                    }
                                },
                            )
                        }
                        Text(
                            text = stringResource(R.string.jomi_settings_help_title),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.inkMuted,
                        )
                        JomiGlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_settings_help_title),
                                subtitle = stringResource(R.string.jomi_help_about_jomi_subtitle),
                                icon = { tint -> SchemeBShieldIcon(tint = tint, size = 17.dp) },
                                onClick = { prepareSubPage = "help" },
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_settings_updates),
                                subtitle = stringResource(R.string.action_app_updates),
                                icon = { tint -> SchemeBLightningIcon(tint = tint, size = 17.dp) },
                                onClick = openUpdates,
                            )
                            HorizontalDivider(color = JomiLiquidTokens.LightLine)
                            JomiGlassRow(
                                title = stringResource(R.string.jomi_settings_setup_guide),
                                subtitle = stringResource(R.string.settings_title),
                                icon = { tint -> SchemeBSettingsIcon(tint = tint, size = 17.dp) },
                                onClick = openSetup,
                            )
                        }
                    }
                }

                "history" -> {
                    if (historyController != null) {
                        historyTabStateHolder.SaveableStateProvider("history-tab") {
                            HistoryTabContent(
                                historyController = historyController,
                                liveSessionBusy = session.generating || session.autoAssist,
                                onStartNewLiveSession = {
                                    interview.setAutoAssist(false)
                                    interview.resetInterview()
                                },
                                onOpenSession = { selectedHistorySessionId = it },
                                onOpenSettings = { showHistorySettings = true },
                                noticeText = session.notice,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            JomiSectionCard(
                                title = stringResource(R.string.section_history_title),
                                subtitle = stringResource(R.string.section_history_subtitle),
                            ) {
                                Text(
                                    text = stringResource(R.string.placeholder_no_history),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.inkSecondary,
                                )
                            }
                        }
                    }
                }

                else -> {
                    CompositionLocalProvider(LocalSchemeBColors provides SchemeBDarkPalette) {
                    SchemeBLiveTabContent(
                        session = session,
                        capture = capture,
                        transcript = transcript,
                        interview = interview,
                        audioSource = audioSource,
                        audioStatus = audioStatus,
                        overlayEnabled = overlayEnabled,
                        overlayError = overlayError,
                        assistStarting = assistStarting,
                        assistStartError = assistStartError,
                        isLocalAsr = selectedSpeechProvider(credentials) == LOCAL_ASR_ID,
                        showDetails = showDetails,
                        onToggleDetails = { showDetails = !showDetails },
                        beginAssist = ::beginAssist,
                        pauseAssist = pauseAssist,
                        stopAnswer = stopAnswer,
                        stopCapture = stopCapture,
                        stopAssist = stopAssist,
                        changeLanguage = changeLanguage,
                        toggleOverlay = toggleOverlay,
                        showOverlay = showOverlay,
                        onStoppedToHome = { page = "prepare" },
                        onBackToPrepare = { page = "prepare" },
                        onOpenSettings = {
                            settingsInitialTabName = ModelConfigDomainTab.TEXT.name
                            settingsInitialShowSync = false
                            showSettings = true
                        },
                        studyBookController = studyBookController,
                        modifier = Modifier.weight(1f),
                    )
                    }
                }
            }

            if (!isLivePage) {
                JomiBottomNav(
                    selected = page,
                    onSelect = { next ->
                        page = next
                        prepareSubPage = null
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SchemeBLiveTabContent(
    session: InterviewState,
    capture: CaptureState,
    transcript: TranscriptState,
    interview: InterviewViewModel,
    audioSource: String,
    audioStatus: String,
    overlayEnabled: Boolean,
    overlayError: String?,
    assistStarting: Boolean,
    assistStartError: String,
    isLocalAsr: Boolean,
    showDetails: Boolean,
    onToggleDetails: () -> Unit,
    beginAssist: () -> Unit,
    pauseAssist: () -> Unit,
    stopAnswer: () -> Unit,
    stopCapture: () -> Unit,
    stopAssist: () -> Boolean,
    changeLanguage: (String) -> Unit,
    toggleOverlay: () -> Unit,
    showOverlay: () -> Unit,
    onStoppedToHome: () -> Unit = {},
    onBackToPrepare: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    studyBookController: StudyBookController? = null,
    modifier: Modifier = Modifier,
) {
    val paper = livePaperColors()
    val displaySettings = jomiDisplaySettings()
    val answerFontScale = JomiDisplayPrefs.answerFontScale(displaySettings.font)
    val followNewContent = displaySettings.followScroll
    val captureDisconnected = capture.captureDisconnected
    val uiContext = LocalContext.current
    val localMicPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ ->
        interview.setLocalMicTriggerEnabled(true)
    }
    val scope = rememberCoroutineScope()
    val answerScrollState = rememberScrollState()
    val speechRouteState by SpeechRouteRuntime.state.collectAsState()
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val liveLayout = remember(configuration.screenWidthDp, density.fontScale, configuration.screenHeightDp) {
        liveAdaptiveLayoutFor(
            screenWidthDp = configuration.screenWidthDp,
            fontScale = density.fontScale,
            screenHeightDp = configuration.screenHeightDp,
        )
    }

    var drawerExpanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = drawerExpanded) { drawerExpanded = false }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    var showManualQuestionDialog by rememberSaveable { mutableStateOf(false) }
    var manualQuestionDraft by rememberSaveable { mutableStateOf("") }
    var showRawQuestion by rememberSaveable(session.activeQuestion) { mutableStateOf(false) }

    // Non-stealing scroll tracker:
    // If user scrolls up while answer streams, DO NOT force-scroll to bottom;
    // show a 48dp floating "New content · Jump to latest" pill instead.
    val isAtBottom by remember {
        derivedStateOf {
            liveAnswerIsAtBottom(answerScrollState.maxValue, answerScrollState.value)
        }
    }
    var autoFollowEnabled by remember { mutableStateOf(true) }
    var hasUnseenUpdate by remember { mutableStateOf(false) }
    var lastObservedLength by remember { mutableIntStateOf(session.answer.length) }

    LaunchedEffect(answerScrollState.value, answerScrollState.maxValue, answerScrollState.isScrollInProgress) {
        if (isAtBottom) {
            autoFollowEnabled = true
            hasUnseenUpdate = false
        } else if (answerScrollState.isScrollInProgress) {
            autoFollowEnabled = false
        }
    }

    LaunchedEffect(session.answer.length, session.activeQuestion, followNewContent) {
        val currentLen = session.answer.length
        when (
            liveAnswerScrollAction(
                currentLen,
                lastObservedLength,
                liveAutoFollowEffective(autoFollowEnabled, followNewContent),
            )
        ) {
            LiveAnswerScrollAction.RESET -> {
                lastObservedLength = 0
                hasUnseenUpdate = false
                autoFollowEnabled = true
            }
            LiveAnswerScrollAction.FOLLOW_LATEST -> {
                lastObservedLength = currentLen
                answerScrollState.scrollTo(answerScrollState.maxValue)
            }
            LiveAnswerScrollAction.SHOW_JUMP_PILL -> {
                lastObservedLength = currentLen
                hasUnseenUpdate = true
            }
            LiveAnswerScrollAction.KEEP -> lastObservedLength = currentLen
        }
    }

    val eyebrowStatus = liveEyebrowStatus(
        generating = session.generating,
        captureDisconnected = captureDisconnected,
        autoAssist = session.autoAssist,
        captureRunning = capture.running,
        silenceWarning = capture.silenceWarning,
    )
    val statusLabel = stringResource(
        when (eyebrowStatus) {
            LiveEyebrowStatus.LISTENING -> R.string.ui_b_live_status_listening
            LiveEyebrowStatus.NO_PEER_SIGNAL -> R.string.ui_b_live_status_no_peer_signal
            LiveEyebrowStatus.DISCONNECTED -> R.string.ui_b_live_status_disconnected
            LiveEyebrowStatus.GENERATING -> R.string.ui_b_live_status_generating
            LiveEyebrowStatus.PAUSED -> R.string.ui_b_live_status_paused
        },
    )
    val statusDotColor = when (eyebrowStatus) {
        LiveEyebrowStatus.LISTENING -> paper.success
        LiveEyebrowStatus.NO_PEER_SIGNAL, LiveEyebrowStatus.GENERATING -> paper.amber
        LiveEyebrowStatus.DISCONNECTED -> paper.danger
        LiveEyebrowStatus.PAUSED -> paper.neutralDot
    }
    val backLabel = stringResource(R.string.action_back_to_prepare)
    val drawerToggleDescription = stringResource(R.string.ui_b_live_drawer_toggle_desc)
    val overlayLabel = stringResource(
        if (overlayEnabled) R.string.ui_b_live_action_close_overlay
        else R.string.ui_b_live_action_open_overlay,
    )
    val overlayCapsuleText = stringResource(
        if (overlayEnabled) R.string.ui_b_live_overlay_capsule_on
        else R.string.ui_b_live_overlay_capsule_off,
    )
    val moreMenuDescription = stringResource(R.string.ui_b_live_more_menu_desc)

    val cleanActiveQuestion = session.activeQuestion.substringAfterLast("\nQuestion: ").trim()
    val latestFinalizedQuestion = interview.correctedFinalized(transcript).lastOrNull()
        ?: transcript.finalized.lastOrNull()
    val displayedQuestion = if (session.showingOfflinePreview) {
        stringResource(R.string.offline_preview_question)
    } else {
        cleanActiveQuestion.ifBlank { latestFinalizedQuestion.orEmpty() }
    }
    val liveFavoriteQuestion = if (session.showingOfflinePreview) {
        ""
    } else {
        cleanActiveQuestion.ifBlank { latestFinalizedQuestion.orEmpty() }
    }
    val hasQuestionContent = displayedQuestion.isNotBlank()
    val hasAnswerSurface = session.generating ||
        session.answer.isNotBlank() ||
        session.answerShort.isNotBlank() ||
        session.localAnswerHighlights.isNotEmpty() ||
        session.answerError.isNotBlank()
    val showWaitingState = !hasQuestionContent && !hasAnswerSurface

    val isBilingualAnswerView = (
        session.activeAnswerEffectiveLanguage == "en-US" ||
            session.answerChinese.isNotBlank() ||
            session.answerShortChinese.isNotBlank()
        ) && (
        session.answer.isNotBlank() ||
            session.answerShort.isNotBlank() ||
            session.generating ||
            session.answerChinese.isNotBlank() ||
            session.answerTranslationStatus == BilingualTranslationStatus.STREAMING ||
            session.answerTranslationStatus == BilingualTranslationStatus.FAILED
        )
    val showingFullAnswer = session.showFullAnswer
    val visibleShortAnswer = session.answerShort.ifBlank { session.answer }

    val pauseAction = liveCompactPauseAction(
        autoAssist = session.autoAssist,
        assistStarting = assistStarting,
    )
    val pauseOrStartLabel = stringResource(
        when (pauseAction) {
            LiveCompactPauseAction.PAUSE -> R.string.ui_b_live_action_pause_capture
            LiveCompactPauseAction.CANCEL_START -> R.string.action_cancel_start
            LiveCompactPauseAction.RESUME -> R.string.action_start_assist
        },
    )
    val onStopAssistClick: () -> Unit = {
        stopAssist()
    }
    LaunchedEffect(session.stopAssistHomeEventId) {
        if (session.stopAssistHomeEventId > 0L) {
            interview.acknowledgeStopAssistHomeEvent()
            onStoppedToHome()
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        // 1. 48dp minimal eyebrow: back to Prepare + status dot/status/dropdown + overlay capsule + more menu
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(LIVE_EYEBROW_HEIGHT_DP.dp)
                .padding(horizontal = liveLayout.eyebrowHorizontalPaddingDp.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(liveLayout.eyebrowSpacingDp.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(LIVE_TOUCH_TARGET_DP.dp)
                    .clip(CircleShape)
                    .background(paper.surface.copy(alpha = 0.78f))
                    .border(1.dp, paper.hairline, CircleShape)
                    .clickable(role = Role.Button, onClick = onBackToPrepare)
                    .semantics { contentDescription = backLabel },
                contentAlignment = Alignment.Center,
            ) {
                SchemeBChevronLeftIcon(tint = paper.ink, size = 20.dp)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = LIVE_TOUCH_TARGET_DP.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(paper.surface.copy(alpha = 0.78f))
                    .border(1.dp, paper.hairline, RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button) { drawerExpanded = !drawerExpanded }
                    .semantics { contentDescription = drawerToggleDescription }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(statusDotColor, CircleShape),
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = paper.ink,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                SchemeBChevronDownIcon(tint = paper.inkSecondary, size = 16.dp, expanded = drawerExpanded)
            }
            Box(
                modifier = Modifier
                    .height(LIVE_TOUCH_TARGET_DP.dp)
                    .widthIn(min = LIVE_TOUCH_TARGET_DP.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button, onClick = toggleOverlay)
                    .semantics { contentDescription = overlayLabel },
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (overlayEnabled) paper.blueSoft else paper.surface.copy(alpha = 0.78f),
                    border = BorderStroke(1.dp, if (overlayEnabled) paper.blue.copy(alpha = 0.45f) else paper.hairline),
                ) {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = if (liveLayout.showOverlayCapsuleLabel) 9.dp else 8.dp,
                            vertical = 5.dp,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SchemeBOverlayIcon(tint = if (overlayEnabled) paper.blue else paper.inkSecondary, size = 13.dp)
                        if (liveLayout.showOverlayCapsuleLabel) {
                            Text(
                                text = overlayCapsuleText,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (overlayEnabled) paper.blue else paper.inkSecondary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
            Box {
                Box(
                    modifier = Modifier
                        .size(LIVE_TOUCH_TARGET_DP.dp)
                        .clip(CircleShape)
                        .background(paper.surface.copy(alpha = 0.78f))
                        .border(1.dp, paper.hairline, CircleShape)
                        .clickable(role = Role.Button) { moreMenuExpanded = true }
                        .semantics { contentDescription = moreMenuDescription },
                    contentAlignment = Alignment.Center,
                ) {
                    SchemeBMoreDotsIcon(tint = paper.ink, size = 20.dp)
                }
                DropdownMenu(
                    expanded = moreMenuExpanded,
                    onDismissRequest = { moreMenuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    if (session.bilingualTranslationEnabled) R.string.ui_b_live_more_bilingual_disable
                                    else R.string.ui_b_live_more_bilingual_enable,
                                ),
                            )
                        },
                        onClick = {
                            interview.setBilingualTranslationEnabled(!session.bilingualTranslationEnabled)
                            moreMenuExpanded = false
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ui_b_live_more_offline_preview)) },
                        enabled = !session.generating,
                        onClick = {
                            interview.preview()
                            moreMenuExpanded = false
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ui_b_live_more_service_settings)) },
                        onClick = {
                            moreMenuExpanded = false
                            onOpenSettings()
                        },
                    )
                }
            }
        }

        // 2. Collapsible light drawer (hidden by default) with low-frequency status details
        if (drawerExpanded) {
            SchemeBLiveInfoDrawer(
                session = session,
                audioStatus = audioStatus,
                transcriptStatus = runtimeMessage(transcript.status),
                speechRouteState = speechRouteState,
                paper = paper,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp),
            )
        }

        // 3. Borderless warm-white paper reading canvas
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(answerScrollState)
                    .padding(horizontal = liveLayout.contentHorizontalPaddingDp.dp)
                    .padding(
                        top = liveLayout.contentTopPaddingDp.dp,
                        bottom = liveLayout.contentBottomPaddingDp.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val liveContext = LocalContext.current
                val liveDiagnostics = (liveContext.applicationContext as? InterviewApplication)?.liveDiagnostics
                var showsDiagnosticsIndicator by remember { mutableStateOf(liveDiagnostics?.isRecording() == true) }
                LaunchedEffect(liveDiagnostics) {
                    while (true) {
                        delay(500)
                        showsDiagnosticsIndicator = liveDiagnostics?.isRecording() == true
                    }
                }
                if (showsDiagnosticsIndicator) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = paper.dangerSoft,
                        border = BorderStroke(1.dp, paper.danger.copy(alpha = 0.35f)),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "\u25CF " + stringResource(R.string.diag_rec_active),
                                style = MaterialTheme.typography.labelMedium,
                                color = paper.danger,
                                fontWeight = FontWeight.SemiBold,
                            )
                            TextButton(
                                modifier = Modifier.heightIn(min = 48.dp),
                                onClick = {
                                    scope.launch {
                                        val succeeded = withContext(Dispatchers.IO) {
                                            liveDiagnostics?.let { runCatching { it.stop("live_page_stop") }.isSuccess } ?: false
                                        }
                                        val snapshot = liveDiagnostics?.snapshot()
                                        showsDiagnosticsIndicator = snapshot?.recording == true
                                        val ok = succeeded && snapshot != null && !snapshot.recording &&
                                            (snapshot.exportReady || snapshot.finalizing)
                                        if (!ok) {
                                            Toast.makeText(liveContext, liveContext.getString(R.string.diag_rec_stop_failed), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                            ) { Text(stringResource(R.string.diag_rec_stop)) }
                        }
                    }
                }

                if (session.liveHistorySaveStatus == LiveHistorySaveStatus.STORAGE_FAILED ||
                    session.liveHistorySaveStatus == LiveHistorySaveStatus.RESTORE_BLOCKED
                ) {
                    LiveHistorySaveAlertCard(
                        session = session,
                        onRetry = { interview.retryUnsavedHistorySaves() },
                    )
                }

                if (session.notice.isNotBlank()) {
                    NoticeSurface(runtimeMessage(session.notice))
                }
                if (captureDisconnected) {
                    NoticeSurface(runtimeMessage(capture.message))
                }

                if (session.droppedTranscriptEntryCount > 0) {
                    LiveTranscriptOverflowBannerCard(session = session)
                }

                if (showWaitingState) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 360.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(104.dp)
                                    .clip(CircleShape)
                                    .background(paper.surface.copy(alpha = 0.82f))
                                    .border(1.dp, paper.hairline, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                SchemeBMicIcon(tint = paper.inkMuted.copy(alpha = 0.55f), size = 40.dp)
                            }
                            JomiWaveform(
                                tint = paper.blue,
                                modifier = Modifier.size(width = 96.dp, height = 28.dp),
                                active = true,
                            )
                            Text(
                                text = stringResource(R.string.ui_b_live_waiting_question),
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, lineHeight = 26.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = paper.ink,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else {
                    if (hasQuestionContent) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(paper.blueSoft)
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = if (!session.showingOfflinePreview && session.oralHistory.isNotEmpty()) {
                                            stringResource(R.string.jomi_live_question_number, session.oralHistory.size)
                                        } else {
                                            stringResource(R.string.ui_b_live_question_kicker)
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = paper.blue,
                                    )
                                }
                                Spacer(modifier = Modifier.weight(1f))
                                if (isBilingualAnswerView) {
                                    Box(
                                        modifier = Modifier
                                            .heightIn(min = 36.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(paper.surface.copy(alpha = 0.78f))
                                            .border(1.dp, paper.hairline, RoundedCornerShape(999.dp))
                                            .clickable(role = Role.Button) {
                                                interview.setBilingualTranslationEnabled(!session.bilingualTranslationEnabled)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 7.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = stringResource(
                                                if (session.bilingualTranslationEnabled) R.string.jomi_live_bilingual_on
                                                else R.string.jomi_live_bilingual_off,
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = paper.inkSecondary,
                                        )
                                    }
                                }
                            }
                            Text(
                                text = displayedQuestion,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontSize = 21.sp * answerFontScale,
                                    lineHeight = 31.sp * answerFontScale,
                                ),
                                fontWeight = FontWeight.Bold,
                                color = paper.ink,
                            )
                            if (session.activeQuestionTranslation.isNotBlank()) {
                                Text(
                                    text = stringResource(R.string.asr_bilingual_translation_inline, session.activeQuestionTranslation),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = paper.inkMuted,
                                )
                            }
                            if (!session.showingOfflinePreview && session.activeQuestionIsFollowUp) {
                                Text(
                                    text = stringResource(R.string.asr_followup_context_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = paper.blue,
                                )
                            }
                        }
                        HorizontalDivider(color = paper.hairline, thickness = 1.dp)
                    }

                    if (!session.showingOfflinePreview && session.skippedSelfCandidates.isNotEmpty()) {
                        SkippedSelfRecoveryCard(
                            candidates = session.skippedSelfCandidates,
                            overflowCount = session.skippedSelfOverflowCount,
                            onConfirmItem = interview::confirmSkippedSelfQuestion,
                            onDismissItem = interview::dismissSkippedSelfQuestion,
                            onDismissAll = interview::dismissAllSkippedSelfQuestions,
                        )
                    }

                    val hasRawDiff = !session.showingOfflinePreview &&
                        session.activeQuestionRaw.isNotBlank() &&
                        session.activeQuestionRaw != cleanActiveQuestion
                    if (hasRawDiff) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                onClick = { showRawQuestion = !showRawQuestion },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(
                                    text = stringResource(
                                        if (showRawQuestion) R.string.asr_hide_raw_transcript
                                        else R.string.asr_view_raw_transcript,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = paper.blue,
                                )
                            }
                            if (showRawQuestion) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.asr_raw_transcript_inline, session.activeQuestionRaw),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = paper.inkSecondary,
                                    )
                                    if (session.activeQuestionCorrections.isNotEmpty()) {
                                        val diffText = session.activeQuestionCorrections.joinToString(" \u00B7 ") {
                                            "${it.original} \u2192 ${it.replacement}"
                                        }
                                        Text(
                                            text = stringResource(R.string.asr_correction_spans_label, diffText),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = paper.blue,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (session.generating && session.localAnswerHighlights.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.overlay_local_points_preview_title),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = paper.blue,
                            )
                            session.localAnswerHighlights.forEach { highlight ->
                                SchemeBLivePaperBullet(text = highlight)
                            }
                        }
                    }

                    if (session.generating) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp),
                                color = paper.blue,
                                trackColor = paper.hairline,
                            )
                            if (session.answer.isBlank() && session.answerShort.isBlank()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 40.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    JomiWaveform(
                                        tint = paper.blue,
                                        modifier = Modifier.size(width = 46.dp, height = 20.dp),
                                        active = true,
                                    )
                                    Text(
                                        text = stringResource(R.string.jomi_live_generating_answer),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = paper.inkSecondary,
                                    )
                                }
                            }
                        }
                    }

                    val hasVisibleAnswer = session.answer.isNotBlank() ||
                        session.answerShort.isNotBlank() ||
                        session.generating
                    if (hasVisibleAnswer) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = LIVE_TOUCH_TARGET_DP.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val answerHeaderLabel = if (isBilingualAnswerView) {
                                val styleLabelRes = when (session.englishSpokenStyle) {
                                    EnglishSpokenStyle.SIMPLE_SPOKEN -> R.string.bil_style_simple_spoken
                                    EnglishSpokenStyle.NATURAL -> R.string.bil_style_natural
                                    EnglishSpokenStyle.PROFESSIONAL -> R.string.bil_style_professional
                                }
                                stringResource(
                                    if (showingFullAnswer) R.string.bil_section_full_english_answer
                                    else R.string.bil_section_short_english_answer,
                                ) + " \u00B7 " + stringResource(styleLabelRes)
                            } else {
                                stringResource(R.string.ui_b_live_answer_kicker)
                            }
                            Text(
                                text = answerHeaderLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = paper.blue,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (session.answer.isNotBlank()) {
                                Text(
                                    text = stringResource(
                                        if (showingFullAnswer) R.string.ui_b_live_answer_collapse_full
                                        else R.string.ui_b_live_answer_show_full,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = paper.inkSecondary,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(role = Role.Button, onClick = interview::toggleFullAnswer)
                                        .padding(horizontal = 8.dp, vertical = 14.dp),
                                )
                            }
                        }

                        val visibleAnswer = when {
                            showingFullAnswer -> session.answer
                            isBilingualAnswerView -> visibleShortAnswer
                            else -> visibleShortAnswer
                        }
                        if (visibleAnswer.isNotBlank()) {
                            SchemeBLivePaperAnswer(text = visibleAnswer)
                        }

                        if (isBilingualAnswerView && !showingFullAnswer) {
                            val shortChinese = session.answerShortChinese.ifBlank {
                                if (session.answerShortChinese.isBlank() && session.answerChinese.isNotBlank()) {
                                    session.answerChinese
                                } else {
                                    ""
                                }
                            }
                            if (shortChinese.isNotBlank()) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    HorizontalDivider(color = paper.hairline)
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
                                                .background(paper.blue.copy(alpha = 0.78f), RoundedCornerShape(1.dp)),
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = stringResource(R.string.bil_section_short_chinese_answer),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = paper.blue,
                                            )
                                            SchemeBFormattedAnswer(text = shortChinese)
                                        }
                                    }
                                }
                            }
                        }

                        if (isBilingualAnswerView && showingFullAnswer) {
                            BilingualChineseReferenceCard(
                                chineseAnswer = session.answerChinese,
                                status = session.answerTranslationStatus,
                                errorDetail = session.answerTranslationError,
                            )
                        }

                        if (liveFavoriteQuestion.isNotBlank()) {
                            StudyFavoriteButton(
                                controller = studyBookController,
                                question = liveFavoriteQuestion,
                                answer = session.answer.ifBlank { session.answerShort },
                                sourceType = StudySourceType.LIVE,
                                sourceId = session.activeQuestionId?.let { id ->
                                    "live-$id-r${session.activeQuestionRevision}"
                                } ?: "live-${StudyBookPolicy.questionFingerprint(liveFavoriteQuestion)}",
                                sourceTitle = stringResource(R.string.study_book_source_live_title),
                            )
                        }
                    }

                    if (session.queuedQuestions > 0) {
                        Text(
                            text = stringResource(R.string.status_queued_questions, session.queuedQuestions),
                            style = MaterialTheme.typography.bodySmall,
                            color = paper.blue,
                        )
                    }

                    if (session.answerError.isNotBlank()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = paper.dangerSoft,
                            border = BorderStroke(1.dp, paper.danger.copy(alpha = 0.35f)),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.ui_b_live_error_preserved_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = paper.danger,
                                )
                                SchemeBDangerButton(
                                    text = stringResource(R.string.action_retry_question),
                                    onClick = interview::retryAnswer,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }

                    // Low-frequency details: transcript, audio meter, language & manual question drawer
                    HorizontalDivider(color = paper.hairline)
                    TextButton(
                        onClick = onToggleDetails,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = stringResource(
                                if (showDetails) R.string.action_collapse_transcript_input
                                else R.string.action_expand_transcript_input,
                            ),
                            color = paper.inkSecondary,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }

                    if (showDetails) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = runtimeMessage(capture.message),
                                style = MaterialTheme.typography.bodySmall,
                                color = paper.inkSecondary,
                            )
                            LinearProgressIndicator(
                                progress = { (capture.level / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                                color = paper.blue,
                                trackColor = paper.hairline,
                            )
                            Text(
                                text = stringResource(R.string.hint_start_assist_billing),
                                style = MaterialTheme.typography.bodySmall,
                                color = paper.inkMuted,
                            )
                            Text(
                                text = stringResource(R.string.bil_lang_mode_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = paper.inkSecondary,
                            )
                            SchemeBSegmentedControl(
                                options = listOf(
                                    InterviewLanguageMode.ZH_CN.wireValue to stringResource(R.string.bil_lang_mode_zh),
                                    InterviewLanguageMode.EN_US.wireValue to stringResource(R.string.bil_lang_mode_en),
                                    InterviewLanguageMode.AUTO.wireValue to stringResource(R.string.bil_lang_mode_auto),
                                ),
                                selected = InterviewLanguageMode.fromWire(session.language).wireValue,
                                enabled = !assistStarting,
                                onSelect = changeLanguage,
                            )
                            Text(
                                text = stringResource(R.string.bil_spoken_style_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = paper.inkSecondary,
                            )
                            SchemeBSegmentedControl(
                                options = listOf(
                                    EnglishSpokenStyle.SIMPLE_SPOKEN.wireValue to stringResource(R.string.bil_style_simple_spoken),
                                    EnglishSpokenStyle.NATURAL.wireValue to stringResource(R.string.bil_style_natural),
                                    EnglishSpokenStyle.PROFESSIONAL.wireValue to stringResource(R.string.bil_style_professional),
                                ),
                                selected = session.englishSpokenStyle.wireValue,
                                enabled = true,
                                onSelect = { wire -> interview.setEnglishSpokenStyle(EnglishSpokenStyle.fromWire(wire)) },
                            )
                            if (capture.running) {
                                SchemeBDangerButton(
                                    text = stringResource(R.string.action_stop_capture_and_assist),
                                    onClick = stopCapture,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            TextButton(
                                onClick = {
                                    interview.preview()
                                    showOverlay()
                                },
                                enabled = !session.generating,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.action_offline_preview_overlay))
                            }

                            HorizontalDivider(color = paper.hairline)
                            Text(
                                text = "${stringResource(R.string.section_heard_questions_title)} \u00B7 ${runtimeMessage(transcript.status)}",
                                style = MaterialTheme.typography.labelLarge,
                                color = paper.ink,
                            )
                            val recentFinals = transcript.finalized.takeLast(3)
                            val recentSpeakers = if (transcript.finalizedSpeakers.size == transcript.finalized.size) {
                                transcript.finalizedSpeakers.takeLast(3)
                            } else {
                                List(recentFinals.size) { SpeakerIdentity.UNCERTAIN }
                            }
                            val voiceprintEnrolled = interview.voiceprint().isEnrolled()
                            val selfTag = stringResource(R.string.voiceprint_speaker_self)
                            val otherTag = stringResource(R.string.voiceprint_speaker_other)
                            val uncertainTag = stringResource(R.string.voiceprint_speaker_uncertain)
                            val latest = if (voiceprintEnrolled) {
                                recentFinals.zip(recentSpeakers).joinToString("\n") { (line, speaker) ->
                                    val tag = when (speaker) {
                                        SpeakerIdentity.SELF -> "[$selfTag]"
                                        SpeakerIdentity.OTHER -> "[$otherTag]"
                                        SpeakerIdentity.UNCERTAIN -> "[$uncertainTag]"
                                    }
                                    "$tag $line"
                                }
                            } else {
                                recentFinals.joinToString("\n")
                            }
                            val corrected = interview.correctedFinalized(transcript).takeLast(3).joinToString("\n")
                            Text(
                                text = stringResource(R.string.label_raw_transcript),
                                style = MaterialTheme.typography.labelMedium,
                                color = paper.inkSecondary,
                            )
                            Text(
                                text = latest.ifBlank { stringResource(R.string.placeholder_waiting_transcript) },
                                style = MaterialTheme.typography.bodyMedium,
                                color = paper.ink,
                            )
                            if (corrected.isNotBlank() && corrected != latest) {
                                Text(
                                    text = stringResource(R.string.label_corrected_transcript),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = paper.blue,
                                )
                                Text(corrected, style = MaterialTheme.typography.bodyMedium, color = paper.ink)
                                val spans = interview.recentCorrectionSpans(transcript)
                                if (spans.isNotEmpty()) {
                                    Text(
                                        text = stringResource(
                                            R.string.asr_correction_spans_label,
                                            spans.joinToString(" \u00B7 ") { "${it.original} \u2192 ${it.replacement}" },
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = paper.blue,
                                    )
                                }
                            }
                            if (transcript.partial.isNotBlank()) {
                                Text(
                                    text = transcript.partial,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = paper.inkSecondary,
                                )
                            }

                            HorizontalDivider(color = paper.hairline)
                            Text(
                                text = stringResource(R.string.live_trigger_section_title),
                                style = MaterialTheme.typography.labelLarge,
                                color = paper.ink,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                SpokenTriggerMode.entries.forEach { mode ->
                                    val selected = session.spokenTriggerMode == mode
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { interview.setSpokenTriggerMode(mode) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) paper.blueSoft else paper.surface,
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) paper.blue.copy(alpha = 0.35f) else paper.hairline,
                                        ),
                                    ) {
                                        Text(
                                            text = stringResource(
                                                when (mode) {
                                                    SpokenTriggerMode.AUTO -> R.string.live_trigger_mode_auto
                                                    SpokenTriggerMode.SPOKEN_TRIGGER -> R.string.live_trigger_mode_spoken
                                                    SpokenTriggerMode.HYBRID -> R.string.live_trigger_mode_hybrid
                                                },
                                            ),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) paper.blue else paper.ink,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                        )
                                    }
                                }
                            }
                            var triggerWordsDraft by rememberSaveable(session.spokenTriggerMode) {
                                mutableStateOf(SpokenTriggerWords.format(session.spokenTriggerWords))
                            }
                            OutlinedTextField(
                                value = triggerWordsDraft,
                                onValueChange = {
                                    triggerWordsDraft = it
                                    interview.setSpokenTriggerWords(it)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.live_trigger_words_label)) },
                                singleLine = true,
                                enabled = session.spokenTriggerMode != SpokenTriggerMode.AUTO,
                            )
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        if (session.localMicTriggerConsent) {
                                            interview.setLocalMicTriggerEnabled(false)
                                        } else if (uiContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                                            PackageManager.PERMISSION_GRANTED) {
                                            interview.setLocalMicTriggerEnabled(true)
                                        } else {
                                            localMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    },
                                shape = RoundedCornerShape(10.dp),
                                color = if (session.localMicTriggerConsent) paper.blueSoft else paper.surface,
                                border = BorderStroke(1.dp, paper.hairline),
                            ) {
                                Text(
                                    text = stringResource(
                                        if (session.localMicTriggerConsent) R.string.live_trigger_local_mic_on
                                        else R.string.live_trigger_local_mic_off,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = paper.ink,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                )
                            }
                            Text(
                                text = stringResource(R.string.live_trigger_local_mic_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = paper.inkSecondary,
                            )
                            if (session.pendingTriggerQuestion.isNotBlank()) {
                                Text(
                                    text = stringResource(R.string.live_trigger_pending_prefix) + session.pendingTriggerQuestion,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = paper.ink,
                                )
                            }

                            OutlinedTextField(
                                value = session.question,
                                onValueChange = interview::setQuestion,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.label_manual_question)) },
                                minLines = 2,
                                maxLines = 5,
                            )
                            JomiPrimaryButton(
                                text = stringResource(R.string.action_submit_question),
                                enabled = !session.generating,
                                onClick = { interview.submit(transcript) },
                            )
                            SchemeBResponsiveTwoButtons(
                                first = { mod ->
                                    JomiSecondaryButton(
                                        text = stringResource(R.string.action_answer_latest_transcript),
                                        enabled = !session.generating,
                                        onClick = { interview.submit(transcript, latestTranscript = true) },
                                        modifier = mod,
                                    )
                                },
                                second = { mod ->
                                    JomiSecondaryButton(
                                        text = stringResource(R.string.action_offline_preview_short),
                                        enabled = !session.generating,
                                        irisTint = true,
                                        onClick = interview::preview,
                                        modifier = mod,
                                    )
                                },
                            )
                        }
                    }

                    if (session.remoteQuestionSources.isNotEmpty()) {
                        HorizontalDivider(color = paper.hairline)
                        Text(
                            text = stringResource(R.string.label_remote_sources),
                            style = MaterialTheme.typography.labelMedium,
                            color = paper.inkSecondary,
                        )
                        session.remoteQuestionSources.forEach { source ->
                            Text(
                                text = "${source.title} \u00B7 ${source.path}",
                                style = MaterialTheme.typography.bodySmall,
                                color = paper.inkMuted,
                            )
                        }
                    }

                    if (session.localKnowledgeSources.isNotEmpty()) {
                        HorizontalDivider(color = paper.hairline)
                        Text(
                            text = stringResource(R.string.local_kb_live_sources_title),
                            style = MaterialTheme.typography.labelMedium,
                            color = paper.inkSecondary,
                        )
                        localKnowledgeSourceDisplayEntries(session.localKnowledgeSources).forEach { label ->
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodySmall,
                                color = paper.inkMuted,
                            )
                        }
                    }
                }

                // Bottom spacer so floating jump pill never hides last lines
                Spacer(modifier = Modifier.height(if (!autoFollowEnabled || !followNewContent) 64.dp else 8.dp))
            }

            // Floating 48dp "New content · Jump to latest" pill when user scrolled up or follow is off
            if (!autoFollowEnabled || !followNewContent) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(paper.paper.copy(alpha = 0.96f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.ui_b_live_scroll_paused_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = paper.inkSecondary,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Button(
                        onClick = {
                            autoFollowEnabled = true
                            hasUnseenUpdate = false
                            scope.launch { answerScrollState.animateScrollTo(answerScrollState.maxValue) }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = paper.blue,
                            contentColor = Color.White,
                        ),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SchemeBArrowDownIcon(tint = Color.White, size = 15.dp)
                            Text(
                                text = stringResource(R.string.ui_b_live_jump_to_latest),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        // Error / notice lines above pinned dock
        if (assistStartError.isNotBlank()) {
            Text(
                text = runtimeMessage(assistStartError),
                color = paper.danger,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .padding(horizontal = 22.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (overlayError != null) {
            Text(
                text = overlayError,
                color = paper.danger,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .padding(horizontal = 22.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        // 4. 56dp single-row floating island: smart two-in-one primary + 3 circular icon buttons
        SchemeBLiveSmartDock(
            generating = session.generating,
            pauseAction = pauseAction,
            primaryLabel = if (session.generating) {
                stringResource(R.string.ui_b_live_primary_stop_generating_short)
            } else {
                stringResource(R.string.ui_b_live_primary_answer_now)
            },
            primaryContentDescription = stringResource(
                if (session.generating) R.string.ui_b_live_action_stop_generating
                else R.string.ui_b_live_primary_answer_now,
            ),
            onPrimaryClick = {
                if (session.generating) stopAnswer() else interview.triggerImmediateAnswer()
            },
            pauseContentDescription = pauseOrStartLabel,
            onPauseOrResumeClick = {
                if (pauseAction == LiveCompactPauseAction.RESUME) beginAssist() else pauseAssist()
            },
            manualContentDescription = stringResource(R.string.ui_b_live_action_manual_question),
            onManualQuestionClick = { showManualQuestionDialog = true },
            stopAssistContentDescription = stringResource(R.string.ui_b_live_action_stop_assist),
            onStopAssistClick = onStopAssistClick,
            modifier = Modifier
                .padding(horizontal = liveLayout.dockOuterHorizontalPaddingDp.dp)
                .padding(top = 4.dp, bottom = 8.dp),
        )
    }

    if (showManualQuestionDialog) {
        AlertDialog(
            onDismissRequest = { showManualQuestionDialog = false },
            title = { Text(stringResource(R.string.ui_b_live_manual_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = manualQuestionDraft,
                    onValueChange = { manualQuestionDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.label_manual_question)) },
                    placeholder = { Text(stringResource(R.string.ui_b_live_manual_dialog_placeholder)) },
                    minLines = 2,
                    maxLines = 4,
                )
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    enabled = manualQuestionDraft.isNotBlank() && !session.generating,
                    onClick = {
                        val question = manualQuestionDraft.trim()
                        if (question.isNotEmpty()) {
                            interview.setQuestion(question)
                            interview.submit(transcript)
                            manualQuestionDraft = ""
                            showManualQuestionDialog = false
                        }
                    },
                ) {
                    Text(stringResource(R.string.action_submit_question))
                }
            },
            dismissButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { showManualQuestionDialog = false },
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

internal data class LivePaperAnswerSpec(
    val conclusion: String,
    val bullets: List<String>,
    val trailingProse: String,
)

/**
 * Splits a plain-text oral answer into one bold conclusion, bullet points rendered with a blue
 * left bar, and optional trailing prose. Code-fenced answers bypass this parser.
 */
internal fun parseLivePaperAnswer(raw: String): LivePaperAnswerSpec {
    val lines = raw.replace("\r\n", "\n").replace('\r', '\n').lines()
    val leading = mutableListOf<String>()
    val bullets = mutableListOf<String>()
    val trailing = mutableListOf<String>()
    var seenBullet = false
    val bulletPrefixes = listOf("- ", "\u2022 ", "* ", "\u00B7 ", "\u2013 ", "\u2014 ")
    val numbered = Regex("^\\d+[.\\u3001)]\\s*")
    for (rawLine in lines) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        val prefix = bulletPrefixes.firstOrNull { line.startsWith(it) }
        val numberMatch = if (prefix == null) numbered.find(line)?.takeIf { it.value.length < line.length } else null
        when {
            prefix != null -> {
                seenBullet = true
                bullets += line.removePrefix(prefix).trim()
            }
            numberMatch != null -> {
                seenBullet = true
                bullets += line.removeRange(numberMatch.range).trim()
            }
            seenBullet -> trailing += line
            else -> leading += line
        }
    }
    val conclusion = leading.firstOrNull().orEmpty()
    val extraLeading = leading.drop(1).joinToString("\n").trim()
    val trailingProse = listOf(extraLeading, trailing.joinToString("\n").trim())
        .filter { it.isNotBlank() }
        .joinToString("\n\n")
    return LivePaperAnswerSpec(
        conclusion = conclusion,
        bullets = bullets.filter { it.isNotBlank() },
        trailingProse = trailingProse,
    )
}

@Composable
internal fun SchemeBLivePaperAnswer(
    text: String,
    modifier: Modifier = Modifier,
) {
    val paper = livePaperColors()
    val answerFontScale = JomiDisplayPrefs.answerFontScale(jomiDisplaySettings().font)
    if (text.contains("```")) {
        SchemeBFormattedAnswer(text = text, modifier = modifier)
        return
    }
    val spec = remember(text) { parseLivePaperAnswer(text) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (spec.conclusion.isNotBlank()) {
            Text(
                text = spec.conclusion,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 19.5.sp * answerFontScale,
                    lineHeight = 31.sp * answerFontScale,
                ),
                fontWeight = FontWeight.Bold,
                color = paper.ink,
            )
        }
        if (spec.bullets.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                spec.bullets.forEach { point ->
                    SchemeBLivePaperBullet(text = point)
                }
            }
        }
        if (spec.trailingProse.isNotBlank()) {
            Text(
                text = spec.trailingProse,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 18.sp * answerFontScale,
                    lineHeight = 29.sp * answerFontScale,
                ),
                color = paper.inkSecondary,
            )
        }
    }
}

@Composable
private fun SchemeBLivePaperBullet(
    text: String,
    modifier: Modifier = Modifier,
) {
    val paper = livePaperColors()
    val answerFontScale = JomiDisplayPrefs.answerFontScale(jomiDisplaySettings().font)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(paper.blue.copy(alpha = 0.72f), RoundedCornerShape(2.dp)),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontSize = 18.sp * answerFontScale,
                lineHeight = 29.sp * answerFontScale,
            ),
            color = paper.ink,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SchemeBLiveDrawerRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val paper = livePaperColors()
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = paper.inkSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = paper.ink,
            modifier = Modifier.weight(1.4f),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun SchemeBLiveInfoDrawer(
    session: InterviewState,
    audioStatus: String,
    transcriptStatus: String,
    speechRouteState: SpeechCollaborationState,
    paper: LivePaperColors,
    modifier: Modifier = Modifier,
) {
    val knowledgeText = session.localKnowledgeStatus.ifBlank {
        stringResource(R.string.ui_b_live_drawer_knowledge_off)
    }
    val knowledgeSources = localKnowledgeSourceDisplayEntries(session.localKnowledgeSources)
    val audioRouteText = audioStatus.ifBlank { stringResource(R.string.status_not_configured) }
    val localMicText = session.localMicTriggerStatus.ifBlank {
        stringResource(R.string.live_trigger_local_mic_off)
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = paper.surface.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, paper.hairline),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SchemeBLiveDrawerRow(
                label = stringResource(R.string.ui_b_live_drawer_knowledge),
                value = knowledgeText,
            )
            if (session.remoteQuestionStatus.isNotBlank()) {
                Text(
                    text = runtimeMessage(session.remoteQuestionStatus),
                    style = MaterialTheme.typography.labelSmall,
                    color = paper.inkMuted,
                )
            }
            if (knowledgeSources.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.local_kb_live_sources_title),
                    style = MaterialTheme.typography.labelSmall,
                    color = paper.inkMuted,
                )
                knowledgeSources.forEach { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = paper.inkMuted,
                    )
                }
            }
            HorizontalDivider(color = paper.hairline)
            SchemeBLiveDrawerRow(
                label = stringResource(R.string.ui_b_live_drawer_audio_route),
                value = audioRouteText,
            )
            Text(
                text = transcriptStatus,
                style = MaterialTheme.typography.labelSmall,
                color = paper.inkMuted,
            )
            if (speechRouteState.mode == SpeechRouteMode.SMART_HYBRID ||
                speechRouteState.mode == SpeechRouteMode.DUAL_COMPARE ||
                speechRouteState.fallbackNotice.isNotBlank()
            ) {
                val modeLabel = speechRouteState.providerLabel.ifBlank {
                    stringResource(
                        when (speechRouteState.mode) {
                            SpeechRouteMode.SMART_HYBRID -> R.string.speech_route_smart
                            SpeechRouteMode.DUAL_COMPARE -> R.string.speech_route_dual
                            SpeechRouteMode.LOCAL_ONLY -> R.string.speech_route_local
                            SpeechRouteMode.ONLINE_ONLY -> R.string.speech_route_online
                        },
                    )
                }
                Text(
                    text = stringResource(R.string.speech_route_live_title) + " \u00B7 " + modeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = paper.inkSecondary,
                )
                if (speechRouteState.fallbackNotice.isNotBlank()) {
                    Text(
                        text = speechRouteState.fallbackNotice,
                        style = MaterialTheme.typography.labelSmall,
                        color = paper.amber,
                    )
                }
                val latestComparison = speechRouteState.comparisons.lastOrNull()
                if (latestComparison != null) {
                    Text(
                        text = stringResource(R.string.speech_route_local_label) + ": " +
                            latestComparison.localText.ifBlank { "-" },
                        style = MaterialTheme.typography.labelSmall,
                        color = paper.inkMuted,
                    )
                    if (latestComparison.onlineText.isNotBlank()) {
                        Text(
                            text = stringResource(R.string.speech_route_online_label) + ": " + latestComparison.onlineText,
                            style = MaterialTheme.typography.labelSmall,
                            color = paper.inkMuted,
                        )
                    }
                    Text(
                        text = stringResource(R.string.speech_route_selected_label) + ": " +
                            latestComparison.selectedText.ifBlank { "-" } +
                            if (latestComparison.notice.isNotBlank()) " \u00B7 " + latestComparison.notice else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = paper.inkSecondary,
                    )
                }
            }
            HorizontalDivider(color = paper.hairline)
            SchemeBLiveDrawerRow(
                label = stringResource(R.string.ui_b_live_drawer_local_mic),
                value = localMicText,
            )
            Text(
                text = stringResource(R.string.ui_b_live_drawer_local_mic_avoid),
                style = MaterialTheme.typography.labelSmall,
                color = paper.inkSecondary,
            )
            if (session.spokenTriggerStatus.isNotBlank()) {
                Text(
                    text = session.spokenTriggerStatus,
                    style = MaterialTheme.typography.labelSmall,
                    color = paper.blue,
                )
            }
        }
    }
}

@Composable
internal fun SchemeBLiveSmartDock(
    generating: Boolean,
    pauseAction: LiveCompactPauseAction,
    primaryLabel: String,
    primaryContentDescription: String,
    onPrimaryClick: () -> Unit,
    pauseContentDescription: String,
    onPauseOrResumeClick: () -> Unit,
    manualContentDescription: String,
    onManualQuestionClick: () -> Unit,
    stopAssistContentDescription: String,
    onStopAssistClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val paper = livePaperColors()
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val liveLayout = remember(configuration.screenWidthDp, density.fontScale, configuration.screenHeightDp) {
        liveAdaptiveLayoutFor(
            screenWidthDp = configuration.screenWidthDp,
            fontScale = density.fontScale,
            screenHeightDp = configuration.screenHeightDp,
        )
    }
    val primaryAction = liveSmartPrimaryAction(generating)
    val primaryBrush = if (primaryAction == LiveSmartPrimaryAction.STOP_GENERATING) {
        Brush.verticalGradient(listOf(paper.amber, paper.amber.copy(alpha = 0.88f)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFF2196FF), paper.blue))
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = paper.surface.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, paper.hairline),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(LIVE_DOCK_HEIGHT_DP.dp)
                .padding(horizontal = liveLayout.dockInnerHorizontalPaddingDp.dp),
            horizontalArrangement = Arrangement.spacedBy(liveLayout.dockSpacingDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SchemeBLiveDockCircleButton(
                label = pauseContentDescription,
                background = paper.subtle,
                onClick = onPauseOrResumeClick,
            ) { tint ->
                when (pauseAction) {
                    LiveCompactPauseAction.PAUSE -> SchemeBPauseBarsIcon(tint = tint, size = 18.dp)
                    LiveCompactPauseAction.CANCEL_START -> SchemeBCloseIcon(tint = tint, size = 18.dp)
                    LiveCompactPauseAction.RESUME -> SchemeBPlayIcon(tint = tint, size = 18.dp)
                }
            }
            SchemeBLiveDockCircleButton(
                label = manualContentDescription,
                background = paper.subtle,
                onClick = onManualQuestionClick,
            ) { tint ->
                SchemeBEditIcon(tint = tint, size = 18.dp)
            }
            SchemeBLiveDockCircleButton(
                label = stopAssistContentDescription,
                background = paper.dangerSoft,
                onClick = onStopAssistClick,
                tint = paper.danger,
            ) { tint ->
                SchemeBStopAssistIcon(tint = tint, size = 18.dp)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(LIVE_TOUCH_TARGET_DP.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(primaryBrush)
                    .border(1.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button, onClick = onPrimaryClick)
                    .semantics { contentDescription = primaryContentDescription },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (primaryAction == LiveSmartPrimaryAction.STOP_GENERATING) {
                        SchemeBStopSquareIcon(
                            tint = Color.White,
                            size = 13.dp,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    } else {
                        SchemeBLightningIcon(
                            tint = Color.White,
                            size = 14.dp,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                    Text(
                        text = primaryLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
            }
        }
    }
}

@Composable
private fun SchemeBLiveDockCircleButton(
    label: String,
    background: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    icon: @Composable (Color) -> Unit,
) {
    val resolvedTint = tint ?: livePaperColors().inkSecondary
    Box(
        modifier = modifier
            .size(LIVE_DOCK_CIRCLE_TOUCH_DP.dp)
            .clip(CircleShape)
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(modifier = Modifier.clearAndSetSemantics {}) {
            icon(resolvedTint)
        }
    }
}

@Composable
internal fun SkippedSelfRecoveryCard(
    candidates: List<SkippedSelfCandidate>,
    overflowCount: Int,
    onConfirmItem: (Long) -> Unit,
    onDismissItem: (Long) -> Unit,
    onDismissAll: () -> Unit,
) {
    val palette = schemeBColors()
    var expanded by rememberSaveable { mutableStateOf(false) }
    val ordered = candidates.asReversed()
    val visibleItems = if (expanded || ordered.size <= 2) ordered else ordered.take(2)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = palette.semanticWarningBg,
        border = BorderStroke(1.dp, palette.semanticWarningBorder),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.voiceprint_skipped_self_list_title, candidates.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.semanticWarning,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onDismissAll,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.voiceprint_skipped_self_dismiss_all),
                        color = palette.inkSecondary,
                    )
                }
            }

            Text(
                text = stringResource(R.string.voiceprint_skipped_self_privacy_hint),
                style = MaterialTheme.typography.labelSmall,
                color = palette.inkSecondary,
            )

            if (overflowCount > 0) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    color = palette.semanticDangerBg,
                    border = BorderStroke(1.dp, palette.semanticDangerBorder),
                ) {
                    Text(
                        text = stringResource(
                            R.string.voiceprint_skipped_self_overflow_warning,
                            candidates.size,
                            QuestionQueue.MAX_SKIPPED_SELF_RECOVERY,
                            overflowCount,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.semanticDangerInk,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }

            visibleItems.forEachIndexed { idx, item ->
                if (idx > 0) {
                    HorizontalDivider(color = palette.borderHairline)
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = item.correctedText,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkPrimary,
                    )
                    SchemeBResponsiveTwoButtons(
                        first = { mod ->
                            JomiSecondaryButton(
                                text = stringResource(R.string.voiceprint_skipped_self_confirm),
                                irisTint = true,
                                onClick = { onConfirmItem(item.finalIndex) },
                                modifier = mod,
                            )
                        },
                        second = { mod ->
                            JomiSecondaryButton(
                                text = stringResource(R.string.voiceprint_skipped_self_dismiss),
                                onClick = { onDismissItem(item.finalIndex) },
                                modifier = mod,
                            )
                        },
                    )
                }
            }

            if (ordered.size > 2) {
                TextButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (expanded) R.string.voiceprint_skipped_self_collapse_list
                            else R.string.voiceprint_skipped_self_expand_list,
                            ordered.size,
                        ),
                        color = palette.accentIris,
                    )
                }
            }
        }
    }
}

@Composable
private fun NoticeSurface(text: String) {
    val palette = schemeBColors()
    Surface(
        color = palette.accentIrisSoft,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, palette.accentIrisBorder),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(14.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = palette.inkPrimary,
        )
    }
}

@Composable
internal fun LiveHistorySaveAlertCard(
    session: InterviewState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = schemeBColors()
    val isRestoreBlocked = session.liveHistorySaveStatus == LiveHistorySaveStatus.RESTORE_BLOCKED
    val count = session.unsavedHistoryTurnCount.coerceAtLeast(1)
    val transcriptOnlyFailed = !isRestoreBlocked &&
        session.unsavedTranscriptEntryCount > 0 &&
        session.unsavedTranscriptEntryCount == session.unsavedHistoryTurnCount
    val title = when {
        isRestoreBlocked -> stringResource(R.string.history_live_restore_blocked_title, count)
        transcriptOnlyFailed -> stringResource(R.string.history_live_transcript_save_failed_title, count)
        else -> stringResource(R.string.history_live_save_failed_title, count)
    }
    val body = when {
        !isRestoreBlocked -> stringResource(R.string.history_live_save_failed_body)
        session.unsavedHistoryCanRetrySave -> stringResource(R.string.history_live_restore_blocked_retry_save_body)
        else -> stringResource(R.string.history_live_restore_blocked_recover_only_body)
    }
    val actionLabel = when {
        !isRestoreBlocked -> stringResource(R.string.history_live_action_retry_save)
        session.unsavedHistoryCanRetrySave -> stringResource(R.string.history_live_action_retry_restore_and_save)
        else -> stringResource(R.string.history_action_retry_restore_recovery)
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(14.dp),
        color = palette.semanticDangerBg,
        border = BorderStroke(1.dp, palette.semanticDangerBorder),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = palette.semanticDangerInk,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = palette.semanticDangerInk,
            )
            if (session.liveHistorySaveError.isNotBlank()) {
                Text(
                    text = session.liveHistorySaveError,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.semanticDangerInk,
                )
            }
            JomiSecondaryButton(
                text = actionLabel,
                onClick = onRetry,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun LiveTranscriptOverflowBannerCard(
    session: InterviewState,
    modifier: Modifier = Modifier,
) {
    val palette = schemeBColors()
    val dropped = session.droppedTranscriptEntryCount.coerceAtLeast(1)
    val upstream = session.droppedUpstreamTranscriptCount
    val retryQueue = session.droppedRetryQueueTranscriptCount
    val localizedDetail = when {
        upstream > 0 && retryQueue > 0 -> stringResource(
            R.string.history_live_transcript_overflow_detail_mixed,
            TranscriptStore.MAX_QUEUED_TIMELINE_EVENTS,
            HistoryLimits.MAX_TIMELINE_ENTRIES_PER_SESSION,
            upstream,
            retryQueue,
            dropped,
        )
        upstream > 0 -> stringResource(
            R.string.history_live_transcript_overflow_detail_upstream,
            TranscriptStore.MAX_QUEUED_TIMELINE_EVENTS,
            upstream,
        )
        retryQueue > 0 -> stringResource(
            R.string.history_live_transcript_overflow_detail_retry_queue,
            HistoryLimits.MAX_TIMELINE_ENTRIES_PER_SESSION,
            retryQueue,
        )
        else -> session.transcriptOverflowWarning
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(14.dp),
        color = palette.semanticDangerBg,
        border = BorderStroke(1.dp, palette.semanticDangerBorder),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.history_live_transcript_overflow_title, dropped),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = palette.semanticDangerInk,
            )
            Text(
                text = stringResource(R.string.history_live_transcript_overflow_body),
                style = MaterialTheme.typography.bodySmall,
                color = palette.semanticDangerInk,
            )
            if (localizedDetail.isNotBlank()) {
                Text(
                    text = localizedDetail,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.semanticDangerInk,
                )
            }
        }
    }
}

@Composable
internal fun BilingualChineseReferenceCard(
    chineseAnswer: String,
    status: BilingualTranslationStatus,
    errorDetail: String = "",
    modifier: Modifier = Modifier,
) {
    val paper = livePaperColors()
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = paper.surface.copy(alpha = 0.82f),
        border = BorderStroke(1.dp, paper.hairline),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.bil_section_chinese_reference),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = paper.blue,
            )
            if (chineseAnswer.isNotBlank()) {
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
                            .background(paper.blue.copy(alpha = 0.78f), RoundedCornerShape(1.dp)),
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        SchemeBFormattedAnswer(text = chineseAnswer)
                    }
                }
            }
            if (status == BilingualTranslationStatus.STREAMING) {
                Text(
                    text = stringResource(R.string.bil_translation_streaming),
                    style = MaterialTheme.typography.labelSmall,
                    color = paper.blue,
                )
            } else if (status == BilingualTranslationStatus.FAILED) {
                Text(
                    text = stringResource(R.string.bil_translation_failed_non_blocking),
                    style = MaterialTheme.typography.labelSmall,
                    color = paper.inkMuted,
                )
                if (errorDetail.isNotBlank()) {
                    Text(
                        text = runtimeMessage(errorDetail),
                        style = MaterialTheme.typography.labelSmall,
                        color = paper.inkMuted,
                    )
                }
            }
        }
    }
}
