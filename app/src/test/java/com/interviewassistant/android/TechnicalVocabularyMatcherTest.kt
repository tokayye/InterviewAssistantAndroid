package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets

class TechnicalVocabularyMatcherTest {
    private fun loadSeedEntries(): List<TechnicalVocabularyEntry> {
        val candidates = listOf(
            File("src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
            File("app/src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate bundled ${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}")
        return TechnicalVocabularySeedLoader.parseSeedJson(file.readText(StandardCharsets.UTF_8)).entries
    }

    @Test
    fun normalizesUnambiguousCanonicalCasingWithStrictWordBoundaries() {
        val entries = loadSeedEntries()
        val input = "请对比 mysql、redis、grpc、okhttp 和 spring boot 的特点。"
        val result = TechnicalVocabularyMatcher.suggestCorrection(input, entries)

        assertEquals(input, result.originalText)
        assertEquals("请对比 MySQL、Redis、gRPC、OkHttp 和 Spring Boot 的特点。", result.suggestedText)
        assertTrue(result.hasChanges)
        assertEquals(5, result.matches.size)
        assertTrue(result.matches.all { it.basis == TechnicalVocabularyMatchBasis.CANONICAL_CASE_NORMALIZATION })

        // Embedded Latin words must never be modified.
        val boundaryInput = "redistribution springtime my_redis_key google trust bedroom"
        val boundaryResult = TechnicalVocabularyMatcher.suggestCorrection(boundaryInput, entries)
        assertFalse(boundaryResult.hasChanges)
        assertEquals(boundaryInput, boundaryResult.suggestedText)
    }

    @Test
    fun longestMatchFirstProtectsOverlappingTermsAndPreventsCrossTermConfusion() {
        val entries = loadSeedEntries()

        val overlapInput = "请解释 spring boot、spring security、redis streams、oauth 2.0、stateflow 和 postgresql 的区别。"
        val overlapResult = TechnicalVocabularyMatcher.suggestCorrection(overlapInput, entries)
        assertEquals(
            "请解释 Spring Boot、Spring Security、Redis Streams、OAuth 2.0、StateFlow 和 PostgreSQL 的区别。",
            overlapResult.suggestedText,
        )

        // SQL must never become MySQL; Spring must never become Spring Boot.
        val distinctInput = "请说明 SQL 查询优化，以及 Spring 与 Spring Boot、SQL 与 MySQL 的区别。"
        val distinctResult = TechnicalVocabularyMatcher.suggestCorrection(distinctInput, entries)
        assertFalse(distinctResult.hasChanges)
        assertEquals(distinctInput, distinctResult.suggestedText)

        // Lowercase sql + mysql in technical sentence normalize independently without corrupting each other.
        val mixedSqlInput = "请说明 sql 和 mysql 的索引优化方案。"
        val mixedSqlResult = TechnicalVocabularyMatcher.suggestCorrection(mixedSqlInput, entries)
        assertEquals("请说明 SQL 和 MySQL 的索引优化方案。", mixedSqlResult.suggestedText)
    }

    @Test
    fun blocksOrdinaryEnglishAndNegativeFalseReplacements() {
        val entries = loadSeedEntries()
        val safeSentences = listOf(
            "Please read this document carefully.",
            "Let's go to the room before it gets rust.",
            "Can we go to the next room after the Docker demo?",
            "spring 需要浇水。",
            "Take a rest and check customer service top secret.",
            "Do not use my sequel here without context.",
            "We need a quick whisper in the meeting room.",
        )
        for (sentence in safeSentences) {
            val result = TechnicalVocabularyMatcher.suggestCorrection(
                text = sentence,
                entries = entries,
                contextHints = "Go Rust Room Spring Redis MySQL",
            )
            assertEquals("Unexpected replacement in: $sentence", sentence, result.suggestedText)
            assertFalse("Expected no changes in: $sentence", result.hasChanges)
        }
    }

    @Test
    fun normalizesAmbiguousTermsOnlyWithSameSentenceTechnicalContext() {
        val entries = loadSeedEntries()

        val roomTech = "我们在 Android 里用 room 做本地数据库缓存。"
        val roomResult = TechnicalVocabularyMatcher.suggestCorrection(roomTech, entries, contextHints = "Room")
        assertEquals("我们在 Android 里用 Room 做本地数据库缓存。", roomResult.suggestedText)
        assertEquals(1, roomResult.matches.size)
        assertTrue(roomResult.matches.first().contextEvidence.isNotEmpty())

        val goRustTech = "我们后端用 go 和 rust 写高并发微服务。"
        val goRustResult = TechnicalVocabularyMatcher.suggestCorrection(goRustTech, entries)
        assertEquals("我们后端用 Go 和 Rust 写高并发微服务。", goRustResult.suggestedText)
        assertEquals(2, goRustResult.matches.size)
    }

    @Test
    fun phoneticAliasRequiresUserConfirmationAndSameSentenceTechnicalContext() {
        val baseEntries = loadSeedEntries()

        // 1. Unconfirmed phonetic alias must NEVER apply even with strong technical context.
        val unconfirmedEntries = baseEntries.map { entry ->
            if (entry.term == "Redis") {
                entry.copy(
                    aliases = listOf(
                        TechnicalVocabularyAlias(
                            text = "read this",
                            matchKind = AliasMatchKind.PHONETIC_OR_FUZZY,
                            confirmedByUser = false,
                            requiresTechnicalContext = true,
                        ),
                    ),
                )
            } else {
                entry
            }
        }
        val techSentence = "高并发下 read this 缓存击穿怎么排查？"
        val unconfirmedResult = TechnicalVocabularyMatcher.suggestCorrection(techSentence, unconfirmedEntries)
        assertFalse(unconfirmedResult.hasChanges)
        assertEquals(techSentence, unconfirmedResult.suggestedText)

        // 2. Confirmed phonetic alias STILL must not replace ordinary English "read this" without tech context.
        val confirmedEntries = baseEntries.map { entry ->
            if (entry.term == "Redis") {
                entry.copy(
                    aliases = listOf(
                        TechnicalVocabularyAlias(
                            text = "read this",
                            matchKind = AliasMatchKind.PHONETIC_OR_FUZZY,
                            confirmedByUser = true,
                            requiresTechnicalContext = true,
                        ),
                        TechnicalVocabularyAlias(
                            text = "瑞迪斯",
                            matchKind = AliasMatchKind.PHONETIC_OR_FUZZY,
                            confirmedByUser = true,
                            requiresTechnicalContext = true,
                        ),
                    ),
                )
            } else {
                entry
            }
        }
        val ordinaryEnglish = "Please read this carefully before replying."
        val ordinaryResult = TechnicalVocabularyMatcher.suggestCorrection(ordinaryEnglish, confirmedEntries)
        assertFalse(ordinaryResult.hasChanges)
        assertEquals(ordinaryEnglish, ordinaryResult.suggestedText)

        val chineseWithoutTechContext = "你可以先 read this 一下这段话吗？"
        val noCueResult = TechnicalVocabularyMatcher.suggestCorrection(chineseWithoutTechContext, confirmedEntries)
        assertFalse(noCueResult.hasChanges)

        // 3. Confirmed phonetic alias applies when same sentence contains technical context, preserving originalText.
        val confirmedTechResult = TechnicalVocabularyMatcher.suggestCorrection(techSentence, confirmedEntries)
        assertEquals(techSentence, confirmedTechResult.originalText)
        assertEquals("高并发下 Redis 缓存击穿怎么排查？", confirmedTechResult.suggestedText)
        assertEquals(1, confirmedTechResult.matches.size)
        val match = confirmedTechResult.matches.first()
        assertEquals(TechnicalVocabularyMatchBasis.CONFIRMED_PHONETIC_ALIAS_WITH_CONTEXT, match.basis)
        assertEquals("read this", match.originalSpan)
        assertEquals("Redis", match.replacement)
        assertTrue(match.contextEvidence.isNotEmpty())

        val chineseAliasResult = TechnicalVocabularyMatcher.suggestCorrection("请说说瑞迪斯缓存穿透怎么防？", confirmedEntries)
        assertEquals("请说说Redis缓存穿透怎么防？", chineseAliasResult.suggestedText)
    }

    @Test
    fun disabledAndPendingEntriesDoNotParticipateInMatching() {
        val entries = listOf(
            TechnicalVocabularyEntry(
                id = "builtin:redis",
                term = "Redis",
                category = TechnicalVocabularyCategory.DATABASE,
                source = TechnicalVocabularySource.BUILTIN,
                status = TechnicalVocabularyStatus.DISABLED,
            ),
            TechnicalVocabularyEntry(
                id = "candidate:clickhouse",
                term = "ClickHouse",
                category = TechnicalVocabularyCategory.DATABASE,
                source = TechnicalVocabularySource.MATERIAL_CANDIDATE,
                status = TechnicalVocabularyStatus.PENDING_CONFIRMATION,
            ),
        )
        val input = "请说说 redis 和 clickhouse 的架构。"
        val result = TechnicalVocabularyMatcher.suggestCorrection(input, entries)
        assertFalse(result.hasChanges)
        assertEquals(input, result.suggestedText)
    }
}
