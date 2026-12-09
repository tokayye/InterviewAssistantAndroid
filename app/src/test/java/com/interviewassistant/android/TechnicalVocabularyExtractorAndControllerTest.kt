package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

class TechnicalVocabularyExtractorAndControllerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createController(): TechnicalVocabularyController {
        val candidates = listOf(
            File("src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
            File("app/src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate bundled ${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}")
        val seed = TechnicalVocabularySeedLoader.parseSeedJson(file.readText(StandardCharsets.UTF_8))
        val store = TechnicalVocabularyStore(tempFolder.newFolder())
        return TechnicalVocabularyController(seed = seed, store = store, nowProvider = { 1_700_000_000_000L })
    }

    @Test
    fun extractedMaterialCandidatesStayPendingUntilExplicitlyConfirmed() {
        val controller = createController()
        // Synthetic job description & project snippet only (no real private data).
        val syntheticMaterial = """
            Contact: hr.team@example.com https://example.com/jobs/123456 Phone: 13800138000
            Requirements (JD / KPI):
            - Built OLAP pipeline with ClickHouse, GraphRAG, HNSW, BM25, and Jetpack DataStore.
            - Experienced in Redis, MySQL, Kotlin, and gRPC-Web.
        """.trimIndent()

        val report = controller.extractCandidatesFromMaterial(syntheticMaterial)
        val candidateTerms = report.candidates.map { it.term }.toSet()

        assertTrue("ClickHouse" in candidateTerms)
        assertTrue("GraphRAG" in candidateTerms)
        assertTrue("HNSW" in candidateTerms)
        assertTrue("BM25" in candidateTerms)
        assertTrue("Jetpack DataStore" in candidateTerms)

        // Already built-in terms are not duplicated as new candidates, and non-tech / PII tokens are excluded.
        assertFalse("Redis" in candidateTerms)
        assertFalse("MySQL" in candidateTerms)
        assertFalse("JD" in candidateTerms)
        assertFalse("KPI" in candidateTerms)
        assertTrue(report.candidates.none { it.term.contains("@") || it.term.contains("13800") || it.term.contains("http") })
        assertTrue(report.candidates.all { it.status == TechnicalVocabularyStatus.PENDING_CONFIRMATION })

        // Before confirmation, candidate MUST NOT participate in correction.
        val beforeConfirm = controller.suggestCorrection("请介绍 clickhouse 和 graphrag 的使用。")
        assertFalse(beforeConfirm.hasChanges)

        // Confirm ClickHouse explicitly -> now becomes active custom term and participates in correction.
        val clickHouseCandidate = controller.state.value.pendingCandidates.first { it.term == "ClickHouse" }
        assertTrue(controller.confirmCandidate(clickHouseCandidate.id).isSuccess)
        assertTrue(controller.state.value.pendingCandidates.none { it.id == clickHouseCandidate.id })

        val afterConfirm = controller.suggestCorrection("请介绍 clickhouse 和 graphrag 的使用。")
        assertEquals("请介绍 ClickHouse 和 graphrag 的使用。", afterConfirm.suggestedText)
        assertEquals(1, afterConfirm.matches.size)
    }

    @Test
    fun builtInTermCanBeDisabledAndEditedButCannotBeDeletedWhileUserTermCanBeDeleted() {
        val controller = createController()

        // Built-in delete must fail.
        val deleteBuiltIn = controller.deleteUserTerm("builtin:redis")
        assertTrue(deleteBuiltIn.isFailure)

        // Built-in disable stops matching.
        assertTrue(controller.setEntryEnabled("builtin:redis", false).isSuccess)
        val disabledMatch = controller.suggestCorrection("请说说 redis 缓存架构。")
        assertFalse(disabledMatch.hasChanges)

        // Re-enable built-in restores matching.
        assertTrue(controller.setEntryEnabled("builtin:redis", true).isSuccess)
        val enabledMatch = controller.suggestCorrection("请说说 redis 缓存架构。")
        assertEquals("请说说 Redis 缓存架构。", enabledMatch.suggestedText)

        // User custom term can be added, updated, disabled, and deleted.
        val added = controller.addUserTerm(
            rawTerm = "DuckDB",
            category = TechnicalVocabularyCategory.DATABASE,
            note = "Embedded analytics",
        ).getOrThrow()
        assertTrue(controller.state.value.entries.any { it.id == added.id })

        assertTrue(
            controller.updateEntry(
                entryId = added.id,
                newTerm = "DuckDB",
                newCategory = TechnicalVocabularyCategory.DATABASE,
                newAmbiguous = false,
                newAliases = listOf(
                    TechnicalVocabularyAlias(
                        text = "duck db",
                        matchKind = AliasMatchKind.EXACT_SPELLING,
                        confirmedByUser = true,
                        requiresTechnicalContext = false,
                    ),
                ),
                newNote = "Local OLAP",
            ).isSuccess,
        )
        assertEquals(
            "我们使用 DuckDB 做本地分析。",
            controller.suggestCorrection("我们使用 duck db 做本地分析。").suggestedText,
        )

        assertTrue(controller.deleteUserTerm(added.id).isSuccess)
        assertTrue(controller.state.value.entries.none { it.id == added.id })
    }

    @Test
    fun exportAndImportRequirePreviewBeforeApplying() {
        val sourceController = createController()
        assertTrue(sourceController.addUserTerm("LiteLLM", TechnicalVocabularyCategory.AI).isSuccess)
        assertTrue(sourceController.setEntryEnabled("builtin:flask", false).isSuccess)

        val exportedJson = sourceController.exportUserVocabularyJson()

        val targetController = createController()
        val preview = targetController.previewImportJson(exportedJson).getOrThrow()
        assertEquals(1, preview.newUserEntries.size)
        assertEquals(1, preview.updatedBuiltInOverrides.size)

        // Preview alone must not mutate target controller.
        assertTrue(targetController.state.value.entries.none { it.term == "LiteLLM" })
        assertTrue(targetController.state.value.entries.first { it.id == "builtin:flask" }.isActive)

        // Apply after confirmation.
        assertTrue(targetController.applyImportPreview(preview).isSuccess)
        assertTrue(targetController.state.value.entries.any { it.term == "LiteLLM" })
        assertTrue(targetController.state.value.entries.first { it.id == "builtin:flask" }.isDisabled)
    }
}
