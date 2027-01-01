package com.interviewassistant.android

import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AI-155: phone-side voice-to-first-display stage timing and offline synthetic regression benchmark.
 *
 * All data below is synthetic and offline. No audio or transcript text is recorded by the tracker;
 * PC-synced recognition data is excluded by origin. The generated report is written under the
 * ignored build/reports directory and is never committed.
 */
class VoiceLatencyBenchmarkTest {

    private data class Scenario(
        val id: String,
        val origin: VoiceLatencyOrigin,
        val kind: String,
        val steps: List<UtteranceStep>,
        val answer: String,
        val expectedTerms: List<String>,
        val manualImmediate: Boolean = false,
        val expectFollowUp: Boolean = false,
        val translationFailureRecovery: Boolean = false,
    )

    private data class UtteranceStep(
        val text: String,
        val speechEndOffsetMs: Long,
        val stableOffsetMs: Long,
    )

    private data class LatencyProfile(
        val label: String,
        val stableMs: Long,
        val firstTokenMs: Long,
        val displayMs: Long,
    )

    private data class ScenarioRun(
        val scenario: Scenario,
        val prompts: List<String>,
        val answers: List<String>,
        val followUpFlags: List<Boolean>,
        val termHits: Int,
        val termTotal: Int,
        val missedAnswers: Int,
        val duplicateRequests: Int,
        val translationRecovered: Boolean,
    )

    private val scenarios = listOf(
        Scenario(
            id = "pause_continuation",
            origin = VoiceLatencyOrigin.PHONE_LOCAL_ASR,
            kind = "停顿续句",
            steps = listOf(
                UtteranceStep("What's the difference between String,", 0L, 0L),
                UtteranceStep("StringBuilder and StringBuffer?", 1_500L, 1_800L),
            ),
            answer = "StringBuilder is faster than StringBuffer because StringBuffer synchronizes its methods.",
            expectedTerms = listOf("StringBuilder", "StringBuffer"),
        ),
        Scenario(
            id = "immediate_answer",
            origin = VoiceLatencyOrigin.PHONE_LOCAL_ASR,
            kind = "立即回答",
            steps = listOf(
                UtteranceStep("What is JVM?", 0L, 0L),
            ),
            answer = "JVM runs Java bytecode and manages heap memory with garbage collection.",
            expectedTerms = listOf("JVM", "bytecode", "garbage collection"),
            manualImmediate = true,
        ),
        Scenario(
            id = "mixed_chinese_english",
            origin = VoiceLatencyOrigin.PHONE_ONLINE_ASR,
            kind = "中英混说",
            steps = listOf(
                UtteranceStep("如何在 Kubernetes 里用 Redis 和 Spring Boot 保证 SQL 一致性？", 0L, 0L),
            ),
            answer = "Use Redis distributed locks with Spring Boot transactions and Kubernetes readiness probes for SQL consistency.",
            expectedTerms = listOf("Redis", "Spring Boot", "Kubernetes", "SQL"),
        ),
        Scenario(
            id = "consecutive_follow_up",
            origin = VoiceLatencyOrigin.PHONE_LOCAL_ASR,
            kind = "连续追问",
            steps = listOf(
                UtteranceStep("What's the difference between HashMap and ConcurrentHashMap?", 0L, 0L),
                UtteranceStep("And performance?", 3_000L, 3_200L),
            ),
            answer = "HashMap uses bucket chains while ConcurrentHashMap uses finer-grained locking for higher concurrency and performance.",
            expectedTerms = listOf("HashMap", "ConcurrentHashMap"),
            expectFollowUp = true,
        ),
        Scenario(
            id = "translation_failure_recovery",
            origin = VoiceLatencyOrigin.PHONE_LOCAL_ASR,
            kind = "翻译失败恢复",
            steps = listOf(
                UtteranceStep("Explain JVM garbage collection pause.", 0L, 0L),
            ),
            answer = "JVM garbage collection pause stops application threads briefly; tune heap and collector to reduce it.",
            expectedTerms = listOf("JVM", "garbage collection", "heap"),
            translationFailureRecovery = true,
        ),
    )

    private val baselineProfile = LatencyProfile(
        label = "Baseline",
        stableMs = 420L,
        firstTokenMs = 900L,
        displayMs = 48L,
    )

    private val candidateProfile = LatencyProfile(
        label = "Candidate",
        stableMs = 260L,
        firstTokenMs = 520L,
        displayMs = 16L,
    )

    @Test
    fun trackerIsPhoneLocalOnlyPrivacySafeAndMarksEstimatedStages() {
        var now = 1_000L
        val tracker = VoiceLatencyTracker(clockMs = { now })
        // PC-synced recognition data must never enter phone-side samples.
        tracker.noteSpeechEnd(VoiceLatencyOrigin.PC_SYNCED_ASR, atMs = 1_000L)
        tracker.noteStableTranscript(VoiceLatencyOrigin.PC_SYNCED_ASR, finalIndex = 1L, atMs = 1_200L)
        tracker.noteSubmitted(finalIndex = 1L, questionId = null, atMs = 1_210L, origin = VoiceLatencyOrigin.PC_SYNCED_ASR)
        assertEquals(0, tracker.snapshotSamples().size)
        assertTrue(tracker.pcSyncedIgnoredCount() >= 3)

        // Phone-local turn without an observed segment end marks speech end as estimated.
        tracker.noteStableTranscript(VoiceLatencyOrigin.PHONE_LOCAL_ASR, finalIndex = 2L, atMs = 2_000L)
        tracker.noteSubmitted(finalIndex = 2L, questionId = 42L, atMs = 2_010L)
        tracker.noteFirstToken(42L, atMs = 2_400L)
        tracker.noteFirstDisplay(42L, atMs = 2_410L, estimated = true)
        val sample = tracker.phoneSideSamples().single()
        assertEquals(42L, sample.questionId)
        assertEquals(2_000L, sample.speechEndAtMs)
        assertTrue(sample.isEstimated(VoiceLatencyStage.SPEECH_END))
        assertTrue(sample.isEstimated(VoiceLatencyStage.FIRST_DISPLAY))
        assertFalse(sample.isEstimated(VoiceLatencyStage.STABLE_TRANSCRIPT))
        assertEquals(2_410L + VoiceLatencyTracker.DEFAULT_DISPLAY_FRAME_ESTIMATE_MS, sample.firstDisplayAtMs)
        assertEquals(390L, sample.submitToFirstTokenMs)
        assertEquals(26L, sample.firstTokenToFirstDisplayMs)

        // No text/audio fields on the sample model; source stays privacy-safe.
        val stringFields = VoiceLatencySample::class.java.declaredFields.filter { it.type == String::class.java }
        assertTrue("sample must not carry text/audio fields: $stringFields", stringFields.isEmpty())
        val source = locateSource("LiveVoiceLatency.kt").readText()
        assertFalse(source.contains("android.util.Log"))
        assertFalse(source.contains("File("))
        assertTrue(source.contains("PC_SYNCED_ASR"))
        assertTrue(source.contains("PHONE_LOCAL_ASR"))
    }

    @Test
    fun offlineVoiceBenchmarkProducesBaselineVsCandidateEvidenceForAllRegressionScenarios() {
        val baselineRuns = scenarios.map { runScenario(it, baselineProfile) }
        val candidateRuns = scenarios.map { runScenario(it, candidateProfile) }

        // Every required regression scenario is represented.
        val kinds = candidateRuns.map { it.scenario.kind }.toSet()
        assertTrue(kinds.containsAll(setOf("停顿续句", "立即回答", "中英混说", "连续追问", "翻译失败恢复")))
        // No missed answers, no duplicate requests, all expected terms present.
        candidateRuns.forEach { run ->
            assertEquals("missed answer in ${run.scenario.id}", 0, run.missedAnswers)
            assertEquals("duplicate request in ${run.scenario.id}", 0, run.duplicateRequests)
            assertEquals("term miss in ${run.scenario.id}", run.termTotal, run.termHits)
            if (run.scenario.expectFollowUp) {
                assertTrue("expected follow-up in ${run.scenario.id}: ${run.followUpFlags}", run.followUpFlags.any { it })
            }
            if (run.scenario.translationFailureRecovery) {
                assertTrue("translation should recover in ${run.scenario.id}", run.translationRecovered)
            }
        }

        val baselineSamples = collectSamples(baselineProfile)
        val candidateSamples = collectSamples(candidateProfile)
        // Baseline vs candidate use different synthetic latency profiles.
        assertTrue(candidateSamples.isNotEmpty())
        assertTrue(baselineSamples.isNotEmpty())
        assertEquals(baselineSamples.size, candidateSamples.size)
        val baselineReport = buildVoiceLatencyReport(
            label = baselineProfile.label,
            samples = baselineSamples,
            termHits = baselineRuns.sumOf { it.termHits },
            termTotal = baselineRuns.sumOf { it.termTotal },
            expectedQuestions = scenarios.size,
            answeredQuestions = baselineRuns.count { it.missedAnswers == 0 },
            duplicateRequests = baselineRuns.sumOf { it.duplicateRequests },
        )
        val candidateReport = buildVoiceLatencyReport(
            label = candidateProfile.label,
            samples = candidateSamples,
            termHits = candidateRuns.sumOf { it.termHits },
            termTotal = candidateRuns.sumOf { it.termTotal },
            expectedQuestions = scenarios.size,
            answeredQuestions = candidateRuns.count { it.missedAnswers == 0 },
            duplicateRequests = candidateRuns.sumOf { it.duplicateRequests },
        )
        // Candidate synthetic profile is faster on every timed stage.
        assertTrue(candidateReport.speechEndToStableTranscript.medianMs!! < baselineReport.speechEndToStableTranscript.medianMs!!)
        assertTrue(candidateReport.submitToFirstToken.medianMs!! < baselineReport.submitToFirstToken.medianMs!!)
        assertTrue(candidateReport.speechEndToFirstDisplay.medianMs!! < baselineReport.speechEndToFirstDisplay.medianMs!!)
        assertEquals(1.0, candidateReport.termHitRate, 0.0)
        assertEquals(0.0, candidateReport.missedAnswerRate, 0.0)
        assertEquals(0.0, candidateReport.duplicateRate, 0.0)
        assertTrue(candidateReport.estimatedStages.contains(VoiceLatencyStage.FIRST_DISPLAY))
        assertNotNull(candidateReport.firstTokenToFirstDisplay.medianMs)
        assertNotNull(candidateReport.firstTokenToFirstDisplay.p95Ms)

        val report = formatVoiceLatencyComparisonReport(baselineReport, candidateReport)
        assertTrue(report.contains("中位数"))
        assertTrue(report.contains("P95"))
        assertTrue(report.contains("术语命中"))
        assertTrue(report.contains("漏答率"))
        assertTrue(report.contains("重复率"))
        assertTrue(report.contains("估算"))
        assertTrue(report.contains("已排除电脑识别同步样本"))

        val evidenceDir = locateEvidenceDir()
        val reportFile = File(evidenceDir, "ai155-voice-latency-baseline-vs-candidate.md")
        reportFile.writeText(report)
        val scenarioFile = File(evidenceDir, "ai155-voice-latency-scenarios.md")
        scenarioFile.writeText(
            buildString {
                appendLine("# AI-155 离线合成回归场景（手机端链路，非真机实测）")
                appendLine()
                appendLine("| 场景 | 来源 | 轮数 | 术语命中 | 漏答 | 重复 | 翻译恢复 |")
                appendLine("| --- | --- | ---: | ---: | ---: | ---: | --- |")
                candidateRuns.forEach { run ->
                    appendLine(
                        "| ${run.scenario.kind} (`${run.scenario.id}`) | ${run.scenario.origin.wireValue} | " +
                            "${run.answers.size} | ${run.termHits}/${run.termTotal} | ${run.missedAnswers} | " +
                            "${run.duplicateRequests} | ${if (run.scenario.translationFailureRecovery) run.translationRecovered else "-"} |",
                    )
                }
            },
        )
        assertTrue(reportFile.exists())
        assertTrue(reportFile.readText().contains("手机端链路"))
    }

    private fun runScenario(scenario: Scenario, profile: LatencyProfile): ScenarioRun {
        var now = 10_000L
        val tracker = VoiceLatencyTracker(clockMs = { now }, displayFrameEstimateMs = 0L)
        val queue = QuestionQueue(nowMs = { now })
        val session = SpokenQuestionSession()
        val prompts = mutableListOf<String>()
        val answers = mutableListOf<String>()
        val followUpFlags = mutableListOf<Boolean>()
        val finals = mutableListOf<String>()
        var generating = false
        var translationRecovered = false
        lateinit var dispatcher: TranscriptQuestionDispatcher
        lateinit var coordinator: SpokenAnswerRequestCoordinator

        fun transcript() = TranscriptState(
            active = true,
            finalized = finals.toList(),
            finalizedSpeakers = List(finals.size) { SpeakerIdentity.OTHER },
            finalizedCount = finals.size.toLong(),
            source = when (scenario.origin) {
                VoiceLatencyOrigin.PHONE_LOCAL_ASR -> TranscriptEntrySource.LOCAL_ASR
                VoiceLatencyOrigin.PHONE_ONLINE_ASR -> TranscriptEntrySource.DOUBAO_ASR
                VoiceLatencyOrigin.PC_SYNCED_ASR -> TranscriptEntrySource.LOCAL_ASR
            },
        )

        fun answerTurn(prompt: String) {
            val dispatchedQuestion = dispatcher.currentDispatchedQuestion()
            val questionId = dispatchedQuestion?.questionId
            val revision = dispatchedQuestion?.revision ?: 1
            val started = coordinator.begin(
                candidateQuestionId = questionId,
                revision = revision,
                preservePartial = false,
                dispatchedDedupKey = dispatcher.currentDispatchedDedupKey(),
            )
            val effectiveId = started.questionId
            val submittedAt = now
            tracker.noteSubmitted(
                finalIndex = dispatchedQuestion?.finalIndex,
                questionId = effectiveId,
                atMs = submittedAt,
            )
            prompts += prompt
            answers += scenario.answer
            followUpFlags += (dispatchedQuestion?.isFollowUp == true)
            // First token arrives after profile.firstTokenMs; first display is one frame after.
            now = submittedAt + profile.firstTokenMs
            tracker.noteFirstToken(effectiveId, atMs = now)
            now += profile.displayMs
            tracker.noteFirstDisplay(effectiveId, atMs = now, estimated = true)
            if (effectiveId != null) {
                coordinator.complete(
                    gateId = started.gateId,
                    requestId = started.requestId,
                    answer = scenario.answer,
                )
                if (scenario.translationFailureRecovery) {
                    val record = session.recordFor(effectiveId)
                    if (record != null) {
                        val failed = session.beginQuestionTranslationRequest(effectiveId, record.revision, now)
                        val failedAccepted = failed != null && session.failQuestionTranslation(failed.id, "timeout", now + 20)
                        val retry = session.beginQuestionTranslationRequest(effectiveId, record.revision, now + 30)
                        translationRecovered = failedAccepted && retry != null &&
                            session.completeQuestionTranslation(retry.id, "JVM 垃圾回收停顿会短暂停止应用线程。", now + 60)
                    }
                }
            }
            dispatcher.onAnswerCompleted()
            generating = false
        }

        dispatcher = TranscriptQuestionDispatcher(
            questions = queue,
            nowMs = { now },
            oralSession = session,
            onOralAction = { action ->
                when (action) {
                    is OralSessionAction.Submit -> coordinator.setActiveQuestion(action.record.id, action.record.revision)
                    is OralSessionAction.Update -> coordinator.setActiveQuestion(action.record.id, action.record.revision)
                    is OralSessionAction.Reanswer -> coordinator.setActiveQuestion(action.record.id, action.record.revision)
                    is OralSessionAction.Wait -> coordinator.setActiveQuestion(action.record.id, action.record.revision)
                    is OralSessionAction.NeedsDetail -> coordinator.setActiveQuestion(action.record.id, action.record.revision)
                    else -> Unit
                }
            },
            voiceLatency = tracker,
        )
        coordinator = SpokenAnswerRequestCoordinator(session, dispatcher, nowMs = { now })

        val base = 100_000L
        var submitted = 0
        scenario.steps.forEachIndexed { index, step ->
            val speechEnd = base + index * 5_000L + step.speechEndOffsetMs
            val stable = base + index * 5_000L + step.stableOffsetMs + profile.stableMs
            tracker.noteSpeechEnd(scenario.origin, atMs = speechEnd)
            now = stable
            finals += step.text
            if (scenario.manualImmediate && index == scenario.steps.lastIndex) {
                val decision = dispatcher.submitManual(
                    typedQuestion = null,
                    transcript = transcript(),
                    mode = SpokenTriggerMode.AUTO,
                    inFlight = false,
                    topicKey = "turn:$index",
                    nowMs = now,
                )
                if (decision.submitted) {
                    submitted++
                    prompts += decision.question
                    answers += scenario.answer
                    followUpFlags += false
                    now += profile.firstTokenMs
                    tracker.noteFirstToken(null, atMs = now)
                    now += profile.displayMs
                    tracker.noteFirstDisplay(null, atMs = now, estimated = true)
                }
            } else {
                dispatcher.collect(
                    transcript = transcript(),
                    autoAssist = true,
                    contextHints = "MySQL Redis Spring Boot Kubernetes JVM SQL HashMap ConcurrentHashMap StringBuilder StringBuffer",
                    isGenerating = { generating },
                    canSubmit = { true },
                    recentConversationContext = finals.dropLast(1).joinToString("\n"),
                    hasConversationContext = finals.size > 1,
                    topicContextKey = "turn:$index",
                    submitAnswer = { prompt ->
                        submitted++
                        answerTurn(prompt)
                    },
                )
            }
        }
        val expectedTerms = scenario.expectedTerms
        val answerCorpus = answers.joinToString("\n").lowercase(Locale.US)
        val termHits = expectedTerms.count { answerCorpus.contains(it.lowercase(Locale.US)) }
        val expectedQuestions = if (scenario.id == "pause_continuation") 1 else scenario.steps.size
        val missed = (expectedQuestions - submitted).coerceAtLeast(0)
        return ScenarioRun(
            scenario = scenario,
            prompts = prompts,
            answers = answers,
            followUpFlags = followUpFlags,
            termHits = termHits,
            termTotal = expectedTerms.size,
            missedAnswers = missed,
            duplicateRequests = tracker.duplicateRequestCount(),
            translationRecovered = translationRecovered,
        )
    }

    private fun collectSamples(profile: LatencyProfile): List<VoiceLatencySample> {
        val samples = mutableListOf<VoiceLatencySample>()
        scenarios.forEach { scenario ->
            var now = 10_000L
            val tracker = VoiceLatencyTracker(clockMs = { now }, displayFrameEstimateMs = 0L)
            val queue = QuestionQueue(nowMs = { now })
            val session = SpokenQuestionSession()
            val finals = mutableListOf<String>()
            var generating = false
            lateinit var dispatcher: TranscriptQuestionDispatcher
            lateinit var coordinator: SpokenAnswerRequestCoordinator
            dispatcher = TranscriptQuestionDispatcher(
                questions = queue,
                nowMs = { now },
                oralSession = session,
                onOralAction = { action ->
                    when (action) {
                        is OralSessionAction.Submit -> coordinator.setActiveQuestion(action.record.id, action.record.revision)
                        is OralSessionAction.Update -> coordinator.setActiveQuestion(action.record.id, action.record.revision)
                        is OralSessionAction.Reanswer -> coordinator.setActiveQuestion(action.record.id, action.record.revision)
                        is OralSessionAction.Wait -> coordinator.setActiveQuestion(action.record.id, action.record.revision)
                        is OralSessionAction.NeedsDetail -> coordinator.setActiveQuestion(action.record.id, action.record.revision)
                        else -> Unit
                    }
                },
                voiceLatency = tracker,
            )
            coordinator = SpokenAnswerRequestCoordinator(session, dispatcher, nowMs = { now })
            fun transcript() = TranscriptState(
                active = true,
                finalized = finals.toList(),
                finalizedSpeakers = List(finals.size) { SpeakerIdentity.OTHER },
                finalizedCount = finals.size.toLong(),
                source = when (scenario.origin) {
                    VoiceLatencyOrigin.PHONE_LOCAL_ASR -> TranscriptEntrySource.LOCAL_ASR
                    VoiceLatencyOrigin.PHONE_ONLINE_ASR -> TranscriptEntrySource.DOUBAO_ASR
                    VoiceLatencyOrigin.PC_SYNCED_ASR -> TranscriptEntrySource.LOCAL_ASR
                },
            )
            val base = 100_000L
            scenario.steps.forEachIndexed { index, step ->
                val speechEnd = base + index * 5_000L + step.speechEndOffsetMs
                val stable = base + index * 5_000L + step.stableOffsetMs + profile.stableMs
                tracker.noteSpeechEnd(scenario.origin, atMs = speechEnd)
                now = stable
                finals += step.text
                if (scenario.manualImmediate && index == scenario.steps.lastIndex) {
                    val decision = dispatcher.submitManual(
                        typedQuestion = null,
                        transcript = transcript(),
                        mode = SpokenTriggerMode.AUTO,
                        inFlight = false,
                        topicKey = "turn:$index",
                        nowMs = now,
                    )
                    if (decision.submitted) {
                        now += profile.firstTokenMs
                        tracker.noteFirstToken(null, atMs = now)
                        now += profile.displayMs
                        tracker.noteFirstDisplay(null, atMs = now, estimated = true)
                    }
                } else {
                    dispatcher.collect(
                        transcript = transcript(),
                        autoAssist = true,
                        contextHints = "MySQL Redis Spring Boot Kubernetes JVM SQL HashMap ConcurrentHashMap StringBuilder StringBuffer",
                        isGenerating = { generating },
                        canSubmit = { true },
                        recentConversationContext = finals.dropLast(1).joinToString("\n"),
                        hasConversationContext = finals.size > 1,
                        topicContextKey = "turn:$index",
                        submitAnswer = { _ ->
                            val dispatchedQuestion = dispatcher.currentDispatchedQuestion()
                            val started = coordinator.begin(
                                candidateQuestionId = dispatchedQuestion?.questionId,
                                revision = dispatchedQuestion?.revision ?: 1,
                                preservePartial = false,
                                dispatchedDedupKey = dispatcher.currentDispatchedDedupKey(),
                            )
                            val effectiveId = started.questionId
                            val submittedAt = now
                            tracker.noteSubmitted(
                                finalIndex = dispatchedQuestion?.finalIndex,
                                questionId = effectiveId,
                                atMs = submittedAt,
                            )
                            now = submittedAt + profile.firstTokenMs
                            tracker.noteFirstToken(effectiveId, atMs = now)
                            now += profile.displayMs
                            tracker.noteFirstDisplay(effectiveId, atMs = now, estimated = true)
                            if (effectiveId != null) {
                                coordinator.complete(started.gateId, started.requestId, scenario.answer)
                            }
                            dispatcher.onAnswerCompleted()
                            generating = false
                        },
                    )
                }
            }
            samples += tracker.phoneSideSamples()
        }
        return samples
    }

    private fun locateSource(name: String): File {
        val candidates = listOf(
            File("src/main/java/com/interviewassistant/android/$name"),
            File("app/src/main/java/com/interviewassistant/android/$name"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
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
