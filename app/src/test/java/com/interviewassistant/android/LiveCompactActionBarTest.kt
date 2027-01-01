package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LiveCompactActionBarTest {
    @Test
    fun livePageTopEyebrowIsMinimalAndDrawerIsHiddenByDefault() {
        assertEquals(48, LIVE_TOUCH_TARGET_DP)
        assertEquals(48, LIVE_EYEBROW_HEIGHT_DP)
        assertEquals(56, LIVE_DOCK_HEIGHT_DP)
        assertTrue(LIVE_DOCK_CIRCLE_TOUCH_DP >= 48)

        val scheme = source("SchemeBInterviewScreen.kt")
        val screen = functionBody(scheme, "InterviewScreen")
        // On Live, the generic app header and 3-tab segmented control are not rendered.
        assertTrue(screen.contains("val isLivePage = page == \"live\""))
        assertTrue(screen.contains("if (!isLivePage) {"))
        assertTrue(screen.contains(".padding(horizontal = if (isLivePage) 0.dp else 16.dp)"))
        assertTrue(screen.indexOf("if (!isLivePage) {") < screen.indexOf("JomiBottomNav("))
        assertFalse(screen.contains("SchemeBSegmentedControl("))
        assertTrue(screen.contains("onBackToPrepare = { page = \"prepare\" }"))
        assertTrue(screen.contains("onOpenSettings = {"))

        val live = functionBody(scheme, "SchemeBLiveTabContent")
        assertTrue(live.contains("height(LIVE_EYEBROW_HEIGHT_DP.dp)"))
        assertTrue(live.contains("liveAdaptiveLayoutFor("))
        assertTrue(live.contains("LIVE_TOUCH_TARGET_DP.dp"))
        assertTrue(live.contains("BackHandler(enabled = drawerExpanded) { drawerExpanded = false }"))
        assertTrue(live.contains("liveAnswerIsAtBottom("))
        assertTrue(live.contains("liveAnswerScrollAction("))
        assertTrue(screen.contains("BackHandler(enabled = isLivePage) { page = \"prepare\" }"))
        assertTrue(screen.contains(".safeDrawingPadding()"))
        assertTrue(screen.contains(".imePadding()"))
        assertTrue(live.contains("SchemeBChevronLeftIcon"))
        assertTrue(live.contains("SchemeBMoreDotsIcon"))
        assertTrue(live.contains("var drawerExpanded by rememberSaveable { mutableStateOf(false) }"))
        assertTrue(live.contains("if (drawerExpanded) {"))
        assertTrue(live.contains("SchemeBLiveInfoDrawer("))
        assertTrue(live.contains("DropdownMenu("))
        assertTrue(live.contains("R.string.ui_b_live_overlay_capsule_off"))
        assertTrue(live.contains("R.string.ui_b_live_overlay_capsule_on"))
        assertTrue(live.contains("R.string.ui_b_live_more_bilingual_enable"))
        assertTrue(live.contains("R.string.ui_b_live_more_bilingual_disable"))
        assertTrue(live.contains("R.string.ui_b_live_more_offline_preview"))
        assertTrue(live.contains("R.string.ui_b_live_more_service_settings"))
        assertTrue(live.contains("interview.setBilingualTranslationEnabled(!session.bilingualTranslationEnabled)"))
        assertTrue(live.contains("interview.preview()"))
        assertTrue(live.contains("onOpenSettings()"))
        assertTrue(live.contains("toggleOverlay"))

        val drawer = functionBody(scheme, "SchemeBLiveInfoDrawer")
        assertTrue(drawer.contains("R.string.ui_b_live_drawer_knowledge"))
        assertTrue(drawer.contains("R.string.ui_b_live_drawer_audio_route"))
        assertTrue(drawer.contains("R.string.ui_b_live_drawer_local_mic"))
        assertTrue(drawer.contains("R.string.ui_b_live_drawer_local_mic_avoid"))
        assertTrue(drawer.contains("speechRouteState: SpeechCollaborationState"))
        assertTrue(scheme.contains("val speechRouteState by SpeechRouteRuntime.state.collectAsState()"))

        // Status dot mapping: green listening, amber no sound/generating, red disconnected, gray paused.
        assertEquals(
            LiveEyebrowStatus.LISTENING,
            liveEyebrowStatus(generating = false, captureDisconnected = false, autoAssist = true, captureRunning = true, silenceWarning = false),
        )
        assertEquals(
            LiveEyebrowStatus.NO_PEER_SIGNAL,
            liveEyebrowStatus(generating = false, captureDisconnected = false, autoAssist = true, captureRunning = true, silenceWarning = true),
        )
        assertEquals(
            LiveEyebrowStatus.DISCONNECTED,
            liveEyebrowStatus(generating = false, captureDisconnected = true, autoAssist = true, captureRunning = true, silenceWarning = false),
        )
        assertEquals(
            LiveEyebrowStatus.DISCONNECTED,
            liveEyebrowStatus(generating = false, captureDisconnected = true, autoAssist = true, captureRunning = true, silenceWarning = true),
        )
        assertEquals(
            LiveEyebrowStatus.PAUSED,
            liveEyebrowStatus(generating = false, captureDisconnected = false, autoAssist = false, captureRunning = true, silenceWarning = false),
        )
        assertEquals(
            LiveEyebrowStatus.GENERATING,
            liveEyebrowStatus(generating = true, captureDisconnected = false, autoAssist = true, captureRunning = true, silenceWarning = false),
        )
        assertFalse(live.contains("captureDisconnected -> LiveEyebrowStatus.NO_PEER_SIGNAL"))
        assertTrue(live.contains("LiveEyebrowStatus.DISCONNECTED -> R.string.ui_b_live_status_disconnected"))
        assertTrue(live.contains("LiveEyebrowStatus.LISTENING -> paper.success"))
        assertTrue(live.contains("LiveEyebrowStatus.NO_PEER_SIGNAL, LiveEyebrowStatus.GENERATING -> paper.amber"))
        assertTrue(live.contains("LiveEyebrowStatus.DISCONNECTED -> paper.danger"))
        assertTrue(live.contains("LiveEyebrowStatus.PAUSED -> paper.neutralDot"))
    }

    @Test
    fun smartDockIsSingleRowWithTwoInOnePrimaryAndThreeCircularButtons() {
        assertEquals(LiveSmartPrimaryAction.ANSWER_NOW, liveSmartPrimaryAction(generating = false))
        assertEquals(LiveSmartPrimaryAction.STOP_GENERATING, liveSmartPrimaryAction(generating = true))

        val scheme = source("SchemeBInterviewScreen.kt")
        val live = functionBody(scheme, "SchemeBLiveTabContent")
        val dock = functionBody(scheme, "SchemeBLiveSmartDock")
        val circle = functionBody(scheme, "SchemeBLiveDockCircleButton")

        assertFalse(dock.contains("shouldStackCompactActions"))
        assertFalse(dock.contains("Column("))
        assertTrue(dock.contains("Row("))
        assertTrue(dock.contains("height(LIVE_DOCK_HEIGHT_DP.dp)"))
        assertTrue(dock.contains("weight(1f)"))
        assertEquals(3, Regex("SchemeBLiveDockCircleButton\\(").findAll(dock).count())
        assertTrue(dock.contains("SchemeBLightningIcon"))
        assertTrue(dock.contains("SchemeBStopSquareIcon"))
        assertTrue(dock.contains("SchemeBPlayIcon"))
        assertTrue(dock.contains("SchemeBPauseBarsIcon"))
        assertTrue(dock.contains("SchemeBCloseIcon"))
        assertTrue(dock.contains("SchemeBEditIcon"))
        assertTrue(dock.contains("SchemeBStopAssistIcon"))
        assertTrue(dock.contains("maxLines = 1"))
        assertTrue(dock.contains("softWrap = false"))
        assertFalse(dock.contains("TextOverflow.Ellipsis"))
        assertTrue(dock.contains("contentDescription = primaryContentDescription"))
        assertTrue(dock.contains("paper.amber"))
        assertTrue(dock.contains("paper.blue"))
        assertTrue(dock.contains("paper.dangerSoft"))
        assertTrue(circle.contains("size(LIVE_DOCK_CIRCLE_TOUCH_DP.dp)"))
        assertTrue(circle.contains("CircleShape"))
        assertTrue(circle.contains("clickable(role = Role.Button, onClick = onClick)"))
        assertTrue(circle.contains("contentDescription = label"))
        assertTrue(circle.contains("Modifier.clearAndSetSemantics {}"))

        // Wiring: answer now / stop generating / pause-resume / manual dialog / stop assist.
        assertTrue(live.contains("if (session.generating) stopAnswer() else interview.triggerImmediateAnswer()"))
        assertTrue(dock.contains("height(LIVE_TOUCH_TARGET_DP.dp)"))
        assertTrue(live.contains("liveLayout.dockOuterHorizontalPaddingDp.dp"))
        assertTrue(live.contains("R.string.ui_b_live_primary_answer_now"))
        assertTrue(live.contains("R.string.ui_b_live_primary_stop_generating_short"))
        assertTrue(live.contains("R.string.ui_b_live_action_stop_generating"))
        assertTrue(live.contains("R.string.ui_b_live_action_manual_question"))
        assertTrue(live.contains("R.string.ui_b_live_action_stop_assist"))
        assertTrue(live.contains("if (pauseAction == LiveCompactPauseAction.RESUME) beginAssist() else pauseAssist()"))
        assertTrue(live.contains("R.string.ui_b_live_action_pause_capture"))
        assertTrue(live.contains("R.string.action_start_assist"))
        assertTrue(live.contains("R.string.action_cancel_start"))
        assertTrue(live.contains("showManualQuestionDialog = true"))
        assertTrue(live.contains("interview.setQuestion(question)"))
        assertTrue(live.contains("interview.submit(transcript)"))
        assertTrue(live.contains("val onStopAssistClick: () -> Unit = {\n        stopAssist()\n    }"))
        assertTrue(live.contains("LaunchedEffect(session.stopAssistHomeEventId)"))
        assertTrue(live.contains("interview.acknowledgeStopAssistHomeEvent()"))
        assertTrue(live.contains("onStoppedToHome()"))

        val components = source("SchemeBComponents.kt")
        assertTrue(components.contains("internal fun SchemeBLightningIcon"))
        assertTrue(components.contains("internal fun SchemeBMicIcon"))
        assertTrue(components.contains("internal fun SchemeBEditIcon"))
        assertTrue(components.contains("internal fun SchemeBMoreDotsIcon"))
    }

    @Test
    fun borderlessPaperCanvasCoversQuestionAnswerPreviewAndWaitingStates() {
        val scheme = source("SchemeBInterviewScreen.kt")
        val live = functionBody(scheme, "SchemeBLiveTabContent")
        val paper = functionBody(scheme, "SchemeBLivePaperAnswer")
        val bullet = functionBody(scheme, "SchemeBLivePaperBullet")
        val theme = source("SchemeBTheme.kt")

        // Liquid glass light tokens and deep navy focus tokens.
        assertTrue(theme.contains("internal data class LivePaperColors"))
        assertTrue(theme.contains("Color(0xFFEBF1F8)"))
        assertTrue(theme.contains("Color(0xFF060B14)"))
        assertTrue(theme.contains("Color(0xFF121D30)"))
        assertTrue(theme.contains("Color(0xFF0A74FF)"))
        assertTrue(theme.contains("Color(0xFF0A84FF)"))
        assertTrue(theme.contains("Color(0xFFF4F9FF)"))
        assertTrue(theme.contains("Color(0xFFFFB547)"))
        assertTrue(theme.contains("Color(0xFFFF6B6B)"))
        assertTrue(theme.contains("LivePaperDark"))

        // InterviewScreen paints the live paper background edge-to-edge.
        val screen = functionBody(scheme, "InterviewScreen")
        assertTrue(screen.contains("Modifier.background(livePaper.paper)"))

        // Question kicker + bold question + 1px hairline divider.
        assertTrue(live.contains("R.string.ui_b_live_question_kicker"))
        assertTrue(live.contains("HorizontalDivider(color = paper.hairline, thickness = 1.dp)"))
        assertTrue(live.contains("fontWeight = FontWeight.SemiBold"))

        // Answer: lightweight See full / Collapse text toggle, bold conclusion, blue-bar bullets.
        assertTrue(live.contains("R.string.ui_b_live_answer_show_full"))
        assertTrue(live.contains("R.string.ui_b_live_answer_collapse_full"))
        assertTrue(live.contains("interview::toggleFullAnswer"))
        assertTrue(live.contains("SchemeBLivePaperAnswer(text = visibleAnswer)"))
        assertTrue(paper.contains("parseLivePaperAnswer(text)"))
        assertTrue(paper.contains("fontWeight = FontWeight.Bold"))
        assertTrue(paper.contains("SchemeBLivePaperBullet"))
        assertTrue(paper.contains("SchemeBFormattedAnswer"))
        assertTrue(bullet.contains(".width(3.dp)"))
        assertTrue(bullet.contains("paper.blue"))

        // 800ms delayed local points preview while generating.
        assertTrue(live.contains("if (session.generating && session.localAnswerHighlights.isNotEmpty())"))
        assertTrue(live.contains("R.string.overlay_local_points_preview_title"))
        assertTrue(live.contains("session.localAnswerHighlights.forEach"))
        assertFalse(live.contains("val statusRow"))

        // Waiting state: centered light microphone + single-line copy, no long placeholder.
        assertTrue(live.contains("if (showWaitingState)"))
        assertTrue(live.contains("SchemeBMicIcon(tint = paper.inkMuted.copy(alpha = 0.55f), size = 40.dp)"))
        assertTrue(live.contains("R.string.ui_b_live_waiting_question"))
        assertTrue(live.contains("textAlign = TextAlign.Center"))
        // Full-width primary answer button and old purple banner are gone from the live canvas.
        assertFalse(live.contains("SchemeBStatusPill("))
        assertFalse(live.contains("SchemeBLiveCompactActionBar("))
        assertFalse(scheme.contains("SchemeBLiveCompactActionBar"))

        // Parser contract: conclusion, bullets, trailing prose.
        val spec = parseLivePaperAnswer(
            "I would measure the bottleneck first.\n\n- Compare request volume and p95 latency.\n- Check slow queries.\nWrap up with a rollback check.",
        )
        assertEquals("I would measure the bottleneck first.", spec.conclusion)
        assertEquals(listOf("Compare request volume and p95 latency.", "Check slow queries."), spec.bullets)
        assertEquals("Wrap up with a rollback check.", spec.trailingProse)
        val numbered = parseLivePaperAnswer("结论先行\n1. 第一点\n2. 第二点")
        assertEquals("结论先行", numbered.conclusion)
        assertEquals(listOf("第一点", "第二点"), numbered.bullets)
        val plain = parseLivePaperAnswer("Single line answer")
        assertEquals("Single line answer", plain.conclusion)
        assertTrue(plain.bullets.isEmpty())
    }

    @Test
    fun liveStringsAreBilingualAndComplete() {
        val en = stringMap("values")
        val zh = stringMap("values-zh-rCN")
        assertEquals(en.keys, zh.keys)
        val required = setOf(
            "ui_b_live_status_listening",
            "ui_b_live_status_no_peer_signal",
            "ui_b_live_status_disconnected",
            "ui_b_live_status_paused",
            "ui_b_live_status_generating",
            "ui_b_live_drawer_toggle_desc",
            "ui_b_live_drawer_knowledge",
            "ui_b_live_drawer_knowledge_off",
            "ui_b_live_drawer_audio_route",
            "ui_b_live_drawer_local_mic",
            "ui_b_live_drawer_local_mic_avoid",
            "ui_b_live_overlay_capsule_off",
            "ui_b_live_overlay_capsule_on",
            "ui_b_live_more_menu_desc",
            "ui_b_live_more_bilingual_enable",
            "ui_b_live_more_bilingual_disable",
            "ui_b_live_more_offline_preview",
            "ui_b_live_more_service_settings",
            "ui_b_live_question_kicker",
            "ui_b_live_answer_kicker",
            "ui_b_live_answer_show_full",
            "ui_b_live_answer_collapse_full",
            "ui_b_live_waiting_question",
            "ui_b_live_primary_answer_now",
            "ui_b_live_primary_stop_generating_short",
            "ui_b_live_action_manual_question",
            "ui_b_live_manual_dialog_title",
            "ui_b_live_manual_dialog_placeholder",
            "ui_b_live_action_pause_capture",
            "ui_b_live_action_stop_generating",
            "ui_b_live_action_stop_assist",
            "action_start_assist",
            "action_cancel_start",
        )
        required.forEach { key ->
            assertTrue("Missing en $key", en.containsKey(key))
            assertTrue("Missing zh $key", zh.containsKey(key))
            assertTrue("Blank en $key", en.getValue(key).isNotBlank())
            assertTrue("Blank zh $key", zh.getValue(key).isNotBlank())
        }
        assertEquals("监听中", zh["ui_b_live_status_listening"])
        assertEquals("暂未收到声音", zh["ui_b_live_status_no_peer_signal"])
        assertEquals("收音已断开", zh["ui_b_live_status_disconnected"])
        assertEquals("Capture disconnected", en["ui_b_live_status_disconnected"])
        assertEquals("已暂停", zh["ui_b_live_status_paused"])
        assertEquals("生成中", zh["ui_b_live_status_generating"])
        assertEquals("开浮窗", zh["ui_b_live_overlay_capsule_off"])
        assertEquals("浮窗开", zh["ui_b_live_overlay_capsule_on"])
        assertEquals("立即回答", zh["ui_b_live_primary_answer_now"])
        assertEquals("停止生成", zh["ui_b_live_primary_stop_generating_short"])
        assertEquals("正在等待对方提问", zh["ui_b_live_waiting_question"])
        assertEquals("当前问题", zh["ui_b_live_question_kicker"])
        assertEquals("看全文", zh["ui_b_live_answer_show_full"])
        assertEquals("收起", zh["ui_b_live_answer_collapse_full"])
        assertEquals("停止辅助", zh["ui_b_live_action_stop_assist"])

        val scheme = source("SchemeBInterviewScreen.kt")
        val referenced = Regex("R\\.string\\.([a-z0-9_]+)").findAll(scheme)
            .map { it.groupValues[1] }.toSet()
        val missing = referenced - en.keys
        assertTrue("Missing strings referenced by SchemeBInterviewScreen.kt: $missing", missing.isEmpty())
        assertFalse(Regex("[\\u4e00-\\u9fff]").containsMatchIn(scheme))
    }

    @Test
    fun liveAdaptiveLayoutCovers360dpLargeFontsLandscapeAndNonStealingScroll() {
        listOf(360, 390, 412).forEach { width ->
            listOf(1.0f, 1.3f, 1.5f).forEach { fontScale ->
                val layout = liveAdaptiveLayoutFor(width, fontScale)
                assertTrue(layout.minTouchTargetDp >= 48)
                assertTrue(layout.eyebrowHeightDp >= 48)
                assertTrue(layout.dockHeightDp >= 56)
                assertTrue(layout.dockPrimaryHeightDp >= 48)
                assertTrue(layout.dockCircleTouchDp >= 48)
                assertTrue(layout.jumpPillMinHeightDp >= 48)
                assertTrue("primary too narrow at ${width}dp/${fontScale}x", layout.dockPrimaryWidthDp >= 140)
                val dockPartition = layout.dockOuterHorizontalPaddingDp * 2 +
                    layout.dockInnerHorizontalPaddingDp * 2 +
                    layout.dockSpacingDp * 3 +
                    layout.dockCircleTouchDp * 3 +
                    layout.dockPrimaryWidthDp
                assertEquals("dock hot zones must tile without overlap", width, dockPartition)
                val statusWidth = width - layout.eyebrowHorizontalPaddingDp * 2 -
                    layout.eyebrowSpacingDp * 3 - layout.minTouchTargetDp * 3
                assertTrue("status hot zone too narrow at ${width}dp/${fontScale}x", statusWidth >= 180)
                val compactExpected = width <= 360 || fontScale >= 1.25f
                assertEquals(compactExpected, layout.compact)
                assertEquals(!compactExpected, layout.showOverlayCapsuleLabel)
                assertEquals(compactExpected, layout.stackCompactActions)
            }
        }
        val landscape = liveAdaptiveLayoutFor(640, 1.5f, 360)
        assertTrue(landscape.landscapeCompact)
        assertTrue(landscape.contentTopPaddingDp <= 8)
        assertTrue(landscape.contentBottomPaddingDp <= 12)
        val portrait = liveAdaptiveLayoutFor(412, 1.0f, 900)
        assertFalse(portrait.compact)
        assertFalse(portrait.landscapeCompact)
        assertEquals(14, portrait.contentTopPaddingDp)
        assertEquals(22, portrait.contentHorizontalPaddingDp)

        assertTrue(liveAnswerIsAtBottom(maxValue = 0, value = 0))
        assertTrue(liveAnswerIsAtBottom(maxValue = 1200, value = 1160))
        assertFalse(liveAnswerIsAtBottom(maxValue = 1200, value = 1000))
        assertEquals(
            LiveAnswerScrollAction.RESET,
            liveAnswerScrollAction(currentLength = 0, lastObservedLength = 50, autoFollowEnabled = false),
        )
        assertEquals(
            LiveAnswerScrollAction.FOLLOW_LATEST,
            liveAnswerScrollAction(currentLength = 120, lastObservedLength = 80, autoFollowEnabled = true),
        )
        assertEquals(
            LiveAnswerScrollAction.SHOW_JUMP_PILL,
            liveAnswerScrollAction(currentLength = 120, lastObservedLength = 80, autoFollowEnabled = false),
        )
        assertEquals(
            LiveAnswerScrollAction.KEEP,
            liveAnswerScrollAction(currentLength = 80, lastObservedLength = 80, autoFollowEnabled = false),
        )
    }

    @Test
    fun releaseV010ReadmesMatchBuildAndCoverFiveHighlights() {
        val gradle = listOf(File("build.gradle.kts"), File("app/build.gradle.kts"))
            .firstOrNull { it.isFile }?.readText() ?: error("build.gradle.kts not found")
        assertTrue(gradle.contains("versionCode = 44"))
        assertTrue(gradle.contains("versionName = \"0.2.0\""))
        assertEquals(44, BuildConfig.VERSION_CODE)
        assertEquals("0.2.0", BuildConfig.VERSION_NAME)

        val zh = readme("README.md")
        val en = readme("README.en.md")
        listOf(zh, en).forEach { text ->
            assertTrue(text.contains("`0.2.0`"))
            assertTrue(text.contains("versionCode `44`"))
            listOf("58ec97ab", "3B1F64E8WTX7MNPN", "22081212C", "K50U", "PJZ110", "Redmi", "OnePlus").forEach { forbidden ->
                assertFalse(
                    "README must not contain device identifier $forbidden",
                    text.contains(forbidden, ignoreCase = true),
                )
            }
        }
        listOf(
            "无框纸面",
            "单手智能悬浮岛",
            "56dp",
            "双路 Mix",
            "软透传",
            "系统电话互斥",
            "800ms",
            "本地要点",
            "AI-118",
            "麦克风冲突",
            "360dp",
            "48dp",
            "看全文",
        ).forEach { marker -> assertTrue("README.md missing $marker", zh.contains(marker)) }
        listOf(
            "Borderless paper",
            "one-handed smart floating island",
            "56dp",
            "dual-Mix",
            "soft passthrough",
            "cellular call",
            "800ms",
            "local key-points",
            "AI-118",
            "microphone conflict",
            "360dp",
            "48dp",
            "See full",
        ).forEach { marker -> assertTrue("README.en.md missing $marker", en.contains(marker, ignoreCase = true)) }
        // Historical release markers required by earlier regression suites remain documented.
        listOf("0.0.15", "AI-105", "AI-113", "0.0.14").forEach { marker ->
            assertTrue("README.md missing historical $marker", zh.contains(marker))
            assertTrue("README.en.md missing historical $marker", en.contains(marker))
        }
    }

    private fun composableBody(source: String, name: String): String = functionBody(source, name)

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
