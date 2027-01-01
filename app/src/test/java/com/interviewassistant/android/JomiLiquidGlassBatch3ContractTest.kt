package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 0.2.0 Liquid Glass Minimal batch 3 contract: history/review, personal settings/model config,
 * privacy/sync and system/help pages share the light ice-blue canvas, 22dp glass cards and
 * bright blue primary actions while preserving lazy history state, existing settings entries
 * and bilingual string parity.
 */
class JomiLiquidGlassBatch3ContractTest {
    @Test
    fun historyAndReviewPagesUseLiquidGlassAndKeepLazyState() {
        val history = source("InterviewHistoryScreen.kt")
        assertTrue(history.contains(".jomiLiquidBackground()"))
        assertTrue(history.contains("JomiGlassCard("))
        assertTrue(history.contains("JomiSectionCard("))
        assertTrue(history.contains("JomiTag("))
        assertTrue(history.contains("JomiPrimaryButton("))
        assertTrue(history.contains("JomiSecondaryButton("))
        assertTrue(Regex("SchemeBCollapsibleCard\\(").findAll(history).count() >= 4)
        listOf(
            "LazyColumn(",
            "items(",
            "history-session:",
            "history_search_section_title",
            "history_retention_current",
            "history_metric_duration",
            "history_metric_questions",
            "history_metric_favorites",
            "history_recent_group",
            "history_older_group",
            "localKnowledgeSourceDisplayEntries(turn.localKnowledgeSources)",
        ).forEach { marker ->
            assertTrue("InterviewHistoryScreen.kt missing $marker", history.contains(marker))
        }
        val screen = source("SchemeBInterviewScreen.kt")
        assertTrue(screen.contains("historyTabStateHolder.SaveableStateProvider(\"history-tab\")"))
        assertTrue(screen.contains("JomiGlassCard("))
        assertTrue(screen.contains("JomiGlassRow("))
        assertTrue(screen.contains("JomiSectionCard("))
    }

    @Test
    fun settingsAndModelConfigUseLiquidGlassAndKeepAllEntries() {
        val screen = source("SchemeBInterviewScreen.kt")
        listOf(
            "jomi_settings_preferences_title",
            "jomi_settings_services_title",
            "jomi_settings_help_title",
            "jomi_settings_display",
            "jomi_settings_answer_service",
            "jomi_settings_sync",
            "jomi_settings_privacy",
            "jomi_settings_updates",
            "jomi_settings_setup_guide",
            "prepareSubPage = \"display\"",
            "prepareSubPage = \"help\"",
            "initialShowConfigSync = settingsInitialShowSync",
            "openUpdates",
            "openSetup",
        ).forEach { marker ->
            assertTrue("SchemeBInterviewScreen.kt missing $marker", screen.contains(marker))
        }

        val model = source("SchemeBModelConfigScreen.kt")
        assertTrue(model.contains(".jomiLiquidBackground()"))
        assertTrue(model.contains("JomiGlassCard("))
        assertTrue(model.contains("JomiSectionCard("))
        assertTrue(model.contains("JomiPrimaryButton("))
        assertTrue(model.contains("JomiSecondaryButton("))
        assertTrue(Regex("SchemeBCollapsibleCard\\(").findAll(model).count() >= 3)
        assertTrue(Regex("FlowRow\\(").findAll(model).count() >= 8)
        assertTrue(Regex("heightIn\\(min = 48\\.dp\\)").findAll(model).count() >= 15)
        assertTrue(model.contains("AnswerScene.configurable.forEach"))
        assertTrue(model.contains("verticalScroll(rememberScrollState())"))
        assertTrue(model.contains("enabled = lanPolicyErrorRes == null"))
        assertTrue(model.contains("error_lan_http_blocked"))
        assertTrue(model.contains("isBlockedCleartextUrl"))
        assertTrue(Regex("@Preview\\(").findAll(model).count() >= 3)
        assertTrue(Regex("@Preview\\(name = \"AI-112").findAll(model).count() >= 3)
        listOf(
            "jomi_model_section_text",
            "jomi_model_section_vision",
            "jomi_model_section_speech",
            "jomi_model_vision_row_title",
            "jomi_model_speech_method",
            "jomi_model_page_subtitle",
            "ui_b_model_vision_declare_summary_on",
            "ui_b_model_vision_declare_summary_off",
            "ui_b_settings_general_summary",
            "ui_b_settings_remote_on",
            "ui_b_settings_remote_off",
            "ConfigSyncScreen(",
        ).forEach { marker ->
            assertTrue("SchemeBModelConfigScreen.kt missing $marker", model.contains(marker))
        }
    }

    @Test
    fun privacySyncAndSystemPagesUseLiquidGlassWithoutDeadEntries() {
        val sync = source("ConfigSyncScreen.kt")
        assertTrue(sync.contains(".jomiLiquidBackground()"))
        assertTrue(sync.contains("JomiGlassCard("))
        assertTrue(sync.contains("JomiSectionCard("))
        assertTrue(sync.contains("JomiPrimaryButton("))
        assertTrue(sync.contains("JomiSecondaryButton("))
        listOf(
            "jomi_sync_select_title",
            "jomi_sync_select_desc",
            "jomi_sync_trust_note",
            "jomi_sync_scan_confirm",
            "showScanner",
            "config_sync_copy_button",
            "config_sync_export_button",
            "config_sync_preview_title",
            "config_sync_section_required",
        ).forEach { marker ->
            assertTrue("ConfigSyncScreen.kt missing $marker", sync.contains(marker))
        }

        val secondary = source("SchemeBSecondaryPages.kt")
        assertTrue(secondary.contains(".jomiLiquidBackground()"))
        assertTrue(secondary.contains("JomiGlassCard("))
        assertTrue(secondary.contains("JomiSectionCard("))
        assertTrue(secondary.contains("JomiTag("))
        assertTrue(secondary.contains("JomiPrimaryButton("))
        assertTrue(secondary.contains("JomiSecondaryButton("))
        assertTrue(Regex("SchemeBCollapsibleCard\\(").findAll(secondary).count() >= 8)
        listOf(
            "internal fun JomiDisplaySettingsPage(",
            "internal fun JomiHelpPage(",
            "internal fun JomiAboutPage(",
            "internal object JomiDisplayPrefs",
            "private fun JomiOptionPill(",
            "R.string.jomi_display_appearance_title",
            "R.string.jomi_display_font_standard",
            "R.string.jomi_display_font_large",
            "R.string.jomi_display_font_xlarge",
            "R.string.jomi_display_preview_title",
            "R.string.jomi_display_dark_live",
            "R.string.jomi_display_follow_scroll",
            "R.string.jomi_help_faq_title",
            "R.string.jomi_help_faq_voice_q",
            "R.string.jomi_help_faq_connect_q",
            "R.string.jomi_help_faq_overlay_q",
            "R.string.jomi_help_faq_language_q",
            "R.string.jomi_help_about_title",
            "R.string.jomi_about_title",
            "R.string.jomi_about_focus_title",
            "R.string.jomi_about_check_update",
            "resumeExpanded",
            "jdExpanded",
            "projectsExpanded",
            "permissionsExpanded",
            "adbExpanded",
            "modelExpanded",
            "mediaExpanded",
            "diagRecExpanded",
        ).forEach { marker ->
            assertTrue("SchemeBSecondaryPages.kt missing $marker", secondary.contains(marker))
        }
    }

    @Test
    fun batchThreeStringsAndReadmesStayBilingual() {
        val en = stringMap("values")
        val zh = stringMap("values-zh-rCN")
        assertEquals(en.keys, zh.keys)
        listOf(
            "jomi_display_title",
            "jomi_display_appearance_title",
            "jomi_display_light",
            "jomi_display_dark",
            "jomi_display_font_title",
            "jomi_display_font_standard",
            "jomi_display_font_large",
            "jomi_display_font_xlarge",
            "jomi_display_preview_title",
            "jomi_display_preview_sample",
            "jomi_display_preview_translation",
            "jomi_display_dark_live",
            "jomi_display_follow_scroll",
            "jomi_help_faq_title",
            "jomi_help_faq_voice_q",
            "jomi_help_faq_voice_a",
            "jomi_help_faq_connect_q",
            "jomi_help_faq_connect_a",
            "jomi_help_faq_overlay_q",
            "jomi_help_faq_overlay_a",
            "jomi_help_faq_language_q",
            "jomi_help_faq_language_a",
            "jomi_help_about_title",
            "jomi_about_title",
            "jomi_about_version_line",
            "jomi_about_focus_title",
            "jomi_about_focus_body",
            "jomi_about_check_update",
            "jomi_model_page_subtitle",
            "jomi_model_section_text",
            "jomi_model_section_vision",
            "jomi_model_section_speech",
            "jomi_model_vision_row_title",
            "jomi_model_speech_method",
            "jomi_sync_select_title",
            "jomi_sync_select_desc",
            "jomi_sync_trust_note",
            "jomi_sync_scan_confirm",
            "history_recent_group",
            "history_older_group",
            "history_manage_retention",
            "history_metric_duration",
            "history_metric_questions",
            "history_metric_favorites",
        ).forEach { key ->
            assertTrue("Missing English string $key", en.containsKey(key))
            assertTrue("Missing Chinese string $key", zh.containsKey(key))
            assertTrue("Empty English string $key", en.getValue(key).isNotBlank())
            assertTrue("Empty Chinese string $key", zh.getValue(key).isNotBlank())
        }
        assertEquals("浅色", zh["jomi_display_light"])
        assertEquals("深色", zh["jomi_display_dark"])
        assertEquals("标准", zh["jomi_display_font_standard"])
        assertEquals("大", zh["jomi_display_font_large"])
        assertEquals("特大", zh["jomi_display_font_xlarge"])

        val zhReadme = readme("README.md")
        val enReadme = readme("README.en.md")
        listOf("液态玻璃极简版", "v0.2.0", "4 Tab", "首页 / 工具 / 历史 / 设置", "深色专注面试", "双机阅读", "`0.2.0`", "versionCode `44`").forEach { marker ->
            assertTrue("README.md missing $marker", zhReadme.contains(marker))
        }
        listOf("Liquid Glass Minimal", "v0.2.0", "4-tab shell", "Home / Tools / History / Settings", "deep-focus dark live", "dual-phone reading", "`0.2.0`", "versionCode `44`").forEach { marker ->
            assertTrue("README.en.md missing $marker", enReadme.contains(marker))
        }
        // Batch 3 must not fabricate release links or change the shipped version identity.
        listOf(zhReadme, enReadme).forEach { text ->
            assertFalse(text.contains("releases/tag/v0.2.0"))
            assertFalse(text.contains("versionName = \"0.2.0\""))
        }
    }

    private fun source(path: String): String = listOf(
        File("src/main/java/com/interviewassistant/android/$path"),
        File("app/src/main/java/com/interviewassistant/android/$path"),
    ).firstOrNull { it.isFile }?.readText()?.replace("\r\n", "\n") ?: error("$path not found")

    private fun readme(name: String): String = listOf(File("../$name"), File(name))
        .firstOrNull { it.isFile }?.readText()?.replace("\r\n", "\n") ?: error("$name not found")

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
