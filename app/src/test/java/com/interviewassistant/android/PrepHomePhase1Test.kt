package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PrepHomePhase1Test {
    @Test
    fun prepareHomeShowsStartAndConnectBeforeSetupAndCollapsedTools() {
        val source = source("SchemeBInterviewScreen.kt")
        val start = source.indexOf("R.string.prep_primary_start_title")
        val connect = source.indexOf("R.string.jomi_pair_entry_title")
        val config = source.indexOf("R.string.prep_config_section_title")
        val preview = source.indexOf("R.string.prep_dock_trial")
        val tools = source.indexOf("R.string.prep_tools_section_title")
        assertTrue("Start interview entry missing", start >= 0)
        assertTrue("Connect to computer entry must follow Start interview", connect > start)
        assertTrue("Setup chips must follow primary actions", config > connect)
        assertTrue("Offline preview must follow setup chips", preview > config)
        assertTrue("Collapsed tools section must follow preview", tools > preview)

        assertTrue(source.contains("var prepToolsExpanded by rememberSaveable { mutableStateOf(false) }"))
        assertTrue(source.contains("expanded = prepToolsExpanded"))
        assertTrue(source.contains("onToggle = { prepToolsExpanded = !prepToolsExpanded }"))
        assertTrue(source.contains("SchemeBCollapsibleCard("))
        assertTrue(source.contains("SchemeBPrepPrimaryAction("))
        assertTrue(source.contains("R.string.prep_primary_start_subtitle"))
        assertTrue(source.contains("R.string.jomi_pair_entry_subtitle"))
        assertTrue(source.contains("R.string.prep_primary_start_badge"))
        assertTrue(source.contains("R.string.prep_primary_connect_badge"))
        assertTrue(source.contains("R.string.prep_primary_setup_hint"))
        assertTrue(source.contains("if (!readyForAssist)"))
        assertTrue(source.contains("if (session.autoAssist) page = \"live\" else beginAssist()"))
        assertTrue(source.contains("onClick = openJomiPair"))
        assertTrue(source.contains("R.string.prep_tools_section_subtitle"))

        val toolsSection = source.substring(tools, source.indexOf("if (assistStartError.isNotBlank())", tools))
        listOf(
            "mock_interview_title",
            "screenshot_qa_entry_title",
            "job_analysis_entry_title",
            "study_book_entry_title",
        ).forEach { key ->
            assertTrue("Missing $key in collapsed tools", toolsSection.contains("R.string.$key"))
        }
        assertFalse("Connect must not be duplicated inside the tools grid", toolsSection.contains("jomi_pair_entry_title"))

        // Offline demo stays one tap away without duplicating the start CTA in a fixed dock.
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
