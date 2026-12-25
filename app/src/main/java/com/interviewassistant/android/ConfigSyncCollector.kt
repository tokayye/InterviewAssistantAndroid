package com.interviewassistant.android

import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * AI-141: snapshots the phone's current configuration into the `ia-sync-v1` payload model.
 * Pure mapping so grouping/filtering rules stay unit-testable without Android context.
 */
internal data class ConfigSyncJobInfo(
    val title: String = "",
    val jdText: String = "",
    val companyName: String = "",
    val companyInfo: String = "",
) {
    /** Never expose job description, company profile or other plaintext content in logs. */
    override fun toString(): String =
        "ConfigSyncJobInfo(titleChars=${title.length}, jdChars=${jdText.length}, " +
            "companyNameChars=${companyName.length}, companyInfoChars=${companyInfo.length})"
}

internal data class ConfigSyncSource(
    val credentials: Credentials = Credentials(),
    val language: String = "zh-CN",
    val currentJd: String = "",
    val resumeText: String = "",
    val selectedJob: ConfigSyncJobInfo? = null,
) {
    /** Never expose credentials, resume, JD or company text in logs. */
    override fun toString(): String =
        "ConfigSyncSource(credentials=[REDACTED:${credentials.providers.size} providers], " +
            "language=$language, currentJdChars=${currentJd.length}, " +
            "resumeChars=${resumeText.length}, selectedJob=${selectedJob?.toString() ?: "null"})"
}

internal fun buildConfigSyncCompanyInfo(company: CompanyProfile): String = listOf(
    company.industry.trim(),
    company.location.trim(),
    company.size.trim(),
    company.notes.trim(),
    company.sourceNote.trim(),
).filter { it.isNotEmpty() }.joinToString("\n")

internal fun jobTargetToConfigSyncInfo(job: JobTarget): ConfigSyncJobInfo = ConfigSyncJobInfo(
    title = job.title.trim(),
    jdText = job.jdText.trim(),
    companyName = job.company.name.trim(),
    companyInfo = buildConfigSyncCompanyInfo(job.company),
)

internal fun defaultConfigSyncExportedAt(): String =
    OffsetDateTime.now().withNano(0).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

internal fun buildConfigSyncPayload(
    source: ConfigSyncSource,
    sections: ConfigSyncSections = ConfigSyncSections(),
    exportedAt: String = defaultConfigSyncExportedAt(),
): ConfigSyncPayload {
    val credentials = source.credentials
    val llm = if (sections.llm) buildConfigSyncLlm(credentials) else ConfigSyncLlm()
    val speech = if (sections.speech) buildConfigSyncSpeech(credentials) else ConfigSyncSpeech()
    val interviewPrep = if (sections.interviewPrep) {
        val job = source.selectedJob
        ConfigSyncInterviewPrep(
            targetRole = job?.title.orEmpty().trim(),
            jobDescription = job?.jdText?.trim().orEmpty().ifBlank { source.currentJd.trim() },
            companyName = job?.companyName.orEmpty().trim(),
            companyInfo = job?.companyInfo.orEmpty().trim(),
            resumeText = source.resumeText,
            customContext = cleanCustomPrompt(credentials.customPrompt),
            language = source.language.trim(),
        )
    } else {
        ConfigSyncInterviewPrep()
    }
    return ConfigSyncPayload(
        schemaVersion = CONFIG_SYNC_SCHEMA_VERSION,
        exportedAt = exportedAt,
        sourcePlatform = CONFIG_SYNC_SOURCE_PLATFORM,
        sections = sections,
        llm = llm,
        speech = speech,
        interviewPrep = interviewPrep,
    )
}

internal const val DEEPSEEK_SYNC_BASE_URL = "https://api.deepseek.com/v1"

private fun buildConfigSyncLlm(credentials: Credentials): ConfigSyncLlm {
    val activeIsDeepSeek = credentials.activeProviderId == DEEPSEEK_PROVIDER_ID
    val activeProfile = credentials.providers.firstOrNull { it.id == credentials.activeCustomProviderId }
    val activeProvider = if (activeIsDeepSeek) DEEPSEEK_PROVIDER_ID else activeProfile?.id ?: credentials.activeProviderId
    val activeBaseUrl = if (activeIsDeepSeek) DEEPSEEK_SYNC_BASE_URL else activeProfile?.baseUrl.orEmpty().trim()
    val activeModel = if (activeIsDeepSeek) credentials.model.trim() else activeProfile?.selectedModel.orEmpty().trim()
    val activeApiKey = if (activeIsDeepSeek) credentials.deepSeekKey else activeProfile?.apiKey.orEmpty()
    val providers = mutableListOf<ConfigSyncProvider>()
    if (credentials.deepSeekKey.isNotBlank() || activeIsDeepSeek) {
        providers += ConfigSyncProvider(
            providerId = DEEPSEEK_PROVIDER_ID,
            displayName = "DeepSeek",
            baseUrl = DEEPSEEK_SYNC_BASE_URL,
            model = credentials.model.trim(),
            apiKey = credentials.deepSeekKey,
        )
    }
    credentials.providers.forEach { profile ->
        if (profile.id.isBlank()) return@forEach
        if (profile.baseUrl.isBlank() && profile.selectedModel.isBlank() && profile.apiKey.isBlank()) return@forEach
        if (providers.any { it.providerId == profile.id }) return@forEach
        providers += ConfigSyncProvider(
            providerId = profile.id,
            displayName = profile.name.ifBlank { profile.id },
            baseUrl = profile.baseUrl.trim(),
            model = profile.selectedModel.trim(),
            apiKey = profile.apiKey,
        )
    }
    return ConfigSyncLlm(
        activeProvider = activeProvider,
        baseUrl = activeBaseUrl,
        model = activeModel,
        apiKey = activeApiKey,
        providers = providers,
    )
}

private fun buildConfigSyncSpeech(credentials: Credentials): ConfigSyncSpeech = ConfigSyncSpeech(
    engine = credentials.speechProviderId.trim(),
    doubaoAppId = credentials.doubaoAppId,
    doubaoAccessToken = credentials.doubaoToken,
    doubaoResourceId = credentials.doubaoResource.trim(),
    // Android has no Doubao cluster setting; keep the field empty so the desktop importer skips it.
    doubaoCluster = "",
)
