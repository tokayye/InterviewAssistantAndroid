package com.interviewassistant.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigSyncCollectorTest {
    private val fixedExportedAt = "2026-12-25T15:40:00+08:00"

    private fun sampleCredentials() = Credentials(
        deepSeekKey = "vector-llm-key-aaaaaaaa",
        model = "deepseek-chat",
        doubaoAppId = "vector-app-id-bbbbbbbb",
        doubaoToken = "vector-token-cccccccc",
        doubaoResource = "volc.bigasr.sauc.duration",
        providers = listOf(
            ProviderProfile(
                id = "custom-vector-1",
                name = "Vector Compatible",
                baseUrl = "https://llm.example.invalid/v1",
                apiKey = "vector-custom-key-dddddddd",
                models = listOf("vector-chat-model"),
                selectedModel = "vector-chat-model",
            ),
        ),
        activeProviderId = DEEPSEEK_PROVIDER_ID,
        speechProviderId = DOUBAO_ASR_ID,
        customPrompt = "回答简洁，先结论后要点",
    )

    private fun sampleSource(credentials: Credentials = sampleCredentials()) = ConfigSyncSource(
        credentials = credentials,
        language = "zh-CN",
        currentJd = "准备页 JD：负责 Android 客户端开发",
        resumeText = "示例简历：5 年 Android 开发经验，熟悉 Kotlin 与 Compose。",
        selectedJob = ConfigSyncJobInfo(
            title = "Android 开发工程师",
            jdText = "岗位 JD：负责 Android 客户端开发与性能优化",
            companyName = "示例科技",
            companyInfo = "移动互联网\n上海\n500-999 人",
        ),
    )

    @Test
    fun defaultSectionsCollectAllGroups() {
        val payload = buildConfigSyncPayload(sampleSource(), exportedAt = fixedExportedAt)
        assertEquals(1, payload.schemaVersion)
        assertEquals("android", payload.sourcePlatform)
        assertEquals(fixedExportedAt, payload.exportedAt)
        assertEquals(ConfigSyncSections(true, true, true), payload.sections)

        assertEquals("deepseek", payload.llm.activeProvider)
        assertEquals("https://api.deepseek.com/v1", payload.llm.baseUrl)
        assertEquals("deepseek-chat", payload.llm.model)
        assertEquals("vector-llm-key-aaaaaaaa", payload.llm.apiKey)
        assertEquals(listOf("deepseek", "custom-vector-1"), payload.llm.providers.map { it.providerId })
        assertEquals("DeepSeek", payload.llm.providers[0].displayName)
        assertEquals("Vector Compatible", payload.llm.providers[1].displayName)
        assertEquals("https://llm.example.invalid/v1", payload.llm.providers[1].baseUrl)
        assertEquals("vector-chat-model", payload.llm.providers[1].model)
        assertEquals("vector-custom-key-dddddddd", payload.llm.providers[1].apiKey)

        assertEquals("doubao", payload.speech.engine)
        assertEquals("vector-app-id-bbbbbbbb", payload.speech.doubaoAppId)
        assertEquals("vector-token-cccccccc", payload.speech.doubaoAccessToken)
        assertEquals("volc.bigasr.sauc.duration", payload.speech.doubaoResourceId)
        assertEquals("", payload.speech.doubaoCluster)

        assertEquals("Android 开发工程师", payload.interviewPrep.targetRole)
        assertEquals("岗位 JD：负责 Android 客户端开发与性能优化", payload.interviewPrep.jobDescription)
        assertEquals("示例科技", payload.interviewPrep.companyName)
        assertEquals("移动互联网\n上海\n500-999 人", payload.interviewPrep.companyInfo)
        assertEquals("示例简历：5 年 Android 开发经验，熟悉 Kotlin 与 Compose。", payload.interviewPrep.resumeText)
        assertEquals("回答简洁，先结论后要点", payload.interviewPrep.customContext)
        assertEquals("zh-CN", payload.interviewPrep.language)

        val json = payload.toJson()
        assertEquals(2, json.getJSONObject("llm").getJSONArray("providers").length())
        assertEquals("", json.getJSONObject("speech").getString("doubaoCluster"))
        assertFalse(json.toString().contains("\uFEFF"))
    }

    @Test
    fun customProviderActiveMapsActiveFieldsAndProviders() {
        val credentials = Credentials(
            deepSeekKey = "",
            model = "deepseek-chat",
            providers = listOf(
                ProviderProfile(
                    id = "p1",
                    name = "Private Gateway",
                    baseUrl = "https://gateway.example.invalid/v1",
                    apiKey = "vector-custom-key-dddddddd",
                    models = listOf("gateway-model"),
                    selectedModel = "gateway-model",
                ),
            ),
            activeProviderId = CUSTOM_PROVIDER_ID,
            activeCustomProviderId = "p1",
            speechProviderId = "deepseek",
        )
        val payload = buildConfigSyncPayload(sampleSource(credentials), exportedAt = fixedExportedAt)
        assertEquals("p1", payload.llm.activeProvider)
        assertEquals("https://gateway.example.invalid/v1", payload.llm.baseUrl)
        assertEquals("gateway-model", payload.llm.model)
        assertEquals("vector-custom-key-dddddddd", payload.llm.apiKey)
        assertEquals(listOf("p1"), payload.llm.providers.map { it.providerId })
        assertEquals("Private Gateway", payload.llm.providers.single().displayName)
        assertEquals("deepseek", payload.speech.engine)
    }

    @Test
    fun jobFallbackAndCompanyInfoMapping() {
        val job = JobTarget(
            id = "job-1",
            title = "  Senior Android Engineer  ",
            company = CompanyProfile(
                name = " 示例科技 ",
                industry = "移动互联网",
                location = "上海",
                size = "500-999 人",
                sourceNote = "内推",
                notes = "主营效率工具",
            ),
            jdText = "   ",
        )
        val info = jobTargetToConfigSyncInfo(job)
        assertEquals("Senior Android Engineer", info.title)
        assertEquals("示例科技", info.companyName)
        assertEquals("移动互联网\n上海\n500-999 人\n主营效率工具\n内推", info.companyInfo)
        val payload = buildConfigSyncPayload(
            sampleSource().copy(selectedJob = info),
            exportedAt = fixedExportedAt,
        )
        assertEquals("准备页 JD：负责 Android 客户端开发", payload.interviewPrep.jobDescription)
        assertTrue(buildConfigSyncCompanyInfo(CompanyProfile()).isEmpty())
    }

    @Test
    fun uncheckedSectionsAreFilteredOutBeforeSerialization() {
        val payload = buildConfigSyncPayload(
            sampleSource(),
            sections = ConfigSyncSections(llm = true, speech = false, interviewPrep = false),
            exportedAt = fixedExportedAt,
        )
        assertEquals(ConfigSyncSpeech(), payload.speech)
        assertEquals(ConfigSyncInterviewPrep(), payload.interviewPrep)
        assertTrue(payload.llm.providers.isNotEmpty())

        val json = payload.toJson()
        assertTrue(json.getJSONObject("sections").getBoolean("llm"))
        assertFalse(json.getJSONObject("sections").getBoolean("speech"))
        assertFalse(json.getJSONObject("sections").getBoolean("interviewPrep"))
        assertEquals(0, json.getJSONObject("speech").length())
        assertEquals(0, json.getJSONObject("interviewPrep").length())
        val text = json.toString()
        assertFalse(text.contains("vector-token-cccccccc"))
        assertFalse(text.contains("示例简历"))
        assertFalse(text.contains("回答简洁，先结论后要点"))

        val none = buildConfigSyncPayload(
            sampleSource(),
            sections = ConfigSyncSections(llm = false, speech = false, interviewPrep = false),
            exportedAt = fixedExportedAt,
        )
        assertEquals(0, none.toJson().getJSONObject("llm").length())
        assertEquals(0, none.toJson().getJSONObject("speech").length())
        assertEquals(0, none.toJson().getJSONObject("interviewPrep").length())
        val preview = ConfigSyncPreview.from(none)
        assertFalse(preview.llmIncluded)
        assertFalse(preview.speechIncluded)
        assertFalse(preview.interviewPrepIncluded)
        assertFalse(preview.includesLlmApiKey)
        assertFalse(preview.includesDoubaoCredentials)
    }

    @Test
    fun previewAndRedactedJsonHideCredentialsAndResume() {
        val payload = buildConfigSyncPayload(sampleSource(), exportedAt = fixedExportedAt)
        val preview = ConfigSyncPreview.from(payload)
        assertTrue(preview.llmIncluded)
        assertTrue(preview.speechIncluded)
        assertTrue(preview.interviewPrepIncluded)
        assertEquals("deepseek", preview.activeProvider)
        assertEquals("deepseek-chat", preview.activeModel)
        assertEquals(listOf("DeepSeek", "Vector Compatible"), preview.providerNames)
        assertTrue(preview.includesLlmApiKey)
        assertEquals("doubao", preview.speechEngine)
        assertTrue(preview.includesDoubaoCredentials)
        assertEquals("Android 开发工程师", preview.targetRole)
        assertEquals(payload.interviewPrep.resumeText.length, preview.resumeChars)
        assertTrue(preview.includesJobDescription)
        assertTrue(preview.includesCustomContext)

        val secrets = listOf(
            "vector-llm-key-aaaaaaaa",
            "vector-custom-key-dddddddd",
            "vector-token-cccccccc",
            "vector-app-id-bbbbbbbb",
            "示例简历：5 年 Android 开发经验",
            "岗位 JD：负责 Android 客户端开发与性能优化",
            "回答简洁，先结论后要点",
        )
        val outputs = listOf(preview.toString(), payload.redactedJson().toString(), payload.toString(), payload.llm.toString(), payload.speech.toString(), payload.interviewPrep.toString())
        secrets.forEach { secret ->
            outputs.forEach { output ->
                assertFalse("leaked secret through $output", output.contains(secret))
            }
        }
        val redacted = payload.redactedJson()
        assertEquals("[REDACTED]", redacted.getJSONObject("llm").getString("apiKey"))
        assertEquals("[REDACTED]", redacted.getJSONObject("speech").getString("doubaoAccessToken"))
        assertTrue(redacted.getJSONObject("interviewPrep").getString("resumeText").startsWith("[REDACTED:"))
        assertEquals("Android 开发工程师", redacted.getJSONObject("interviewPrep").getString("targetRole"))
        assertEquals(JSONObject(redacted.toString()).getInt("schemaVersion"), 1)
    }

    @Test
    fun sourceJobInfoAndPayloadToStringNeverLeakSensitiveContent() {
        val source = sampleSource()
        val jobInfo = requireNotNull(source.selectedJob)
        val sourceText = source.toString()
        val jobText = jobInfo.toString()
        val payload = buildConfigSyncPayload(source, exportedAt = fixedExportedAt)
        val provider = payload.llm.providers[0]
        val preview = ConfigSyncPreview.from(payload)
        val payloadTexts = listOf(
            payload.toString(),
            payload.llm.toString(),
            provider.toString(),
            payload.speech.toString(),
            payload.interviewPrep.toString(),
        ) + preview.toString()
        val sensitive = listOf(
            // LLM / provider / speech credentials and custom context.
            "vector-llm-key-aaaaaaaa",
            "vector-custom-key-dddddddd",
            "vector-token-cccccccc",
            "vector-app-id-bbbbbbbb",
            "回答简洁，先结论后要点",
            // Resume, current JD and selected job/company text.
            "示例简历：5 年 Android 开发经验",
            "准备页 JD：负责 Android 客户端开发",
            "岗位 JD：负责 Android 客户端开发与性能优化",
            "Android 开发工程师",
            "示例科技",
            "移动互联网",
            "500-999 人",
        )
        (listOf(sourceText, jobText) + payloadTexts.dropLast(1)).forEach { output ->
            sensitive.forEach { secret ->
                assertFalse("toString leaked '$secret' through: $output", output.contains(secret))
            }
        }
        // The redacted preview intentionally shows only the target role name (per protocol), never
        // credentials, resume/JD text or company details.
        val previewText = payloadTexts.last()
        sensitive.filter { it != "Android 开发工程师" }.forEach { secret ->
            assertFalse("preview leaked '$secret' through: $previewText", previewText.contains(secret))
        }
        assertTrue(previewText.contains("Android 开发工程师"))
        assertTrue(sourceText.contains("credentials=[REDACTED:"))
        assertTrue(sourceText.contains("currentJdChars=${source.currentJd.length}"))
        assertTrue(sourceText.contains("resumeChars=${source.resumeText.length}"))
        assertTrue(jobText.contains("jdChars=${jobInfo.jdText.length}"))
        assertTrue(jobText.contains("companyInfoChars=${jobInfo.companyInfo.length}"))
        assertEquals("zh-CN", ConfigSyncSource().language)
        assertFalse(ConfigSyncSource().toString().contains("vector-"))
    }
}
