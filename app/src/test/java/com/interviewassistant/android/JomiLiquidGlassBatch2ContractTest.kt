package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 0.2.0 Liquid Glass Minimal batch 2 contract: materials/local knowledge, tools, mock interview
 * and review/favorites pages share the light ice-blue canvas, glass cards and gradient actions
 * while keeping their existing navigation and feature entry points.
 */
class JomiLiquidGlassBatch2ContractTest {
    @Test
    fun materialsAndLocalKnowledgePagesUseLiquidGlassSurfaces() {
        val materials = source("SchemeBSecondaryPages.kt")
        assertTrue(materials.contains(".jomiLiquidBackground()"))
        assertTrue(materials.contains("JomiGlassCard("))
        assertTrue(materials.contains("JomiTag("))
        assertTrue(materials.contains("JomiPrimaryButton("))
        assertTrue(materials.contains("JomiSecondaryButton("))
        assertTrue(Regex("SchemeBCollapsibleCard\\(").findAll(materials).count() >= 8)

        val knowledge = source("LocalKnowledgeScreen.kt")
        assertTrue(knowledge.contains(".jomiLiquidBackground()"))
        assertTrue(knowledge.contains("JomiGlassCard("))
        assertTrue(knowledge.contains("JomiTag("))
        assertTrue(knowledge.contains("JomiPrimaryButton("))
        assertTrue(knowledge.contains("private fun RecommendedQuestionsScreen("))
        assertTrue(knowledge.contains("SchemeBSubPageTopBar("))
        assertTrue(knowledge.contains("SchemeBResponsiveTwoButtons("))
        assertTrue(knowledge.contains("SchemeBStatusPill("))
        assertTrue(knowledge.contains("RecommendedBankCard("))
        assertTrue(knowledge.contains("QuestionBankCardEntryCard("))
    }

    @Test
    fun toolsPagesUseLiquidGlassSurfacesAndKeepCollapsibleSections() {
        val screenshot = source("ScreenshotQaScreen.kt")
        assertTrue(screenshot.contains(".jomiLiquidBackground()"))
        assertTrue(screenshot.contains("JomiGlassCard("))
        assertTrue(screenshot.contains("JomiSectionHeader("))
        assertTrue(screenshot.contains("JomiPrimaryButton("))
        assertTrue(screenshot.contains("JomiSecondaryButton("))
        assertTrue(Regex("SchemeBCollapsibleCard\\(").findAll(screenshot).count() >= 3)

        val job = source("JobAnalysisScreen.kt")
        assertTrue(job.contains(".jomiLiquidBackground()"))
        assertTrue(job.contains("JomiGlassCard("))
        assertTrue(job.contains("JomiSectionHeader("))
        assertTrue(job.contains("JomiTag("))
        assertTrue(job.contains("JomiPrimaryButton("))
        assertTrue(job.contains("JomiSecondaryButton("))
        assertTrue(job.contains("JobAccordionCard("))
        assertTrue(job.contains("SchemeBCard(title = jobsTitle)"))

        val vocab = source("TechnicalVocabularyScreen.kt")
        assertTrue(vocab.contains(".jomiLiquidBackground()"))
        assertTrue(vocab.contains("JomiGlassCard("))
        assertTrue(vocab.contains("JomiSectionHeader("))
        assertTrue(vocab.contains("JomiPrimaryButton("))
        assertTrue(vocab.contains("JomiSecondaryButton("))
        assertTrue(Regex("SchemeBCollapsibleCard\\(").findAll(vocab).count() >= 3)
    }

    @Test
    fun mockInterviewUsesLiquidGlassCanvasAndKeepsFeatureEntryPoints() {
        val mock = source("MockInterviewScreen.kt")
        assertTrue(mock.contains(".jomiLiquidBackground()"))
        assertTrue(mock.contains("JomiGlassCard("))
        assertTrue(mock.contains("JomiSectionHeader("))
        assertTrue(mock.contains("JomiPrimaryButton("))
        assertTrue(mock.contains("JomiSecondaryButton("))
        assertTrue(Regex("MockCollapsibleSectionCard\\(").findAll(mock).count() >= 4)
        listOf(
            "QuestionBankCardEntryCard(",
            "QuestionBankCardScreen(",
            "showQuestionBankCards",
            "localKnowledgeController: LocalKnowledgeController? = null",
            "questionBankCardController: QuestionBankCardController? = null",
            "R.string.mock_interview_question_bank_cards_hint",
        ).forEach { marker ->
            assertTrue("MockInterviewScreen.kt missing $marker", mock.contains(marker))
        }
    }

    @Test
    fun reviewAndFavoritesPagesUseLiquidGlassSurfaces() {
        val cards = source("QuestionBankCardScreen.kt")
        assertTrue(cards.contains(".jomiLiquidBackground()"))
        assertTrue(cards.contains("JomiGlassCard("))
        assertTrue(cards.contains("JomiTag("))
        assertTrue(cards.contains("JomiPrimaryButton("))
        assertTrue(cards.contains("JomiSecondaryButton("))
        listOf(
            "QuestionBankCardEntryCard",
            "QuestionBankCardScreen",
            "HorizontalPager",
            "QuestionBankMasteryDock",
            "SchemeBMasteryPill",
            "SchemeBMasteryOption",
            "selectableGroup",
        ).forEach { marker ->
            assertTrue("QuestionBankCardScreen.kt missing $marker", cards.contains(marker))
        }
        listOf("rating", "schedule", "StudyBookController", "MockInterview", "answerExpanded").forEach { forbidden ->
            assertFalse("QuestionBankCardScreen.kt must not contain $forbidden", cards.contains(forbidden))
        }

        val study = source("StudyBookScreen.kt")
        assertTrue(study.contains(".jomiLiquidBackground()"))
        assertTrue(study.contains("JomiGlassCard("))
        assertTrue(study.contains("JomiSectionHeader("))
        assertTrue(study.contains("JomiPrimaryButton("))
        assertTrue(study.contains("SchemeBMasteryPill("))
        assertTrue(study.contains("SchemeBMasteryOption("))
        assertTrue(Regex("SchemeBCollapsibleCard\\(").findAll(study).count() >= 4)
    }

    @Test
    fun batchTwoScreensKeepBilingualStringResourcesInSync() {
        val en = stringMap("values")
        val zh = stringMap("values-zh-rCN")
        assertEquals(en.keys, zh.keys)
        listOf(
            "local_kb_page_title",
            "local_kb_recommended_title",
            "screenshot_qa_title",
            "job_analysis_jobs_title",
            "tech_vocab_page_title",
            "mock_interview_title",
            "question_bank_cards_title",
            "study_book_title",
        ).forEach { key ->
            assertTrue("Missing English string $key", en.containsKey(key))
            assertTrue("Missing Chinese string $key", zh.containsKey(key))
        }
        listOf(
            "SchemeBSecondaryPages.kt",
            "LocalKnowledgeScreen.kt",
            "ScreenshotQaScreen.kt",
            "JobAnalysisScreen.kt",
            "TechnicalVocabularyScreen.kt",
            "MockInterviewScreen.kt",
            "QuestionBankCardScreen.kt",
            "StudyBookScreen.kt",
        ).forEach { path ->
            val text = source(path)
            assertTrue("$path missing string resource usage", text.contains("R.string."))
        }
    }

    private fun source(path: String): String = listOf(
        File("src/main/java/com/interviewassistant/android/$path"),
        File("app/src/main/java/com/interviewassistant/android/$path"),
    ).firstOrNull { it.isFile }?.readText()?.replace("\r\n", "\n") ?: error("$path not found")

    private fun stringMap(dir: String): Map<String, String> {
        val root = listOf(File("src/main/res/$dir"), File("app/src/main/res/$dir"))
            .firstOrNull { it.isDirectory } ?: error("$dir not found")
        val result = LinkedHashMap<String, String>()
        root.listFiles { file -> file.extension == "xml" }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(file.readText())
                    .forEach { match ->
                        result[match.groupValues[1]] = match.groupValues[2]
                    }
            }
        return result
    }
}
