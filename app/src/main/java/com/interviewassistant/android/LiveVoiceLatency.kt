package com.interviewassistant.android

import java.util.Locale

/**
 * AI-155: phone-side voice-to-first-display stage timing and offline benchmark aggregation.
 *
 * Privacy and scope contract:
 * - Records only numeric timestamps/ids, origin, outcome and estimated-stage flags. It never stores
 *   raw audio, transcript text, prompts or question text.
 * - Only phone-side recognition origins are accepted. PC-recognized transcripts synced to the
 *   phone are explicitly excluded and counted separately, so PC data can never be reported as a
 *   phone measurement.
 * - Timings are in-memory only; nothing here opens a network connection or writes to disk.
 */
internal enum class VoiceLatencyOrigin(val wireValue: String, val phoneSide: Boolean) {
    PHONE_LOCAL_ASR("phone_local_asr", true),
    PHONE_ONLINE_ASR("phone_online_asr", true),
    PC_SYNCED_ASR("pc_synced_asr", false);

    companion object {
        fun fromTranscriptSource(source: TranscriptEntrySource): VoiceLatencyOrigin = when (source) {
            TranscriptEntrySource.LOCAL_ASR,
            TranscriptEntrySource.MANUAL_INPUT,
            TranscriptEntrySource.MOCK_MIC,
            -> PHONE_LOCAL_ASR

            TranscriptEntrySource.DOUBAO_ASR,
            TranscriptEntrySource.DEEPSEEK_ASR,
            TranscriptEntrySource.QWEN_ASR,
            TranscriptEntrySource.FUN_ASR,
            TranscriptEntrySource.TENCENT_ASR,
            -> PHONE_ONLINE_ASR
        }
    }
}

internal enum class VoiceLatencyStage(val label: String) {
    SPEECH_END("收音结束"),
    STABLE_TRANSCRIPT("稳定转写"),
    SUBMIT("提交"),
    FIRST_TOKEN("首字"),
    FIRST_DISPLAY("首次显示"),
}

internal enum class VoiceLatencyOutcome(val wireValue: String) {
    ANSWERED("answered"),
    FAILED("failed"),
    SKIPPED("skipped"),
    CANCELLED("cancelled"),
    MISSED("missed"),
    DUPLICATE("duplicate"),
}

/** One privacy-safe voice turn timing sample. Contains no text or audio fields by design. */
internal data class VoiceLatencySample(
    val origin: VoiceLatencyOrigin,
    val finalIndex: Long? = null,
    val questionId: Long? = null,
    val speechEndAtMs: Long? = null,
    val stableTranscriptAtMs: Long? = null,
    val submittedAtMs: Long? = null,
    val firstTokenAtMs: Long? = null,
    val firstDisplayAtMs: Long? = null,
    val estimatedStages: Set<VoiceLatencyStage> = emptySet(),
    val outcome: VoiceLatencyOutcome = VoiceLatencyOutcome.ANSWERED,
) {
    val speechEndToStableTranscriptMs: Long?
        get() = stageDelta(speechEndAtMs, stableTranscriptAtMs)
    val stableTranscriptToSubmitMs: Long?
        get() = stageDelta(stableTranscriptAtMs, submittedAtMs)
    val submitToFirstTokenMs: Long?
        get() = stageDelta(submittedAtMs, firstTokenAtMs)
    val firstTokenToFirstDisplayMs: Long?
        get() = stageDelta(firstTokenAtMs, firstDisplayAtMs)
    val speechEndToFirstDisplayMs: Long?
        get() = stageDelta(speechEndAtMs, firstDisplayAtMs)

    fun isEstimated(stage: VoiceLatencyStage): Boolean = stage in estimatedStages

    private fun stageDelta(from: Long?, to: Long?): Long? =
        if (from != null && to != null) (to - from).coerceAtLeast(0L) else null
}

/**
 * Thread-safe, clock-injectable stage timing tracker for the phone voice pipeline.
 *
 * Speech ends are queued per phone origin when the local segmenter finishes an utterance, then
 * paired with the next stable transcript for that origin. Submission/answer hooks bind the
 * question id so first token and first display can be attached to the same turn.
 */
internal class VoiceLatencyTracker(
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val displayFrameEstimateMs: Long = DEFAULT_DISPLAY_FRAME_ESTIMATE_MS,
) {
    private data class OpenTurn(
        var origin: VoiceLatencyOrigin,
        var finalIndex: Long? = null,
        var questionId: Long? = null,
        var speechEndAtMs: Long? = null,
        var stableTranscriptAtMs: Long? = null,
        var submittedAtMs: Long? = null,
        var firstTokenAtMs: Long? = null,
        var firstDisplayAtMs: Long? = null,
        val estimatedStages: MutableSet<VoiceLatencyStage> = linkedSetOf(),
        var outcome: VoiceLatencyOutcome? = null,
    )

    private val lock = Any()
    private val pendingSpeechEnds = LinkedHashMap<VoiceLatencyOrigin, ArrayDeque<Long>>()
    private val turns = LinkedHashMap<String, OpenTurn>()
    private val finished = ArrayList<VoiceLatencySample>()
    private var syntheticKey = 0L
    private var pcSyncedIgnored = 0
    private var duplicateRequests = 0

    /** Marks the end of phone audio capture for one utterance (non-continuation segment). */
    fun noteSpeechEnd(origin: VoiceLatencyOrigin, atMs: Long = clockMs(), estimated: Boolean = false) {
        if (!origin.phoneSide) {
            synchronized(lock) { pcSyncedIgnored++ }
            return
        }
        synchronized(lock) {
            val queue = pendingSpeechEnds.getOrPut(origin) { ArrayDeque() }
            queue.addLast(atMs)
            // Keep only a bounded tail so a stalled recognizer cannot grow memory indefinitely.
            while (queue.size > MAX_PENDING_SPEECH_ENDS) queue.removeFirst()
        }
    }

    /** Marks the stable/final transcript for [finalIndex]. */
    fun noteStableTranscript(
        origin: VoiceLatencyOrigin,
        finalIndex: Long?,
        atMs: Long = clockMs(),
        estimated: Boolean = false,
    ) {
        if (!origin.phoneSide) {
            synchronized(lock) { pcSyncedIgnored++ }
            return
        }
        synchronized(lock) {
            val key = finalIndex?.let { "f:$it" } ?: "s:${syntheticKey++}"
            val existing = turns[key]
            if (existing != null) {
                if (existing.stableTranscriptAtMs == null) {
                    existing.stableTranscriptAtMs = atMs
                    if (estimated) existing.estimatedStages += VoiceLatencyStage.STABLE_TRANSCRIPT
                }
                if (existing.origin != origin) existing.origin = origin
                return
            }
            val turn = OpenTurn(origin = origin, finalIndex = finalIndex)
            val pending = pendingSpeechEnds[origin]?.removeFirstOrNull()
            if (pending != null) {
                turn.speechEndAtMs = pending
            } else {
                // No observed segment end (e.g. online provider or manual answer): flag the estimate.
                turn.speechEndAtMs = atMs
                turn.estimatedStages += VoiceLatencyStage.SPEECH_END
            }
            turn.stableTranscriptAtMs = atMs
            if (estimated) turn.estimatedStages += VoiceLatencyStage.STABLE_TRANSCRIPT
            turns[key] = turn
        }
    }

    /** Marks that an answer request was submitted for [finalIndex]/[questionId]. */
    fun noteSubmitted(
        finalIndex: Long? = null,
        questionId: Long? = null,
        atMs: Long = clockMs(),
        origin: VoiceLatencyOrigin = VoiceLatencyOrigin.PHONE_LOCAL_ASR,
    ) {
        if (!origin.phoneSide) {
            synchronized(lock) { pcSyncedIgnored++ }
            return
        }
        synchronized(lock) {
            val turn = findTurnLocked(questionId, finalIndex)
            if (turn != null) {
                if (turn.submittedAtMs == null) turn.submittedAtMs = atMs
                if (finalIndex != null) turn.finalIndex = finalIndex
                if (questionId != null) {
                    if (turn.questionId == null) {
                        val oldKey = findTurnKeyLocked(null, turn.finalIndex)
                        if (oldKey != null && oldKey.startsWith("f:")) turns.remove(oldKey)
                        turns["q:$questionId"] = turn
                    }
                    turn.questionId = questionId
                }
                return
            }
            if (questionId != null) {
                // Bind the most recent unbound submission (e.g. spoken trigger/manual turn) to this question id.
                val pending = turns.entries.lastOrNull {
                    it.value.questionId == null && it.value.submittedAtMs != null
                }
                if (pending != null) {
                    val bound = pending.value
                    turns.remove(pending.key)
                    bound.questionId = questionId
                    if (finalIndex != null && bound.finalIndex == null) bound.finalIndex = finalIndex
                    turns["q:$questionId"] = bound
                    return
                }
            }
            val key = questionId?.let { "q:$it" } ?: finalIndex?.let { "f:$it" } ?: "s:${syntheticKey++}"
            turns[key] = OpenTurn(
                origin = origin,
                finalIndex = finalIndex,
                questionId = questionId,
                submittedAtMs = atMs,
            )
        }
    }

    /** Marks the first non-empty answer body token for [questionId]. */
    fun noteFirstToken(questionId: Long?, atMs: Long = clockMs()) {
        synchronized(lock) {
            val turn = findTurnLocked(questionId, null)
                ?: turns.entries.lastOrNull { it.value.submittedAtMs != null }?.value
                ?: return
            if (turn.firstTokenAtMs == null) turn.firstTokenAtMs = atMs
        }
    }

    /**
     * Marks the first display boundary for [questionId]. When [estimated] is true the timestamp is
     * advanced by one display-frame estimate and [VoiceLatencyStage.FIRST_DISPLAY] is recorded as
     * estimated in the sample.
     */
    fun noteFirstDisplay(questionId: Long?, atMs: Long = clockMs(), estimated: Boolean = true) {
        synchronized(lock) {
            val key = findTurnKeyLocked(questionId, null)
                ?: turns.entries.lastOrNull { it.value.submittedAtMs != null }?.key
            val turn = key?.let { turns[it] } ?: return
            if (turn.firstDisplayAtMs == null) {
                turn.firstDisplayAtMs = atMs + if (estimated) displayFrameEstimateMs.coerceAtLeast(0L) else 0L
                if (estimated) turn.estimatedStages += VoiceLatencyStage.FIRST_DISPLAY
            }
            if (turn.outcome == null) turn.outcome = VoiceLatencyOutcome.ANSWERED
            finishLocked(key, turn)
        }
    }

    /** Records a non-answered outcome (or updates an already displayed turn's outcome). */
    fun noteOutcome(
        questionId: Long?,
        outcome: VoiceLatencyOutcome,
        atMs: Long = clockMs(),
        finalIndex: Long? = null,
    ) {
        synchronized(lock) {
            val key = findTurnKeyLocked(questionId, finalIndex)
                ?: turns.entries.lastOrNull { it.value.submittedAtMs != null }?.key
            if (key != null) {
                val turn = turns[key]
                if (turn != null) {
                    turn.outcome = outcome
                    if (turn.firstDisplayAtMs == null) finishLocked(key, turn)
                }
                return
            }
            // A turn may already be finalized (e.g. partial display then failure); update its outcome.
            val finishedIndex = finished.indexOfLast {
                (questionId != null && it.questionId == questionId) ||
                    (finalIndex != null && it.finalIndex == finalIndex)
            }
            if (finishedIndex >= 0) {
                finished[finishedIndex] = finished[finishedIndex].copy(outcome = outcome)
            } else if (questionId != null || finalIndex != null) {
                finished += VoiceLatencySample(
                    origin = VoiceLatencyOrigin.PHONE_LOCAL_ASR,
                    finalIndex = finalIndex,
                    questionId = questionId,
                    outcome = outcome,
                    estimatedStages = setOf(
                        VoiceLatencyStage.SPEECH_END,
                        VoiceLatencyStage.STABLE_TRANSCRIPT,
                        VoiceLatencyStage.SUBMIT,
                    ),
                )
            }
        }
    }

    /** Counts a duplicate dispatch suppressed by the oral session (no extra request sent). */
    fun noteDuplicateRequest(count: Int = 1) {
        if (count <= 0) return
        synchronized(lock) { duplicateRequests += count }
    }

    fun snapshotSamples(): List<VoiceLatencySample> = synchronized(lock) { finished.toList() }

    /** Samples restricted to phone-side origins; PC-synced data is never included. */
    fun phoneSideSamples(): List<VoiceLatencySample> =
        synchronized(lock) { finished.filter { it.origin.phoneSide } }

    fun pcSyncedIgnoredCount(): Int = synchronized(lock) { pcSyncedIgnored }

    fun duplicateRequestCount(): Int = synchronized(lock) { duplicateRequests }

    fun reset() = synchronized(lock) {
        pendingSpeechEnds.clear()
        turns.clear()
        finished.clear()
        syntheticKey = 0L
        pcSyncedIgnored = 0
        duplicateRequests = 0
    }

    private fun findTurnKeyLocked(questionId: Long?, finalIndex: Long?): String? {
        if (questionId != null) {
            val key = "q:$questionId"
            if (turns.containsKey(key)) return key
        }
        if (finalIndex != null) {
            val key = "f:$finalIndex"
            if (turns.containsKey(key)) return key
        }
        if (questionId != null) {
            turns.entries.firstOrNull { it.value.questionId == questionId }?.let { return it.key }
        }
        if (finalIndex != null) {
            turns.entries.firstOrNull { it.value.finalIndex == finalIndex }?.let { return it.key }
        }
        return null
    }

    private fun findTurnLocked(questionId: Long?, finalIndex: Long?): OpenTurn? {
        if (questionId != null) {
            turns["q:$questionId"]?.let { return it }
        }
        if (finalIndex != null) {
            turns["f:$finalIndex"]?.let { return it }
        }
        if (questionId != null) {
            turns.entries.firstOrNull { it.value.questionId == questionId }?.let { return it.value }
        }
        if (finalIndex != null) {
            turns.entries.firstOrNull { it.value.finalIndex == finalIndex }?.let { return it.value }
        }
        return null
    }

    private fun finishLocked(key: String, turn: OpenTurn) {
        turns.remove(key)
        finished += VoiceLatencySample(
            origin = turn.origin,
            finalIndex = turn.finalIndex,
            questionId = turn.questionId,
            speechEndAtMs = turn.speechEndAtMs,
            stableTranscriptAtMs = turn.stableTranscriptAtMs,
            submittedAtMs = turn.submittedAtMs,
            firstTokenAtMs = turn.firstTokenAtMs,
            firstDisplayAtMs = turn.firstDisplayAtMs,
            estimatedStages = turn.estimatedStages.toSet(),
            outcome = turn.outcome ?: VoiceLatencyOutcome.ANSWERED,
        )
        while (finished.size > MAX_SAMPLES) finished.removeAt(0)
    }

    internal companion object {
        const val DEFAULT_DISPLAY_FRAME_ESTIMATE_MS = 16L
        const val MAX_SAMPLES = 256
        const val MAX_PENDING_SPEECH_ENDS = 16
    }
}

internal data class VoiceLatencyDistribution(
    val sampleCount: Int,
    val medianMs: Long?,
    val p95Ms: Long?,
)

internal data class VoiceLatencyReport(
    val label: String,
    val sourceDeclaration: String,
    val sampleCount: Int,
    val speechEndToStableTranscript: VoiceLatencyDistribution,
    val stableTranscriptToSubmit: VoiceLatencyDistribution,
    val submitToFirstToken: VoiceLatencyDistribution,
    val firstTokenToFirstDisplay: VoiceLatencyDistribution,
    val speechEndToFirstDisplay: VoiceLatencyDistribution,
    val estimatedStages: Set<VoiceLatencyStage>,
    val termHits: Int,
    val termTotal: Int,
    val termHitRate: Double,
    val expectedQuestions: Int,
    val answeredQuestions: Int,
    val missedAnswers: Int,
    val missedAnswerRate: Double,
    val duplicateRequests: Int,
    val duplicateRate: Double,
    val pcSyncedExcluded: Int,
    val outcomeCounts: Map<VoiceLatencyOutcome, Int>,
)

internal const val PHONE_VOICE_SOURCE_DECLARATION =
    "手机端链路（离线合成基准；非真机实测；已排除电脑识别同步数据）"

internal fun buildVoiceLatencyReport(
    label: String,
    samples: List<VoiceLatencySample>,
    termHits: Int,
    termTotal: Int,
    expectedQuestions: Int,
    answeredQuestions: Int,
    duplicateRequests: Int,
    pcSyncedExcluded: Int = 0,
    sourceDeclaration: String = PHONE_VOICE_SOURCE_DECLARATION,
): VoiceLatencyReport {
    // Defensive: even if a caller passes mixed samples, PC-synced data is excluded here too.
    val phoneSamples = samples.filter { it.origin.phoneSide }
    val excluded = pcSyncedExcluded + (samples.size - phoneSamples.size)
    val safeExpected = expectedQuestions.coerceAtLeast(0)
    val safeAnswered = answeredQuestions.coerceIn(0, safeExpected)
    val missed = (safeExpected - safeAnswered).coerceAtLeast(0)
    val safeTermTotal = termTotal.coerceAtLeast(0)
    val safeTermHits = termHits.coerceIn(0, safeTermTotal)
    val safeDuplicates = duplicateRequests.coerceAtLeast(0)
    return VoiceLatencyReport(
        label = label,
        sourceDeclaration = sourceDeclaration,
        sampleCount = phoneSamples.size,
        speechEndToStableTranscript = latencyDistribution(phoneSamples.mapNotNull { it.speechEndToStableTranscriptMs }),
        stableTranscriptToSubmit = latencyDistribution(phoneSamples.mapNotNull { it.stableTranscriptToSubmitMs }),
        submitToFirstToken = latencyDistribution(phoneSamples.mapNotNull { it.submitToFirstTokenMs }),
        firstTokenToFirstDisplay = latencyDistribution(phoneSamples.mapNotNull { it.firstTokenToFirstDisplayMs }),
        speechEndToFirstDisplay = latencyDistribution(phoneSamples.mapNotNull { it.speechEndToFirstDisplayMs }),
        estimatedStages = phoneSamples.flatMap { it.estimatedStages }.toSet(),
        termHits = safeTermHits,
        termTotal = safeTermTotal,
        termHitRate = if (safeTermTotal == 0) 0.0 else safeTermHits.toDouble() / safeTermTotal,
        expectedQuestions = safeExpected,
        answeredQuestions = safeAnswered,
        missedAnswers = missed,
        missedAnswerRate = if (safeExpected == 0) 0.0 else missed.toDouble() / safeExpected,
        duplicateRequests = safeDuplicates,
        duplicateRate = if (safeExpected == 0) 0.0 else safeDuplicates.toDouble() / safeExpected,
        pcSyncedExcluded = excluded,
        outcomeCounts = phoneSamples.groupingBy { it.outcome }.eachCount(),
    )
}

private fun latencyDistribution(samples: List<Long>): VoiceLatencyDistribution =
    VoiceLatencyDistribution(
        sampleCount = samples.size,
        medianMs = latencyPercentile(samples, 50.0),
        p95Ms = latencyPercentile(samples, 95.0),
    )

internal fun formatVoiceLatencyComparisonReport(
    baseline: VoiceLatencyReport,
    candidate: VoiceLatencyReport,
    title: String = "AI-155 手机语音到首字阶段计时与离线合成基准（Baseline vs Candidate）",
): String = buildString {
    appendLine("# $title")
    appendLine()
    appendLine("> 数据来源：${candidate.sourceDeclaration}")
    appendLine("> 说明：本报告由离线合成测试生成，仅代表手机端链路（本地/在线手机识别）；不包含也不替代电脑识别同步数据与真机实测。")
    appendLine("> 估算标记：${candidate.estimatedStages.joinToString("、") { it.label }.ifBlank { "无" }}（* 表示该阶段为估算值）。")
    appendLine()
    appendLine("| 阶段 (ms) | ${baseline.label} 中位数 | ${baseline.label} P95 | ${candidate.label} 中位数 | ${candidate.label} P95 |")
    appendLine("| --- | ---: | ---: | ---: | ---: |")
    fun row(name: String, b: VoiceLatencyDistribution, c: VoiceLatencyDistribution) {
        appendLine(
            "| $name | ${b.medianMs?.toString() ?: "-"} | ${b.p95Ms?.toString() ?: "-"} | " +
                "${c.medianMs?.toString() ?: "-"} | ${c.p95Ms?.toString() ?: "-"} |",
        )
    }
    row("收音结束→稳定转写", baseline.speechEndToStableTranscript, candidate.speechEndToStableTranscript)
    row("稳定转写→提交", baseline.stableTranscriptToSubmit, candidate.stableTranscriptToSubmit)
    row("提交→首字", baseline.submitToFirstToken, candidate.submitToFirstToken)
    row("首字→首次显示*", baseline.firstTokenToFirstDisplay, candidate.firstTokenToFirstDisplay)
    row("收音结束→首次显示", baseline.speechEndToFirstDisplay, candidate.speechEndToFirstDisplay)
    appendLine()
    appendLine("| 指标 | ${baseline.label} | ${candidate.label} |")
    appendLine("| --- | ---: | ---: |")
    appendLine("| 样本数 | ${baseline.sampleCount} | ${candidate.sampleCount} |")
    appendLine("| 术语命中 | ${baseline.termHits}/${baseline.termTotal} (${percent(baseline.termHitRate)}) | ${candidate.termHits}/${candidate.termTotal} (${percent(candidate.termHitRate)}) |")
    appendLine("| 漏答率 | ${baseline.missedAnswers}/${baseline.expectedQuestions} (${percent(baseline.missedAnswerRate)}) | ${candidate.missedAnswers}/${candidate.expectedQuestions} (${percent(candidate.missedAnswerRate)}) |")
    appendLine("| 重复率 | ${baseline.duplicateRequests} (${percent(baseline.duplicateRate)}) | ${candidate.duplicateRequests} (${percent(candidate.duplicateRate)}) |")
    appendLine("| 已排除电脑识别同步样本 | ${baseline.pcSyncedExcluded} | ${candidate.pcSyncedExcluded} |")
    appendLine()
    appendLine("结果分布：")
    appendLine("- ${baseline.label}: ${formatOutcomes(baseline.outcomeCounts)}")
    appendLine("- ${candidate.label}: ${formatOutcomes(candidate.outcomeCounts)}")
}

private fun percent(value: Double): String = String.format(Locale.US, "%.1f%%", value * 100.0)

private fun formatOutcomes(counts: Map<VoiceLatencyOutcome, Int>): String =
    VoiceLatencyOutcome.entries.joinToString(" ") { outcome ->
        "${outcome.wireValue}=${counts[outcome] ?: 0}"
    }
