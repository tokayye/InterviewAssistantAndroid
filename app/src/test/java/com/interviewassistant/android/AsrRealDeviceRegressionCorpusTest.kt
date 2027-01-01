package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * AI-170 R1: table-driven regression corpus built from real device mis-transcriptions.
 * Every positive asserts the exact corrected text, verbatim raw text preservation, and
 * the correction span reason. Every negative must remain byte-for-byte unchanged even
 * under strong technical/OAuth context hints.
 */
class AsrRealDeviceRegressionCorpusTest {
    private fun loadSeed(): List<TechnicalVocabularyEntry> {
        val candidates = listOf(
            File("src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
            File("app/src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate bundled ${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}")
        return TechnicalVocabularySeedLoader.parseSeedJson(file.readText(StandardCharsets.UTF_8)).entries
    }

    private data class PositiveCase(
        val raw: String,
        val expected: String,
        val expectedReplacementPrefixes: List<String>,
    )

    @Test
    fun realDevicePositiveCorpusCorrectsTextPreservesRawAndSpanReasons() {
        val seedEntries = loadSeed()
        val cases = listOf(
            PositiveCase(
                raw = "How to integrate after pointer?",
                expected = "How to integrate OAuth 2.0?",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            PositiveCase(
                raw = "Spring Getaway 怎么和 Also Too 结合？",
                expected = "Spring Gateway 怎么和 OAuth 2.0 结合？",
                expectedReplacementPrefixes = listOf("Spring Gateway", "OAuth 2.0"),
            ),
            PositiveCase(
                raw = "聊一聊spring get away。",
                expected = "聊一聊Spring Gateway。",
                expectedReplacementPrefixes = listOf("Spring Gateway"),
            ),
            PositiveCase(
                raw = "什么是spring getaway？",
                expected = "什么是Spring Gateway？",
                expectedReplacementPrefixes = listOf("Spring Gateway"),
            ),
            PositiveCase(
                raw = "你有用过also2.0吗？",
                expected = "你有用过OAuth 2.0吗？",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            PositiveCase(
                raw = "你用过OS2.0吗？",
                expected = "你用过OAuth 2.0吗？",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            PositiveCase(
                raw = "怎么集成 OS 2.0 做登录？",
                expected = "怎么集成 OAuth 2.0 做登录？",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            PositiveCase(
                raw = "你用过OUS2.0吗？",
                expected = "你用过OAuth 2.0吗？",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            PositiveCase(
                raw = "OAuth 二是怎么做鉴权的？",
                expected = "OAuth 2.0 是怎么做鉴权的？",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            PositiveCase(
                raw = "Spring Gateway怎么和oss2.0结合？",
                expected = "Spring Gateway怎么和OAuth 2.0结合？",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            PositiveCase(
                raw = "你用过OSs2.0吗？",
                expected = "你用过OAuth 2.0吗？",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            PositiveCase(
                raw = "OSs2.0吗？",
                expected = "OAuth 2.0吗？",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            PositiveCase(
                raw = "Oth2.0吗？",
                expected = "OAuth 2.0吗？",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            PositiveCase(
                raw = "请介绍一下OSOS2.0的授权流程。",
                expected = "请介绍一下OAuth 2.0的授权流程。",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            PositiveCase(
                raw = "How does OOth 2.0 authorization work?",
                expected = "How does OAuth 2.0 authorization work?",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            // Existing OYO/0Y0 authentication-context cases stay intact.
            PositiveCase(
                raw = "OYO怎么实现？",
                expected = "OAuth 2.0怎么实现？",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
            PositiveCase(
                raw = "0Y0授权流程是什么",
                expected = "OAuth 2.0授权流程是什么",
                expectedReplacementPrefixes = listOf("OAuth 2.0"),
            ),
        )
        cases.forEach { case ->
            val result = AsrContextCorrector.correct(
                rawText = case.raw,
                contextHints = "OAuth 2.0 Spring Gateway Spring Security",
                vocabularyEntries = seedEntries,
            )
            assertEquals("rawText must stay verbatim for: ${case.raw}", case.raw, result.rawText)
            assertEquals("correctedText mismatch for: ${case.raw}", case.expected, result.correctedText)
            assertTrue("expected changes for: ${case.raw}", result.hasChanges)
            assertTrue("expected spans for: ${case.raw}", result.spans.isNotEmpty())
            assertTrue(
                "all AI-170 device spans must use CONTEXT_DISAMBIGUATION for: ${case.raw} -> ${result.spans}",
                result.spans.all { it.reason == AsrCorrectionReason.CONTEXT_DISAMBIGUATION },
            )
            val actualReplacements = result.spans.map { it.replacement.trim() }
            assertEquals(
                "unexpected span replacements for: ${case.raw}",
                case.expectedReplacementPrefixes,
                actualReplacements,
            )
        }
    }

    @Test
    fun realDeviceNegativeCorpusStaysUntouchedEvenWithStrongContext() {
        val seedEntries = loadSeed()
        val negatives = listOf(
            "你用过oss吗？",
            "阿里云 OSS 怎么做分片上传？",
            "阿里云 OSS 2.0 对象存储 bucket 分片上传怎么配置？",
            "How do you use OSS 2.0 for object storage?",
            "How to use OSS2.0 SDK?",
            "鸿蒙 OS 2.0 有什么新特性？",
            "这个 OS 2.0 的内核调度怎么做的？",
            "OS 2.0 操作系统有什么新特性？",
            "What is new in OS 2.0 kernel?",
            "OS 2.0 系统更新了什么？",
            "升级到 OS 2.0 后耗电怎么办？",
            "OS 2.0 有什么新特性？",
            "What is new in OS 2.0?",
            "OS2.0 内核升级了什么？",
            "HarmonyOS 2.0",
            "iOS 2.0",
            "macOS 2.0",
            "Web 2.0 是什么？",
            "We planned a spring getaway to the beach",
            "He is also too busy",
            "What happens after pointer dereference in C++",
        )
        negatives.forEach { raw ->
            val result = AsrContextCorrector.correct(
                rawText = raw,
                contextHints = "OAuth 2.0 Spring Gateway Spring Security",
                recentConversationContext = "刚才在讨论 OAuth 2.0 鉴权流程",
                vocabularyEntries = seedEntries,
            )
            assertEquals("negative rawText must stay verbatim: $raw", raw, result.rawText)
            assertEquals("negative correctedText must stay unchanged: $raw", raw, result.correctedText)
            assertFalse("negative must not report changes: $raw", result.hasChanges)
            assertTrue("negative must not emit spans: $raw -> ${result.spans}", result.spans.isEmpty())
        }
    }

    @Test
    fun ossoWithoutVersionIsOnlyRecoveredWithExplicitOAuthRecentConversation() {
        val seedEntries = loadSeed()
        val raw = "你有用过osso吗？"

        // Default: no OAuth recent conversation -> untouched.
        val defaultResult = AsrContextCorrector.correct(
            rawText = raw,
            vocabularyEntries = seedEntries,
        )
        assertEquals(raw, defaultResult.rawText)
        assertEquals(raw, defaultResult.correctedText)
        assertFalse(defaultResult.hasChanges)

        // Only static context hints (not recent conversation) -> still untouched.
        val hintsOnly = AsrContextCorrector.correct(
            rawText = raw,
            contextHints = "OAuth 2.0 Spring Security",
            vocabularyEntries = seedEntries,
        )
        assertEquals(raw, hintsOnly.correctedText)

        // Recent conversation mentions a different topic -> untouched.
        val otherTopic = AsrContextCorrector.correct(
            rawText = raw,
            recentConversationContext = "刚才上一题问了 Redis 缓存和 MySQL 索引",
            vocabularyEntries = seedEntries,
        )
        assertEquals(raw, otherTopic.correctedText)

        // Recent conversation explicitly mentions OAuth -> recovered with preserved raw text.
        val oauthRecent = AsrContextCorrector.correct(
            rawText = raw,
            recentConversationContext = "刚才上一题问了 OAuth 2.0 的鉴权流程",
            vocabularyEntries = seedEntries,
        )
        assertEquals(raw, oauthRecent.rawText)
        assertEquals("你有用过OAuth 2.0吗？", oauthRecent.correctedText)
        assertTrue(
            "expected OAuth 2.0 CONTEXT_DISAMBIGUATION span",
            oauthRecent.spans.any {
                it.replacement == "OAuth 2.0" && it.reason == AsrCorrectionReason.CONTEXT_DISAMBIGUATION
            },
        )
    }
}
