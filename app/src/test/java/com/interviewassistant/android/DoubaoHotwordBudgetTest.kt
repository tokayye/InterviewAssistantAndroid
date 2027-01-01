package com.interviewassistant.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AI-170 R3: Doubao bidirectional streaming hotword budget (conservative <= 80 tokens). */
class DoubaoHotwordBudgetTest {
    private val expectedHotwords = listOf(
        "OAuth 2.0", "OAuth", "Spring Gateway", "Spring Cloud", "Gateway", "JWT",
        "SSO", "OIDC", "Redis", "Kafka", "MySQL", "Spring Boot",
        "Kubernetes", "Android", "Kotlin", "Compose", "Coroutines", "Docker",
        "Nginx", "Elasticsearch", "RocketMQ", "RabbitMQ", "PostgreSQL", "MongoDB",
        "JVM", "Netty", "Dubbo", "Nacos", "Sentinel", "ZooKeeper",
        "Prometheus", "WebSocket", "GraphQL", "gRPC", "HTTP/2", "TLS",
    )

    @Test
    fun estimatorCountsAsciiWordsDigitAndPunctuationRunsCjkCharsAndEntryOverhead() {
        assertEquals(5, DoubaoRequestContext.estimateHotwordTokens("OAuth 2.0"))
        assertEquals(2, DoubaoRequestContext.estimateHotwordTokens("OAuth"))
        assertEquals(3, DoubaoRequestContext.estimateHotwordTokens("Spring Gateway"))
        assertEquals(4, DoubaoRequestContext.estimateHotwordTokens("HTTP/2"))
        assertEquals(4, DoubaoRequestContext.estimateHotwordTokens("CI/CD"))
        assertEquals(6, DoubaoRequestContext.estimateHotwordTokens("欧斯2.0"))
    }

    @Test
    fun hotwordsStayWithinBudgetAndKeepHighValueTermsFirst() {
        val hotwords = DoubaoRequestContext.technicalHotwords
        assertEquals(expectedHotwords, hotwords)
        assertEquals(
            "high-value terms must stay first in priority order",
            listOf(
                "OAuth 2.0", "OAuth", "Spring Gateway", "Spring Cloud", "Gateway",
                "JWT", "SSO", "OIDC", "Redis", "Kafka", "MySQL", "Spring Boot",
            ),
            hotwords.take(12),
        )
        val estimated = DoubaoRequestContext.estimateHotwordListTokens(hotwords)
        assertTrue("estimated tokens $estimated must be <= 80", estimated <= 80)
        assertEquals(80, estimated)
        assertEquals(80, DoubaoRequestContext.MAX_HOTWORD_TOKEN_BUDGET)
        assertEquals(hotwords.size, hotwords.distinct().size)

        // Low-value tail terms that no longer fit are dropped.
        val dropped = DoubaoRequestContext.prioritizedTechnicalHotwords.filterNot { it in hotwords }
        assertEquals(listOf("CI/CD", "React", "Vue", "TypeScript", "Microservices"), dropped)
        assertTrue(
            "selection must preserve priority order",
            hotwords == DoubaoRequestContext.prioritizedTechnicalHotwords.filter { it in hotwords },
        )
    }

    @Test
    fun hotwordJsonAndAllowlistContainOnlyGenericTechnicalTermsWithZeroPrivateData() {
        val genericTechnicalPattern = Regex("^[A-Za-z0-9 ./+\\-]+$")
        val hotwords = DoubaoRequestContext.technicalHotwords
        assertTrue(
            "hotwords must be generic technical terms only",
            hotwords.all { it.isNotBlank() && it.length <= 20 && genericTechnicalPattern.matches(it) },
        )
        val privateMarkers = listOf("resume", "简历", "JD", "phone", "email", "@", "http://", "https://")
        assertTrue(
            "hotwords must not contain private markers",
            hotwords.none { word -> privateMarkers.any { marker -> word.contains(marker, ignoreCase = true) } },
        )

        val json = JSONObject(DoubaoRequestContext.hotwordContextJson())
        assertEquals(setOf("hotwords"), json.keySet())
        val array = json.getJSONArray("hotwords")
        assertEquals(hotwords.size, array.length())
        val words = (0 until array.length()).map { array.getJSONObject(it).getString("word") }
        assertEquals(hotwords, words)
        (0 until array.length()).forEach { index ->
            assertEquals(setOf("word"), array.getJSONObject(index).keySet())
        }
        assertFalse(json.toString().contains("简历"))
    }
}
