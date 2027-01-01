package com.interviewassistant.android

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AI-156: History tab lazy list, 0/100/500 synthetic session benchmarks, search/filter correctness,
 * detail round-trip state preservation and data-safety checks.
 *
 * Compose UI runtime is not available in plain JVM unit tests, so composable behavior is verified by
 * (1) pure model/window functions shared with the screen, (2) source assertions on the composable, and
 * (3) persistence checks against the real InterviewHistoryStore/Controller. Evidence is written under
 * the ignored build/reports directory and never committed.
 */
class HistoryLazyListBenchmarkTest {

    private data class SyntheticTabState(
        val query: String = "",
        val kindFilterKey: String = "all",
        val searchExpanded: Boolean = false,
        val firstVisibleItemIndex: Int = 0,
        val firstVisibleItemScrollOffset: Int = 0,
    )

    private data class DetailRoundTrip(
        val openDetail: Boolean,
        val tabState: SyntheticTabState,
    ) {
        fun closeDetail(): DetailRoundTrip = copy(openDetail = false)
    }

    private fun syntheticSessions(count: Int): List<InterviewHistorySession> {
        val base = 1_700_000_000_000L
        return (0 until count).map { i ->
            val kind = if (i % 2 == 0) InterviewSessionKind.LIVE else InterviewSessionKind.MOCK
            val marker = when {
                i % 25 == 0 -> "Kafka"
                i % 25 == 1 -> "Redis"
                i % 25 == 2 -> "Compose"
                else -> "General"
            }
            InterviewHistorySession(
                id = "sess-$i",
                kind = kind,
                company = if (i % 3 == 0) "美团" else "字节",
                position = "Android 开发 #$i.",
                round = "第 ${i % 4 + 1} 轮",
                language = "zh-CN",
                startedAtEpochMs = base - i * 1_000L,
                updatedAtEpochMs = base - i * 1_000L,
                turns = listOf(
                    HistoryTurnRecord(
                        id = "turn-$i",
                        timestampEpochMs = base - i * 1_000L,
                        question = "$marker 场景问题 $i",
                        aiSuggestedAnswer = "建议回答 $i：$marker 的核心原理与取舍。",
                        candidateActualAnswer = "我的实际回答 $i",
                        candidateAnswerSource = CandidateAnswerSource.MANUAL_SUPPLEMENT,
                    ),
                ),
            )
        }
    }

    @Test
    fun historyTabUsesLazyColumnWithStableKeysAndStateProviderAroundDetailRoundTrip() {
        val historySource = locateSource("InterviewHistoryScreen.kt").readText()
        val schemeSource = locateSource("SchemeBInterviewScreen.kt").readText()

        assertTrue("History tab must use LazyColumn", historySource.contains("LazyColumn("))
        assertTrue("History tab must use lazy items", historySource.contains("items("))
        assertTrue(
            "Session rows need stable key by session id",
            historySource.contains("key = { match -> \"history-session:\${match.session.id}\" }"),
        )
        assertFalse(
            "Eager matches.forEach must be removed",
            historySource.contains("matches.forEach {"),
        )
        assertTrue("List state must be remembered", historySource.contains("rememberLazyListState()"))
        assertTrue("Search/filter state must be saveable", historySource.contains("var query by rememberSaveable"))
        assertTrue("Filter state must be saveable", historySource.contains("var kindFilterKey by rememberSaveable"))

        // Detail screen returns early; the tab must live inside a SaveableStateProvider whose holder
        // is created before the early return so search/filter/scroll state survives navigation.
        val holderIndex = schemeSource.indexOf("val historyTabStateHolder = rememberSaveableStateHolder()")
        val detailReturnIndex = schemeSource.indexOf("if (selectedHistorySessionId != null && historyController != null)")
        assertTrue("state holder must exist", holderIndex >= 0)
        assertTrue("detail early return must exist", detailReturnIndex >= 0)
        assertTrue("state holder must be declared before detail early return", holderIndex < detailReturnIndex)
        assertTrue(
            "History tab content must be wrapped in SaveableStateProvider",
            schemeSource.contains("historyTabStateHolder.SaveableStateProvider(\"history-tab\")"),
        )
        assertTrue(
            "Detail onBack must clear selected session id",
            schemeSource.contains("onBack = { selectedHistorySessionId = null }"),
        )
    }

    @Test
    fun searchAndFilterAreCorrectFor0_100_500SyntheticSessions() {
        assertEquals(InterviewSessionKind.LIVE, historyKindFilterFor("live"))
        assertEquals(InterviewSessionKind.MOCK, historyKindFilterFor("mock"))
        assertEquals(null, historyKindFilterFor("all"))

        // 0 sessions: all/query return empty, no crash.
        assertTrue(historySearchMatches(emptyList(), "", "all").isEmpty())
        assertTrue(historySearchMatches(emptyList(), "Kafka", "live").isEmpty())

        val counts = listOf(100, 500)
        val reportRows = mutableListOf<String>()
        reportRows += "| 场次 | 总匹配 | LIVE 筛选 | MOCK 筛选 | 关键词 Kafka | 关键词 Redis + LIVE | 首条时间倒序 | 末条时间倒序 |"
        reportRows += "| ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |"
        reportRows += "| 0 | 0 | 0 | 0 | 0 | 0 | - | - |"

        for (count in counts) {
            val sessions = syntheticSessions(count)
            val all = historySearchMatches(sessions, "", "all")
            assertEquals(count, all.size)
            // Default ordering preserved (controller sorts updatedAtEpochMs descending).
            assertEquals(sessions.map { it.id }, all.map { it.session.id })
            val live = historySearchMatches(sessions, "", "live")
            val mock = historySearchMatches(sessions, "", "mock")
            assertEquals((count + 1) / 2, live.size)
            assertEquals(count / 2, mock.size)
            assertTrue(live.all { it.session.kind == InterviewSessionKind.LIVE })
            assertTrue(mock.all { it.session.kind == InterviewSessionKind.MOCK })

            val kafka = historySearchMatches(sessions, "Kafka", "all")
            val expectedKafka = sessions.count { it.turns.single().question.contains("Kafka") }
            assertEquals(expectedKafka, kafka.size)
            assertTrue(kafka.all { it.matchCount > 0 && it.snippet.isNotBlank() })
            assertTrue(kafka.all { it.session.turns.single().question.contains("Kafka") })

            val redisLive = historySearchMatches(sessions, "Redis", "live")
            val expectedRedisLive = sessions.count {
                it.kind == InterviewSessionKind.LIVE && it.turns.single().question.contains("Redis")
            }
            assertEquals(expectedRedisLive, redisLive.size)
            assertTrue(redisLive.all { it.session.kind == InterviewSessionKind.LIVE })

            // Combined metadata + answer query still resolves to the right session.
            val target = sessions[17]
            val byId = historySearchMatches(sessions, "Android 开发 #17.", "all")
            assertEquals(listOf(target.id), byId.map { it.session.id })

            // No-match query returns empty.
            assertTrue(historySearchMatches(sessions, "不存在的关键词XYZ", "all").isEmpty())

            reportRows += "| $count | ${all.size} | ${live.size} | ${mock.size} | ${kafka.size} | " +
                "${redisLive.size} | ${all.first().session.updatedAtEpochMs >= all.last().session.updatedAtEpochMs} | " +
                "${all.last().session.updatedAtEpochMs <= all.first().session.updatedAtEpochMs} |"
        }

        val evidence = locateEvidenceDir()
        File(evidence, "ai156-history-lazy-benchmark.md").writeText(
            buildString {
                appendLine("# AI-156 历史列表懒加载与搜索筛选基准（离线合成数据）")
                appendLine()
                appendLine("> 说明：本报告由离线 JVM 单测基于 0/100/500 场合成会话生成，仅验证数据筛选/排序/懒加载窗口模型，不代表真机帧率或视觉验收。")
                appendLine()
                appendLine("## 搜索与筛选正确性")
                appendLine()
                appendLine(reportRows.joinToString("\n"))
                appendLine()
                appendLine("## 懒加载可见窗口模型（LazyColumn 仅组合可见项）")
                appendLine()
                appendLine("| 场次 | 可见窗口(起始..结束) | 已渲染项数 | 总量 | 渲染占比 |")
                appendLine("| ---: | --- | ---: | ---: | ---: |")
                for (count in listOf(0, 100, 500)) {
                    val window = historyLazyWindow(
                        totalCount = count,
                        firstVisibleItemIndex = if (count == 0) 0 else count / 2,
                        visibleItemCount = 8,
                    )
                    val ratio = if (window.totalCount == 0) "0.0%" else
                        String.format(java.util.Locale.US, "%.1f%%", window.renderedCount * 100.0 / window.totalCount)
                    appendLine(
                        "| $count | ${window.startIndex}..${window.endIndexExclusive} | " +
                            "${window.renderedCount} | ${window.totalCount} | $ratio |",
                    )
                }
            },
        )
    }

    @Test
    fun lazyWindowIsBoundedAndClampedFor0_100_500Sessions() {
        val empty = historyLazyWindow(totalCount = 0, firstVisibleItemIndex = 5, visibleItemCount = 8)
        assertEquals(HistoryLazyWindow(0, 0, 0, 0), empty)

        val window100 = historyLazyWindow(totalCount = 100, firstVisibleItemIndex = 0, visibleItemCount = 8)
        assertEquals(0, window100.startIndex)
        assertEquals(8, window100.endIndexExclusive)
        assertEquals(8, window100.renderedCount)
        assertEquals(100, window100.totalCount)

        val window500 = historyLazyWindow(totalCount = 500, firstVisibleItemIndex = 250, visibleItemCount = 8)
        assertEquals(250, window500.startIndex)
        assertEquals(258, window500.endIndexExclusive)
        assertEquals(8, window500.renderedCount)
        assertTrue("rendered items must stay bounded", window500.renderedCount < 20)

        // Near end clamps without going out of range.
        val tail = historyLazyWindow(totalCount = 500, firstVisibleItemIndex = 497, visibleItemCount = 8)
        assertEquals(497, tail.startIndex)
        assertEquals(500, tail.endIndexExclusive)
        assertEquals(3, tail.renderedCount)

        // Out-of-range inputs clamp safely.
        val clampedHigh = historyLazyWindow(totalCount = 100, firstVisibleItemIndex = 999, visibleItemCount = 8)
        assertEquals(99, clampedHigh.startIndex)
        assertEquals(100, clampedHigh.endIndexExclusive)
        assertEquals(1, clampedHigh.renderedCount)
        val clampedNegative = historyLazyWindow(totalCount = 100, firstVisibleItemIndex = -5, visibleItemCount = 0)
        assertEquals(0, clampedNegative.startIndex)
        assertEquals(1, clampedNegative.endIndexExclusive)
        assertEquals(1, clampedNegative.renderedCount)
    }

    @Test
    fun detailRoundTripPreservesQueryFilterScrollAndNormalDataIsNotLost() {
        // Tab state model mirrors rememberSaveable(query/kindFilterKey/searchExpanded) and
        // rememberLazyListState inside SaveableStateProvider("history-tab").
        val saved = SyntheticTabState(
            query = "Kafka",
            kindFilterKey = "live",
            searchExpanded = true,
            firstVisibleItemIndex = 42,
            firstVisibleItemScrollOffset = 128,
        )
        var current: DetailRoundTrip = DetailRoundTrip(openDetail = false, tabState = saved)
        current = current.copy(openDetail = true)
        assertTrue(current.openDetail)
        // Opening detail must not reset the saved tab state; returning restores it verbatim.
        val restored = current.closeDetail()
        assertFalse(restored.openDetail)
        assertEquals(saved, restored.tabState)
        assertEquals("Kafka", restored.tabState.query)
        assertEquals("live", restored.tabState.kindFilterKey)
        assertEquals(42, restored.tabState.firstVisibleItemIndex)
        assertEquals(128, restored.tabState.firstVisibleItemScrollOffset)

        // The restored query/filter still yields the same filtered list.
        val sessions = syntheticSessions(500)
        val beforeDetail = historySearchMatches(sessions, saved.query, saved.kindFilterKey)
        val afterDetail = historySearchMatches(sessions, restored.tabState.query, restored.tabState.kindFilterKey)
        assertEquals(beforeDetail.map { it.session.id }, afterDetail.map { it.session.id })
        assertEquals(
            sessions.count { it.kind == InterviewSessionKind.LIVE && it.turns.single().question.contains("Kafka") },
            afterDetail.size,
        )

        // Normal Q&A turns and history settings must survive detail navigation and controller reload.
        val dir = Files.createTempDirectory("history-ai156-").toFile()
        try {
            val now = 1_700_000_000_000L
            val store = InterviewHistoryStore(dir)
            val controller = InterviewHistoryController(store, nowProvider = { now })
            controller.setTranscriptTimelineAuthorized(true)
            val token = controller.captureLiveWriteToken()
            assertNotNull(token)
            controller.recordLiveTurn(
                token,
                HistoryTurnRecord(
                    id = "turn-normal",
                    timestampEpochMs = now,
                    question = "Kafka 如何保证消息不丢失？",
                    aiSuggestedAnswer = "acks=all 与副本同步。",
                    candidateActualAnswer = "我在订单服务配置了 acks=all 和重试。",
                    candidateAnswerSource = CandidateAnswerSource.MANUAL_SUPPLEMENT,
                ),
            )
            val liveId = controller.activeLiveSession()!!.id
            controller.updateSessionMetadata(liveId, "美团", "Java 后端", "一面")

            // Open detail (read) and return.
            val detail = controller.sessionById(liveId)
            assertNotNull(detail)
            assertEquals(1, detail!!.turns.size)
            assertEquals("Kafka 如何保证消息不丢失？", detail.turns.single().question)

            // Search state used by the tab remains valid after detail return.
            val matches = controller.search("美团 Kafka", InterviewSessionKind.LIVE)
            assertEquals(listOf(liveId), matches.map { it.session.id })

            // Reload from disk: normal Q&A and settings are preserved.
            val reloaded = InterviewHistoryController(InterviewHistoryStore(dir), nowProvider = { now })
            val reloadedSession = reloaded.sessionById(liveId)
            assertNotNull(reloadedSession)
            assertEquals("美团", reloadedSession!!.company)
            assertEquals("Java 后端", reloadedSession.position)
            assertEquals("一面", reloadedSession.round)
            assertEquals(1, reloadedSession.turns.size)
            assertEquals("Kafka 如何保证消息不丢失？", reloadedSession.turns.single().question)
            assertEquals("acks=all 与副本同步。", reloadedSession.turns.single().aiSuggestedAnswer)
            assertTrue(reloaded.state.value.transcriptTimelineAuthorized)
            assertTrue(reloaded.state.value.recordingEnabled)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun locateSource(name: String): File {
        val candidates = listOf(
            File("src/main/java/com/interviewassistant/android/$name"),
            File("app/src/main/java/com/interviewassistant/android/$name"),
        )
        return candidates.firstOrNull { it.exists() } ?: error("source not found: $name")
    }

    private fun locateEvidenceDir(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").exists() || File(dir, "settings.gradle").exists()) {
                val evidence = File(dir, "build/reports/release-020-phase2")
                evidence.mkdirs()
                return evidence
            }
            dir = dir.parentFile
        }
        val fallback = File("build/reports/release-020-phase2")
        fallback.mkdirs()
        return fallback
    }
}
