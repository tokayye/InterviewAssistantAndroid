package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 0.2.0 Liquid Glass Minimal contract: 4-tab shell, light ice-blue glass tokens, deep-focus
 * dark live canvas, pair landing/session split and dark overlay reskin.
 */
class JomiLiquidGlassContractTest {
    @Test
    fun liquidGlassDesignSystemDefinesLightAndDarkTokens() {
        val liquid = source("JomiLiquidGlass.kt")
        assertTrue(liquid.contains("internal object JomiLiquidTokens"))
        assertTrue(liquid.contains("Color(0xFFEBF1F8)"))
        assertTrue(liquid.contains("Color(0xFF0B1220)"))
        assertTrue(liquid.contains("Color(0xFF566780)"))
        assertTrue(liquid.contains("Color(0xFF0A74FF)"))
        assertTrue(liquid.contains("Color(0xC7FFFFFF)"))
        assertTrue(liquid.contains("Color(0xFF060B14)"))
        assertTrue(liquid.contains("Color(0xBD121D30)"))
        assertTrue(liquid.contains("Color(0xFF0A84FF)"))
        assertTrue(liquid.contains("Color(0xFF5AC8FA)"))
        assertTrue(liquid.contains("RoundedCornerShape(22.dp)"))
        assertTrue(liquid.contains("internal fun Modifier.jomiLiquidBackground()"))
        assertTrue(liquid.contains("internal fun Modifier.jomiDarkFocusBackground()"))
        assertTrue(liquid.contains("internal fun JomiGlassCard("))
        assertTrue(liquid.contains("internal fun JomiPrimaryButton("))
        assertTrue(liquid.contains("internal fun JomiSecondaryButton("))
        assertTrue(liquid.contains("internal fun JomiTopBar("))
        assertTrue(liquid.contains("internal fun JomiBottomNav("))
        assertTrue(liquid.contains("internal fun JomiStatusCapsule("))
        assertTrue(liquid.contains("internal fun JomiWaveform("))
        assertTrue(liquid.contains("internal fun JomiGlassRow("))
        assertTrue(liquid.contains("internal fun JomiToolTile("))

        // Four tabs only: Home / Tools / History / Settings.
        assertEquals(4, Regex("JomiTabSpec\\(\"").findAll(liquid).count())
        assertTrue(liquid.contains("JomiTabSpec(\"prepare\", R.string.jomi_tab_home)"))
        assertTrue(liquid.contains("JomiTabSpec(\"tools\", R.string.jomi_tab_tools)"))
        assertTrue(liquid.contains("JomiTabSpec(\"history\", R.string.jomi_tab_history)"))
        assertTrue(liquid.contains("JomiTabSpec(\"settings\", R.string.jomi_tab_settings)"))
        assertFalse(liquid.contains("SchemeBSegmentedControl"))
        assertFalse(Regex("[\\u4e00-\\u9fff]").containsMatchIn(liquid))
    }

    @Test
    fun liquidGlassContainersNeverUseSurfaceShadowAndOptionPillIsTallIceGlass() {
        val dir = listOf(
            File("src/main/java/com/interviewassistant/android"),
            File("app/src/main/java/com/interviewassistant/android"),
        ).first { it.isDirectory }
        val sourceFiles = dir.listFiles { file -> file.isFile && file.name.endsWith(".kt") }
            ?.sortedBy { it.name }
            ?: error("Kotlin source directory not found")
        assertTrue(sourceFiles.size > 50)
        sourceFiles.forEach { file ->
            val text = file.readText().replace("\r\n", "\n")
            Regex("shadowElevation\\s*=\\s*([^,\\n)]+)").findAll(text).forEach { match ->
                val value = match.groupValues[1].trim()
                assertTrue(
                    "${file.name} must not use a Surface shadowElevation > 0 (found '$value')",
                    value == "0.dp" || value == "shadowElevation",
                )
            }
            Regex("tonalElevation\\s*=\\s*([^,\\n)]+)").findAll(text).forEach { match ->
                val value = match.groupValues[1].trim()
                assertTrue(
                    "${file.name} must not use a Surface tonalElevation > 0 (found '$value')",
                    value == "0.dp" || value == "tonalElevation",
                )
            }
        }

        val liquid = source("JomiLiquidGlass.kt")
        assertTrue(liquid.contains("shadowElevation: Dp = 0.dp"))
        assertTrue(liquid.contains("color = Color.Transparent"))
        assertTrue(liquid.contains("tonalElevation = 0.dp"))

        val secondary = source("SchemeBSecondaryPages.kt")
        assertFalse(secondary.contains("0xFFF0F1F2"))
        val pill = secondary.substringAfter("private fun JomiOptionPill(").substringBefore("\n@Composable")
        assertEquals(2, Regex("heightIn\\(min = 48\\.dp\\)").findAll(pill).count())
        assertTrue(pill.contains("shadowElevation = 0.dp"))
        assertTrue(pill.contains("tonalElevation = 0.dp"))
        assertTrue(pill.contains("iceGlassBrush"))
        assertTrue(pill.contains("Color(0xFFF1F7FF)"))
        assertFalse(pill.contains("0xFFF0F1F2"))
    }

    @Test
    fun historyPillsAndDarkLiveContainersKeepRealComponentContract() {
        val history = source("InterviewHistoryScreen.kt")
        val filter = functionBody(history, "HistoryFilterPill")
        val retention = functionBody(history, "HistoryRetentionPill")
        listOf("HistoryFilterPill" to filter, "HistoryRetentionPill" to retention).forEach { (name, body) ->
            assertTrue("$name must keep 48dp minimum touch height", body.contains("heightIn(min = 48.dp)"))
            assertTrue("$name must use ice glass gradient", body.contains("iceGlassBrush"))
            assertTrue("$name must use the ice-white gradient tint", body.contains("Color(0xFFF1F7FF)"))
            assertTrue("$name must not use elevation shadow", body.contains("shadowElevation = 0.dp"))
            assertTrue("$name must not use tonal elevation", body.contains("tonalElevation = 0.dp"))
            assertFalse("$name must not use legacy gray pill fill", body.contains("0xFFF0F1F2"))
        }
        assertFalse(
            "HistoryRetentionPill sits inside FlowRow and must keep content width (no fillMaxWidth)",
            retention.contains("fillMaxWidth()"),
        )
        assertTrue(
            "HistoryFilterPill stays weighted in the filter Row and fills its slot",
            filter.contains(".fillMaxWidth()"),
        )
        val retentionFlow = history.substringBefore("HistoryRetentionPill(").substringAfterLast("FlowRow(")
        assertTrue(retentionFlow.contains("horizontalArrangement = Arrangement.spacedBy(8.dp)"))

        // Dark live info drawer and smart dock keep their dark paper surface while dropping shadows.
        val screen = source("SchemeBInterviewScreen.kt")
        listOf("SchemeBLiveInfoDrawer", "SchemeBLiveSmartDock").forEach { name ->
            val body = functionBody(screen, name)
            assertTrue("$name must keep dark paper glass surface", body.contains("paper.surface.copy(alpha = 0.88f)"))
            assertTrue("$name must drop elevation shadow", body.contains("shadowElevation = 0.dp"))
            assertTrue("$name must drop tonal elevation", body.contains("tonalElevation = 0.dp"))
        }
    }

    @Test
    fun themeUsesLiquidGlassLightPaletteAndDarkFocusPaper() {
        val theme = source("SchemeBTheme.kt")
        assertTrue(theme.contains("val LivePaperLight = LivePaperColors("))
        assertTrue(theme.contains("val LivePaperDark = LivePaperColors("))
        assertTrue(theme.contains("paper = Color(0xFF060B14)"))
        assertTrue(theme.contains("surface = Color(0xFF121D30)"))
        assertTrue(theme.contains("ink = Color(0xFFF4F9FF)"))
        assertTrue(theme.contains("blue = Color(0xFF0A84FF)"))
        assertTrue(theme.contains("ctaGraphite = Color(0xFF0A74FF)"))
        assertTrue(theme.contains("bgCanvas = Color(0xFFEBF1F8)"))
        val livePaperFn = theme.substringAfter("internal fun livePaperColors()")
        assertTrue(livePaperFn.contains("LivePaperDark"))
    }

    @Test
    fun interviewShellHasFourPagesWithHistorySaveableStateAndAllToolsEntries() {
        val screen = source("SchemeBInterviewScreen.kt")
        assertTrue(screen.contains("JomiTopBar("))
        assertTrue(screen.contains("JomiBottomNav("))
        assertTrue(screen.contains("selected = page"))
        listOf("\"prepare\" ->", "\"tools\" ->", "\"history\" ->", "\"settings\" ->").forEach { page ->
            assertTrue("Missing page branch $page", screen.contains(page))
        }
        assertTrue(screen.contains("historyTabStateHolder.SaveableStateProvider(\"history-tab\")"))
        assertTrue(screen.contains("val isLivePage = page == \"live\""))
        assertTrue(screen.contains("BackHandler(enabled = isLivePage) { page = \"prepare\" }"))
        assertFalse(screen.contains("SchemeBPrepPrimaryAction("))
        assertFalse(screen.contains("prepToolsExpanded"))
        assertTrue(screen.contains("R.string.jomi_home_hero_tag"))
        assertTrue(screen.contains("R.string.jomi_home_prepare_title"))
        assertTrue(screen.contains("R.string.jomi_home_latest_title"))
        assertTrue(screen.contains("R.string.jomi_home_all_records"))
        assertTrue(screen.contains("R.string.jomi_home_step_resume"))
        assertTrue(screen.contains("R.string.jomi_home_step_project"))
        assertTrue(screen.contains("R.string.jomi_home_step_audio"))
    }

    @Test
    fun liveFocusPageUsesDarkGlassCapsuleWaveformAndBilingualToggle() {
        val screen = source("SchemeBInterviewScreen.kt")
        val live = functionBody(screen, "SchemeBLiveTabContent")
        assertTrue(live.contains("Modifier.jomiDarkFocusBackground()") || screen.contains("Modifier.background(livePaper.paper)"))
        assertTrue(live.contains("JomiWaveform("))
        assertTrue(live.contains("R.string.jomi_live_generating_answer"))
        assertTrue(live.contains("R.string.jomi_live_bilingual_on"))
        assertTrue(live.contains("R.string.jomi_live_bilingual_off"))
        assertTrue(live.contains("fontSize = 21.sp"))
        assertTrue(live.contains("LineHeight") || live.contains("lineHeight = 31.sp"))
        assertTrue(screen.contains("fontSize = 19.5.sp"))
        assertTrue(live.contains("JomiStatusCapsule(") || live.contains("paper.surface.copy(alpha = 0.78f)"))
        val dock = functionBody(screen, "SchemeBLiveSmartDock")
        assertTrue(dock.contains("Brush.verticalGradient"))
        assertTrue(dock.contains("Color(0xFF2196FF)"))
        assertTrue(dock.contains("paper.blue"))
        val bullet = functionBody(screen, "SchemeBLivePaperBullet")
        assertTrue(bullet.contains(".width(3.dp)"))
        assertTrue(bullet.contains("paper.blue"))
    }

    @Test
    fun pairScreenSwitchesFromLightGlassLandingToDarkFocusSession() {
        val pair = source("JomiPairScreen.kt")
        assertTrue(pair.contains("Modifier.jomiDarkFocusBackground()"))
        assertTrue(pair.contains("Modifier.jomiLiquidBackground()"))
        assertTrue(pair.contains("R.string.jomi_pair_landing_title"))
        assertTrue(pair.contains("R.string.jomi_pair_step_one"))
        assertTrue(pair.contains("R.string.jomi_pair_step_two"))
        assertTrue(pair.contains("R.string.jomi_pair_scan_button"))
        assertTrue(pair.contains("JomiGlassCard("))
        assertTrue(pair.contains("JomiPrimaryButton("))
        assertTrue(pair.contains("JomiStatusCapsule("))
        assertTrue(pair.contains("R.string.jomi_live_status_computer_connected"))
        assertTrue(pair.contains("R.string.jomi_pair_question_label"))
        assertTrue(pair.contains("R.string.jomi_pair_answer_label"))
        assertTrue(pair.contains("R.string.jomi_pair_jump_to_latest"))
        assertTrue(pair.contains("jomiStacksControlsFor("))
    }

    @Test
    fun pairHelpLinkIsClickableAndOpensBilingualTroubleshootingDialog() {
        val pair = source("JomiPairScreen.kt")
        val landing = functionBody(pair, "JomiPairLanding")
        assertTrue(pair.contains("R.string.jomi_pair_help_link"))
        assertTrue(landing.contains("clickable(role = Role.Button, onClick = onHelp)"))
        assertTrue(landing.contains("heightIn(min = 48.dp)"))
        assertTrue(pair.contains("R.string.jomi_pair_help_title"))
        assertTrue(pair.contains("R.string.jomi_pair_help_body"))
        assertTrue(pair.contains("R.string.jomi_pair_help_dismiss"))
        assertTrue(pair.contains("showHelp = true"))
        assertTrue(pair.contains("AlertDialog("))

        val en = stringMap("values")
        val zh = stringMap("values-zh-rCN")
        assertEquals(en.keys, zh.keys)
        val enBody = en.getValue("jomi_pair_help_body")
        val zhBody = zh.getValue("jomi_pair_help_body")
        listOf("Wi-Fi", "QR code", "firewall", "10001", "Camera permission").forEach { term ->
            assertTrue("English help body missing $term", enBody.contains(term))
        }
        listOf("Wi-Fi", "二维码", "防火墙", "10001", "相机权限").forEach { term ->
            assertTrue("Chinese help body missing $term", zhBody.contains(term))
        }
        assertEquals("连接不上怎么办？", zh["jomi_pair_help_title"])
        assertEquals("知道了", zh["jomi_pair_help_dismiss"])
    }

    @Test
    fun qrScannerShowsPairScanHintTitleAndTip() {
        val scanner = source("InAppQrScanner.kt")
        assertTrue(scanner.contains("hintTitle: String? = null"))
        assertTrue(scanner.contains("tip: String? = null"))
        assertTrue(scanner.contains("hintTitle ?: title"))
        assertTrue(scanner.contains("text = tip"))
        assertTrue(scanner.contains("R.string.config_sync_camera_close"))

        val pair = source("JomiPairScreen.kt")
        assertTrue(pair.contains("R.string.jomi_pair_scan_hint_title"))
        assertTrue(pair.contains("R.string.jomi_pair_scan_tip"))
        assertTrue(pair.contains("hintTitle = stringResource(R.string.jomi_pair_scan_hint_title)"))
        assertTrue(pair.contains("tip = stringResource(R.string.jomi_pair_scan_tip)"))

        val en = stringMap("values")
        val zh = stringMap("values-zh-rCN")
        assertEquals(en.keys, zh.keys)
        assertEquals("Aim at the QR code on your computer", en["jomi_pair_scan_hint_title"])
        assertEquals("对准电脑上的二维码", zh["jomi_pair_scan_hint_title"])
        assertTrue(en.getValue("jomi_pair_scan_tip").contains("frame"))
        assertTrue(zh.getValue("jomi_pair_scan_tip").contains("取景框"))
    }

    @Test
    fun overlayWindowUsesDarkLiquidGlassSurfaceAndGradientPrimary() {
        val overlay = source("OverlayWindowManager.kt")
        assertTrue(overlay.contains("0x00060B14"))
        assertTrue(overlay.contains("0x00121D30"))
        assertTrue(overlay.contains("0x267DD3FC"))
        assertTrue(overlay.contains("0xFF0A84FF") || overlay.contains("0xFF0A74FF"))
        assertTrue(overlay.contains("roundedGradientBackground("))
        assertFalse(overlay.contains("0xF2FFFFFF"))
        assertFalse(overlay.contains("0xFF2F5FE3"))
        listOf("dp(44)", "dp(42)", "dp(40)", "dp(36)", "dp(32)").forEach { legacy ->
            assertFalse("Unexpected legacy touch size $legacy", overlay.contains(legacy))
        }
    }

    @Test
    fun liquidGlassStringsArePairedInEnglishAndChinese() {
        val en = stringMap("values")
        val zh = stringMap("values-zh-rCN")
        assertEquals(en.keys, zh.keys)
        assertEquals("首页", zh["jomi_tab_home"])
        assertEquals("工具", zh["jomi_tab_tools"])
        assertEquals("历史", zh["jomi_tab_history"])
        assertEquals("设置", zh["jomi_tab_settings"])
        assertEquals("本次面试 · 回答语言", zh["jomi_home_hero_tag"])
        assertEquals("面试前准备", zh["jomi_home_prepare_title"])
        assertEquals("最近一次", zh["jomi_home_latest_title"])
        assertEquals("电脑听，手机看", zh["jomi_pair_landing_title"])
        assertEquals("正在整理回答…", zh["jomi_live_generating_answer"])
        assertEquals("电脑已连接", zh["jomi_live_status_computer_connected"])
        assertEquals("开始面试", zh["prep_primary_start_title"])
        assertEquals("连接电脑", zh["jomi_pair_entry_title"])
    }

    private fun functionBody(source: String, name: String): String {
        val normalized = source.replace("\r\n", "\n")
        val marker = "fun $name("
        val start = normalized.indexOf(marker)
        assertTrue("Missing $name", start >= 0)
        val lineStart = normalized.lastIndexOf('\n', start).let { if (it < 0) 0 else it + 1 }
        val candidates = listOf(
            normalized.indexOf("\n@Composable", start + marker.length),
            normalized.indexOf("\ninternal data class", start + marker.length),
            normalized.indexOf("\nprivate data class", start + marker.length),
            normalized.indexOf("\ninternal fun ", start + marker.length),
            normalized.indexOf("\nprivate fun ", start + marker.length),
        ).filter { it >= 0 }
        val next = candidates.minOrNull() ?: normalized.length
        return normalized.substring(lineStart, next)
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
