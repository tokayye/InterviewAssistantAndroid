package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PrepHomePhase1Test {
    @Test
    fun prepareHomeShowsHeroChecklistLatestAndToolsTabHostsAllEntries() {
        val source = source("SchemeBInterviewScreen.kt")
        val hero = source.indexOf("R.string.jomi_home_hero_tag")
        val start = source.indexOf("R.string.prep_primary_start_title")
        val connect = source.indexOf("R.string.jomi_pair_entry_title")
        val checklist = source.indexOf("R.string.jomi_home_prepare_title")
        val latest = source.indexOf("R.string.jomi_home_latest_title")
        assertTrue("Home hero card missing", hero >= 0)
        assertTrue("Start interview entry missing", start >= 0)
        assertTrue("Connect to computer entry must follow Start interview", connect > start)
        assertTrue("Pre-interview checklist must follow the hero actions", checklist > connect)
        assertTrue("Latest session card must follow the checklist", latest > checklist)

        // Light liquid glass home composition.
        assertTrue(source.contains("JomiTopBar("))
        assertTrue(source.contains("JomiHeroArt()"))
        assertTrue(source.contains("JomiGlassCard("))
        assertTrue(source.contains("JomiGlassRow("))
        assertTrue(source.contains("JomiSectionHeader("))
        assertTrue(source.contains("JomiPrimaryButton("))
        assertTrue(source.contains("JomiSecondaryButton("))
        assertTrue(source.contains("JomiTag("))
        assertTrue(source.contains("R.string.jomi_home_step_resume"))
        assertTrue(source.contains("R.string.jomi_home_step_project"))
        assertTrue(source.contains("R.string.jomi_home_step_audio"))
        assertTrue(source.contains("R.string.jomi_home_edit_info"))
        assertTrue(source.contains("R.string.jomi_home_all_records"))
        assertTrue(source.contains("onAction = { page = \"history\" }"))
        assertTrue(source.contains("if (!readyForAssist)"))
        assertTrue(source.contains("if (session.autoAssist) page = \"live\" else beginAssist()"))
        assertTrue(source.contains("onClick = openJomiPair"))
        assertTrue(source.contains("JomiBottomNav("))

        // Four-tab bottom bar: Home / Tools / History / Settings.
        val liquid = source("JomiLiquidGlass.kt")
        assertTrue(liquid.contains("JomiTabSpec(\"prepare\", R.string.jomi_tab_home)"))
        assertTrue(liquid.contains("JomiTabSpec(\"tools\", R.string.jomi_tab_tools)"))
        assertTrue(liquid.contains("JomiTabSpec(\"history\", R.string.jomi_tab_history)"))
        assertTrue(liquid.contains("JomiTabSpec(\"settings\", R.string.jomi_tab_settings)"))
        assertEquals(4, Regex("JomiTabSpec\\(\"").findAll(liquid).count())

        // Tools tab hosts every former home/tab entry; nothing is dropped.
        val toolsStart = source.indexOf("\"tools\" -> {")
        val historyStart = source.indexOf("\"history\" -> {")
        assertTrue(toolsStart > 0 && historyStart > toolsStart)
        val toolsSection = source.substring(toolsStart, historyStart)
        listOf(
            "mock_interview_title",
            "screenshot_qa_entry_title",
            "job_analysis_entry_title",
            "study_book_entry_subtitle",
            "jomi_tools_study_book",
            "jomi_tools_question_bank",
            "jomi_tools_connect_pc",
            "jomi_tools_materials",
            "jomi_tools_favorites",
            "jomi_tools_knowledge",
        ).forEach { key ->
            assertTrue("Missing $key in tools tab", toolsSection.contains("R.string.$key"))
        }
        assertTrue(toolsSection.contains("JomiToolTile("))
        assertTrue(toolsSection.contains("openMockInterview"))
        assertTrue(toolsSection.contains("openJobAnalysis"))
        assertTrue(toolsSection.contains("openScreenshotQa"))
        assertTrue(toolsSection.contains("openJomiPair"))
        assertTrue(toolsSection.contains("openKnowledgeOrVocabulary"))
        assertTrue(toolsSection.contains("openStudyBook"))

        // Offline demo stays one tap away without duplicating the start CTA.
        assertTrue(source.contains("interview.preview()"))
        assertTrue(source.contains("page = \"live\""))
        assertEquals(1, Regex("R\\.string\\.prep_primary_start_title").findAll(source).count())
        assertEquals(1, Regex("R\\.string\\.jomi_pair_entry_title").findAll(source).count())

        assertFalse(Regex("[\\u4e00-\\u9fff]").containsMatchIn(source))
        val en = stringMap("values")
        val referenced = Regex("R\\.string\\.([a-z0-9_]+)").findAll(source).map { it.groupValues[1] }.toSet()
        val missing = referenced - en.keys
        assertTrue("Missing strings referenced by SchemeBInterviewScreen.kt: $missing", missing.isEmpty())
    }

    @Test
    fun prepareEntryStringsArePairedAndClear() {
        val en = stringMap("values")
        val zh = stringMap("values-zh-rCN")
        listOf(
            "prep_primary_start_title",
            "prep_primary_start_badge",
            "prep_primary_start_subtitle",
            "prep_primary_connect_badge",
            "prep_primary_setup_hint",
            "prep_preview_hint",
            "prep_tools_section_subtitle",
            "prep_dock_trial",
            "jomi_pair_entry_title",
            "jomi_pair_entry_subtitle",
        ).forEach { key ->
            assertTrue("Missing $key", en.containsKey(key) && zh.containsKey(key))
        }
        assertEquals("开始面试", zh["prep_primary_start_title"])
        assertEquals("Start interview", en["prep_primary_start_title"])
        assertEquals("连接电脑", zh["jomi_pair_entry_title"])
        assertEquals("Connect to computer", en["jomi_pair_entry_title"])
        assertEquals("单机", zh["prep_primary_start_badge"])
        assertEquals("双机", zh["prep_primary_connect_badge"])
        assertEquals("Local", en["prep_primary_start_badge"])
        assertEquals("Dual-phone", en["prep_primary_connect_badge"])
        assertTrue(zh["prep_primary_start_subtitle"]!!.contains("本机收音"))
        assertTrue(zh["jomi_pair_entry_subtitle"]!!.contains("电脑收音"))
        assertTrue(en["prep_primary_start_subtitle"]!!.contains("This phone"))
        assertTrue(en["jomi_pair_entry_subtitle"]!!.contains("computer captures audio"))
        assertTrue(zh["prep_primary_setup_hint"]!!.contains("开始面试"))
        assertTrue(en["prep_primary_setup_hint"]!!.contains("Start interview"))
        assertTrue(zh["prep_tools_section_subtitle"]!!.contains("模拟面试"))
        assertTrue(en["prep_tools_section_subtitle"]!!.contains("Mock interview"))
    }

    @Test
    fun readmesDescribePrepareEntriesAndCollapsedTools() {
        val zh = readme("README.md")
        val en = readme("README.en.md")
        listOf("首屏直接显示「开始面试」", "连接电脑", "默认折叠的「练习与工具」", "单机", "双机").forEach { marker ->
            assertTrue("README.md missing $marker", zh.contains(marker))
        }
        listOf(
            "Start interview",
            "Connect to computer",
            "collapsed-by-default",
            "Practice & tools",
            "Local",
            "Dual-phone",
        ).forEach { marker ->
            assertTrue("README.en.md missing $marker", en.contains(marker))
        }
    }

    private fun source(path: String): String = listOf(
        File("src/main/java/com/interviewassistant/android/$path"),
        File("app/src/main/java/com/interviewassistant/android/$path"),
    ).firstOrNull { it.isFile }?.readText() ?: error("$path not found")

    private fun readme(name: String): String = listOf(File("../$name"), File(name))
        .firstOrNull { it.isFile }?.readText() ?: error("$name not found")

    private fun stringMap(dir: String): Map<String, String> {
        val root = listOf(File("src/main/res/$dir"), File("app/src/main/res/$dir"))
            .firstOrNull { it.isDirectory } ?: error("$dir not found")
        val result = LinkedHashMap<String, String>()
        root.listFiles { file -> file.extension == "xml" }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                Regex("<string name=\"([^\"]+)\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(file.readText())
                    .forEach { match ->
                        result[match.groupValues[1]] = match.groupValues[2]
                    }
            }
        return result
    }
}
