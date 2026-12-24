package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LiveCompactActionBarTest {
    @Test
    fun compactBarMetricsAndPauseStateMappingCoverNarrowAndLargeFontCases() {
        assertTrue(LIVE_COMPACT_ACTION_BAR_MIN_HEIGHT_DP in 52..56)
        assertTrue(LIVE_COMPACT_ACTION_BUTTON_MIN_TOUCH_DP >= 48)
        assertEquals(LiveCompactPauseAction.PAUSE, liveCompactPauseAction(autoAssist = true, assistStarting = false))
        assertEquals(LiveCompactPauseAction.CANCEL_START, liveCompactPauseAction(autoAssist = false, assistStarting = true))
        assertEquals(LiveCompactPauseAction.RESUME, liveCompactPauseAction(autoAssist = false, assistStarting = false))
        // Legacy responsive rule stays intact for other pages.
        assertTrue(shouldStackCompactActionsFor(screenWidthDp = 360, fontScale = 1f))
        assertTrue(shouldStackCompactActionsFor(screenWidthDp = 392, fontScale = 1.25f))
        assertFalse(shouldStackCompactActionsFor(screenWidthDp = 392, fontScale = 1f))

        val scheme = source("SchemeBInterviewScreen.kt")
        val bar = composableBody(scheme, "SchemeBLiveCompactActionBar")
        // Live compact bar is always one row and never branches on the legacy stack rule.
        assertFalse(bar.contains("shouldStackCompactActions"))
        assertTrue(bar.contains("Row("))
        assertEquals(4, Regex("SchemeBLiveCompactIconButton\\(").findAll(bar).count())
        assertEquals(4, Regex("modifier = Modifier\\.weight\\(1f\\)").findAll(bar).count())
        assertTrue(bar.contains("heightIn(min = LIVE_COMPACT_ACTION_BAR_MIN_HEIGHT_DP.dp)"))
        assertFalse(bar.contains("SchemeBSecondaryButton"))
        assertFalse(bar.contains("SchemeBDangerButton"))

        val button = composableBody(scheme, "SchemeBLiveCompactIconButton")
        assertTrue(button.contains("heightIn(min = LIVE_COMPACT_ACTION_BUTTON_MIN_TOUCH_DP.dp)"))
        assertTrue(button.contains("maxLines = 1"))
        assertTrue(button.contains("softWrap = false"))
        assertTrue(button.contains("clickable(enabled = enabled, role = Role.Button, onClick = onClick)"))
        assertTrue(button.contains("contentDescription = label"))
        assertTrue(button.contains("stateDescription = stateLabel"))
        assertTrue(button.contains("Modifier.clearAndSetSemantics {}"))
    }

    @Test
    fun compactBarWiresAllFourControlsAndVisualStates() {
        val scheme = source("SchemeBInterviewScreen.kt")
        val bar = composableBody(scheme, "SchemeBLiveCompactActionBar")
        val button = composableBody(scheme, "SchemeBLiveCompactIconButton")

        // The old four-row / two-row stacked live action layout is gone.
        assertFalse(scheme.contains("if (shouldStackCompactActions())"))
        assertTrue(source("SchemeBComponents.kt").contains("if (shouldStackCompactActions()) {"))

        assertTrue(scheme.contains("R.string.ui_b_live_action_pause_capture"))
        assertTrue(scheme.contains("R.string.action_start_assist"))
        assertTrue(scheme.contains("R.string.action_cancel_start"))
        assertTrue(scheme.contains("R.string.ui_b_live_action_stop_generating"))
        assertTrue(scheme.contains("R.string.ui_b_live_action_open_overlay"))
        assertTrue(scheme.contains("R.string.ui_b_live_action_close_overlay"))
        assertTrue(scheme.contains("R.string.ui_b_live_action_stop_assist"))
        assertTrue(scheme.contains("if (pauseAction == LiveCompactPauseAction.RESUME) beginAssist() else pauseAssist()"))
        assertTrue(scheme.contains("onStopGeneratingClick = stopAnswer"))
        assertTrue(scheme.contains("onOverlayClick = toggleOverlay"))
        assertTrue(scheme.contains("val onStopAssistClick: () -> Unit = {\n            stopAssist()\n        }"))
        assertTrue(scheme.contains("LaunchedEffect(session.stopAssistHomeEventId)"))
        assertTrue(scheme.contains("stopGeneratingEnabled = session.generating"))
        assertTrue(scheme.contains("overlayEnabled = overlayEnabled"))

        assertTrue(bar.contains("enabled = stopGeneratingEnabled"))
        assertTrue(bar.contains("highlighted = stopGeneratingEnabled"))
        assertTrue(bar.contains("highlighted = overlayEnabled"))
        assertTrue(bar.contains("danger = true"))
        assertTrue(bar.contains("SchemeBPlayIcon"))
        assertTrue(bar.contains("SchemeBPauseBarsIcon"))
        assertTrue(bar.contains("SchemeBCloseIcon"))
        assertTrue(bar.contains("SchemeBOverlayIcon"))
        assertTrue(bar.contains("SchemeBStopAssistIcon"))

        assertTrue(button.contains("!enabled ->"))
        assertTrue(button.contains("danger && highlighted ->"))
        assertTrue(button.contains("palette.semanticDangerBg"))
        assertTrue(button.contains("palette.semanticDangerInk"))
        assertTrue(button.contains("palette.accentIrisSoft"))
        assertTrue(button.contains("palette.accentIrisBorder"))
        assertTrue(button.contains("palette.surfaceSubtle"))
        assertTrue(button.contains("palette.inkMuted"))
    }

    @Test
    fun compactBarLabelsAndStatesArePairedInBothLocales() {
        val en = stringMap("values")
        val zh = stringMap("values-zh-rCN")
        assertEquals(en.keys, zh.keys)
        val required = setOf(
            "ui_b_live_action_pause_capture",
            "ui_b_live_action_stop_generating",
            "ui_b_live_action_stop_assist",
            "ui_b_live_action_close_overlay",
            "ui_b_live_action_open_overlay",
            "action_start_assist",
            "action_cancel_start",
            "ui_b_live_compact_label_pause",
            "ui_b_live_compact_label_resume",
            "ui_b_live_compact_label_cancel_start",
            "ui_b_live_compact_label_stop_generating",
            "ui_b_live_compact_label_overlay",
            "ui_b_live_compact_label_stop_assist",
            "ui_b_live_compact_state_generating",
            "ui_b_live_compact_state_idle",
            "ui_b_live_compact_state_overlay_on",
            "ui_b_live_compact_state_overlay_off",
        )
        required.forEach { key ->
            assertTrue("Missing en $key", en.containsKey(key))
            assertTrue("Missing zh $key", zh.containsKey(key))
            assertTrue("Blank en $key", en.getValue(key).isNotBlank())
            assertTrue("Blank zh $key", zh.getValue(key).isNotBlank())
        }
        listOf(
            "ui_b_live_compact_label_pause",
            "ui_b_live_compact_label_resume",
            "ui_b_live_compact_label_cancel_start",
            "ui_b_live_compact_label_stop_generating",
            "ui_b_live_compact_label_overlay",
            "ui_b_live_compact_label_stop_assist",
        ).forEach { key ->
            assertTrue("zh micro label must be <= 2 chars: $key=${zh[key]}", zh.getValue(key).length <= 2)
        }
        assertEquals("暂停", zh["ui_b_live_compact_label_pause"])
        assertEquals("继续", zh["ui_b_live_compact_label_resume"])
        assertEquals("取消", zh["ui_b_live_compact_label_cancel_start"])
        assertEquals("停止", zh["ui_b_live_compact_label_stop_generating"])
        assertEquals("浮窗", zh["ui_b_live_compact_label_overlay"])
        assertEquals("结束", zh["ui_b_live_compact_label_stop_assist"])
        assertEquals("生成中", zh["ui_b_live_compact_state_generating"])
        assertEquals("未生成", zh["ui_b_live_compact_state_idle"])
        assertEquals("已开启", zh["ui_b_live_compact_state_overlay_on"])
        assertEquals("已关闭", zh["ui_b_live_compact_state_overlay_off"])

        val scheme = source("SchemeBInterviewScreen.kt")
        val referenced = Regex("R\\.string\\.([a-z0-9_]+)").findAll(scheme)
            .map { it.groupValues[1] }.toSet()
        val missing = referenced - en.keys
        assertTrue("Missing strings referenced by SchemeBInterviewScreen.kt: $missing", missing.isEmpty())
        required.forEach { key -> assertTrue("Compact bar must reference $key", scheme.contains("R.string.$key")) }
    }

    @Test
    fun releaseReadmesMatchV0015AndContainNoDeviceIdentifiers() {
        val gradle = listOf(File("build.gradle.kts"), File("app/build.gradle.kts"))
            .firstOrNull { it.isFile }?.readText() ?: error("build.gradle.kts not found")
        assertTrue(gradle.contains("versionCode = 43"))
        assertTrue(gradle.contains("versionName = \"0.0.15\""))

        val zh = readme("README.md")
        val en = readme("README.en.md")
        listOf(zh, en).forEach { text ->
            assertTrue(text.contains("`0.0.15`"))
            assertTrue(text.contains("versionCode `43`"))
            listOf("58ec97ab", "3B1F64E8WTX7MNPN", "22081212C").forEach { forbidden ->
                assertFalse(
                    "README must not contain device identifier $forbidden",
                    text.contains(forbidden, ignoreCase = true),
                )
            }
        }
        assertTrue(zh.contains("单行紧凑图标栏"))
        assertTrue(en.contains("single-row compact icon bar"))
    }

    private fun composableBody(source: String, name: String): String {
        val start = source.indexOf("fun $name(")
        assertTrue("Missing $name", start >= 0)
        val next = source.indexOf("\n@Composable", start)
        return source.substring(start, if (next >= 0) next else source.length)
    }

    private fun source(path: String): String = listOf(
        File("src/main/java/com/interviewassistant/android/$path"),
        File("app/src/main/java/com/interviewassistant/android/$path"),
    ).firstOrNull { it.isFile }?.readText()?.replace("\r\n", "\n") ?: error("$path not found")

    private fun stringMap(dir: String): Map<String, String> {
        val root = listOf(File("src/main/res/$dir"), File("app/src/main/res/$dir"))
            .firstOrNull { it.isDirectory } ?: error("$dir not found")
        return root.listFiles { file -> file.extension == "xml" }
            ?.flatMap { file ->
                Regex("<string name=\"([^\"]+)\"[^>]*>([^<]*)</string>").findAll(file.readText())
                    .map { it.groupValues[1] to it.groupValues[2] }
            }
            ?.toMap()
            ?: error("$dir has no xml strings")
    }

    private fun readme(name: String): String = listOf(File("../$name"), File(name))
        .firstOrNull { it.isFile }?.readText() ?: error("$name not found")
}
