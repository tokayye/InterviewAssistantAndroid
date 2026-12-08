package com.interviewassistant.android

import kotlinx.coroutines.CancellationException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal sealed interface MockInterviewRagOutcome {
    data object Disabled : MockInterviewRagOutcome
    data object NotConfigured : MockInterviewRagOutcome
    data object NoKeywords : MockInterviewRagOutcome
    data class Unavailable(
        val failure: RemoteQuestionFailure,
        val elapsedMillis: Long,
        val httpStatus: Int? = null,
        val preparation: Boolean = false,
    ) : MockInterviewRagOutcome
    data object NoResults : MockInterviewRagOutcome
    data class Hit(val context: String, val sources: List<RemoteQuestionSource>, val elapsedMillis: Long = 0) : MockInterviewRagOutcome
}

internal class MockInterviewPreparedRagCache(private val capacity: Int = 4) {
    private data class Entry(val binding: String, val query: String, val outcome: MockInterviewRagOutcome.Hit)
    private val entries = LinkedHashMap<String, Entry>(capacity, 0.75f, true)

    fun put(binding: String, query: String, outcome: MockInterviewRagOutcome) {
        val hit = outcome as? MockInterviewRagOutcome.Hit ?: return
        if (binding.isBlank() || query.isBlank() || hit.context.isBlank()) return
        val key = "$binding\u001f$query"
        entries[key] = Entry(binding, query, hit)
        while (entries.size > capacity.coerceAtLeast(1)) entries.remove(entries.entries.first().key)
    }

    fun get(binding: String, query: String): MockInterviewRagOutcome.Hit? =
        entries["$binding\u001f$query"]?.takeIf { it.binding == binding && it.query == query }?.outcome

    fun clear() = entries.clear()
}

internal class MockInterviewRequestGate {
    private var generation = 0L

    fun begin(): Long = ++generation
    fun invalidate() { generation++ }
    fun isCurrent(requestId: Long): Boolean = generation == requestId
}

internal fun mockInterviewRagQuery(settings: MockInterviewSettings): String {
    val role = settings.role.replace(Regex("[\\w.+-]+@[\\w.-]+\\.[A-Za-z]{2,}"), " ")
        .replace(Regex("https?://\\S+"), " ")
        .replace(Regex("[\\p{Cntrl}<>\"']+"), " ")
        .replace(Regex("\\s+"), " ").trim().take(160)
    val normalizedDescription = settings.jobDescription
        .replace(Regex("[\\w.+-]+@[\\w.-]+\\.[A-Za-z]{2,}"), " ")
        .replace(Regex("https?://\\S+"), " ")
    val keywords = TECHNICAL_TERMS.filter { term ->
        normalizedDescription.containsTerm(term)
    }
    return (listOf(role).filter(String::isNotBlank) + keywords).distinctBy(String::lowercase)
        .joinToString(" ").take(RemoteQuestionLibrary.MAX_QUESTION_CHARS)
}

private fun String.containsTerm(term: String): Boolean {
    if (term.any { it.code in 0x4E00..0x9FFF }) return contains(term, ignoreCase = true)
    return Regex("(?i)(?<![\\p{L}\\p{N}])${Regex.escape(term)}(?![\\p{L}\\p{N}])")
        .containsMatchIn(this)
}

private val TECHNICAL_TERMS = listOf(
    "Jetpack Compose", "Spring Boot", "Kubernetes", "PostgreSQL", "JavaScript", "TypeScript",
    "Microservices", "Distributed Systems", "Machine Learning", "System Design", "REST API",
    "GraphQL", "Android", "Kotlin", "Java", "Swift", "Objective-C", "Compose", "Room",
    "SQLite", "SQL", "MySQL", "Redis", "MongoDB", "Elasticsearch", "Kafka",
    "RabbitMQ", "Docker", "AWS", "Azure", "GCP", "Linux", "Git", "Python", "Go", "Golang",
    "C++", "C#", "Rust", "React", "Vue", "Node.js", "Spring", "JVM", "Gradle", "Maven",
    "REST", "API", "gRPC", "CI/CD", "TCP", "HTTP", "OAuth", "JWT", "LLM", "RAG", "AI",
    "微服务", "分布式", "高并发", "数据库", "缓存", "索引", "事务", "消息队列", "服务治理",
    "系统设计", "性能优化", "机器学习", "深度学习", "向量检索", "向量数据库", "并发", "容器",
)

internal suspend fun retrieveMockInterviewRag(
    settings: MockInterviewSettings,
    enabled: Boolean,
    baseUrl: String,
    timeoutMillis: Long = RemoteQuestionLibrary.INTERACTIVE_TIMEOUT_MILLIS,
    preparation: Boolean = false,
    retrieve: (suspend (query: String, baseUrl: String, timeoutMillis: Long) -> RemoteQuestionResult)? = null,
): MockInterviewRagOutcome {
    if (!RemoteQuestionLibrary.isValidBaseUrl(baseUrl)) return MockInterviewRagOutcome.NotConfigured
    if (!enabled) return MockInterviewRagOutcome.Disabled
    val query = mockInterviewRagQuery(settings)
    if (query.isBlank()) return MockInterviewRagOutcome.NoKeywords

    val startedAt = System.nanoTime()
    val limit = if (preparation) RemoteQuestionLibrary.effectivePreparationTimeoutMillis(timeoutMillis)
        else RemoteQuestionLibrary.effectiveTimeoutMillis(timeoutMillis)
    val result = try {
        val fakeRetrieve: (suspend (String) -> RemoteQuestionResult)? = if (retrieve == null) null else {
            boundedQuery -> retrieve.invoke(boundedQuery, baseUrl, limit)
        }
        if (preparation) RemoteQuestionLibrary.retrievePreparedWithin(
            question = query,
            timeoutMillis = limit,
            baseUrl = baseUrl,
            retrieve = fakeRetrieve,
        ) else RemoteQuestionLibrary.retrieveWithin(
            question = query,
            timeoutMillis = limit,
            baseUrl = baseUrl,
            retrieve = fakeRetrieve,
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    } ?: return MockInterviewRagOutcome.Unavailable(RemoteQuestionFailure.TIMEOUT,
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt).coerceAtLeast(limit), preparation = preparation)

    if (result.failed) return MockInterviewRagOutcome.Unavailable(
        result.failure ?: RemoteQuestionFailure.CONNECTIVITY, result.elapsedMillis, result.httpStatus, preparation)
    val context = result.context?.trim()?.take(MAX_RAG_REFERENCE_CHARS)?.takeIf(String::isNotBlank)
        ?: return MockInterviewRagOutcome.NoResults
    val sources = result.sources.take(5).mapNotNull { source ->
        val title = source.title.trim().take(160)
        val path = source.path.trim().take(240)
        if (title.isBlank() || path.isBlank()) null else RemoteQuestionSource(title, path)
    }
    return MockInterviewRagOutcome.Hit(context, sources, result.elapsedMillis)
}

internal fun mockInterviewRagBindingKey(
    sessionId: String,
    settings: MockInterviewSettings,
    enabled: Boolean,
    baseUrl: String,
    providerId: String?,
    providerModel: String?,
    providerBaseUrl: String? = null,
    providerProtocol: ProviderProtocol? = null,
): String {
    val binding = listOf(
        sessionId, settings.role, settings.questionCount.toString(), settings.language,
        settings.jobDescription, settings.resumeId.orEmpty(), settings.projectIds.joinToString("\u001f"),
        enabled.toString(), RemoteQuestionLibrary.normalizeBaseUrl(baseUrl).orEmpty(),
        providerId.orEmpty(), providerModel.orEmpty(), providerBaseUrl.orEmpty(), providerProtocol?.name.orEmpty(),
    ).joinToString("\u001e")
    return MessageDigest.getInstance("SHA-256").digest(binding.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }
}

internal fun MockInterviewRagOutcome.notice(): String = when (this) {
    MockInterviewRagOutcome.Disabled -> "模拟面试题库已关闭，本次仅使用本场资料。"
    MockInterviewRagOutcome.NotConfigured -> "模拟面试题库未配置，本次仅使用本场资料。"
    MockInterviewRagOutcome.NoKeywords -> "没有可用于题库检索的岗位技术关键词，本次仅使用本场资料。"
    is MockInterviewRagOutcome.Unavailable -> when (failure) {
        RemoteQuestionFailure.CONNECTIVITY -> "题库连接失败（约${elapsedSeconds(elapsedMillis)}秒），继续出题，不使用题库内容。"
        RemoteQuestionFailure.HTTP_STATUS -> "题库服务返回HTTP ${httpStatus ?: "错误"}（约${elapsedSeconds(elapsedMillis)}秒），继续出题，不使用题库内容。"
        RemoteQuestionFailure.MALFORMED_RESPONSE -> "题库响应格式无效（约${elapsedSeconds(elapsedMillis)}秒），继续出题，不使用题库内容。"
        RemoteQuestionFailure.TIMEOUT -> if (preparation) {
            "题库准备请求超时（约${elapsedSeconds(elapsedMillis)}秒），可以重试或取消。"
        } else "题库检索请求超时（约${elapsedSeconds(elapsedMillis)}秒），继续出题，不使用题库内容。"
    }
    MockInterviewRagOutcome.NoResults -> "题库没有相关内容，本次继续生成，不使用题库内容。"
    is MockInterviewRagOutcome.Hit -> "已采用题库技术参考（${sources.size}个来源）。"
}

private fun elapsedSeconds(milliseconds: Long): String =
    "%.1f".format(java.util.Locale.ROOT, milliseconds.coerceAtLeast(0) / 1_000.0)

internal fun mockInterviewRagCacheNotice(session: MockInterviewSession, bindingKey: String): String =
    if (session.matchingRagReference(bindingKey) != null) {
        "本场复用已命中的题库技术参考。"
    } else {
        "本场没有可复用的题库技术参考，继续评分。"
    }

internal fun mockInterviewRagProgressNotice(
    settings: MockInterviewSettings,
    enabled: Boolean,
    baseUrl: String,
): String = when {
    !enabled -> MockInterviewRagOutcome.Disabled.notice()
    !RemoteQuestionLibrary.isValidBaseUrl(baseUrl) -> MockInterviewRagOutcome.NotConfigured.notice()
    mockInterviewRagQuery(settings).isBlank() -> MockInterviewRagOutcome.NoKeywords.notice()
    else -> "正在检索本场岗位技术题库…"
}

internal const val MAX_RAG_REFERENCE_CHARS = 3_000
