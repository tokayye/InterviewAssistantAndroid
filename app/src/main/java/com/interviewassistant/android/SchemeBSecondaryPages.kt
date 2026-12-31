package com.interviewassistant.android

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Scheme B Secondary Subpage: Session Materials, Resume, JD / OCR, and Project Library (02-materials-ocr).
 */
@Composable
internal fun SchemeBMaterialsSubPage(
    session: InterviewState,
    projects: ProjectLibraryState,
    interview: InterviewViewModel,
    offlineModelInstalled: Boolean,
    importResume: () -> Unit,
    importJdImages: () -> Unit,
    importProject: () -> Unit,
    summarizeProject: (String) -> Unit,
    removeProject: (String) -> Unit,
    onPreviewResume: (String) -> Unit,
    onSummaryResume: (String) -> Unit,
    onRemoveResume: (String) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val palette = schemeBColors()
    var previewProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var showProjectSummary by rememberSaveable { mutableStateOf(false) }
    var removeProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var resumeExpanded by rememberSaveable { mutableStateOf(false) }
    var jdExpanded by rememberSaveable { mutableStateOf(false) }
    var projectsExpanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = resumeExpanded || jdExpanded || projectsExpanded) {
        resumeExpanded = false
        jdExpanded = false
        projectsExpanded = false
    }

    projects.documents.firstOrNull { it.id == previewProjectId }?.let { document ->
        AlertDialog(
            onDismissRequest = { previewProjectId = null },
            title = { Text(if (showProjectSummary) stringResource(R.string.dialog_project_summary_title) else document.name) },
            text = {
                Text(
                    text = if (showProjectSummary) document.aiSummary else document.text,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { previewProjectId = null }) {
                    Text(stringResource(R.string.action_done))
                }
            },
        )
    }
    projects.documents.firstOrNull { it.id == removeProjectId }?.let { document ->
        AlertDialog(
            onDismissRequest = { removeProjectId = null },
            title = { Text(stringResource(R.string.dialog_remove_item_title, document.name)) },
            confirmButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        removeProject(document.id)
                        removeProjectId = null
                    },
                ) {
                    Text(stringResource(R.string.action_remove), color = palette.semanticDangerInk)
                }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { removeProjectId = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .jomiLiquidBackground()
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SchemeBSubPageTopBar(
            title = stringResource(R.string.ui_b_materials_page_title),
            backLabel = stringResource(R.string.tab_prepare),
            onBack = onBack,
            trailing = {
                TextButton(
                    onClick = {
                        interview.loadSample()
                        interview.setQuestion("")
                    },
                    enabled = !session.autoAssist,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.ui_b_materials_sample_action), color = palette.accentIris)
                }
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            JomiGlassCard(
                modifier = Modifier.fillMaxWidth(),
                containerColor = palette.accentIrisSoft,
                borderColor = palette.accentIrisBorder,
                shadowElevation = 0.dp,
            ) {
                Text(
                    text = stringResource(R.string.ui_b_materials_local_banner),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.accentIris,
                )
            }

            if (!offlineModelInstalled) {
                Text(
                    text = stringResource(R.string.ui_b_materials_no_offline_model_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
            }

            // Resume card (compact summary by default; expand to manage or import)
            val selectedResume = session.resumes.firstOrNull { it.id == session.selectedResumeId }
                ?: session.resumes.firstOrNull()
            val resumeSubtitle = if (selectedResume == null) {
                stringResource(R.string.ui_b_materials_resume_empty_summary)
            } else {
                stringResource(
                    R.string.ui_b_materials_resume_summary,
                    selectedResume.name,
                    session.resumes.size,
                )
            }
            SchemeBCollapsibleCard(
                title = stringResource(R.string.ui_b_materials_resume_card_title),
                subtitle = resumeSubtitle,
                expanded = resumeExpanded,
                onToggle = { resumeExpanded = !resumeExpanded },
                trailing = {
                    JomiTag(
                        text = stringResource(R.string.ui_b_materials_resume_formats_badge),
                    )
                },
            ) {
                if (session.resumes.isEmpty()) {
                    Text(
                        text = stringResource(R.string.hint_resume_formats),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkSecondary,
                    )
                }
                session.resumes.forEach { document ->
                    val isSelected = document.id == session.selectedResumeId
                    JomiGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = if (isSelected) palette.accentIrisSoft else JomiLiquidTokens.LightGlass,
                        borderColor = if (isSelected) palette.accentIrisBorder else JomiLiquidTokens.LightRim,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        shadowElevation = 0.dp,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = document.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.inkPrimary,
                                    )
                                    val metaParts = buildList {
                                        if (isSelected) add(stringResource(R.string.ui_b_materials_resume_active_meta))
                                        if (document.aiSummary.isNotBlank()) add(stringResource(R.string.ui_b_materials_resume_has_summary))
                                    }
                                    if (metaParts.isNotEmpty()) {
                                        Text(
                                            text = metaParts.joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.inkSecondary,
                                        )
                                    }
                                }
                            }

                            SchemeBResponsiveTwoButtons(
                                first = { mod ->
                                    JomiSecondaryButton(
                                        text = stringResource(
                                            if (document.aiSummary.isNotBlank()) R.string.action_view_summary
                                            else R.string.action_preview,
                                        ),
                                        irisTint = true,
                                        onClick = {
                                            if (document.aiSummary.isNotBlank()) onSummaryResume(document.id)
                                            else onPreviewResume(document.id)
                                        },
                                        modifier = mod,
                                    )
                                },
                                second = { mod ->
                                    JomiSecondaryButton(
                                        text = stringResource(
                                            if (isSelected) R.string.action_preview
                                            else R.string.action_select_resume,
                                        ),
                                        enabled = isSelected || !session.autoAssist,
                                        onClick = {
                                            if (isSelected) onPreviewResume(document.id)
                                            else interview.selectResume(document.id)
                                        },
                                        modifier = mod,
                                    )
                                },
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                TextButton(
                                    onClick = { interview.summarizeResume(document.id) },
                                    enabled = session.resumeAiId == null && !session.autoAssist,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        stringResource(
                                            when {
                                                session.resumeAiId == document.id -> R.string.status_summarizing_resume
                                                document.aiSummary.isBlank() -> R.string.action_generate_ai_summary
                                                else -> R.string.action_regenerate_summary
                                            },
                                        ),
                                    )
                                }
                                TextButton(
                                    onClick = { onRemoveResume(document.id) },
                                    enabled = !session.autoAssist && !session.importingResume,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.action_remove), color = palette.semanticDangerInk)
                                }
                            }
                        }
                    }
                }
                if (session.resumeAiError.isNotBlank()) {
                    Text(
                        text = runtimeMessage(session.resumeAiError),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.semanticDangerInk,
                    )
                }
                JomiSecondaryButton(
                    text = stringResource(
                        if (session.importingResume) R.string.status_importing_resume
                        else R.string.ui_b_materials_import_resume_cta,
                    ),
                    enabled = !session.importingResume && !session.autoAssist,
                    onClick = importResume,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // JD & OCR card (compact summary by default; expand to edit or recognize screenshots)
            val jdSubtitle = if (session.jd.isBlank()) {
                stringResource(R.string.ui_b_materials_jd_summary_empty)
            } else {
                stringResource(R.string.ui_b_materials_jd_summary_filled, session.jd.length)
            }
            SchemeBCollapsibleCard(
                title = stringResource(R.string.ui_b_materials_jd_card_title),
                subtitle = jdSubtitle,
                expanded = jdExpanded,
                onToggle = { jdExpanded = !jdExpanded },
                trailing = {
                    SchemeBStatusPill(
                        label = stringResource(R.string.ui_b_materials_jd_offline_badge),
                        tone = SchemeBStatusTone.SUCCESS,
                    )
                },
            ) {
                OutlinedTextField(
                    value = session.jd,
                    onValueChange = interview::setJd,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.label_job_description)) },
                    minLines = 4,
                    maxLines = 8,
                    supportingText = { Text(stringResource(R.string.ui_b_materials_jd_keep_old_hint)) },
                )
                JomiPrimaryButton(
                    text = stringResource(R.string.action_recognize_from_screenshots),
                    enabled = !session.autoAssist && session.jdOcr is JdOcrState.Hidden,
                    onClick = importJdImages,
                )
                Text(
                    text = stringResource(R.string.ui_b_materials_jd_ocr_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
            }

            // Project library card
            SchemeBCollapsibleCard(
                title = stringResource(R.string.ui_b_materials_projects_count_title, projects.documents.size),
                subtitle = stringResource(R.string.ui_b_materials_projects_local_hint),
                expanded = projectsExpanded,
                onToggle = { projectsExpanded = !projectsExpanded },
            ) {
                if (projects.notice.isNotBlank()) {
                    Text(
                        text = runtimeMessage(projects.notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.accentIris,
                    )
                }
                projects.documents.forEach { document ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = palette.surfaceSubtle,
                        border = BorderStroke(1.dp, palette.borderHairline),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = document.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.inkPrimary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(
                                    onClick = { showProjectSummary = false; previewProjectId = document.id },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.action_preview))
                                }
                                if (document.aiSummary.isNotBlank()) {
                                    TextButton(
                                        onClick = { showProjectSummary = true; previewProjectId = document.id },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text(stringResource(R.string.action_view_summary))
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(
                                    onClick = { summarizeProject(document.id) },
                                    enabled = !session.autoAssist && !projects.busy,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        stringResource(
                                            if (document.aiSummary.isBlank()) R.string.action_generate_project_summary
                                            else R.string.action_regenerate_summary,
                                        ),
                                    )
                                }
                                TextButton(
                                    onClick = { removeProjectId = document.id },
                                    enabled = !session.autoAssist && !projects.busy,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.action_remove), color = palette.semanticDangerInk)
                                }
                            }
                        }
                    }
                }
                JomiSecondaryButton(
                    text = stringResource(R.string.action_import_project),
                    enabled = !session.autoAssist && !projects.busy,
                    onClick = importProject,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/**
 * Scheme B Secondary Subpage: System Permissions, Wireless ADB Diagnostics & Recovery,
 * Shizuku/Media Fallback, and Offline ASR Model (S01).
 */
@Composable
internal fun SchemeBCaptureDiagnosticsSubPage(
    capture: CaptureState,
    audioSource: String,
    phoneSource: String,
    assistStarting: Boolean,
    autoAssist: Boolean,
    modelStore: OfflineAsrModelStore,
    localAsrSelected: Boolean,
    selectLocalAsr: () -> Unit,
    choosePhoneSource: (String) -> Unit,
    onClearMediaSource: () -> Unit,
    onSelectMediaSource: () -> Unit,
    connectPhoneCapture: () -> Unit,
    stopCapture: () -> Unit,
    shizukuStatus: () -> String,
    openShizuku: () -> Unit,
    openShizukuGuide: () -> Unit,
    requestShizukuPermission: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    embeddedControls: @Composable () -> Unit,
    onBack: () -> Unit,
    onOpenLanguageAndLink: (() -> Unit)? = null,
) {
    BackHandler(onBack = onBack)
    val palette = schemeBColors()
    val context = LocalContext.current
    val hasMic = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val hasNotif = if (Build.VERSION.SDK_INT >= 33) {
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else true
    val hasOverlay = OverlayPermissionHelper.canDrawOverlays(context)
    val diagnostics = (context.applicationContext as InterviewApplication).liveDiagnostics
    val diagScope = rememberCoroutineScope()
    var diagSnapshot by remember { mutableStateOf(diagnostics.snapshot()) }
    var showStartDiagConfirm by remember { mutableStateOf(false) }
    var showDeleteDiagConfirm by remember { mutableStateOf(false) }
    var diagLocalBusy by remember { mutableStateOf(false) }
    val diagBusy = diagLocalBusy || diagSnapshot.busy || diagSnapshot.recovering || diagSnapshot.finalizing
    var diagActionError by remember { mutableStateOf("") }
    var playingSegment by remember { mutableStateOf<String?>(null) }
    var localPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var permissionsExpanded by rememberSaveable { mutableStateOf(false) }
    var adbExpanded by rememberSaveable { mutableStateOf(false) }
    var modelExpanded by rememberSaveable { mutableStateOf(false) }
    var mediaExpanded by rememberSaveable { mutableStateOf(false) }
    var diagRecExpanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(
        enabled = permissionsExpanded || adbExpanded || modelExpanded || mediaExpanded || diagRecExpanded,
    ) {
        permissionsExpanded = false
        adbExpanded = false
        modelExpanded = false
        mediaExpanded = false
        diagRecExpanded = false
    }
    // Shared recorder busy/finalizing state survives page recreation, and continued polling refreshes
    // export readiness after a service-initiated asynchronous stop finishes flushing to disk.
    LaunchedEffect(diagnostics) {
        while (true) {
            diagSnapshot = diagnostics.snapshot()
            delay(400)
        }
    }
    DisposableEffect(Unit) {
        onDispose { runCatching { localPlayer?.release() } }
    }
    val exportDiagLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null && !diagBusy) {
            diagLocalBusy = true
            diagScope.launch {
                try {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            check(!diagnostics.isRecording()) { "still recording" }
                            context.contentResolver.openOutputStream(uri)?.use { output -> diagnostics.exportZip(output) }
                                ?: error("no output stream")
                        }.isSuccess
                    }
                    diagSnapshot = diagnostics.snapshot()
                    diagActionError = if (ok) "" else context.getString(R.string.diag_rec_export_failed)
                    Toast.makeText(context, context.getString(if (ok) R.string.diag_rec_export_done else R.string.diag_rec_export_failed), Toast.LENGTH_SHORT).show()
                } finally {
                    diagLocalBusy = false
                    diagSnapshot = diagnostics.snapshot()
                }
            }
        }
    }
    if (showStartDiagConfirm) {
        AlertDialog(
            onDismissRequest = { showStartDiagConfirm = false },
            title = { Text(stringResource(R.string.diag_rec_start_confirm_title)) },
            text = { Text(stringResource(R.string.diag_rec_start_confirm_body)) },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), enabled = !diagBusy, onClick = {
                    showStartDiagConfirm = false
                    if (capture.running && !diagBusy) {
                        diagLocalBusy = true
                        diagScope.launch {
                            try {
                                val started = withContext(Dispatchers.IO) {
                                    runCatching { diagnostics.start(capture.source.ifBlank { "MEDIA" }) }.getOrDefault(false)
                                }
                                diagSnapshot = diagnostics.snapshot()
                                diagActionError = if (started) "" else context.getString(R.string.diag_rec_start_failed)
                                if (!started) {
                                    Toast.makeText(context, context.getString(R.string.diag_rec_start_failed), Toast.LENGTH_SHORT).show()
                                }
                            } finally {
                                diagLocalBusy = false
                                diagSnapshot = diagnostics.snapshot()
                            }
                        }
                    }
                }) { Text(stringResource(R.string.diag_rec_start)) }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { showStartDiagConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
    if (showDeleteDiagConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteDiagConfirm = false },
            title = { Text(stringResource(R.string.diag_rec_delete_confirm_title)) },
            text = { Text(stringResource(R.string.diag_rec_delete_confirm_body)) },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), enabled = !diagBusy, onClick = {
                    showDeleteDiagConfirm = false
                    if (!diagBusy) {
                        diagLocalBusy = true
                        runCatching { localPlayer?.release() }
                        localPlayer = null
                        playingSegment = null
                        diagScope.launch {
                            try {
                                val removed = withContext(Dispatchers.IO) {
                                    runCatching { diagnostics.deleteAll() }.getOrDefault(false)
                                }
                                diagSnapshot = diagnostics.snapshot()
                                diagActionError = if (removed) "" else context.getString(R.string.diag_rec_delete_failed)
                                Toast.makeText(context, context.getString(if (removed) R.string.diag_rec_delete_done else R.string.diag_rec_delete_failed), Toast.LENGTH_SHORT).show()
                            } finally {
                                diagLocalBusy = false
                                diagSnapshot = diagnostics.snapshot()
                            }
                        }
                    }
                }) { Text(stringResource(R.string.diag_rec_delete), color = palette.semanticDangerInk) }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { showDeleteDiagConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .jomiLiquidBackground()
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SchemeBSubPageTopBar(
            title = stringResource(R.string.ui_b_diag_page_title),
            backLabel = stringResource(R.string.tab_prepare),
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (onOpenLanguageAndLink != null) {
                SchemeBCard {
                    SchemeBNavigationRow(
                        title = stringResource(R.string.capture_language_row_title),
                        subtitle = stringResource(R.string.capture_language_row_summary),
                        onClick = onOpenLanguageAndLink,
                    )
                }
            }
            // 1. System permissions (runtime single-state per permission)
            val grantedPermissionCount = listOf(hasMic, hasNotif, hasOverlay).count { it }
            SchemeBCollapsibleCard(
                title = stringResource(R.string.ui_b_diag_permissions_title),
                subtitle = stringResource(
                    R.string.ui_b_diag_permissions_summary,
                    grantedPermissionCount,
                    3,
                ),
                expanded = permissionsExpanded,
                onToggle = { permissionsExpanded = !permissionsExpanded },
            ) {
                PermissionRow(
                    title = stringResource(R.string.ui_b_perm_mic_title),
                    granted = hasMic,
                    actionLabel = stringResource(R.string.ui_b_perm_action_grant),
                    onAction = onRequestMicPermission,
                )
                HorizontalDivider(color = palette.borderHairline)
                PermissionRow(
                    title = stringResource(R.string.ui_b_perm_notif_title),
                    granted = hasNotif,
                    actionLabel = stringResource(R.string.ui_b_perm_action_settings),
                    onAction = onOpenNotificationSettings,
                )
                HorizontalDivider(color = palette.borderHairline)
                PermissionRow(
                    title = stringResource(R.string.ui_b_perm_overlay_title),
                    granted = hasOverlay,
                    actionLabel = stringResource(R.string.ui_b_perm_action_settings),
                    onAction = onOpenOverlaySettings,
                )
                Text(
                    text = stringResource(R.string.ui_b_diag_permissions_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
            }

            // 2. Wireless ADB / Shizuku meeting capture & recovery
            SchemeBCollapsibleCard(
                title = stringResource(R.string.ui_b_diag_adb_title),
                subtitle = if (phoneSource == "BRIDGE") {
                    runtimeMessage(shizukuStatus())
                } else {
                    stringResource(R.string.backend_embedded_adb)
                },
                expanded = adbExpanded,
                onToggle = { adbExpanded = !adbExpanded },
            ) {
                SchemeBSegmentedControl(
                    options = listOf(
                        "EMBEDDED_ADB" to stringResource(R.string.backend_embedded_adb),
                        "BRIDGE" to stringResource(R.string.backend_shizuku),
                    ),
                    selected = if (phoneSource == "BRIDGE") "BRIDGE" else "EMBEDDED_ADB",
                    enabled = !capture.running && !assistStarting,
                    onSelect = {
                        onClearMediaSource()
                        choosePhoneSource(it)
                    },
                )
                if (phoneSource == "EMBEDDED_ADB") {
                    embeddedControls()
                } else {
                    Text(
                        text = stringResource(R.string.shizuku_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkSecondary,
                    )
                    SchemeBResponsiveTwoButtons(
                        first = { mod ->
                            JomiSecondaryButton(
                                text = stringResource(R.string.action_open_shizuku),
                                onClick = openShizuku,
                                modifier = mod,
                            )
                        },
                        second = { mod ->
                            JomiSecondaryButton(
                                text = stringResource(R.string.action_grant_shizuku_shell),
                                irisTint = true,
                                onClick = requestShizukuPermission,
                                modifier = mod,
                            )
                        },
                    )
                    TextButton(onClick = openShizukuGuide, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.action_open_shizuku_guide))
                    }
                }

                JomiPrimaryButton(
                    text = stringResource(R.string.action_capture_meeting_only),
                    enabled = !capture.running && !assistStarting && !autoAssist,
                    onClick = {
                        onClearMediaSource()
                        connectPhoneCapture()
                    },
                )
                if (capture.running && capture.source == phoneSource) {
                    Text(
                        text = stringResource(R.string.status_pcm_metrics, capture.frames, capture.peak),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.semanticSuccess,
                    )
                    SchemeBDangerButton(
                        text = stringResource(R.string.action_stop_capture),
                        onClick = stopCapture,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    text = stringResource(R.string.hint_meeting_capture_limits),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
            }

            // 3. Offline ASR Model (SenseVoiceSmall)
            SchemeBCollapsibleCard(
                title = stringResource(R.string.ui_b_diag_model_title),
                subtitle = stringResource(R.string.ui_b_diag_model_subtitle),
                expanded = modelExpanded,
                onToggle = { modelExpanded = !modelExpanded },
            ) {
                OfflineModelControls(
                    store = modelStore,
                    localSelected = localAsrSelected,
                    selectLocal = selectLocalAsr,
                    allowReplace = true,
                )
            }

            // 4. Standard Media Audio Capture fallback
            SchemeBCollapsibleCard(
                title = stringResource(R.string.section_media_capture_title),
                subtitle = stringResource(R.string.section_media_capture_subtitle),
                expanded = mediaExpanded,
                onToggle = { mediaExpanded = !mediaExpanded },
            ) {
                Text(
                    text = runtimeMessage(capture.message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.inkPrimary,
                )
                if (audioSource == "MEDIA") {
                    TextButton(
                        onClick = onClearMediaSource,
                        enabled = !autoAssist && !assistStarting,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.action_switch_to_meeting_capture))
                    }
                }
                if (!capture.running || (capture.source == "MEDIA" && audioSource != "MEDIA")) {
                    JomiSecondaryButton(
                        text = stringResource(
                            if (capture.running) R.string.action_use_current_media_capture
                            else R.string.action_capture_media_audio,
                        ),
                        enabled = !assistStarting && !autoAssist,
                        onClick = onSelectMediaSource,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    text = stringResource(R.string.hint_media_capture_no_asr),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
            }

            // LIVE-11: explicit, local-only spoken diagnostics (default off, bounded, export/delete/playback)
            SchemeBCollapsibleCard(
                title = stringResource(R.string.diag_rec_title),
                subtitle = if (diagSnapshot.recording) {
                    stringResource(R.string.diag_rec_active)
                } else {
                    stringResource(R.string.diag_rec_collapsed_hint)
                },
                expanded = diagRecExpanded,
                onToggle = { diagRecExpanded = !diagRecExpanded },
            ) {
                Text(
                    text = stringResource(R.string.diag_rec_privacy),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
                Text(
                    text = stringResource(
                        R.string.diag_rec_status,
                        diagSnapshot.segmentCount,
                        diagSnapshot.pcmBytes,
                        diagSnapshot.droppedFrames,
                        diagSnapshot.eventCount,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (diagSnapshot.recording) palette.semanticDanger else palette.inkSecondary,
                )
                if (diagSnapshot.limitReason.isNotBlank()) {
                    Text(
                        text = diagSnapshot.limitReason,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.semanticWarning,
                    )
                }
                if (diagSnapshot.recoveryFailed) {
                    Text(
                        text = stringResource(R.string.diag_rec_recovery_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.semanticDanger,
                    )
                } else if (diagSnapshot.partiallyDeleted) {
                    Text(
                        text = stringResource(R.string.diag_rec_partial_delete),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.semanticWarning,
                    )
                } else if (diagSnapshot.incomplete) {
                    Text(
                        text = stringResource(R.string.diag_rec_incomplete),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.semanticWarning,
                    )
                }
                if (diagActionError.isNotBlank()) {
                    Text(
                        text = diagActionError,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.semanticDanger,
                    )
                }
                if (diagSnapshot.recording) {
                    Text(
                        text = stringResource(R.string.diag_rec_export_requires_stop),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkSecondary,
                    )
                }
                SchemeBResponsiveTwoButtons(
                    first = { mod ->
                        JomiPrimaryButton(
                            text = stringResource(if (diagSnapshot.recording) R.string.diag_rec_stop else R.string.diag_rec_start),
                            enabled = !diagBusy && (diagSnapshot.recording || capture.running),
                            onClick = {
                                if (diagSnapshot.recording) {
                                    if (!diagBusy) {
                                        diagLocalBusy = true
                                        diagScope.launch {
                                            try {
                                                val stopped = withContext(Dispatchers.IO) {
                                                    runCatching { diagnostics.stop("user_stop") }.isSuccess
                                                }
                                                val snapshot = diagnostics.snapshot()
                                                diagSnapshot = snapshot
                                                val ok = stopped && !snapshot.recording && (snapshot.exportReady || snapshot.finalizing)
                                                diagActionError = if (ok) "" else context.getString(R.string.diag_rec_stop_failed)
                                                if (!ok) {
                                                    Toast.makeText(context, context.getString(R.string.diag_rec_stop_failed), Toast.LENGTH_SHORT).show()
                                                }
                                            } finally {
                                                diagLocalBusy = false
                                                diagSnapshot = diagnostics.snapshot()
                                            }
                                        }
                                    }
                                } else {
                                    showStartDiagConfirm = true
                                }
                            },
                            modifier = mod,
                        )
                    },
                    second = { mod ->
                        JomiSecondaryButton(
                            text = stringResource(R.string.diag_rec_export),
                            enabled = !diagBusy && !diagSnapshot.recording && diagSnapshot.exportReady,
                            onClick = {
                                if (!diagBusy && !diagnostics.isRecording() && diagnostics.snapshot().exportReady) {
                                    exportDiagLauncher.launch("live-diagnostics.zip")
                                } else {
                                    diagActionError = context.getString(R.string.diag_rec_export_requires_stop)
                                    diagSnapshot = diagnostics.snapshot()
                                }
                            },
                            modifier = mod,
                        )
                    },
                )
                if (!capture.running && !diagSnapshot.recording) {
                    Text(
                        text = stringResource(R.string.diag_rec_capture_required),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkSecondary,
                    )
                }
                JomiSecondaryButton(
                    text = stringResource(R.string.diag_rec_delete),
                    enabled = !diagBusy && !diagSnapshot.recording && (diagSnapshot.segmentCount > 0 || diagSnapshot.eventCount > 0 || diagSnapshot.sessionDirectory != null),
                    irisTint = false,
                    onClick = { showDeleteDiagConfirm = true },
                    modifier = Modifier.fillMaxWidth(),
                )
                val segments = diagSnapshot.sessionDirectory?.listFiles { file ->
                    file.name.startsWith("segment-") && file.extension == "wav"
                }?.sortedBy { it.name }.orEmpty()
                segments.forEachIndexed { index, file ->
                    TextButton(
                        enabled = !diagBusy && !diagSnapshot.recording,
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            runCatching { localPlayer?.release() }
                            localPlayer = null
                            playingSegment = file.name
                            runCatching {
                                val player = MediaPlayer()
                                player.setDataSource(file.absolutePath)
                                player.setOnCompletionListener { playingSegment = null }
                                player.prepare()
                                player.start()
                                localPlayer = player
                            }.onFailure { playingSegment = null }
                        },
                    ) {
                        Text(
                            text = (if (playingSegment == file.name) "■ " else "▶ ") +
                                "segment-${index + 1} · ${file.length()} B",
                        )
                    }
                }
                diagSnapshot.sessionDirectory?.let { dir ->
                    val eventFile = java.io.File(dir, "events.jsonl")
                    val eventLines = remember(diagSnapshot.eventCount, diagSnapshot.recording) {
                        runCatching { eventFile.readLines().takeLast(12) }.getOrDefault(emptyList())
                    }
                    eventLines.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    val palette = schemeBColors()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = palette.inkPrimary,
            )
            SchemeBStatusPill(
                label = stringResource(if (granted) R.string.ui_b_perm_granted else R.string.ui_b_perm_missing),
                tone = if (granted) SchemeBStatusTone.SUCCESS else SchemeBStatusTone.WARNING,
                icon = { c ->
                    if (granted) SchemeBCheckIcon(c, 13.dp) else SchemeBAlertTriangleIcon(c, 13.dp)
                },
            )
        }
        if (!granted) {
            JomiSecondaryButton(
                text = actionLabel,
                irisTint = true,
                onClick = onAction,
            )
        }
    }
}

/**
 * Scheme B Secondary Subpage: Answer Language & HTTPS Meeting Link.
 */
@Composable
internal fun SchemeBLanguageAndLinkSubPage(
    language: String,
    assistStarting: Boolean,
    installedMeetingApps: Set<MeetingPlatform>,
    changeLanguage: (String) -> Unit,
    openMeetingLink: (String, String?) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var linkText by rememberSaveable { mutableStateOf("") }
    val link = MeetingLink.parse(linkText)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .jomiLiquidBackground()
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SchemeBSubPageTopBar(
            title = stringResource(R.string.ui_b_lang_link_page_title),
            backLabel = stringResource(R.string.tab_prepare),
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            JomiSectionCard(
                title = stringResource(R.string.section_answer_language_title),
                subtitle = stringResource(R.string.section_answer_language_subtitle),
            ) {
                SchemeBSegmentedControl(
                    options = listOf(
                        InterviewLanguageMode.ZH_CN.wireValue to stringResource(R.string.bil_lang_mode_zh),
                        InterviewLanguageMode.EN_US.wireValue to stringResource(R.string.bil_lang_mode_en),
                        InterviewLanguageMode.AUTO.wireValue to stringResource(R.string.bil_lang_mode_auto),
                    ),
                    selected = InterviewLanguageMode.fromWire(language).wireValue,
                    enabled = !assistStarting,
                    onSelect = changeLanguage,
                )
            }

            JomiSectionCard(
                title = stringResource(R.string.section_meeting_link_title),
                subtitle = stringResource(R.string.section_meeting_link_subtitle),
            ) {
                OutlinedTextField(
                    value = linkText,
                    onValueChange = { linkText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.label_https_meeting_link)) },
                    singleLine = true,
                    supportingText = {
                        Text(
                            when {
                                linkText.isBlank() -> stringResource(R.string.meeting_link_hint_empty)
                                link == null -> stringResource(R.string.meeting_link_hint_invalid)
                                link.platform == MeetingPlatform.UNKNOWN -> stringResource(R.string.meeting_link_hint_unknown, link.host)
                                link.platform.packageName in installedMeetingApps.map { it.packageName } ->
                                    stringResource(R.string.meeting_link_hint_installed, runtimeMessage(link.platform.label))
                                else -> stringResource(R.string.meeting_link_hint_not_installed, runtimeMessage(link.platform.label))
                            },
                        )
                    },
                )
                if (link != null && link.platform != MeetingPlatform.UNKNOWN && link.platform.packageName != null) {
                    JomiSecondaryButton(
                        text = stringResource(R.string.action_open_in_platform, runtimeMessage(link.platform.label)),
                        enabled = link.platform in installedMeetingApps,
                        irisTint = true,
                        onClick = { openMeetingLink(linkText.trim(), link.platform.packageName) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                JomiPrimaryButton(
                    text = stringResource(R.string.chooser_meeting_app),
                    enabled = link != null,
                    onClick = { openMeetingLink(linkText.trim(), null) },
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/**
 * Scheme B styled JD OCR Selection / Processing / VisionProcessing / Preview dialogs.
 * Preserves 100% of existing InterviewViewModel OCR & AI Vision handlers and never overwrites JD without confirmation.
 */
@Composable
internal fun SchemeBJdOcrDialogs(
    session: InterviewState,
    interview: InterviewViewModel,
    visible: Boolean = true,
    importJdImages: () -> Unit,
    openVisionSettings: () -> Unit,
) {
    val palette = schemeBColors()
    if (!visible) return
    when (val ocr = session.jdOcr) {
        JdOcrState.Hidden -> Unit
        is JdOcrState.Selection -> AlertDialog(
            onDismissRequest = interview::cancelJdOcr,
            title = { Text(stringResource(R.string.jd_ocr_selection_title)) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.jd_ocr_selection_notice), style = MaterialTheme.typography.bodyMedium)
                    TextButton(
                        onClick = importJdImages,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.action_reselect_screenshots))
                    }
                    ocr.images.forEachIndexed { index, image ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.jd_ocr_image_item, index + 1, runtimeMessage(image.label)),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = { interview.moveJdOcrImage(index, -1) },
                                enabled = index > 0,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.action_move_up))
                            }
                            TextButton(
                                onClick = { interview.moveJdOcrImage(index, 1) },
                                enabled = index < ocr.images.lastIndex,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.action_move_down))
                            }
                        }
                    }
                    if (ocr.error.isNotBlank()) {
                        Text(runtimeMessage(ocr.error), color = palette.semanticDangerInk, style = MaterialTheme.typography.bodySmall)
                    }
                    val credentials = interview.credentials()
                    val aiVisionPrimary = jdImagePrimaryAction(credentials) == JdImagePrimaryAction.AI_VISION
                    val visionUnavailableReason = jdImageVisionUnavailableReason(credentials)
                    Text(
                        text = stringResource(
                            R.string.jd_ocr_current_model,
                            selectedVisionModelLabel(credentials) ?: stringResource(R.string.jd_ocr_model_unselected),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkSecondary,
                    )
                    if (!aiVisionPrimary) {
                        Text(
                            text = when (visionUnavailableReason) {
                                JdImageVisionUnavailableReason.PROVIDER_KEY_MISSING -> stringResource(R.string.jd_ocr_vision_key_missing)
                                JdImageVisionUnavailableReason.MODEL_IMAGE_INPUT_NOT_ENABLED -> stringResource(R.string.jd_ocr_vision_not_enabled)
                                JdImageVisionUnavailableReason.PROTOCOL_UNSUPPORTED -> stringResource(R.string.jd_ocr_vision_protocol_unsupported)
                                null -> ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                        )
                    }
                    TextButton(
                        onClick = openVisionSettings,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.action_open_settings_vision))
                    }
                    Text(
                        text = stringResource(R.string.jd_ocr_long_screenshot_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkSecondary,
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.semanticWarningBg,
                        border = BorderStroke(1.dp, palette.semanticWarningBorder),
                    ) {
                        Text(
                            text = stringResource(R.string.jd_ocr_upload_cost_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.semanticWarning,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            },
            confirmButton = {
                val credentials = interview.credentials()
                val aiVisionPrimary = jdImagePrimaryAction(credentials) == JdImagePrimaryAction.AI_VISION
                val visionUnavailableReason = jdImageVisionUnavailableReason(credentials)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    if (aiVisionPrimary) {
                        JomiPrimaryButton(
                            text = stringResource(R.string.action_ai_vision_organize),
                            enabled = ocr.images.isNotEmpty(),
                            onClick = interview::recognizeJdImagesWithAi,
                        )
                        JomiSecondaryButton(
                            text = stringResource(R.string.action_use_local_ocr_instead),
                            enabled = ocr.images.isNotEmpty(),
                            onClick = interview::recognizeJdImages,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        JomiPrimaryButton(
                            text = stringResource(R.string.action_local_ocr_recognize),
                            enabled = ocr.images.isNotEmpty(),
                            onClick = interview::recognizeJdImages,
                        )
                        JomiSecondaryButton(
                            text = when (visionUnavailableReason) {
                                JdImageVisionUnavailableReason.PROVIDER_KEY_MISSING -> stringResource(R.string.action_ai_vision_need_config)
                                JdImageVisionUnavailableReason.MODEL_IMAGE_INPUT_NOT_ENABLED -> stringResource(R.string.action_ai_vision_need_image_flag)
                                JdImageVisionUnavailableReason.PROTOCOL_UNSUPPORTED -> stringResource(R.string.action_ai_vision_unsupported)
                                null -> stringResource(R.string.action_ai_vision_short)
                            },
                            enabled = false,
                            onClick = interview::recognizeJdImagesWithAi,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    TextButton(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        onClick = interview::cancelJdOcr,
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            },
        )
        is JdOcrState.Processing -> AlertDialog(
            onDismissRequest = interview::cancelJdOcr,
            title = { Text(stringResource(R.string.jd_ocr_processing_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (ocr.totalSlices == 0 || ocr.completedSlices == 0) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.accentIris)
                    } else {
                        LinearProgressIndicator(
                            progress = { ocr.completedSlices.toFloat() / ocr.totalSlices },
                            modifier = Modifier.fillMaxWidth(),
                            color = palette.accentIris,
                        )
                    }
                    Text(
                        when {
                            ocr.totalSlices == 0 -> stringResource(R.string.jd_ocr_reading_images)
                            ocr.completedSlices == 0 -> stringResource(R.string.jd_ocr_loading_first_slice)
                            else -> stringResource(R.string.jd_ocr_progress_slice, ocr.completedSlices, ocr.totalSlices)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(stringResource(R.string.jd_ocr_processing_hint), style = MaterialTheme.typography.bodySmall, color = palette.inkSecondary)
                }
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = interview::cancelJdOcr) {
                    Text(stringResource(R.string.action_cancel_ocr))
                }
            },
        )
        is JdOcrState.VisionProcessing -> AlertDialog(
            onDismissRequest = interview::cancelJdOcr,
            title = { Text(stringResource(R.string.jd_vision_processing_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.jd_vision_provider_label, ocr.providerLabel), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.accentIris)
                    if (ocr.totalSlices == 0 || ocr.completedSlices < ocr.totalSlices) {
                        Text(
                            if (ocr.totalSlices == 0) stringResource(R.string.jd_vision_compressing)
                            else stringResource(R.string.jd_vision_preparing_slice, ocr.completedSlices, ocr.totalSlices),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        Text(
                            if (ocr.output.isBlank()) stringResource(R.string.jd_vision_sending)
                            else stringResource(R.string.jd_vision_receiving),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (ocr.output.isNotBlank()) {
                        Text(
                            text = ocr.output.take(1_200),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .heightIn(max = 160.dp)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                    Text(stringResource(R.string.jd_vision_processing_hint), style = MaterialTheme.typography.bodySmall, color = palette.inkSecondary)
                }
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = interview::cancelJdOcr) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
        is JdOcrState.Preview -> AlertDialog(
            onDismissRequest = interview::cancelJdOcr,
            title = { Text(stringResource(R.string.jd_preview_title)) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(if (ocr.visionResult) R.string.jd_preview_vision_meta else R.string.jd_preview_ocr_meta, ocr.imageCount),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (ocr.aiError.isNotBlank()) {
                        Text(
                            text = if (isJdOutputLimitError(ocr.aiError)) stringResource(R.string.jd_preview_truncated_notice)
                            else runtimeMessage(ocr.aiError),
                            color = palette.semanticDangerInk,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (!ocr.visionResult) {
                        OutlinedTextField(
                            value = ocr.draft,
                            onValueChange = interview::updateJdOcrDraft,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 160.dp, max = 260.dp),
                            label = { Text(stringResource(R.string.label_raw_ocr_draft)) },
                            minLines = 5,
                            maxLines = 10,
                        )
                        Text(
                            text = stringResource(R.string.jd_preview_ai_cost_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.semanticWarning,
                        )
                        val selectedProvider = selectedTextProvider(interview.credentials())
                        Text(
                            text = stringResource(
                                R.string.jd_preview_organizer_provider,
                                selectedProvider?.let { "${it.name} · ${it.model}" } ?: stringResource(R.string.status_not_configured),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                        )
                        if (ocr.aiProcessing) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.accentIris)
                            Text(stringResource(R.string.jd_preview_ai_organizing), style = MaterialTheme.typography.bodySmall)
                            TextButton(
                                onClick = interview::cancelJdAiRequest,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.action_cancel_ai_organize))
                            }
                        }
                        TextButton(
                            onClick = interview::organizeJdOcrWithAi,
                            enabled = ocr.draft.isNotBlank() && !ocr.aiProcessing,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.action_ai_organize))
                        }
                        if (ocr.aiError.contains("服务设置") || selectedProvider == null) {
                            TextButton(
                                onClick = openVisionSettings,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.action_open_service_settings))
                            }
                        }
                    }
                    if (ocr.aiDraft != null) {
                        Text(
                            text = stringResource(if (ocr.visionResult) R.string.label_ai_vision_result else R.string.label_ai_organized_result),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        OutlinedTextField(
                            value = ocr.aiDraft,
                            onValueChange = interview::updateJdOcrAiDraft,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 140.dp, max = 240.dp),
                            label = { Text(stringResource(R.string.label_ai_result_preview)) },
                            minLines = 5,
                            maxLines = 10,
                            readOnly = ocr.aiProcessing,
                        )
                        Text(
                            text = stringResource(R.string.jd_preview_generated_by, ocr.providerLabel),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                        )
                    }
                }
            },
            confirmButton = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    val sourceAvailable = !ocr.visionResult && ocr.draft.isNotBlank()
                    val aiAvailable = !ocr.aiDraft.isNullOrBlank()
                    val aiResultLabel = stringResource(
                        if (isJdOutputLimitError(ocr.aiError)) R.string.label_incomplete_ai_result
                        else R.string.label_ai_result,
                    )
                    if (sourceAvailable && session.jd.isBlank()) {
                        JomiPrimaryButton(
                            text = stringResource(R.string.action_fill_ocr_draft),
                            onClick = { interview.confirmJdOcr(JdImportChoice.REPLACE) },
                        )
                    } else if (sourceAvailable) {
                        JomiSecondaryButton(
                            text = stringResource(R.string.action_append_ocr_draft),
                            onClick = { interview.confirmJdOcr(JdImportChoice.APPEND) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        JomiPrimaryButton(
                            text = stringResource(R.string.action_replace_with_ocr_draft),
                            onClick = { interview.confirmJdOcr(JdImportChoice.REPLACE) },
                        )
                    }
                    if (aiAvailable && session.jd.isBlank()) {
                        JomiPrimaryButton(
                            text = stringResource(R.string.action_fill_ai_result, aiResultLabel),
                            onClick = { interview.confirmJdOcr(JdImportChoice.REPLACE, useAiResult = true) },
                        )
                    } else if (aiAvailable) {
                        JomiSecondaryButton(
                            text = stringResource(R.string.action_append_ai_result, aiResultLabel),
                            onClick = { interview.confirmJdOcr(JdImportChoice.APPEND, useAiResult = true) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        JomiPrimaryButton(
                            text = stringResource(R.string.action_replace_with_ai_result, aiResultLabel),
                            onClick = { interview.confirmJdOcr(JdImportChoice.REPLACE, useAiResult = true) },
                        )
                    }
                    TextButton(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        onClick = interview::cancelJdOcr,
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            },
        )
    }
}

/**
 * Jomi 0.2.0 display preferences (appearance, answer font size, dark live focus, follow scroll).
 * Stored locally in a dedicated preference file; defaults are light + standard + dark live + follow.
 */
internal object JomiDisplayPrefs {
    const val PREFS_NAME = "jomi_display_prefs"
    const val KEY_APPEARANCE = "appearance"
    const val KEY_FONT = "answer_font"
    const val KEY_DARK_LIVE = "dark_live"
    const val KEY_FOLLOW_SCROLL = "follow_scroll"
    const val APPEARANCE_LIGHT = "light"
    const val APPEARANCE_DARK = "dark"
    const val APPEARANCE_SYSTEM = "system"
    const val FONT_STANDARD = "standard"
    const val FONT_LARGE = "large"
    const val FONT_XLARGE = "xlarge"

    val KEYS: Set<String> = setOf(KEY_APPEARANCE, KEY_FONT, KEY_DARK_LIVE, KEY_FOLLOW_SCROLL)

    fun normalizeAppearance(value: String?): String = when (value) {
        APPEARANCE_DARK -> APPEARANCE_DARK
        APPEARANCE_SYSTEM -> APPEARANCE_SYSTEM
        else -> APPEARANCE_LIGHT
    }

    fun normalizeFont(value: String?): String = when (value) {
        FONT_LARGE -> FONT_LARGE
        FONT_XLARGE -> FONT_XLARGE
        else -> FONT_STANDARD
    }

    /** Resolves the persisted appearance preference into an effective dark/light theme. */
    fun resolveDarkTheme(appearance: String, systemDark: Boolean): Boolean = when (normalizeAppearance(appearance)) {
        APPEARANCE_DARK -> true
        APPEARANCE_LIGHT -> false
        else -> systemDark
    }

    fun previewFontSp(font: String): Float = when (normalizeFont(font)) {
        FONT_LARGE -> 21f
        FONT_XLARGE -> 24f
        else -> 18f
    }

    /** Multiplier applied to live/pair question and reference answer typography. */
    fun answerFontScale(font: String): Float = previewFontSp(font) / 18f

    fun answerFontSp(baseSp: Float, font: String): Float = baseSp * answerFontScale(font)

    fun read(prefs: SharedPreferences): JomiDisplaySettings = JomiDisplaySettings(
        appearance = normalizeAppearance(prefs.getString(KEY_APPEARANCE, APPEARANCE_LIGHT)),
        font = normalizeFont(prefs.getString(KEY_FONT, FONT_STANDARD)),
        darkLive = prefs.getBoolean(KEY_DARK_LIVE, true),
        followScroll = prefs.getBoolean(KEY_FOLLOW_SCROLL, true),
    )
}

@Composable
private fun JomiOptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = schemeBColors()
    val shape = RoundedCornerShape(14.dp)
    val lightIceGlass = !selected && !palette.isDark
    val iceGlassBrush = Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.94f),
            Color(0xFFF1F7FF).copy(alpha = 0.82f),
        ),
    )
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .clickable(role = Role.Tab, onClick = onClick),
        shape = shape,
        color = when {
            selected -> palette.accentIrisSoft
            palette.isDark -> JomiLiquidTokens.DarkGlass
            else -> Color.Transparent
        },
        border = BorderStroke(
            1.dp,
            if (selected) palette.accentIris else if (palette.isDark) JomiLiquidTokens.DarkRim else JomiLiquidTokens.LightRim,
        ),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .then(if (lightIceGlass) Modifier.background(iceGlassBrush, shape) else Modifier)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                fontWeight = FontWeight.Bold,
                color = if (selected) palette.accentIris else palette.inkSecondary,
                maxLines = 1,
            )
        }
    }
}

/**
 * Jomi 0.2.0 Display & Font Size settings page (20-system/help group).
 */
@Composable
internal fun JomiDisplaySettingsPage(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val palette = schemeBColors()
    val context = LocalContext.current
    LaunchedEffect(context) { JomiDisplaySettingsStore.bind(context) }
    val displaySettings by JomiDisplaySettingsStore.state.collectAsState()
    val appearance = displaySettings.appearance
    val font = displaySettings.font
    val darkLive = displaySettings.darkLive
    val followScroll = displaySettings.followScroll

    fun persistAppearance(value: String) {
        JomiDisplaySettingsStore.setAppearance(value)
    }
    fun persistFont(value: String) {
        JomiDisplaySettingsStore.setFont(value)
    }
    fun persistDarkLive(value: Boolean) {
        JomiDisplaySettingsStore.setDarkLive(value)
    }
    fun persistFollowScroll(value: Boolean) {
        JomiDisplaySettingsStore.setFollowScroll(value)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .jomiLiquidBackground()
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SchemeBSubPageTopBar(
            title = stringResource(R.string.jomi_display_title),
            backLabel = stringResource(R.string.history_detail_back),
            onBack = onBack,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.jomi_display_appearance_title),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = palette.inkMuted,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                JomiOptionPill(
                    label = stringResource(R.string.jomi_display_light),
                    selected = appearance == JomiDisplayPrefs.APPEARANCE_LIGHT,
                    onClick = { persistAppearance(JomiDisplayPrefs.APPEARANCE_LIGHT) },
                    modifier = Modifier.weight(1f),
                )
                JomiOptionPill(
                    label = stringResource(R.string.jomi_display_dark),
                    selected = appearance == JomiDisplayPrefs.APPEARANCE_DARK,
                    onClick = { persistAppearance(JomiDisplayPrefs.APPEARANCE_DARK) },
                    modifier = Modifier.weight(1f),
                )
                JomiOptionPill(
                    label = stringResource(R.string.jomi_display_system),
                    selected = appearance == JomiDisplayPrefs.APPEARANCE_SYSTEM,
                    onClick = { persistAppearance(JomiDisplayPrefs.APPEARANCE_SYSTEM) },
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text = stringResource(R.string.jomi_display_font_title),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = palette.inkMuted,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                JomiOptionPill(
                    label = stringResource(R.string.jomi_display_font_standard),
                    selected = font == JomiDisplayPrefs.FONT_STANDARD,
                    onClick = { persistFont(JomiDisplayPrefs.FONT_STANDARD) },
                    modifier = Modifier.weight(1f),
                )
                JomiOptionPill(
                    label = stringResource(R.string.jomi_display_font_large),
                    selected = font == JomiDisplayPrefs.FONT_LARGE,
                    onClick = { persistFont(JomiDisplayPrefs.FONT_LARGE) },
                    modifier = Modifier.weight(1f),
                )
                JomiOptionPill(
                    label = stringResource(R.string.jomi_display_font_xlarge),
                    selected = font == JomiDisplayPrefs.FONT_XLARGE,
                    onClick = { persistFont(JomiDisplayPrefs.FONT_XLARGE) },
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text = stringResource(R.string.jomi_display_preview_title),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = palette.inkMuted,
            )
            JomiGlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.jomi_display_preview_sample),
                    fontSize = JomiDisplayPrefs.previewFontSp(font).sp,
                    lineHeight = (JomiDisplayPrefs.previewFontSp(font) * 1.42f).sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.inkPrimary,
                )
                Text(
                    text = stringResource(R.string.jomi_display_preview_translation),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
            }

            JomiGlassCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(role = Role.Switch) { persistDarkLive(!darkLive) }
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.jomi_display_dark_live),
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.5.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = palette.inkPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = darkLive,
                        onCheckedChange = { persistDarkLive(it) },
                    )
                }
                HorizontalDivider(color = JomiLiquidTokens.LightLine)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(role = Role.Switch) { persistFollowScroll(!followScroll) }
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.jomi_display_follow_scroll),
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.5.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = palette.inkPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = followScroll,
                        onCheckedChange = { persistFollowScroll(it) },
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
        JomiPrimaryButton(
            text = stringResource(R.string.action_done),
            onClick = onBack,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Jomi 0.2.0 Help & FAQ page: four expandable troubleshooting answers plus About / Privacy entries.
 */
@Composable
internal fun JomiHelpPage(
    onBack: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenPrivacy: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val palette = schemeBColors()
    var expandedFaq by rememberSaveable { mutableStateOf("") }
    val faqs = listOf(
        Triple("voice", R.string.jomi_help_faq_voice_q, R.string.jomi_help_faq_voice_a),
        Triple("connect", R.string.jomi_help_faq_connect_q, R.string.jomi_help_faq_connect_a),
        Triple("overlay", R.string.jomi_help_faq_overlay_q, R.string.jomi_help_faq_overlay_a),
        Triple("language", R.string.jomi_help_faq_language_q, R.string.jomi_help_faq_language_a),
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .jomiLiquidBackground()
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SchemeBSubPageTopBar(
            title = stringResource(R.string.jomi_settings_help_title),
            backLabel = stringResource(R.string.history_detail_back),
            onBack = onBack,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.jomi_help_faq_title),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = palette.inkMuted,
            )
            JomiGlassCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                faqs.forEachIndexed { index, (id, questionRes, answerRes) ->
                    val expanded = expandedFaq == id
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(role = Role.Button) {
                                    expandedFaq = if (expanded) "" else id
                                }
                                .padding(horizontal = 4.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(questionRes),
                                style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.5.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = palette.inkPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            SchemeBChevronDownIcon(
                                tint = palette.inkMuted,
                                size = 18.dp,
                                expanded = expanded,
                            )
                        }
                        if (expanded) {
                            Text(
                                text = stringResource(answerRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.inkSecondary,
                                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 10.dp),
                            )
                        }
                    }
                    if (index < faqs.lastIndex) {
                        HorizontalDivider(color = JomiLiquidTokens.LightLine)
                    }
                }
            }

            Text(
                text = stringResource(R.string.jomi_help_about_title),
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
                    title = stringResource(R.string.jomi_help_about_jomi_title),
                    subtitle = stringResource(R.string.jomi_help_about_jomi_subtitle),
                    icon = { tint -> SchemeBLightningIcon(tint = tint, size = 17.dp) },
                    onClick = onOpenAbout,
                )
                HorizontalDivider(color = JomiLiquidTokens.LightLine)
                JomiGlassRow(
                    title = stringResource(R.string.jomi_settings_privacy),
                    subtitle = stringResource(R.string.jomi_help_privacy_subtitle),
                    icon = { tint -> SchemeBShieldIcon(tint = tint, size = 17.dp) },
                    onClick = onOpenPrivacy,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

/**
 * Jomi 0.2.0 About page with version notes, design focus and the real update-check entry.
 */
@Composable
internal fun JomiAboutPage(
    onBack: () -> Unit,
    onCheckUpdates: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val palette = schemeBColors()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .jomiLiquidBackground()
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SchemeBSubPageTopBar(
            title = stringResource(R.string.jomi_about_title),
            backLabel = stringResource(R.string.history_detail_back),
            onBack = onBack,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            JomiGlassCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                JomiTag(text = "Jomi")
                Text(
                    text = "Jomi",
                    style = MaterialTheme.typography.headlineMedium.copy(fontSize = 26.sp),
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary,
                )
                Text(
                    text = stringResource(R.string.jomi_about_version_line),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.inkSecondary,
                )
            }
            JomiGlassCard(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.jomi_about_focus_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary,
                )
                Text(
                    text = stringResource(R.string.jomi_about_focus_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.inkSecondary,
                )
            }
            Text(
                text = stringResource(R.string.jomi_about_update_note),
                style = MaterialTheme.typography.bodySmall,
                color = palette.inkMuted,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
        JomiPrimaryButton(
            text = stringResource(R.string.jomi_about_check_update),
            onClick = onCheckUpdates,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
