package com.interviewassistant.android

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private sealed interface SyncPushUiState {
    data object Idle : SyncPushUiState
    data object Sending : SyncPushUiState
    data object Success : SyncPushUiState
    data class Failure(val kind: SyncFailureKind) : SyncPushUiState
}

private enum class SyncFailureKind {
    INVALID_PAIRING,
    UNSUPPORTED_VERSION,
    EXPIRED,
    WRONG_CODE,
    DECRYPT_FAILED,
    UNREACHABLE,
    INVALID_RESPONSE,
    HTTP_ERROR,
    GENERIC,
}

private data class TextActionStatus(val isError: Boolean, val message: String)

private fun ConfigSyncPairingError.toFailureKind(): SyncFailureKind = when (this) {
    ConfigSyncPairingError.INVALID_FORMAT,
    ConfigSyncPairingError.INVALID_KEY,
    ConfigSyncPairingError.INVALID_CODE,
    ConfigSyncPairingError.INVALID_URL,
    -> SyncFailureKind.INVALID_PAIRING
    ConfigSyncPairingError.UNSUPPORTED_VERSION -> SyncFailureKind.UNSUPPORTED_VERSION
    ConfigSyncPairingError.EXPIRED -> SyncFailureKind.EXPIRED
}

private fun ConfigSyncPushStatus.toFailureKind(): SyncFailureKind = when (this) {
    ConfigSyncPushStatus.WRONG_CODE -> SyncFailureKind.WRONG_CODE
    ConfigSyncPushStatus.EXPIRED_OR_CONSUMED -> SyncFailureKind.EXPIRED
    ConfigSyncPushStatus.DECRYPT_FAILED -> SyncFailureKind.DECRYPT_FAILED
    ConfigSyncPushStatus.UNREACHABLE -> SyncFailureKind.UNREACHABLE
    ConfigSyncPushStatus.INVALID_RESPONSE -> SyncFailureKind.INVALID_RESPONSE
    ConfigSyncPushStatus.HTTP_ERROR -> SyncFailureKind.HTTP_ERROR
    ConfigSyncPushStatus.SUCCESS -> SyncFailureKind.GENERIC
}

@Composable
private fun syncFailureMessage(kind: SyncFailureKind): String = stringResource(
    when (kind) {
        SyncFailureKind.INVALID_PAIRING -> R.string.config_sync_err_invalid_pairing
        SyncFailureKind.UNSUPPORTED_VERSION -> R.string.config_sync_err_unsupported
        SyncFailureKind.EXPIRED -> R.string.config_sync_err_expired
        SyncFailureKind.WRONG_CODE -> R.string.config_sync_err_wrong_code
        SyncFailureKind.DECRYPT_FAILED -> R.string.config_sync_err_decrypt
        SyncFailureKind.UNREACHABLE -> R.string.config_sync_err_unreachable
        SyncFailureKind.INVALID_RESPONSE, SyncFailureKind.HTTP_ERROR -> R.string.config_sync_err_http
        SyncFailureKind.GENERIC -> R.string.config_sync_generic_failed
    },
)

/**
 * AI-141: warm-paper "Sync config to computer" page.
 *
 * Defaults to all three groups selected. Primary path is LAN QR sync (scan or paste pairing info);
 * encrypted text / `.iasync` export stays available as the offline fallback. Secrets are only ever
 * held in memory and are never shown in previews, status text or errors.
 */
@Composable
internal fun ConfigSyncScreen(
    interview: InterviewViewModel,
    onBack: () -> Unit,
) {
    val palette = schemeBColors()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session by interview.state.collectAsState()
    val credentials = remember { interview.credentials() }
    val selectedJobInfo = remember(context) {
        runCatching {
            val store = JobAnalysisStore(context)
            val jobs = (store.loadJobs() as? JobLoadResult.Loaded)?.jobs.orEmpty()
            val selectedId = store.loadSelectedJobId()
            (jobs.firstOrNull { it.id == selectedId } ?: jobs.firstOrNull())?.let(::jobTargetToConfigSyncInfo)
        }.getOrNull()
    }

    var includeLlm by rememberSaveable { mutableStateOf(true) }
    var includeSpeech by rememberSaveable { mutableStateOf(true) }
    var includePrep by rememberSaveable { mutableStateOf(true) }
    val sections = ConfigSyncSections(includeLlm, includeSpeech, includePrep)
    val source = ConfigSyncSource(
        credentials = credentials,
        language = session.language,
        currentJd = session.jd,
        resumeText = session.resume,
        selectedJob = selectedJobInfo,
    )
    val fullPayload = remember(source) { buildConfigSyncPayload(source, ConfigSyncSections()) }
    val payload = remember(source, sections) { buildConfigSyncPayload(source, sections) }
    val preview = remember(payload) { ConfigSyncPreview.from(payload) }

    var showScanner by remember { mutableStateOf(false) }
    var showPasteDialog by remember { mutableStateOf(false) }
    var pushState by remember { mutableStateOf<SyncPushUiState>(SyncPushUiState.Idle) }
    var lastPairing by remember { mutableStateOf<ConfigSyncLanPairing?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var textStatus by remember { mutableStateOf<TextActionStatus?>(null) }
    var pendingExportText by remember { mutableStateOf<String?>(null) }

    fun pushPairing(pairing: ConfigSyncLanPairing) {
        if (pushState == SyncPushUiState.Sending) return
        lastPairing = pairing
        pushState = SyncPushUiState.Sending
        val plaintext = buildConfigSyncPayload(source, sections).toJsonString()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { ConfigSyncLanClient().push(plaintext, pairing) }
                    .getOrElse { ConfigSyncPushResult.Failure(ConfigSyncPushStatus.UNREACHABLE) }
            }
            pushState = when (result) {
                is ConfigSyncPushResult.Success -> SyncPushUiState.Success
                is ConfigSyncPushResult.Failure -> SyncPushUiState.Failure(result.status.toFailureKind())
            }
        }
    }

    fun handlePairingText(raw: String) {
        when (val parsed = parseConfigSyncPairing(raw, System.currentTimeMillis() / 1000L)) {
            is ConfigSyncPairingResult.Failure -> {
                lastPairing = null
                pushState = SyncPushUiState.Failure(parsed.error.toFailureKind())
            }
            is ConfigSyncPairingResult.Success -> pushPairing(parsed.pairing)
        }
    }

    fun validateTextInput(): Boolean = when {
        !sections.anySelected -> {
            textStatus = TextActionStatus(true, context.getString(R.string.config_sync_section_required))
            false
        }
        passphrase.length < CONFIG_SYNC_PASSPHRASE_MIN_LENGTH -> {
            textStatus = TextActionStatus(true, context.getString(R.string.config_sync_passphrase_short))
            false
        }
        else -> true
    }

    fun generateEncrypted(onReady: (String) -> Unit) {
        if (!validateTextInput()) return
        val plaintext = buildConfigSyncPayload(source, sections).toJsonString()
        val currentPassphrase = passphrase
        scope.launch {
            val text = withContext(Dispatchers.Default) {
                runCatching { ConfigSyncCrypto.encryptPassphrase(plaintext, currentPassphrase) }.getOrNull()
            }
            if (text == null) {
                textStatus = TextActionStatus(true, context.getString(R.string.config_sync_generic_failed))
            } else {
                onReady(text)
            }
        }
    }

    fun copyEncryptedText() {
        generateEncrypted { text ->
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val copied = runCatching {
                clipboard?.setPrimaryClip(ClipData.newPlainText("InterviewAssistant config sync", text))
                clipboard != null
            }.getOrDefault(false)
            textStatus = if (copied) {
                TextActionStatus(false, context.getString(R.string.config_sync_copy_success))
            } else {
                TextActionStatus(true, context.getString(R.string.config_sync_generic_failed))
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val text = pendingExportText
        pendingExportText = null
        if (uri != null && text != null) {
            scope.launch {
                val written = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(text.toByteArray(Charsets.UTF_8))
                            true
                        } ?: false
                    }.getOrDefault(false)
                }
                textStatus = if (written) {
                    TextActionStatus(false, context.getString(R.string.config_sync_export_success))
                } else {
                    TextActionStatus(true, context.getString(R.string.config_sync_export_failed))
                }
            }
        }
    }

    fun exportEncryptedFile() {
        generateEncrypted { text ->
            pendingExportText = text
            val fileName = "interview-assistant-sync-" +
                SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".iasync"
            exportLauncher.launch(fileName)
        }
    }

    BackHandler {
        if (showScanner) showScanner = false else onBack()
    }

    if (showScanner) {
        QrScannerOverlay(
            onDetected = { raw ->
                showScanner = false
                handlePairingText(raw)
            },
            onClose = { showScanner = false },
            onOpenPaste = {
                showScanner = false
                showPasteDialog = true
            },
        )
        return
    }

    val selectedGroupLabels = buildList {
        if (includeLlm) add(stringResource(R.string.config_sync_section_llm))
        if (includeSpeech) add(stringResource(R.string.config_sync_section_speech))
        if (includePrep) add(stringResource(R.string.config_sync_section_prep))
    }.joinToString(" · ").ifBlank { stringResource(R.string.config_sync_none) }
    val providerNames = preview.providerNames
        .ifEmpty { listOf(stringResource(R.string.config_sync_none)) }
        .joinToString(" · ")
    val roleLabel = preview.targetRole.ifBlank { stringResource(R.string.config_sync_role_unset) }
    val previewBody = stringResource(
        R.string.config_sync_preview_body_fmt,
        selectedGroupLabels,
        providerNames,
        stringResource(if (preview.includesLlmApiKey) R.string.config_sync_yes else R.string.config_sync_no),
        stringResource(if (preview.includesDoubaoCredentials) R.string.config_sync_yes else R.string.config_sync_no),
        roleLabel,
        preview.resumeChars,
    )

    val llmSummary = if (fullPayload.llm.activeProvider.isBlank() && fullPayload.llm.model.isBlank()) {
        stringResource(R.string.config_sync_section_llm_unset)
    } else {
        stringResource(
            R.string.config_sync_section_llm_summary_fmt,
            fullPayload.llm.activeProvider.ifBlank { "-" },
            fullPayload.llm.model.ifBlank { "-" },
            fullPayload.llm.providers.size,
        )
    }
    val speechSummary = stringResource(
        R.string.config_sync_section_speech_summary_fmt,
        fullPayload.speech.engine.ifBlank { "-" },
        stringResource(
            if (fullPayload.speech.doubaoAppId.isNotBlank() || fullPayload.speech.doubaoAccessToken.isNotBlank()) {
                R.string.config_sync_included
            } else {
                R.string.config_sync_not_included
            },
        ),
    )
    val prepSummary = stringResource(
        R.string.config_sync_section_prep_summary_fmt,
        fullPayload.interviewPrep.targetRole.ifBlank { stringResource(R.string.config_sync_role_unset) },
        fullPayload.interviewPrep.resumeText.length,
    )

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
            title = stringResource(R.string.config_sync_title),
            backLabel = stringResource(R.string.settings_hub_back_to_hub),
            onBack = onBack,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.config_sync_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary,
                modifier = Modifier.padding(horizontal = 2.dp),
            )

            SchemeBCard(title = stringResource(R.string.config_sync_sections_title)) {
                SyncSectionRow(
                    title = stringResource(R.string.config_sync_section_llm),
                    summary = llmSummary,
                    checked = includeLlm,
                    onCheckedChange = { includeLlm = it },
                )
                SyncSectionRow(
                    title = stringResource(R.string.config_sync_section_speech),
                    summary = speechSummary,
                    checked = includeSpeech,
                    onCheckedChange = { includeSpeech = it },
                )
                SyncSectionRow(
                    title = stringResource(R.string.config_sync_section_prep),
                    summary = prepSummary,
                    checked = includePrep,
                    onCheckedChange = { includePrep = it },
                    showDivider = false,
                )
                if (!sections.anySelected) {
                    Text(
                        text = stringResource(R.string.config_sync_section_required),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.semanticDanger,
                    )
                }
            }

            SchemeBCard(title = stringResource(R.string.config_sync_preview_title)) {
                Text(
                    text = previewBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
            }

            SchemeBCard(title = stringResource(R.string.config_sync_lan_title)) {
                Text(
                    text = stringResource(R.string.config_sync_lan_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
                SchemeBPrimaryButton(
                    text = stringResource(R.string.config_sync_scan_button),
                    enabled = sections.anySelected && pushState != SyncPushUiState.Sending,
                    onClick = { showScanner = true },
                )
                SchemeBSecondaryButton(
                    text = stringResource(R.string.config_sync_paste_button),
                    enabled = sections.anySelected && pushState != SyncPushUiState.Sending,
                    onClick = { showPasteDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                )
                when (val state = pushState) {
                    SyncPushUiState.Idle -> Unit
                    SyncPushUiState.Sending -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = palette.accentIris,
                        )
                        Text(
                            text = stringResource(R.string.config_sync_sending),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                        )
                    }
                    SyncPushUiState.Success -> Text(
                        text = stringResource(R.string.config_sync_lan_success),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.semanticSuccess,
                    )
                    is SyncPushUiState.Failure -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = syncFailureMessage(state.kind),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.semanticDanger,
                        )
                        Text(
                            text = stringResource(R.string.config_sync_fallback_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                        )
                        val retryPairing = lastPairing
                        if (retryPairing != null && sections.anySelected) {
                            SchemeBSecondaryButton(
                                text = stringResource(R.string.config_sync_lan_retry),
                                onClick = { pushPairing(retryPairing) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            SchemeBCard(title = stringResource(R.string.config_sync_text_title)) {
                Text(
                    text = stringResource(R.string.config_sync_text_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.config_sync_passphrase_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                )
                SchemeBSecondaryButton(
                    text = stringResource(R.string.config_sync_copy_button),
                    enabled = sections.anySelected,
                    onClick = { copyEncryptedText() },
                    modifier = Modifier.fillMaxWidth(),
                )
                SchemeBSecondaryButton(
                    text = stringResource(R.string.config_sync_export_button),
                    enabled = sections.anySelected,
                    onClick = { exportEncryptedFile() },
                    modifier = Modifier.fillMaxWidth(),
                )
                textStatus?.let { status ->
                    Text(
                        text = status.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (status.isError) palette.semanticDanger else palette.semanticSuccess,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showPasteDialog) {
        var pairingText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            title = { Text(stringResource(R.string.config_sync_paste_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.config_sync_paste_dialog_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkSecondary,
                    )
                    OutlinedTextField(
                        value = pairingText,
                        onValueChange = { pairingText = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 4,
                        maxLines = 8,
                        label = { Text(stringResource(R.string.config_sync_paste_dialog_title)) },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = pairingText.isNotBlank() && sections.anySelected && pushState != SyncPushUiState.Sending,
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        showPasteDialog = false
                        handlePairingText(pairingText)
                    },
                ) {
                    Text(stringResource(R.string.config_sync_paste_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { showPasteDialog = false },
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun SyncSectionRow(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    showDivider: Boolean = true,
) {
    val palette = schemeBColors()
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { onCheckedChange(!checked) }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = onCheckedChange,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.inkPrimary,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(color = palette.borderHairline)
        }
    }
}

@Composable
private fun QrScannerOverlay(
    onDetected: (String) -> Unit,
    onClose: () -> Unit,
    onOpenPaste: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPermission by remember {
        mutableStateOf(
            context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var permissionDenied by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        permissionDenied = !granted
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }
    val previewView = remember(context) {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    val handled = remember { AtomicBoolean(false) }

    DisposableEffect(lifecycleOwner, hasPermission) {
        if (!hasPermission) return@DisposableEffect onDispose {}
        val analysisExecutor = Executors.newSingleThreadExecutor()
        val mainHandler = Handler(Looper.getMainLooper())
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val listener = Runnable {
            try {
                val provider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                    try {
                        if (handled.compareAndSet(false, true)) {
                            val decoded = decodeQrLuminance(imageProxy)
                            if (decoded != null) {
                                mainHandler.post { onDetected(decoded) }
                            } else {
                                handled.set(false)
                            }
                        }
                    } finally {
                        imageProxy.close()
                    }
                }
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
            } catch (_: Exception) {
                mainHandler.post { cameraError = true }
            }
        }
        cameraProviderFuture.addListener(listener, mainExecutor)
        onDispose {
            runCatching {
                if (cameraProviderFuture.isDone) cameraProviderFuture.get().unbindAll()
            }
            analysisExecutor.shutdown()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (hasPermission && !cameraError) {
            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxSize(),
            )
            Text(
                text = stringResource(R.string.config_sync_camera_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 88.dp, start = 24.dp, end = 24.dp),
            )
        } else {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(
                        if (permissionDenied) R.string.config_sync_camera_permission
                        else R.string.config_sync_camera_unavailable,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                )
                SchemeBSecondaryButton(
                    text = stringResource(R.string.config_sync_camera_open_paste),
                    onClick = onOpenPaste,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        val closeLabel = stringResource(R.string.config_sync_camera_close)
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClose)
                    .semantics { contentDescription = closeLabel },
                contentAlignment = Alignment.Center,
            ) {
                SchemeBCloseIcon(tint = Color.White, size = 22.dp)
            }
            Text(
                text = stringResource(R.string.config_sync_camera_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
        }
    }
}

private fun decodeQrLuminance(image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return null
    val buffer = plane.buffer
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val luminance = ByteArray(width * height)
    buffer.rewind()
    if (pixelStride == 1 && rowStride == width) {
        if (buffer.remaining() < luminance.size) return null
        buffer.get(luminance)
    } else {
        val row = ByteArray(rowStride)
        for (rowIndex in 0 until height) {
            val remaining = buffer.remaining()
            if (remaining <= 0) break
            val toRead = minOf(rowStride, remaining)
            buffer.get(row, 0, toRead)
            val base = rowIndex * width
            for (column in 0 until width) {
                val index = column * pixelStride
                if (index < toRead) luminance[base + column] = row[index]
            }
        }
    }
    val (rotated, rotatedWidth, rotatedHeight) = rotateLuminance(
        luminance,
        width,
        height,
        image.imageInfo.rotationDegrees,
    )
    val source = PlanarYUVLuminanceSource(
        rotated,
        rotatedWidth,
        rotatedHeight,
        0,
        0,
        rotatedWidth,
        rotatedHeight,
        false,
    )
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    val reader = MultiFormatReader()
    reader.setHints(
        mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true,
        ),
    )
    return try {
        reader.decodeWithState(bitmap).text
    } catch (_: Exception) {
        null
    } finally {
        reader.reset()
    }
}

private fun rotateLuminance(
    data: ByteArray,
    width: Int,
    height: Int,
    degrees: Int,
): Triple<ByteArray, Int, Int> {
    return when (((degrees % 360) + 360) % 360) {
        90 -> {
            val out = ByteArray(width * height)
            val newWidth = height
            val newHeight = width
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val nx = height - 1 - y
                    val ny = x
                    out[ny * newWidth + nx] = data[y * width + x]
                }
            }
            Triple(out, newWidth, newHeight)
        }
        180 -> {
            val out = ByteArray(width * height)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    out[(height - 1 - y) * width + (width - 1 - x)] = data[y * width + x]
                }
            }
            Triple(out, width, height)
        }
        270 -> {
            val out = ByteArray(width * height)
            val newWidth = height
            val newHeight = width
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val nx = y
                    val ny = width - 1 - x
                    out[ny * newWidth + nx] = data[y * width + x]
                }
            }
            Triple(out, newWidth, newHeight)
        }
        else -> Triple(data, width, height)
    }
}
