package com.interviewassistant.android

/** Tracks finalized transcript IDs and conservatively submits only interview prompts. */
internal class QuestionQueue {
    private var consumed = 0L
    private val pending = ArrayDeque<String>()
    private val background = ArrayDeque<String>()
    val size get() = pending.size
    fun baseline(count: Long) { consumed = count; clear() }
    fun collect(finals: List<String>, count: Long) = collectNew(finals, count) { it }

    fun collectCorrected(
        finals: List<String>,
        count: Long,
        contextHints: String,
        vocabularyEntries: List<TechnicalVocabularyEntry> = emptyList(),
    ) = collectNew(finals, count) {
        normalizeTechnicalTerms(it, contextHints, vocabularyEntries)
    }

    private inline fun collectNew(finals: List<String>, count: Long, correct: (String) -> String) {
        val added = (count - consumed).coerceIn(0, finals.size.toLong()).toInt()
        consumed = count
        for (index in finals.size - added until finals.size) {
            val text = correct(finals[index]).trim()
            when {
                isFiller(text) -> Unit
                isUsefulQuestion(text) -> enqueue(text)
                else -> {
                    background.addLast(text.takeLast(400))
                    while (background.size > 3) background.removeFirst()
                }
            }
        }
    }
    /** Explicit manual submissions bypass the conservative speech classifier. */
    fun enqueue(text: String) {
        val contextual = if (background.isEmpty()) text else
            "<spoken_background>\n${background.joinToString("\n")}\n</spoken_background>\nQuestion: $text"
        background.clear()
        pending.addLast(contextual)
    }
    fun next(): String? = pending.removeFirstOrNull()
    fun clear() { pending.clear(); background.clear() }
}

/** Shared transcript-to-answer seam used by the live collector and offline fake-answer tests. */
internal class TranscriptQuestionDispatcher(private val questions: QuestionQueue) {
    val size get() = questions.size

    fun collect(
        transcript: TranscriptState,
        autoAssist: Boolean,
        contextHints: String,
        isGenerating: () -> Boolean,
        canSubmit: () -> Boolean = { true },
        vocabularyEntries: List<TechnicalVocabularyEntry> = emptyList(),
        submitAnswer: (String) -> Unit,
    ) {
        if (!autoAssist || !transcript.active) {
            questions.baseline(transcript.finalizedCount)
            return
        }
        questions.collectCorrected(transcript.finalized, transcript.finalizedCount, contextHints, vocabularyEntries)
        drain(isGenerating, canSubmit, submitAnswer)
    }

    fun drain(
        isGenerating: () -> Boolean,
        canSubmit: () -> Boolean = { true },
        submitAnswer: (String) -> Unit,
    ) {
        if (isGenerating() || !canSubmit()) return
        questions.next()?.let(submitAnswer)
    }
}

private fun normalizedSpeech(text: String) = text.lowercase().trim().trimEnd('.', '!', '?', '。', '！', '？', ',', '，')
private val chineseDiscussionPrompt = Regex("^(?:(?:那|那么|接下来|再|请|你|您)[，,\\s]*)*(?:聊一聊|聊聊|说一说|讲一讲|谈一谈|介绍一下)\\s*[^，,。！？!?\\s]")
private val chineseDefinitionQuestion = Regex("^[\\p{IsHan}a-z0-9+#._-][\\p{IsHan}a-z0-9+#._ -]{0,39}\\s*(?:是什么|有什么区别|是什么意思)$")
private val reportedSpeech = Regex("知道|了解|说明|讨论|解释|介绍|弄清|理解|明白|想问|提到|说过|觉得|看看")
private fun isFiller(text: String): Boolean = normalizedSpeech(text).let { it.isBlank() || it in setOf(
    "嗯", "啊", "哦", "好", "好的", "对", "是", "谢谢", "谢谢你", "ok", "okay", "yes", "yeah", "uh", "um", "thanks", "thank you",
) }

/** Deliberately lightweight: ambiguous statements wait for a prompt or manual correction. */
internal fun isUsefulQuestion(text: String): Boolean {
    if (isFiller(text)) return false
    val value = normalizedSpeech(text)
    if (text.trimEnd().endsWith('?') || text.trimEnd().endsWith('？')) return true
    if (chineseDiscussionPrompt.containsMatchIn(value)) return true
    if (chineseDefinitionQuestion.matches(value) && !reportedSpeech.containsMatchIn(value)) return true
    if (containsChineseComparisonQuestion(value)) return true
    if (Regex("^(?:(?:and|but|so|then|also|okay|ok)[, ]+)*(?:what|why|how|when|where|which|who|whose|whom)\\b").containsMatchIn(value)) return true
    if (Regex("^(?:(?:and|but|so|then|also)[, ]+)*(?:can|could|would|will|do|does|did|have|has|is|are|was|were|should)\\b").containsMatchIn(value)) return true
    if (Regex("^(?:please[, ]+)?(?:explain|describe|compare|discuss|design|implement|write|solve|show|tell|walk|give|elaborate|expand|clarify|justify|demonstrate|introduce)\\b").containsMatchIn(value)) return true
    if (Regex("^(?:go on|continue|any alternatives|any trade.?offs|for example|an example|more details)\\b").containsMatchIn(value)) return true
    if (Regex("^(?:我们想了解一下|想了解一下|请结合|结合一个实际案例|如果让你|假设让你|你能不能|能不能请你|能否请你)").containsMatchIn(value)) return true
    if (Regex("^(?:那|那么|所以|再|你|您|请|能否|能不能|可以|可否|有没有|是否|为什么|为何|怎么|如何|什么|哪|谁|多少|几)").containsMatchIn(value) &&
        Regex("为什么|为何|怎么|如何|什么|哪[个些里种]|谁|多少|是否|能否|能不能|可否|有没有|[吗呢么]$|请.*(?:说|讲|谈|介绍|解释|比较|设计|实现|写|分析|举例|继续|展开)|^(?:说说|讲讲|谈谈|介绍|解释|比较|设计|实现|写出|分析|举例|继续|展开)").containsMatchIn(value)) return true
    return Regex("^(?:说说|讲讲|谈谈|介绍|解释|比较|设计|实现|写出|分析|举例|继续|展开)|[吗呢]$").containsMatchIn(value)
}

private val comparisonEntity = "[\\p{IsHan}A-Za-z0-9+#._-]+(?:\\s+[A-Za-z0-9+#._-]+){0,3}"
private val comparisonReportedSpeech = Regex(
    "^(?:我(?:知道|了解|明白|清楚)|刚才(?:已经)?(?:讨论|提到|说过|讲过|介绍|解释)|之前(?:已经)?(?:讨论|提到|说过|讲过)|我们刚才(?:讨论|提到)).*",
)
private val chineseComparisonQuestion = Regex(
    "^($comparisonEntity)\\s*(?:和|与|跟|同|vs\\.?)\\s*($comparisonEntity)\\s*(?:(?:之间)?(?:有什么|有啥|有何|的)|(?:有什么|有啥|有何|的)?)\\s*(?:区别|差别|差异|不同|不一样|差在哪|怎么区分)$",
)
private val chineseComparisonRequest = Regex(
    "^(?:请)?(?:比较|对比)(?:一下|一下子)?\\s*($comparisonEntity)\\s*(?:和|与|跟|同)\\s*($comparisonEntity)$",
)

private fun containsChineseComparisonQuestion(value: String): Boolean {
    val clauses = value.split(Regex("[。.!！?？;；\\n]+"))
    return clauses.any { clause ->
        val candidate = clause.trim()
        candidate.isNotEmpty() && !comparisonReportedSpeech.containsMatchIn(candidate) &&
            (chineseComparisonQuestion.matches(candidate) || chineseComparisonRequest.matches(candidate) ||
                Regex("^这(?:两|几)种.{1,12}(?:有什么|有啥|有何).*(?:区别|差别|差异|不同)$").matches(candidate))
    }
}
