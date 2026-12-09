package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

class TechnicalVocabularySeedAndStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun loadBundledSeed(): TechnicalVocabularySeedDocument {
        val candidates = listOf(
            File("src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
            File("app/src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate bundled ${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}")
        return TechnicalVocabularySeedLoader.parseSeedJson(file.readText(StandardCharsets.UTF_8))
    }

    @Test
    fun bundledSeedHas158UniqueTermsEmptyAliasesAndHonestMetadata() {
        val seed = loadBundledSeed()
        assertEquals(1, seed.schemaVersion)
        assertEquals(158, seed.entries.size)

        val uniqueKeys = seed.entries.map { TechnicalVocabularyValidator.canonicalKey(it.term) }.toSet()
        assertEquals(158, uniqueKeys.size)

        val uniqueIds = seed.entries.map { it.id }.toSet()
        assertEquals(158, uniqueIds.size)

        assertTrue(seed.entries.all { it.isBuiltIn && it.isActive && it.aliases.isEmpty() })
        assertTrue(seed.purpose.contains("SenseVoice"))
        assertTrue(seed.verificationNote.contains("未宣称"))
        assertEquals(3, seed.referenceUrls.size)

        val byTerm = seed.entries.associateBy { it.term }
        listOf("Go", "Rust", "Room", "Spring", "SQL", "REST", "Flow").forEach { term ->
            assertTrue("Expected '$term' to be marked ambiguous", byTerm[term]?.ambiguous == true)
        }
        listOf("MySQL", "Redis", "Spring Boot", "Kubernetes", "Jetpack Compose", "OkHttp").forEach { term ->
            assertFalse("Expected '$term' to be unambiguous", byTerm[term]?.ambiguous == true)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun seedParserRejectsDuplicateTerms() {
        val dupJson = """
            {
              "schemaVersion": 1,
              "terms": [
                {"term": "Redis", "category": "database", "aliases": []},
                {"term": "redis", "category": "database", "aliases": []}
              ]
            }
        """.trimIndent()
        TechnicalVocabularySeedLoader.parseSeedJson(dupJson)
    }

    @Test(expected = IllegalArgumentException::class)
    fun seedParserRejectsPrePopulatedAliases() {
        val withAliasJson = """
            {
              "schemaVersion": 1,
              "terms": [
                {"term": "Redis", "category": "database", "aliases": ["read this"]}
              ]
            }
        """.trimIndent()
        TechnicalVocabularySeedLoader.parseSeedJson(withAliasJson)
    }

    @Test
    fun atomicSavePreservesOldFileWhenValidationFailsOrOverLimit() {
        val dir = tempFolder.newFolder("vocab_store")
        val store = TechnicalVocabularyStore(dir)

        val initialOverlay = TechnicalVocabularyLocalOverlay(
            userEntries = listOf(
                TechnicalVocabularyEntry(
                    id = "user:clickhouse",
                    term = "ClickHouse",
                    category = TechnicalVocabularyCategory.DATABASE,
                    source = TechnicalVocabularySource.USER,
                    status = TechnicalVocabularyStatus.ACTIVE,
                    aliases = listOf(
                        TechnicalVocabularyAlias(
                            text = "click house",
                            matchKind = AliasMatchKind.EXACT_SPELLING,
                            confirmedByUser = true,
                            requiresTechnicalContext = false,
                        ),
                    ),
                    note = "OLAP engine",
                    updatedAtEpochMs = 100L,
                ),
            ),
            updatedAtEpochMs = 100L,
        )
        assertTrue(store.saveOverlay(initialOverlay).isSuccess)
        val primaryFile = File(dir, TechnicalVocabularyStore.PRIMARY_FILE_NAME)
        val originalBytes = primaryFile.readBytes()

        // Attempt to save an overlay exceeding MAX_USER_ENTRIES.
        val overLimitEntries = (1..(TechnicalVocabularyLimits.MAX_USER_ENTRIES + 1)).map { idx ->
            TechnicalVocabularyEntry(
                id = "user:term-$idx",
                term = "TermName$idx",
                category = TechnicalVocabularyCategory.CUSTOM,
                source = TechnicalVocabularySource.USER,
                status = TechnicalVocabularyStatus.ACTIVE,
            )
        }
        val overLimitResult = store.saveOverlay(
            TechnicalVocabularyLocalOverlay(userEntries = overLimitEntries),
        )
        assertTrue(overLimitResult.isFailure)
        assertTrue(originalBytes.contentEquals(primaryFile.readBytes()))

        // Attempt to save unsupported schema version.
        val badSchemaResult = store.saveOverlay(
            TechnicalVocabularyLocalOverlay(schemaVersion = 99),
        )
        assertTrue(badSchemaResult.isFailure)
        assertTrue(originalBytes.contentEquals(primaryFile.readBytes()))

        // Reload confirms initial data is completely intact.
        val reloaded = store.loadOverlay()
        assertFalse(reloaded.primaryCorrupted)
        assertEquals(1, reloaded.overlay.userEntries.size)
        assertEquals("ClickHouse", reloaded.overlay.userEntries.first().term)
    }

    @Test
    fun corruptedPrimaryRecoversFromBackupAndNeverCrashes() {
        val dir = tempFolder.newFolder("vocab_backup")
        val store = TechnicalVocabularyStore(dir)

        val first = TechnicalVocabularyLocalOverlay(
            userEntries = listOf(
                TechnicalVocabularyEntry(
                    id = "user:duckdb",
                    term = "DuckDB",
                    category = TechnicalVocabularyCategory.DATABASE,
                    source = TechnicalVocabularySource.USER,
                    status = TechnicalVocabularyStatus.ACTIVE,
                ),
            ),
            updatedAtEpochMs = 1L,
        )
        val second = first.copy(
            userEntries = first.userEntries + TechnicalVocabularyEntry(
                id = "user:trino",
                term = "Trino",
                category = TechnicalVocabularyCategory.DATABASE,
                source = TechnicalVocabularySource.USER,
                status = TechnicalVocabularyStatus.ACTIVE,
            ),
            updatedAtEpochMs = 2L,
        )
        assertTrue(store.saveOverlay(first).isSuccess)
        assertTrue(store.saveOverlay(second).isSuccess)

        // Corrupt primary file on disk.
        val primaryFile = File(dir, TechnicalVocabularyStore.PRIMARY_FILE_NAME)
        primaryFile.writeText("{not valid json!!!", StandardCharsets.UTF_8)

        val loaded = store.loadOverlay()
        assertTrue(loaded.primaryCorrupted)
        assertTrue(loaded.recoveredFromBackup)
        assertEquals(listOf("DuckDB"), loaded.overlay.userEntries.map { it.term })
    }

    @Test
    fun malformedAndOversizedImportJsonAreRejectedWithoutMutatingStore() {
        val seed = loadBundledSeed()
        val current = TechnicalVocabularyLocalOverlay()

        assertTrue(TechnicalVocabularyTransferCodec.previewImport("", seed, current).isFailure)
        assertTrue(TechnicalVocabularyTransferCodec.previewImport("{broken", seed, current).isFailure)
        assertTrue(
            TechnicalVocabularyTransferCodec.previewImport(
                """{"schemaVersion": 999, "userEntries": []}""",
                seed,
                current,
            ).isFailure,
        )

        val hugePayload = "{\"schemaVersion\":1,\"userEntries\":[{\"term\":\"" +
            "A".repeat(TechnicalVocabularyLimits.MAX_JSON_BYTES + 100) + "\"}]}"
        assertTrue(TechnicalVocabularyTransferCodec.previewImport(hugePayload, seed, current).isFailure)
    }

    @Test
    fun importPreviewValidatesUnconfirmedAliasesAndBuiltInCollisions() {
        val seed = loadBundledSeed()
        val current = TechnicalVocabularyLocalOverlay()
        val importJson = """
            {
              "format": "${TechnicalVocabularyTransferCodec.FORMAT_IDENTIFIER}",
              "schemaVersion": 1,
              "builtInOverrides": [
                {
                  "builtInId": "builtin:redis",
                  "enabled": true,
                  "aliases": [
                    {"text": "瑞迪斯", "matchKind": "phonetic_or_fuzzy", "confirmedByUser": true, "requiresTechnicalContext": true},
                    {"text": "unconfirmed alias", "matchKind": "phonetic_or_fuzzy", "confirmedByUser": false, "requiresTechnicalContext": true}
                  ]
                },
                {
                  "builtInId": "builtin:does-not-exist",
                  "enabled": false
                }
              ],
              "userEntries": [
                {"term": "ClickHouse", "category": "database", "status": "active"},
                {"term": "Redis", "category": "database", "status": "active"},
                {"term": "A", "category": "custom", "status": "active"}
              ]
            }
        """.trimIndent()

        val preview = TechnicalVocabularyTransferCodec.previewImport(importJson, seed, current).getOrThrow()
        assertEquals(1, preview.newUserEntries.size)
        assertEquals("ClickHouse", preview.newUserEntries.first().term)
        assertEquals(1, preview.updatedBuiltInOverrides.size)
        assertEquals(
            listOf("瑞迪斯"),
            preview.updatedBuiltInOverrides.first().aliases.map { it.text },
        )
        // Unknown built-in, built-in collision "Redis", and 1-char "A" are skipped cleanly.
        assertEquals(3, preview.skippedItems.size)
        assertTrue(preview.warnings.any { it.contains("unconfirmed") })
    }
}
