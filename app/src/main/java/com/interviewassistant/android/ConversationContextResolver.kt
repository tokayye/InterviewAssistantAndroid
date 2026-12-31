package com.interviewassistant.android

import java.util.Locale

/**
 * AI-170 (LIVE-CTX-01): unified multi-turn conversation context resolution for live interviews.
 *
 * Pure Kotlin, deterministic and side-effect free so the initial retrieval pass and the final
 * authorization-locked prompt rebuild always derive identical context from the same authorized
 * snapshot. No extra blocking model request is made: ambiguous or uncertain cases are handed to
 * the existing answer model as bounded candidate context instead of guessing.
 */
internal enum class QuestionRelation {
    NEW_TOPIC,
    DIRECT_FOLLOW_UP,
    CROSS_TURN_FOLLOW_UP,
    CLARIFICATION,
    CORRECTION,
    UNCERTAIN,
}

/** Roles a piece of context may have. AI suggestions are never labelled as candidate facts. */
internal enum class ConversationSourceRole {
    INTERVIEWER_QUESTION,
    CANDIDATE_ACTUAL_ANSWER,
    AI_SUGGESTED_ANSWER,
    UNKNOWN,
}

/**
 * Lightweight topic memory for one live session. Contains only bounded excerpts/entities extracted
 * locally from authorized turns; [sourceTurnIds] records every turn that contributed so revocation
 * of a local-knowledge library invalidates the derived state instead of leaking summaries.
 */
internal data class ConversationTopicState(
    val sessionId: String,
    val rootQuestion: String,
    val currentFocus: String,
    val keyEntities: List<String> = emptyList(),
    val discussedApproaches: List<String> = emptyList(),
    val confirmedConstraints: List<String> = emptyList(),
    val referencedTurnIds: List<String> = emptyList(),
    val sourceTurnIds: List<String> = emptyList(),
    val rootTurnId: String? = null,
    /** Facts confirmed only from a reliable candidate actual answer; never from AI suggestions. */
    val candidateConfirmedPoints: List<String> = emptyList(),
    val lastTurnId: String? = null,
) {
    /**
     * A stored state is only reusable for the same session while every source turn is still in
     * the authorized history and the history still ends at the turn that produced the state.
     * Cleared/deleted/switched/revoked sessions fail this check and fall back to safe derivation.
     */
    fun isUsableFor(sessionId: String, authorizedHistory: List<InterviewTurn>): Boolean {
        if (this.sessionId != sessionId) return false
        if (rootQuestion.isBlank()) return false
        if (authorizedHistory.isEmpty()) return false
        val byId = authorizedHistory.associateBy { it.id }
        val allSourceIds = (sourceTurnIds + referencedTurnIds + listOfNotNull(rootTurnId)).filter { it.isNotBlank() }
        if (allSourceIds.any { it !in byId }) return false
        if (lastTurnId != null && authorizedHistory.lastOrNull()?.id != lastTurnId) return false
        return true
    }
}

internal data class InheritedQueueContextMeta(
    val questionId: Long? = null,
    val sessionId: String = "",
    val revision: Int = 0,
    val text: String = "",
)

/** Structured ambiguous candidate bound to the history turn that produced it (for provenance). */
internal data class AmbiguousCandidate(
    val turnId: String?,
    val label: String,
)

internal data class ConversationContextInput(
    val sessionId: String,
    val currentQuestion: String,
    val authorizedHistory: List<InterviewTurn>,
    val previousTopicState: ConversationTopicState? = null,
    val inheritedQueueContext: String = "",
    val inheritedQueueContextMeta: InheritedQueueContextMeta? = null,
    val language: String = "zh-CN",
    /** Confirmed interviewer question whose answer is still streaming (not in history yet). */
    val pendingQuestionId: String? = null,
    val pendingQuestion: String? = null,
    /** Stable id/revision of the current queued question (binds [inheritedQueueContextMeta]). */
    val currentQuestionId: Long? = null,
    val currentQuestionRevision: Int = 0,
)

internal data class ResolvedQuestionContext(
    val sessionId: String,
    val originalQuestion: String,
    val resolvedQuestion: String,
    val relation: QuestionRelation,
    val topicRoot: String?,
    val currentFocus: String?,
    val referencedTurnIds: List<String>,
    /** Local retrieval query (may include authorized candidate/history context; never sent remote). */
    val retrievalQuery: String,
    val promptContext: String,
    /** Rule-score confidence (not a calibrated model probability). */
    val confidence: Float,
    val topicState: ConversationTopicState,
    /** Turns whose content contributed to this resolution (for provenance aggregation). */
    val authorizationTurnIds: Set<String> = emptySet(),
    val referencedCandidateActualAnswer: String = "",
    val referencedAiSuggestedAnswer: String = "",
    val isFollowUp: Boolean = relation == QuestionRelation.DIRECT_FOLLOW_UP ||
        relation == QuestionRelation.CROSS_TURN_FOLLOW_UP ||
        relation == QuestionRelation.CLARIFICATION ||
        relation == QuestionRelation.CORRECTION,
    val ambiguous: Boolean = relation == QuestionRelation.UNCERTAIN,
    val excludedApproaches: List<String> = emptyList(),
    val confirmedConstraints: List<String> = emptyList(),
    val resolvedEntity: String? = null,
    val keyEntities: List<String> = emptyList(),
    /** Destination-isolated local retrieval query (alias of [retrievalQuery]). */
    val localRetrievalQuery: String = retrievalQuery,
    /** Destination-isolated remote query: current interviewer question (+ authorized question root only). */
    val remoteRetrievalQuery: String = originalQuestion,
    /** Turn whose answer was selected as the primary referent (already rendered inline or in relevant_previous_turns). */
    val selectedTurnId: String? = null,
)

/**
 * Session-scoped holder for the last completed topic state. Only updated after a successful,
 * still-current answer delivery so cancelled/failed/stale requests never mutate topic memory.
 */
internal class ConversationTopicTracker {
    private val lock = Any()
    private var state: ConversationTopicState? = null

    fun current(sessionId: String?): ConversationTopicState? = synchronized(lock) {
        val snapshot = state
        if (sessionId == null || snapshot?.sessionId != sessionId) null else snapshot
    }

    fun recordCompleted(sessionId: String, resolved: ResolvedQuestionContext, completedTurnId: String?) {
        synchronized(lock) {
            val base = resolved.topicState
            val next = base.copy(
                sessionId = sessionId,
                // Keep every turn that contributed to the accumulated topic summary. Truncating this
                // list would silently drop early non-root provenance, letting revoked knowledge keep
                // leaking through derived entities/approaches/constraints/focus.
                sourceTurnIds = (base.sourceTurnIds + listOfNotNull(base.rootTurnId, completedTurnId))
                    .distinct(),
                lastTurnId = completedTurnId ?: base.lastTurnId,
                referencedTurnIds = base.referencedTurnIds.distinct(),
            )
            state = next
        }
    }

    fun clear() {
        synchronized(lock) { state = null }
    }

    fun clearIfSession(sessionId: String?) {
        synchronized(lock) {
            if (sessionId == null || state?.sessionId == sessionId) state = null
        }
    }
}

internal object ConversationContextResolver {
    private const val MAX_TOPIC_ROOT_CHARS = 300
    private const val MAX_FOCUS_CHARS = 300
    private const val MAX_ENTITY_COUNT = 12
    private const val MAX_APPROACH_COUNT = 8
    private const val MAX_CONSTRAINT_COUNT = 8
    private const val MAX_CONTEXT_VALUE_CHARS = 420
    private const val MAX_RETRIEVAL_QUERY_CHARS = 320

    private val reliableCandidateSources = setOf(
        CandidateAnswerSource.VERIFIED_SELF_TRANSCRIPT,
        CandidateAnswerSource.MANUAL_SUPPLEMENT,
        CandidateAnswerSource.MOCK_USER_ANSWER,
    )

    private val explicitSwitchZh = Regex(
        "(换个问题|换一个问题|换一个话题|换个话题|换一个|下一个问题|下个问题|聊点别的|说点别的|重新问一个|不问这个了|跳过这个|" +
            "我们(?:来)?聊(?:聊|一下)?|接下来(?:我们)?(?:说说|聊聊|谈谈|聊一聊|问)|接下来(?:说说|聊聊|谈谈)|说说别的|另一个话题|重新开始)",
    )
    private val explicitSwitchEn = Regex(
        "\\b(let'?s move on|move on to|next question|another topic|different topic|change the topic|" +
            "switch (?:to|topic)|let'?s talk about|let'?s discuss|switching gears|new topic)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val introNewTopicZh = Regex(
        "^(?:那|那么|好[，,]?|好的[，,]?)?(?:请)?(?:你)?(?:先)?(?:介绍一下|说说|讲讲|聊聊|谈谈|讲一下|说一下)\\s*(.+)$",
    )
    private val introNewTopicEn = Regex(
        "^(?:and\\s+|ok(?:ay)?[,\\s]+)?(?:can you |could you |please )?(?:tell me about|explain|describe|talk about|walk me through)\\s+(.+)$",
        RegexOption.IGNORE_CASE,
    )
    private val followUpOnlyObject = Regex(
        "^(?:为什么|为何|怎么(?:做|实现|处理|解决)?|如何(?:做|实现|处理|解决)?|具体(?:怎么|如何)?(?:做|实现|处理|解决)?|" +
            "展开(?:说说|讲讲)?|详细(?:说说|讲讲)?|呢|吗|一下|它|这个|那个|这些|那些|这种|那种|该|其|this|that|it|them|these|those|" +
            "more|why|how|what|which|the first one|the second one|first|second|former|latter).*$",
        RegexOption.IGNORE_CASE,
    )
    private val clarificationZh = Regex(
        "(什么意思|是什么意思|怎么理解|如何理解|指的是什么|具体指什么|解释一下这个|解释一下刚才|再说一遍|再解释一下|能澄清|澄清一下)",
    )
    private val clarificationEn = Regex(
        "\\b(what do you mean|what does (?:that|it|this) mean|clarify|can you explain what|meaning of that|rephrase)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val correctionZh = Regex(
        "(不是[，,、\\s]|不是这个|不是那个|我说的不是|我问的不是|我问的是|你理解错了|你搞错了|理解错了|纠正一下|" +
            "先不考虑|不考虑|假设不能|假设不允许|如果不允许|不允许|不能使用|不用考虑|禁止使用|排除|改成|改为|应该是|其实是|" +
            "不是让我|不对[，,]|不是，我)",
    )
    private val correctionEn = Regex(
        "\\b(no[, ]+i mean|i meant|i mean\\b|not (?:that|this|it)\\b|that'?s not what i asked|you misunderstood|correction|" +
            "without using|can'?t use|cannot use|assuming we (?:can'?t|cannot)|exclude|let'?s not consider|ignore that|instead of)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val backReferenceZh = Regex("(刚才|刚刚|前面|之前|先前|上面|上述|早先|回到刚才|回到之前|之前提到|前面提到|刚才提到|刚才说的|刚才那个)")
    private val backReferenceEn = Regex(
        "\\b(earlier|previously|before|back to|the previous question|that earlier|as (?:i|you) mentioned before|a moment ago)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val demonstrativeZh = Regex(
        "(这个|那个|这些|那些|这种|那种|这一种|那一种|该方案|该方法|该机制|该组件|此方案|此时|这里|其中|" +
            "它|它们|前者|后者|第一种|第二种|第三种|第四种|第一个|第二个|第三个|第四个|另外一个|另一种|其他方案|别的方案|上述)",
    )
    private val demonstrativeEn = Regex(
        "\\b(this|that|these|those|it|its|they|them|such|the former|the latter|the first one|the second one|the third one|" +
            "first one|second one|third one|the first|the second|the third|first option|second option|another one|other options?|" +
            "the same approach|that approach|that solution|that method|that design)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val continuationPrefixZh = Regex("^(那|那么|所以|还有|另外|然后|接着|继续|再问一下|追问一下|除此之外|而且|不过|但是|但)")
    private val continuationPrefixEn = Regex(
        "^(and|so|but|then|also|plus|what about|how about|okay then|alright then)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val conditionalZh = Regex("(如果|要是|假设|万一|倘若|若是|一旦|当.{1,20}时)")
    private val conditionalEn = Regex("\\b(what if|if\\b|suppose|assuming|in case|when .{1,30}(?:fails?|happens?|goes? down))\\b", RegexOption.IGNORE_CASE)
    private val followUpCueZh = Regex(
        "(为什么|为何|凭什么|然后|接下来|具体(?:怎么|如何|说说|讲讲|做|实现)?|怎么(?:实现|做|处理|解决|保证|优化|设计|排查|测试|设置|保证|避免|选)|" +
            "如何(?:实现|保证|处理|解决|优化|设计|避免|选)|怎么办|怎么解决|怎么处理|怎么保证|怎么设置|怎么选|还有什么|还有其他|还有别的|" +
            "有没有更好|有没有其他|有什么(?:缺点|优点|问题|风险|限制|坑|替代|其他|不同|更好|方案)|优缺点|哪个好|哪个更|哪个方案|" +
            "能优化吗|还能优化|怎么优化|能详细|展开|举个例子|具体例子|原理是什么|底层|复杂度|性能怎么样|如何保证|如何避免|" +
            "还有吗|还有呢|然后呢|接下来呢|除此之外呢|别的呢|其他的呢|还有什么问题|会有问题吗|还有什么方案|什么方案|" +
            "失败了?呢|挂了|超时了|积压|抖动|怎么办)",
    )
    private val followUpCueEn = Regex(
        "\\b(why|how so|how exactly|how (?:does|did|would|do) (?:that|it|this|you|they|we)|what if|what happens if|" +
            "any alternatives?|any other|what else|anything else|elaborate|tell me more|go on|continue|more details?|" +
            "for example|an example|downsides?|trade[- ]?offs?|limitations?|pros and cons|complexity|which is better|" +
            "which one|why not|how about|what about|and then|then what|what'?s next|can you (?:explain|elaborate|give an example|go deeper))\\b",
        RegexOption.IGNORE_CASE,
    )
    private val standaloneFollowUpZh = Regex(
        "^(?:那|那么|所以|还有|另外|继续|再问一下|追问一下)?[，,\\s]*(?:" +
            "为什么(?:呢|呀|啊)?|为何(?:呢)?|凭什么|" +
            "(?:具体)?(?:怎么|如何)(?:实现|做|处理|解决|排查|优化|保证|落地|设计)(?:的)?(?:呢|吗)?|" +
            "(?:具体|详细|展开)(?:说说|讲讲|谈谈|聊一聊|聊聊|介绍一下|说一下|讲一下)(?:呢|吗)?|" +
            "(?:能|可以|能否|能不能)(?:具体|详细|展开)?(?:说说|讲讲|解释一下|说一下|讲一下|举个例子)(?:吗)?|" +
            "(?:举个|给个)(?:具体)?例子(?:吧|呢|吗)?|" +
            "(?:底层)?原理(?:是什么|呢)?|" +
            "(?:有|还有)(?:什么|啥|哪些)(?:缺点|优点|问题|坑|风险|限制|局限|瓶颈|替代方案|其他方案)(?:吗|呢)?|" +
            "(?:优缺点|缺点|优点|局限性|性能|复杂度|时间复杂度|空间复杂度)(?:怎么样|如何|是多少|呢|是什么)?|" +
            "(?:如果|要是|万一)?(?:失败|挂|超时|宕机|并发高|数据量大|冲突|重复)(?:了)?(?:怎么办|怎么处理|怎么解决|呢)?|" +
            "边界情况(?:怎么处理|呢)?|" +
            "那(?:并发|高并发|分布式|集群|扩容|降级|限流|回滚|监控|测试|性能|缓存|索引|事务|消息|一致性|可用性|扩展性)(?:场景)?(?:呢|怎么办|怎么处理)?|" +
            "怎么(?:测试|验证|压测|监控|回滚)(?:的)?(?:呢|吗)?" +
            ")$",
    )
    private val standaloneFollowUpEn = Regex(
        "^(?:and|so|but|then|also)?[,\\s]*(?:" +
            "why(?:\\s+is\\s+that|\\s+so|\\s+not|\\s+did\\s+you\\s+choose\\s+that)?|" +
            "how\\s+so|" +
            "how\\s+(?:does|did|would)\\s+(?:that|it|you)\\s+(?:work|implement\\s+(?:that|it)|scale|handle\\s+(?:that|it|failures?|edge\\s+cases?)|test\\s+(?:that|it))|" +
            "(?:can|could)\\s+you\\s+(?:elaborate|explain\\s+more|give\\s+an\\s+example|go\\s+deeper|walk\\s+through\\s+that)|" +
            "elaborate(?:\\s+on\\s+that)?|" +
            "tell\\s+me\\s+more|" +
            "go\\s+on|continue|" +
            "any\\s+(?:alternatives|trade[- ]?offs|downsides|limitations|edge\\s+cases)|" +
            "what\\s+(?:are\\s+the\\s+(?:trade[- ]?offs|downsides|pros\\s+and\\s+cons|limitations)|about\\s+(?:edge\\s+cases|failures?|concurrency|scale|complexity|performance)|if\\s+it\\s+fails)|" +
            "what'?s\\s+the\\s+(?:time\\s+|space\\s+)?complexity|" +
            "for\\s+example|an\\s+example|more\\s+details" +
            ")$",
        RegexOption.IGNORE_CASE,
    )
    private val contextRequiredPureFollowUp = Regex(
        "^(?:还有吗|还有呢|然后呢|接下来呢|除此之外呢|别的呢|其他的呢|还有其他的吗|有什么问题吗|会有问题吗|能优化吗|还能优化吗|怎么优化呢|细节呢|" +
            "为什么这么选|为什么不用别的|为什么不用其他的|and\\s+then|anything\\s+else|what\\s+else|how\\s+about\\s+that|what\\s+about\\s+that|why\\s+that|details\\s+please)$",
        RegexOption.IGNORE_CASE,
    )
    private val englishStopWords = setOf(
        "the", "and", "or", "but", "if", "then", "what", "why", "how", "when", "where", "which", "who", "whom",
        "this", "that", "these", "those", "it", "its", "is", "are", "was", "were", "be", "been", "being", "to", "of",
        "in", "on", "for", "with", "without", "about", "can", "could", "would", "should", "do", "does", "did", "you",
        "your", "we", "our", "they", "their", "a", "an", "at", "as", "by", "from", "not", "no", "yes", "more", "most",
        "some", "any", "all", "also", "so", "than", "too", "very", "just", "there", "here", "me", "my", "i", "have",
        "has", "had", "will", "let", "us", "okay", "ok", "please", "tell", "explain", "elaborate", "give", "example",
        "examples", "alternative", "alternatives", "downside", "downsides", "trade", "offs", "pros", "cons",
        "complexity", "performance", "work", "works", "fail", "fails", "failed", "failure", "handle", "solve", "fix",
        "better", "way", "ways", "approach", "approaches", "solution", "solutions", "method", "methods", "first",
        "second", "third", "one", "two", "three", "former", "latter", "mean", "means", "you", "your", "use", "using",
        "used", "does", "did", "that's", "what's", "they", "them", "such", "same", "other", "others", "another",
    )
    private val zhOrdinalMap = mapOf(
        "一" to 0, "1" to 0, "二" to 1, "2" to 1, "两" to 1, "三" to 2, "3" to 2, "四" to 3, "4" to 3, "五" to 4, "5" to 4,
    )
    private val conceptQuestionZh = Regex("^(?:那|那么|请|你)?\\s*(?:什么是|什么叫|啥是|如何理解|怎么理解|解释一下|解释下|说一下|讲讲)\\s*(.+?)[？?。!！]?$")
    private val conceptQuestionZhSuffix = Regex("^(.+?)(?:是什么|是什么意思|指的是什么|怎么理解|如何理解)[？?。!！]?$")
    private val conceptQuestionEn = Regex("^(?:what is|what are|what does .+? mean|define|explain)\\s+(.+?)[?]?$", RegexOption.IGNORE_CASE)
    private val spokenBackgroundBlock = Regex(
        "<\\s*spoken_background\\s*>.*?(?:<\\s*/\\s*spoken_background\\s*>|$)",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val spokenBackgroundTag = Regex("<\\s*/?\\s*spoken_background\\s*>", RegexOption.IGNORE_CASE)

    private data class QuestionSignals(
        val clean: String,
        val lower: String,
        val explicitSwitch: Boolean,
        val introNewTopic: Boolean,
        val correction: Boolean,
        val clarification: Boolean,
        val backReference: Boolean,
        val demonstrative: Boolean,
        val barePronoun: Boolean,
        val ordinalIndex: Int?,
        val ordinalWord: String?,
        val continuationPrefix: Boolean,
        val conditional: Boolean,
        val followUpCue: Boolean,
        val questionLike: Boolean,
        val shortOrElliptical: Boolean,
        val objectEllipsis: Boolean,
        val namedEntities: List<String>,
        val contentTerms: List<String>,
    )

    fun resolve(input: ConversationContextInput): ResolvedQuestionContext {
        val clean = cleanQuestion(input.currentQuestion)
        if (clean.isBlank()) {
            return emptyResolution(input, "")
        }
        val signals = analyze(clean)
        val queueParents = parseInheritedQueueQuestions(input, clean)
        val authorized = input.authorizedHistory.filter { it.question.isNotBlank() || it.answer.isNotBlank() }
        val pending = input.pendingQuestion?.let { pendingQuestion ->
            val pendingClean = cleanQuestion(pendingQuestion)
            if (pendingClean.isBlank() || authorized.any { cleanQuestion(it.question) == pendingClean }) null
            else InterviewTurn(
                question = pendingClean,
                answer = "",
                id = input.pendingQuestionId?.takeIf { it.isNotBlank() } ?: "pending-question",
            )
        }
        // A legitimate queued parent question is a confirmed interviewer question whose answer may
        // never have completed (e.g. user stopped A, then queued follow-up B was dispatched). It is
        // consumed as a synthetic turn with an empty id so it never enters previous_turns twice and
        // never fabricates a candidate/AI answer. Deduplicated against real history and pending.
        val queueTurns = queueParents.mapNotNull { parent ->
            val alreadyPresent = authorized.any { cleanQuestion(it.question).equals(parent, ignoreCase = true) } ||
                pending?.let { cleanQuestion(it.question).equals(parent, ignoreCase = true) } == true
            if (alreadyPresent) null else InterviewTurn(question = parent, answer = "", id = "")
        }
        val history = authorized + queueTurns + listOfNotNull(pending)
        val previousState = input.previousTopicState?.takeIf { it.isUsableFor(input.sessionId, authorized) }
        val lastTurn = history.lastOrNull()
        val recentContextText = buildRecentContextText(history, previousState, lastTurn, maxTurns = 4)
        val recentTerms = extractContentTerms(recentContextText)
        val overlap = signals.contentTerms.count { term -> recentTerms.any { it.equals(term, ignoreCase = true) || it.contains(term, ignoreCase = true) || term.contains(it, ignoreCase = true) } }
        val explicitNewTopic = signals.explicitSwitch || signals.introNewTopic

        // 1. Explicit topic switch / introduction of a new object always starts a new topic.
        if (explicitNewTopic) {
            return newTopicResolution(input, clean, signals, confidence = if (signals.explicitSwitch) 0.92f else 0.8f)
        }

        // 2. Correction/negation must override earlier assumptions even when history is absent.
        if (signals.correction) {
            return resolveCorrection(input, clean, signals, history, previousState, lastTurn, queueParents)
        }

        // 3. No authorized history at all: never fabricate prior context, but a complete
        // standalone question (with its own subject/topic) still starts a new topic.
        if (history.isEmpty()) {
            if (requiresPriorContextWithoutHistory(signals)) {
                return resolveUncertainNoHistory(input, clean, signals)
            }
            return newTopicResolution(input, clean, signals, confidence = 0.85f)
        }

        // 4. Explicit back-reference to an earlier turn (possibly several topics ago).
        if (signals.backReference) {
            return resolveBackReference(input, clean, signals, history, previousState, lastTurn, queueParents)
        }

        // 5. Ordinal / former-latter references must resolve to the enumerated option list.
        if (signals.ordinalIndex != null) {
            return resolveOrdinalReference(input, clean, signals, history, previousState, lastTurn, queueParents)
        }

        // 6. An independent concept/definition question with its own subject ("什么是内存屏障？")
        // starts a new topic even when a generic term overlaps the active topic.
        if (isIndependentConceptQuestion(clean, signals, previousState, lastTurn, queueParents)) {
            return newTopicResolution(input, clean, signals, confidence = 0.82f)
        }

        // 6b. Clarification of the just-discussed object.
        if (signals.clarification) {
            return resolveFollowUp(
                input = input,
                clean = clean,
                signals = signals,
                history = history,
                previousState = previousState,
                target = lastTurn,
                relation = QuestionRelation.CLARIFICATION,
                resolvedEntity = null,
                confidence = 0.84f,
                queueParents = queueParents,
            )
        }

        // 7. Implicit or explicit direct follow-up.
        val newNamedEntityNotInContext = signals.namedEntities.isNotEmpty() &&
            signals.namedEntities.none { entity -> recentContextText.contains(entity, ignoreCase = true) } &&
            !signals.demonstrative && !signals.backReference && !signals.continuationPrefix && !signals.conditional
        val hasContextMarker = signals.demonstrative || signals.backReference ||
            signals.continuationPrefix || signals.conditional || signals.clarification || signals.objectEllipsis
        val shortFollowUpCue = signals.followUpCue && signals.shortOrElliptical
        val overlapFollowUpCue = signals.followUpCue && overlap > 0 && !newNamedEntityNotInContext
        // A question-mark question that shares content terms with the active topic and introduces
        // no new named object is an implicit follow-up even without an explicit cue word.
        val overlapQuestionFollowUp = signals.questionLike && overlap > 0 &&
            !newNamedEntityNotInContext && signals.clean.length <= 40
        val implicitFollowUp = hasContextMarker || shortFollowUpCue || overlapFollowUpCue || overlapQuestionFollowUp
        val longIndependentNewTopic = signals.clean.length > 24 && !hasContextMarker && overlap == 0
        if (implicitFollowUp && !longIndependentNewTopic && !(newNamedEntityNotInContext && !hasContextMarker)) {
            // Bare pronoun ("它/这个/that/it") against multiple candidate options is ambiguous.
            val ambiguity = detectPronounAmbiguity(signals, history, previousState)
            if (ambiguity != null) {
                val sourceTurn = history.lastOrNull()
                val candidates = ambiguity.map { AmbiguousCandidate(sourceTurn?.id, it) }
                return resolveAmbiguousReference(input, clean, signals, history, previousState, candidates, lastTurn, queueParents)
            }
            return resolveFollowUp(
                input = input,
                clean = clean,
                signals = signals,
                history = history,
                previousState = previousState,
                target = lastTurn,
                relation = QuestionRelation.DIRECT_FOLLOW_UP,
                resolvedEntity = null,
                confidence = if (signals.demonstrative || signals.conditional) 0.86f else 0.78f,
                queueParents = queueParents,
            )
        }
        return newTopicResolution(input, clean, signals, confidence = 0.8f)
    }

    /** Public helper for queue/spoken trigger: true when the utterance is likely context-dependent. */
    fun looksLikeFollowUp(question: String, hasConversationContext: Boolean = true): Boolean {
        val clean = cleanQuestion(question)
        if (clean.isBlank()) return false
        val signals = analyze(clean)
        if (signals.explicitSwitch || signals.introNewTopic) return false
        // Candidate narration / reported speech that merely mentions a past topic must never be
        // treated as an interviewer follow-up question.
        if (isReportedOrNarration(signals)) return false
        val trimmed = clean.trimEnd('.', '!', '?', '。', '！', '？', ',', '，', ' ')
        if (contextRequiredPureFollowUp.matches(trimmed)) return hasConversationContext
        if (standaloneFollowUpZh.matches(clean) || standaloneFollowUpEn.matches(clean)) return true
        if (!signals.questionLike) return false
        val shortFollowUpCue = signals.followUpCue && signals.shortOrElliptical && signals.namedEntities.isEmpty()
        val hasContextualMarker = signals.demonstrative || signals.backReference ||
            signals.continuationPrefix || signals.clarification || signals.ordinalIndex != null ||
            shortFollowUpCue
        if (!hasContextualMarker) return false
        // A complete question with its own new named subject (e.g. "Java 线程池的七个参数是什么")
        // starts a new topic unless it explicitly refers back to prior context.
        val objectFollowUp = signals.continuationPrefix && signals.shortOrElliptical
        if (signals.namedEntities.isNotEmpty() && !signals.demonstrative && !signals.backReference &&
            signals.ordinalIndex == null && !objectFollowUp) return false
        if (!hasConversationContext && !signals.demonstrative && !signals.backReference &&
            signals.ordinalIndex == null && !signals.clarification) return false
        return true
    }

    private fun requiresPriorContextWithoutHistory(signals: QuestionSignals): Boolean {
        val trimmed = signals.clean.trimEnd('.', '!', '?', '。', '！', '？', ',', '，', ' ')
        if (contextRequiredPureFollowUp.matches(trimmed)) return true
        if (standaloneFollowUpZh.matches(trimmed) || standaloneFollowUpEn.matches(trimmed)) return true
        if (signals.demonstrative || signals.backReference || signals.conditional || signals.clarification) return true
        if (signals.continuationPrefix && signals.clean.length <= 12) return true
        // A short but self-contained question (e.g. "高并发怎么解决？") still starts a topic without history.
        return false
    }

    private fun isReportedOrNarration(signals: QuestionSignals): Boolean {
        val zh = Regex(
            "^(?:我|我们|咱们)(?:当时|之前|后来|现在|主要|负责|知道|了解|明白|清楚|觉得|认为|一般|通常|用|使用|加|把|在项目|讨论|聊|说|讲|做|设计|实现)" +
                "|^(?:面试官|老师|他|她|他们|她们|同事|朋友|HR|对方)(?:刚才|刚刚|昨天|之前|前面)?(?:讲|说|提|问|讨论|聊|介绍|解释)" +
                "|^(?:刚才|刚刚)(?:已经)?(?:讲过|说过|讨论过|聊过|提过|讲了|说了|讨论了|聊了|介绍了|解释过|提到)" +
                "|^已经(?:讲过|说过|讨论过|聊过|提过|讲了|说了|讨论了|聊了)",
        )
        if (zh.containsMatchIn(signals.clean)) return true
        val en = Regex(
            "^(?:i|we|our team|the interviewer|you)\\s+" +
                "(?:was|were|am|are|had|have|worked|work|used|use|mentioned|discussed|talked|said|told|like|think|believe|know|understand)\\b",
            RegexOption.IGNORE_CASE,
        )
        return en.containsMatchIn(signals.lower)
    }

    /** Explicit new-topic switch signal used by queue dedup / topic lifecycle. */
    fun isExplicitTopicSwitch(question: String): Boolean {
        val signals = analyze(cleanQuestion(question))
        return signals.explicitSwitch || signals.introNewTopic
    }

    /** Builds the legacy follow-up note (kept for existing callers/tests) from the same resolver. */
    fun buildLegacyFollowUpNote(question: String, lastTurn: InterviewTurn?): String {
        if (lastTurn == null) return ""
        val resolved = resolve(
            ConversationContextInput(
                sessionId = "legacy",
                currentQuestion = question,
                authorizedHistory = listOf(lastTurn),
            ),
        )
        if (!resolved.isFollowUp && resolved.relation != QuestionRelation.UNCERTAIN) return ""
        val previousQuestion = cleanQuestion(lastTurn.question).take(300)
        val previousAnswer = sanitizeContextValue(lastTurn.answer, 360)
        val candidateActual = reliableCandidateActualAnswer(lastTurn)
        return buildString {
            append("The current interviewer input is a follow-up question referring to earlier conversation context.\n")
            append("Referenced previous question: ").append(previousQuestion).append('\n')
            if (candidateActual.isNotBlank()) {
                append("Candidate's actual answer (reported/confirmed by the candidate): ")
                    .append(sanitizeContextValue(candidateActual, 360)).append('\n')
            }
            if (previousAnswer.isNotBlank()) {
                append("AI's previous suggested answer (reference only, NOT the candidate's actual words): ")
                    .append(previousAnswer).append('\n')
            }
            if (resolved.resolvedQuestion.isNotBlank() && resolved.resolvedQuestion != resolved.originalQuestion) {
                append("Internal resolved question: ").append(sanitizeContextValue(resolved.resolvedQuestion, 360)).append('\n')
            }
            append("Answer this follow-up specifically in continuation of the referenced topic. Do not repeat background already covered and do not attribute AI suggestions to the candidate.")
        }
    }

    private fun analyze(clean: String): QuestionSignals {
        val lower = clean.lowercase(Locale.ROOT)
        val explicitSwitch = explicitSwitchZh.containsMatchIn(clean) || explicitSwitchEn.containsMatchIn(clean)
        val introObjectZh = introNewTopicZh.find(clean)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val introObjectEn = introNewTopicEn.find(clean)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val introZhIsNew = introObjectZh.isNotBlank() &&
            introObjectZh.length <= 60 &&
            !followUpOnlyObject.matches(introObjectZh) &&
            !demonstrativeZh.containsMatchIn(introObjectZh) &&
            !Regex("^(?:为什么|为何|怎么|如何|具体|展开|详细)").containsMatchIn(introObjectZh)
        val introEnIsNew = introObjectEn.isNotBlank() &&
            !followUpOnlyObject.matches(introObjectEn) &&
            !demonstrativeEn.containsMatchIn(introObjectEn)
        val introNewTopic = introZhIsNew || introEnIsNew

        val correction = correctionZh.containsMatchIn(clean) || correctionEn.containsMatchIn(lower)
        val clarification = clarificationZh.containsMatchIn(clean) || clarificationEn.containsMatchIn(lower)
        val backReference = backReferenceZh.containsMatchIn(clean) || backReferenceEn.containsMatchIn(lower)
        val demonstrative = demonstrativeZh.containsMatchIn(clean) || demonstrativeEn.containsMatchIn(lower)
        val barePronoun = Regex("(^|[，,。\\s])(它|这个|那个|这种|那种|此)([，,。？?\\s]|$|怎么|有|呢|的)").containsMatchIn(clean) ||
            Regex("\\b(it|this|that|they|them)\\b", RegexOption.IGNORE_CASE).containsMatchIn(clean)
        val ordinal = parseOrdinal(clean, lower)
        val continuationPrefix = continuationPrefixZh.containsMatchIn(clean) || continuationPrefixEn.containsMatchIn(lower)
        val conditional = conditionalZh.containsMatchIn(clean) || conditionalEn.containsMatchIn(lower)
        val followUpCue = followUpCueZh.containsMatchIn(clean) || followUpCueEn.containsMatchIn(lower)
        val chineseQuestionLike = clean.endsWith("?") || clean.endsWith("？") || clean.endsWith("呢") ||
            clean.endsWith("吗") || clean.endsWith("吧") ||
            Regex("(怎么|如何|为什么|为何|什么|哪[个些里种]?|是否|能否|能不能|可不可以|可以吗|吗|呢|多少|几个)").containsMatchIn(clean)
        val englishQuestionLike = clean.endsWith("?") ||
            Regex(
                "^(?:(?:and|but|so|then|also|okay|ok|well|sorry)[, ]+)*(?:what|why|how|when|where|which|who|whose|whom|" +
                    "can|could|would|will|do|does|did|have|has|is|are|was|were|should|shall|may|might|please|" +
                    "tell me|explain|describe|walk me through|elaborate|continue|go on|any)\\b",
                RegexOption.IGNORE_CASE,
            ).containsMatchIn(lower) ||
            Regex(
                "\\b(?:what|why|how|when|where|which|who)\\b[^.?!]{0,80}" +
                    "\\b(?:is|are|was|were|do|does|did|can|could|would|should|will|has|have|had)\\b",
                RegexOption.IGNORE_CASE,
            ).containsMatchIn(lower)
        val questionLike = chineseQuestionLike || englishQuestionLike
        val namedEntities = extractNamedEntities(clean)
        val englishWordCount = Regex("[A-Za-z']+").findAll(clean).count()
        val hasNonAscii = clean.any { it.code > 127 }
        val shortOrElliptical = clean.length <= 12 ||
            (englishWordCount in 1..5 && !hasNonAscii && namedEntities.isEmpty()) ||
            Regex("^(?:为什么|为何|然后呢?|接下来呢?|具体(?:怎么|如何)?(?:做|实现)?|还有(?:什么|吗|呢)?|那呢|然后|继续|展开|详细|举个例子|why|how|what|any|more|and then|elaborate|tell me more|go on)[?？呢吗。.!！\\s]*$", RegexOption.IGNORE_CASE).matches(clean)
        val contentTerms = extractContentTerms(clean)
        val objectEllipsis = shortOrElliptical || (followUpCue && namedEntities.isEmpty() && clean.length <= 16)
        return QuestionSignals(
            clean = clean,
            lower = lower,
            explicitSwitch = explicitSwitch,
            introNewTopic = introNewTopic,
            correction = correction,
            clarification = clarification,
            backReference = backReference,
            demonstrative = demonstrative,
            barePronoun = barePronoun,
            ordinalIndex = ordinal?.first,
            ordinalWord = ordinal?.second,
            continuationPrefix = continuationPrefix,
            conditional = conditional,
            followUpCue = followUpCue,
            questionLike = questionLike,
            shortOrElliptical = shortOrElliptical,
            objectEllipsis = objectEllipsis,
            namedEntities = namedEntities,
            contentTerms = contentTerms,
        )
    }

    private fun parseOrdinal(clean: String, lower: String): Pair<Int, String>? {
        val zh = Regex("第([一二两三四五1-5])(?:种|个|项|条|套|种方式|个方案)?").find(clean)
        if (zh != null) {
            val index = zhOrdinalMap[zh.groupValues[1]] ?: return null
            return index to zh.value
        }
        val zhShort = Regex("(?:那|那么)?\\s*(前者|后者)").find(clean)
        if (zhShort != null) {
            return (if (zhShort.groupValues[1] == "前者") 0 else 1) to zhShort.groupValues[1]
        }
        val en = Regex("\\b(first|second|third|fourth|fifth)\\s+(?:one|option|approach|method|way|scheme)?\\b", RegexOption.IGNORE_CASE).find(lower)
        if (en != null) {
            val index = when (en.groupValues[1]) {
                "first" -> 0
                "second" -> 1
                "third" -> 2
                "fourth" -> 3
                "fifth" -> 4
                else -> return null
            }
            return index to en.value
        }
        val enShort = Regex("\\b(the former|the latter)\\b", RegexOption.IGNORE_CASE).find(lower)
        if (enShort != null) {
            return (if (enShort.groupValues[1].lowercase(Locale.ROOT) == "the former") 0 else 1) to enShort.groupValues[1]
        }
        return null
    }

    private fun resolveCorrection(
        input: ConversationContextInput,
        clean: String,
        signals: QuestionSignals,
        history: List<InterviewTurn>,
        previousState: ConversationTopicState?,
        lastTurn: InterviewTurn?,
        queueParents: List<String> = emptyList(),
    ): ResolvedQuestionContext {
        val constraints = LinkedHashSet<String>()
        val excluded = LinkedHashSet<String>()
        var replacementFocus: String? = null

        val notXButY = Regex("(?:我说的)?不是\\s*([^，。；,.;？?]+?)\\s*[，,]?\\s*(?:而是|是|应该是)\\s*([^，。；,.;？?]+)").find(clean)
        if (notXButY != null) {
            val x = notXButY.groupValues[1].trim()
            val y = notXButY.groupValues[2].trim()
            if (x.isNotBlank()) {
                excluded += x
                constraints += "不是 $x"
            }
            if (y.isNotBlank()) {
                replacementFocus = y
                constraints += "实际是 $y"
            }
        }
        val notAskBut = Regex("不是[，,]?\\s*(?:我问的是|我问的是这个|我问的是这个方面|问的是)\\s*([^，。；,.;？?]+)").find(clean)
        if (notAskBut != null) {
            val y = notAskBut.groupValues[1].trim()
            if (y.isNotBlank()) {
                replacementFocus = y
                constraints += "面试官纠正：问的是 $y"
            }
        }
        val askIs = Regex("(?:我问的是|问的是|我说的是|指的是)\\s*([^，。；,.;？?]+)").find(clean)
        if (askIs != null && replacementFocus == null) {
            val y = askIs.groupValues[1].trim()
            if (y.isNotBlank()) {
                replacementFocus = y
                constraints += "面试官明确：$y"
            }
        }
        val considerNot = Regex("(?:先)?不考虑\\s*([^，。；,.;？?]+)").find(clean)
        if (considerNot != null) {
            val x = considerNot.groupValues[1].trim()
            if (x.isNotBlank()) {
                excluded += x
                constraints += "先不考虑 $x"
            }
        }
        val notAllowed = Regex("(?:如果)?(?:不允许|不能|不可|禁止|不用|不要)(?:使用|用|考虑)?\\s*([^，。；,.;？?]+)").find(clean)
        if (notAllowed != null) {
            val x = notAllowed.groupValues[1].trim().removeSuffix("呢").trim()
            if (x.isNotBlank() && x.length <= 40) {
                excluded += x
                constraints += "不允许使用 $x"
            }
        }
        val enWithout = Regex("\\b(?:without|can'?t use|cannot use|not allowed to use|excluding|exclude)\\s+([A-Za-z0-9+#.\\- ]{2,40})", RegexOption.IGNORE_CASE).find(clean)
        if (enWithout != null) {
            val x = enWithout.groupValues[1].trim()
            if (x.isNotBlank()) {
                excluded += x
                constraints += "Excluded: $x"
            }
        }
        val enImeant = Regex("\\b(?:i meant|i mean|it'?s)\\s+([A-Za-z0-9+#.\\- ]{2,40})", RegexOption.IGNORE_CASE).find(clean)
        if (enImeant != null && replacementFocus == null) {
            val y = enImeant.groupValues[1].trim()
            if (y.isNotBlank()) {
                replacementFocus = y
                constraints += "Clarified as: $y"
            }
        }
        if (constraints.isEmpty()) {
            constraints += "面试官纠正了之前的理解，以最新修正为准"
        }
        if (lastTurn == null) {
            return resolveUncertainNoHistory(input, clean, signals).copy(
                relation = QuestionRelation.CORRECTION,
                confirmedConstraints = constraints.toList().take(MAX_CONSTRAINT_COUNT),
                excludedApproaches = excluded.toList(),
                topicState = ConversationTopicState(
                    sessionId = input.sessionId,
                    rootQuestion = sanitizeContextValue(clean, MAX_TOPIC_ROOT_CHARS),
                    currentFocus = sanitizeContextValue(replacementFocus ?: clean, MAX_FOCUS_CHARS),
                    confirmedConstraints = constraints.toList().take(MAX_CONSTRAINT_COUNT),
                    keyEntities = extractNamedEntities(replacementFocus ?: clean).take(MAX_ENTITY_COUNT),
                ),
            )
        }
        val target = lastTurn
        val baseFocus = replacementFocus ?: previousState?.currentFocus?.takeIf { it.isNotBlank() } ?: cleanQuestion(target.question)
        val previousRoot = previousState?.rootQuestion?.takeIf { it.isNotBlank() }
        val root = previousRoot ?: cleanQuestion(target.question)
        val excludedList = excluded.toList()
        val retainedApproaches = mergeApproaches(
            previousState?.discussedApproaches.orEmpty(),
            extractDiscussedApproaches(target.answer),
        ).filterNot { approach -> isExcluded(approach, excludedList) }
        val candidateActual = reliableCandidateActualAnswer(target)
        val entities = mergeEntities(
            previousState?.keyEntities.orEmpty(),
            signals.namedEntities,
            extractNamedEntities(baseFocus),
        ).filterNot { entity -> isExcluded(entity, excludedList) }
        val resolvedQuestion = buildResolvedQuestion(clean, root, baseFocus, null, QuestionRelation.CORRECTION)
        val constraintsList = mergeStrings(previousState?.confirmedConstraints.orEmpty(), constraints.toList(), max = MAX_CONSTRAINT_COUNT)
        val topicState = ConversationTopicState(
            sessionId = input.sessionId,
            rootQuestion = root,
            currentFocus = sanitizeContextValue(baseFocus, MAX_FOCUS_CHARS),
            keyEntities = entities,
            discussedApproaches = retainedApproaches,
            confirmedConstraints = constraintsList,
            referencedTurnIds = listOf(target.id),
            sourceTurnIds = mergeSourceTurnIds(previousState, listOf(target.id)),
            rootTurnId = previousState?.rootTurnId ?: target.id.takeIf { it.isNotBlank() },
            candidateConfirmedPoints = previousState?.candidateConfirmedPoints.orEmpty(),
            lastTurnId = history.lastOrNull()?.id,
        )
        val context = renderPromptContext(
            relation = QuestionRelation.CORRECTION,
            confidence = 0.9f,
            root = root,
            focus = baseFocus,
            constraints = constraintsList,
            excluded = excludedList,
            candidateActual = candidateActual,
            aiSuggested = target.answer,
            resolvedQuestion = resolvedQuestion,
            relevantTurns = emptyList(),
            recentWindowIds = recentWindowIds(history),
            allHistory = history,
            entities = entities,
            approaches = retainedApproaches,
            note = "The interviewer explicitly corrected or constrained earlier assumptions. The latest correction overrides prior premises; do not keep using negated approaches as if still valid.",
            ambiguousCandidates = emptyList(),
            noHistory = false,
            selectedTurnId = target.id,
        )
        val query = buildRetrievalQuery(
            relation = QuestionRelation.CORRECTION,
            clean = clean,
            root = root,
            focus = baseFocus,
            resolvedEntity = null,
            entities = entities,
            approaches = retainedApproaches,
            constraints = constraintsList,
            excluded = excludedList,
        )
        return ResolvedQuestionContext(
            sessionId = input.sessionId,
            originalQuestion = clean,
            resolvedQuestion = resolvedQuestion,
            relation = QuestionRelation.CORRECTION,
            topicRoot = root,
            currentFocus = baseFocus,
            referencedTurnIds = listOf(target.id).filter { it.isNotBlank() },
            retrievalQuery = query,
            promptContext = context,
            confidence = 0.9f,
            topicState = topicState,
            authorizationTurnIds = authorizationTurnIds(history, listOf(target.id), topicState),
            referencedCandidateActualAnswer = candidateActual,
            referencedAiSuggestedAnswer = sanitizeContextValue(target.answer, MAX_CONTEXT_VALUE_CHARS),
            excludedApproaches = excludedList,
            confirmedConstraints = constraintsList,
            resolvedEntity = replacementFocus,
            keyEntities = entities,
            localRetrievalQuery = query,
            remoteRetrievalQuery = buildRemoteRetrievalQuery(clean, safeRemoteTopicRoot(root, history, clean), QuestionRelation.CORRECTION),
            selectedTurnId = target.id.takeIf { it.isNotBlank() },
        )
    }

    private fun resolveBackReference(
        input: ConversationContextInput,
        clean: String,
        signals: QuestionSignals,
        history: List<InterviewTurn>,
        previousState: ConversationTopicState?,
        lastTurn: InterviewTurn?,
        queueParents: List<String> = emptyList(),
    ): ResolvedQuestionContext {
        val currentTerms = signals.contentTerms
        val candidates = history.mapIndexedNotNull { index, turn ->
            val text = cleanQuestion(turn.question) + " " + stripLocalKnowledgeReferenceBlocks(turn.answer)
            val turnTerms = extractContentTerms(text)
            val score = currentTerms.count { term -> turnTerms.any { it.equals(term, ignoreCase = true) || it.contains(term, ignoreCase = true) || term.contains(it, ignoreCase = true) } }
            val isLast = index == history.lastIndex
            if (score > 0) Triple(turn, score, isLast) else null
        }
        val bestScore = candidates.maxOfOrNull { it.second } ?: 0
        val best = candidates.filter { it.second == bestScore }
        // If the back-reference has no matching older turn, only fall back to the immediately
        // preceding turn when it is also the only relevant turn; otherwise stay uncertain.
        if (bestScore == 0) {
            if (lastTurn != null && (signals.followUpCue || signals.demonstrative)) {
                return resolveFollowUp(
                    input, clean, signals, history, previousState, lastTurn,
                    relation = QuestionRelation.DIRECT_FOLLOW_UP, resolvedEntity = null, confidence = 0.6f,
                    queueParents = queueParents,
                )
            }
            return resolveAmbiguousReference(
                input, clean, signals, history, previousState,
                ambiguousCandidatesFor(history, previousState),
                lastTurn,
                queueParents,
            )
        }
        // Prefer the most recent turn among equally matching candidates; if multiple *distinct*
        // topics at the same best score exist, do not guess.
        val topTurns = best.map { it.first }
        val nonLastTop = topTurns.filter { it.id != lastTurn?.id }
        val chosen = when {
            nonLastTop.size == 1 -> nonLastTop.single()
            nonLastTop.size > 1 && bestScore < 2 -> null
            nonLastTop.size > 1 -> nonLastTop.last()
            else -> topTurns.lastOrNull()
        }
        if (chosen == null) {
            return resolveAmbiguousReference(
                input, clean, signals, history, previousState,
                topTurns.map { AmbiguousCandidate(it.id, cleanQuestion(it.question)) }.filter { it.label.isNotBlank() },
                lastTurn,
                queueParents,
            )
        }
        val relation = if (chosen.id == lastTurn?.id) QuestionRelation.DIRECT_FOLLOW_UP else QuestionRelation.CROSS_TURN_FOLLOW_UP
        return resolveFollowUp(
            input = input,
            clean = clean,
            signals = signals,
            history = history,
            previousState = previousState,
            target = chosen,
            relation = relation,
            resolvedEntity = null,
            confidence = if (relation == QuestionRelation.CROSS_TURN_FOLLOW_UP) 0.86f else 0.8f,
            queueParents = queueParents,
        )
    }

    /**
     * Candidate turns for an ambiguous reference. Includes recent turns plus any turns recorded in
     * the active topic state, even when they fell outside the rendered history window, so their
     * provenance is tracked for authorization/revocation checks.
     */
    private fun ambiguousCandidatesFor(
        history: List<InterviewTurn>,
        previousState: ConversationTopicState?,
    ): List<AmbiguousCandidate> {
        val recent = history.takeLast(3).map { AmbiguousCandidate(it.id, cleanQuestion(it.question)) }
        val stateIds = previousState?.let { state ->
            (state.sourceTurnIds + state.referencedTurnIds + listOfNotNull(state.rootTurnId, state.lastTurnId))
                .filter { it.isNotBlank() }
                .toSet()
        }.orEmpty()
        val olderRelevant = history.filter { it.id in stateIds }.map { AmbiguousCandidate(it.id, cleanQuestion(it.question)) }
        return (recent + olderRelevant).filter { it.label.isNotBlank() }.distinctBy { it.turnId to it.label }
    }

    private fun resolveOrdinalReference(
        input: ConversationContextInput,
        clean: String,
        signals: QuestionSignals,
        history: List<InterviewTurn>,
        previousState: ConversationTopicState?,
        lastTurn: InterviewTurn?,
        queueParents: List<String> = emptyList(),
    ): ResolvedQuestionContext {
        val index = signals.ordinalIndex ?: return resolveUncertainNoHistory(input, clean, signals)
        // Search newest to oldest for the turn that actually enumerated candidate options, but
        // only within the relevant active topic so unrelated older topics cannot shadow it and an
        // ordinal follow-up question ("第一种有什么缺点？") is never extracted as a definition.
        val relevantIds = previousState?.let { state ->
            (state.sourceTurnIds + state.referencedTurnIds + listOfNotNull(state.rootTurnId, state.lastTurnId))
                .filter { it.isNotBlank() }
                .toSet()
        }.orEmpty()
        // Stateless recovery (restored session without topic tracker/previousState) must not scan
        // unrelated older topics: only the contiguous same-topic suffix ending at the latest turn is
        // eligible, and candidate/retrieval scope is restricted to that suffix as well.
        val statelessScope = relevantIds.isEmpty()
        val scopedHistory = if (statelessScope) {
            statelessSameTopicSuffix(history)
        } else {
            history.filter { it.id in relevantIds || it.id.isBlank() }
        }
        val effectiveHistory = if (statelessScope) scopedHistory else history
        val scopedLastTurn = if (statelessScope) scopedHistory.lastOrNull() ?: lastTurn else lastTurn
        var targetTurn: InterviewTurn? = null
        var options: List<String> = emptyList()
        for (turn in scopedHistory.asReversed()) {
            if (isOrdinalFollowUpQuestion(cleanQuestion(turn.question))) continue
            val extracted = extractOrderedOptions(cleanQuestion(turn.question), turn.answer)
            if (extracted.size > index) {
                targetTurn = turn
                options = extracted
                break
            }
        }
        if (targetTurn == null && previousState != null && previousState.discussedApproaches.size > index) {
            options = previousState.discussedApproaches
            targetTurn = scopedLastTurn
        }
        if (targetTurn == null || options.size <= index) {
            val listTurnCandidates = scopedHistory.asReversed()
                .filterNot { isOrdinalFollowUpQuestion(cleanQuestion(it.question)) }
                .filter { turn -> extractOrderedOptions(cleanQuestion(turn.question), turn.answer).size >= 2 }
                .map { AmbiguousCandidate(it.id, cleanQuestion(it.question)) }
                .filter { it.label.isNotBlank() }
            val candidates = (listTurnCandidates + ambiguousCandidatesFor(effectiveHistory, previousState))
                .filter { it.label.isNotBlank() }
                .distinctBy { it.turnId to it.label }
                .take(5)
            return resolveAmbiguousReference(
                input, clean, signals, effectiveHistory, previousState,
                candidates,
                scopedLastTurn,
                queueParents,
            )
        }
        val entity = options[index]
        val relation = if (targetTurn.id == scopedLastTurn?.id) QuestionRelation.DIRECT_FOLLOW_UP else QuestionRelation.CROSS_TURN_FOLLOW_UP
        return resolveFollowUp(
            input = input,
            clean = clean,
            signals = signals,
            history = effectiveHistory,
            previousState = previousState,
            target = targetTurn,
            relation = relation,
            resolvedEntity = entity,
            confidence = if (relation == QuestionRelation.CROSS_TURN_FOLLOW_UP) 0.88f else 0.84f,
            queueParents = queueParents,
        )
    }

    /**
     * Stateless restore helper: returns only the contiguous suffix of turns that belong to the
     * latest topic, walking backwards and stopping at an obvious topic switch/introduction, an
     * independent concept question, or a clear named-entity topic change. An independent concept
     * root that enumerates options is still included as the suffix root; older unrelated topics
     * before it are never scanned.
     */
    private fun statelessSameTopicSuffix(history: List<InterviewTurn>): List<InterviewTurn> {
        if (history.isEmpty()) return emptyList()
        val suffix = ArrayDeque<InterviewTurn>()
        var newerText = ""
        for (turn in history.asReversed()) {
            val q = cleanQuestion(turn.question)
            val turnText = q + " " + stripLocalKnowledgeReferenceBlocks(turn.answer)
            if (suffix.isEmpty()) {
                suffix.addFirst(turn)
                newerText = turnText
                if (isStandaloneTopicBoundary(q)) break
                continue
            }
            if (isStandaloneTopicBoundary(q)) {
                suffix.addFirst(turn)
                break
            }
            val olderEntities = extractNamedEntities(turnText)
            val newerEntities = extractNamedEntities(newerText)
            val disjointTopicEntities = olderEntities.isNotEmpty() && newerEntities.isNotEmpty() &&
                olderEntities.none { old ->
                    newerEntities.any { newer -> newer.equals(old, ignoreCase = true) || newer.contains(old, ignoreCase = true) || old.contains(newer, ignoreCase = true) }
                }
            if (disjointTopicEntities) break
            suffix.addFirst(turn)
            newerText = "$turnText $newerText"
        }
        return suffix.toList()
    }

    private fun isStandaloneTopicBoundary(question: String): Boolean {
        val clean = cleanQuestion(question)
        if (clean.isBlank()) return false
        val signals = analyze(clean)
        if (signals.explicitSwitch || signals.introNewTopic) return true
        val subject = conceptSubject(clean)
        if (subject.isBlank() || subject.length > 30) return false
        if (subject.any { it in "这个那个它它们这些那些刚才前面上述这种那种该此" }) return false
        if (Regex("^(?:为什么|为何|怎么|如何|具体|展开|详细)").containsMatchIn(subject)) return false
        return true
    }

    private fun conceptSubject(clean: String): String {
        val raw = when {
            conceptQuestionZh.matches(clean) -> conceptQuestionZh.find(clean)?.groupValues?.getOrNull(1).orEmpty()
            conceptQuestionZhSuffix.matches(clean) -> {
                val suffixSubject = conceptQuestionZhSuffix.find(clean)?.groupValues?.getOrNull(1).orEmpty().trim()
                val looksTechnical = Regex("^[A-Za-z][A-Za-z0-9+#.\\- ]{0,24}$").matches(suffixSubject)
                val looksShortNoun = suffixSubject.length in 2..8 && suffixSubject.none { it in "的了" } &&
                    !Regex("(原因|结果|区别|作用|规划|困难|方案|优点|缺点|问题|步骤|流程|目标|计划|想法|意思|定义|原理|机制)").containsMatchIn(suffixSubject)
                if (looksTechnical || looksShortNoun) suffixSubject else ""
            }
            conceptQuestionEn.matches(clean) -> conceptQuestionEn.find(clean)?.groupValues?.getOrNull(1).orEmpty()
            else -> ""
        }
        return raw.trim().trimEnd('？', '?', '。', '!', '！')
    }

    private fun isOrdinalFollowUpQuestion(question: String): Boolean {
        val hasOrdinalRef = Regex("第[一二两三四五1-5](?:种|个|项|条|套)|前者|后者|\\b(?:first|second|third|former|latter)\\s+(?:one|option|approach|method|way)?\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(question)
        if (!hasOrdinalRef) return false
        // Any interrogative/follow-up sentence that references an ordinal ("第一种方案有什么缺点？",
        // "第一种方案和第二种方案有什么区别？") is a follow-up, never an option definition, even
        // when it contains words like 方案/方式/方法. Declarative definitions ("第一种方案是 RDB")
        // remain eligible for option extraction.
        val interrogativeOrFollowUp = Regex(
            "[？?]|吗|呢|什么|哪|怎么|如何|为什么|为何|是否|能否|能不能|区别|对比|比较|优缺点|缺点|优点|问题|风险|限制|" +
                "\\b(?:what|which|why|how|when|where|who|can|could|would|should|does|do|compare|difference|differences|downsides?|pros|cons|vs|versus)\\b",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(question)
        if (interrogativeOrFollowUp) return true
        return !Regex("(哪些|哪几种|哪两种|几种|方案|方式|方法|区别|对比|比较|difference|compare|options?|alternatives?|approaches?|methods?)", RegexOption.IGNORE_CASE)
            .containsMatchIn(question)
    }

    private fun detectPronounAmbiguity(
        signals: QuestionSignals,
        history: List<InterviewTurn>,
        previousState: ConversationTopicState?,
    ): List<String>? {
        if (signals.ordinalIndex != null) return null
        if (!signals.barePronoun && !signals.demonstrative) return null
        // Explicit noun phrases like "这个方案/这种方式/刚才那个问题" are specific enough when
        // the last turn has a single focus. Bare pronouns after a turn that explicitly listed
        // multiple options are ambiguous.
        val last = history.lastOrNull() ?: return null
        // Only an immediately preceding turn that explicitly enumerated multiple options makes a
        // bare pronoun ambiguous. Accumulated topic approaches must not block ordinary follow-ups.
        val options = extractOrderedOptions(cleanQuestion(last.question), last.answer).distinct()
        if (options.size < 2) return null
        // A follow-up that names the specific object (e.g. "那第二种呢") is handled by ordinal
        // resolution before this point; if the question itself names one of the options, it is
        // not ambiguous.
        val named = options.filter { option -> signals.clean.contains(option, ignoreCase = true) }
        if (named.size == 1) return null
        return options
    }

    private fun resolveAmbiguousReference(
        input: ConversationContextInput,
        clean: String,
        signals: QuestionSignals,
        history: List<InterviewTurn>,
        previousState: ConversationTopicState?,
        candidates: List<AmbiguousCandidate>,
        lastTurn: InterviewTurn?,
        queueParents: List<String> = emptyList(),
    ): ResolvedQuestionContext {
        val root = previousState?.rootQuestion?.takeIf { it.isNotBlank() }
            ?: lastTurn?.let { cleanQuestion(it.question) }.orEmpty()
        val focus = previousState?.currentFocus?.takeIf { it.isNotBlank() }
            ?: lastTurn?.let { cleanQuestion(it.question) }.orEmpty()
        val candidateLabels = candidates.map { sanitizeContextValue(it.label, 160) }.filter { it.isNotBlank() }.distinct().take(5)
        val candidateTurnIds = candidates.mapNotNull { it.turnId?.takeIf(String::isNotBlank) }.distinct()
        val referencedIds = (history.takeLast(3).map { it.id }.filter { it.isNotBlank() } + candidateTurnIds)
            .distinct()
        val candidateTurns = history.filter { it.id in candidateTurnIds }.takeLast(5)
        val resolvedQuestion = clean
        val note = "The referent is ambiguous across multiple candidate contexts. Do not guess a single object; keep the original question, use the candidate contexts, and give a brief conditional answer or a short clarification if it remains unclear."
        val context = renderPromptContext(
            relation = QuestionRelation.UNCERTAIN,
            confidence = 0.35f,
            root = root,
            focus = focus,
            constraints = previousState?.confirmedConstraints.orEmpty(),
            excluded = emptyList(),
            candidateActual = lastTurn?.let { reliableCandidateActualAnswer(it) }.orEmpty(),
            aiSuggested = lastTurn?.answer.orEmpty(),
            resolvedQuestion = resolvedQuestion,
            relevantTurns = if (candidateTurns.isNotEmpty()) candidateTurns else history.takeLast(3),
            recentWindowIds = recentWindowIds(history),
            allHistory = history,
            entities = previousState?.keyEntities.orEmpty(),
            approaches = previousState?.discussedApproaches.orEmpty(),
            note = note,
            ambiguousCandidates = candidateLabels,
            noHistory = history.isEmpty(),
            selectedTurnId = lastTurn?.id?.takeIf { it.isNotBlank() },
        )
        val entities = mergeEntities(previousState?.keyEntities.orEmpty(), extractNamedEntities(clean), candidateLabels.flatMap { extractNamedEntities(it) })
        val topicState = ConversationTopicState(
            sessionId = input.sessionId,
            rootQuestion = root.ifBlank { clean },
            currentFocus = focus.ifBlank { clean },
            keyEntities = entities,
            discussedApproaches = previousState?.discussedApproaches.orEmpty(),
            confirmedConstraints = previousState?.confirmedConstraints.orEmpty(),
            referencedTurnIds = referencedIds,
            sourceTurnIds = mergeSourceTurnIds(previousState, referencedIds + candidateTurnIds),
            rootTurnId = previousState?.rootTurnId ?: candidateTurnIds.lastOrNull() ?: lastTurn?.id,
            candidateConfirmedPoints = previousState?.candidateConfirmedPoints.orEmpty(),
            lastTurnId = history.lastOrNull()?.id?.takeIf { it.isNotBlank() },
        )
        val localQuery = sanitizeContextValue(
            (listOf(clean) + candidateLabels.take(3) + entities.take(4)).distinct().joinToString(" "),
            MAX_RETRIEVAL_QUERY_CHARS,
        )
        return ResolvedQuestionContext(
            sessionId = input.sessionId,
            originalQuestion = clean,
            resolvedQuestion = resolvedQuestion,
            relation = QuestionRelation.UNCERTAIN,
            topicRoot = root.ifBlank { null },
            currentFocus = focus.ifBlank { null },
            referencedTurnIds = referencedIds,
            retrievalQuery = localQuery,
            promptContext = context,
            confidence = 0.35f,
            topicState = topicState,
            authorizationTurnIds = authorizationTurnIds(history, referencedIds, topicState),
            referencedCandidateActualAnswer = lastTurn?.let { reliableCandidateActualAnswer(it) }.orEmpty(),
            referencedAiSuggestedAnswer = sanitizeContextValue(lastTurn?.answer.orEmpty(), MAX_CONTEXT_VALUE_CHARS),
            ambiguous = true,
            confirmedConstraints = previousState?.confirmedConstraints.orEmpty(),
            keyEntities = entities,
            localRetrievalQuery = localQuery,
            remoteRetrievalQuery = buildRemoteRetrievalQuery(clean, null, QuestionRelation.UNCERTAIN),
            selectedTurnId = lastTurn?.id?.takeIf { it.isNotBlank() },
        )
    }

    private fun resolveUncertainNoHistory(
        input: ConversationContextInput,
        clean: String,
        signals: QuestionSignals,
    ): ResolvedQuestionContext {
        val note = "No authorized previous context is available for this context-dependent question. Do not invent or assume prior topics, entities or project facts; either answer conditionally or ask a brief clarification."
        val context = renderPromptContext(
            relation = QuestionRelation.UNCERTAIN,
            confidence = 0.25f,
            root = "",
            focus = "",
            constraints = emptyList(),
            excluded = emptyList(),
            candidateActual = "",
            aiSuggested = "",
            resolvedQuestion = clean,
            relevantTurns = emptyList(),
            recentWindowIds = emptySet(),
            allHistory = emptyList(),
            entities = signals.namedEntities,
            approaches = emptyList(),
            note = note,
            ambiguousCandidates = emptyList(),
            noHistory = true,
        )
        val topicState = ConversationTopicState(
            sessionId = input.sessionId,
            rootQuestion = clean,
            currentFocus = clean,
            keyEntities = signals.namedEntities.take(MAX_ENTITY_COUNT),
            confirmedConstraints = emptyList(),
        )
        return ResolvedQuestionContext(
            sessionId = input.sessionId,
            originalQuestion = clean,
            resolvedQuestion = clean,
            relation = QuestionRelation.UNCERTAIN,
            topicRoot = null,
            currentFocus = null,
            referencedTurnIds = emptyList(),
            retrievalQuery = sanitizeContextValue(clean, MAX_RETRIEVAL_QUERY_CHARS),
            promptContext = context,
            confidence = 0.25f,
            topicState = topicState,
            authorizationTurnIds = emptySet(),
            ambiguous = true,
            keyEntities = signals.namedEntities.take(MAX_ENTITY_COUNT),
            localRetrievalQuery = sanitizeContextValue(clean, MAX_RETRIEVAL_QUERY_CHARS),
            remoteRetrievalQuery = sanitizeContextValue(stripSpokenBackground(clean), MAX_RETRIEVAL_QUERY_CHARS),
        )
    }

    private fun newTopicResolution(
        input: ConversationContextInput,
        clean: String,
        signals: QuestionSignals,
        confidence: Float,
    ): ResolvedQuestionContext {
        val entities = extractNamedEntities(clean).take(MAX_ENTITY_COUNT)
        val constraints = extractExplicitConstraints(clean)
        val resolvedQuestion = clean
        val context = renderPromptContext(
            relation = QuestionRelation.NEW_TOPIC,
            confidence = confidence,
            root = clean,
            focus = clean,
            constraints = constraints,
            excluded = emptyList(),
            candidateActual = "",
            aiSuggested = "",
            resolvedQuestion = resolvedQuestion,
            relevantTurns = emptyList(),
            recentWindowIds = emptySet(),
            allHistory = emptyList(),
            entities = entities,
            approaches = emptyList(),
            note = "The interviewer switched to a new topic. Ignore unrelated earlier topics and answer the current question independently.",
            ambiguousCandidates = emptyList(),
            noHistory = false,
        )
        val topicState = ConversationTopicState(
            sessionId = input.sessionId,
            rootQuestion = sanitizeContextValue(clean, MAX_TOPIC_ROOT_CHARS),
            currentFocus = sanitizeContextValue(clean, MAX_FOCUS_CHARS),
            keyEntities = entities,
            confirmedConstraints = constraints,
        )
        return ResolvedQuestionContext(
            sessionId = input.sessionId,
            originalQuestion = clean,
            resolvedQuestion = resolvedQuestion,
            relation = QuestionRelation.NEW_TOPIC,
            topicRoot = sanitizeContextValue(clean, MAX_TOPIC_ROOT_CHARS),
            currentFocus = sanitizeContextValue(clean, MAX_FOCUS_CHARS),
            referencedTurnIds = emptyList(),
            retrievalQuery = sanitizeContextValue(clean, MAX_RETRIEVAL_QUERY_CHARS),
            promptContext = context,
            confidence = confidence,
            topicState = topicState,
            authorizationTurnIds = emptySet(),
            isFollowUp = false,
            ambiguous = false,
            confirmedConstraints = constraints,
            keyEntities = entities,
            localRetrievalQuery = sanitizeContextValue(clean, MAX_RETRIEVAL_QUERY_CHARS),
            remoteRetrievalQuery = sanitizeContextValue(stripSpokenBackground(clean), MAX_RETRIEVAL_QUERY_CHARS),
        )
    }

    /**
     * Validates and parses the queued parent question context (e.g. "A -> B"). The context is only
     * trusted when its bound metadata (session, queued question id, revision) matches the current
     * request; stale contexts from a stopped/requeued/other question are dropped. Local-knowledge
     * blocks are stripped and duplicates of already-authorized/pending turns are removed later.
     */
    private fun parseInheritedQueueQuestions(
        input: ConversationContextInput,
        clean: String,
    ): List<String> {
        val meta = input.inheritedQueueContextMeta
        val raw = if (meta != null) {
            if (meta.text.isBlank()) return emptyList()
            if (meta.sessionId.isBlank() || meta.sessionId != input.sessionId) return emptyList()
            if (meta.questionId != null && input.currentQuestionId != null && meta.questionId != input.currentQuestionId) return emptyList()
            if (meta.revision > 0 && input.currentQuestionRevision > 0 && meta.revision != input.currentQuestionRevision) return emptyList()
            meta.text
        } else {
            input.inheritedQueueContext
        }
        if (raw.isBlank()) return emptyList()
        return raw.split(" -> ")
            .flatMap { piece -> piece.split("\n") }
            .map { piece -> cleanQuestion(piece) }
            .filter { it.isNotBlank() && !it.equals(clean, ignoreCase = true) }
            .distinct()
            .takeLast(3)
    }

    /**
     * Independent concept/definition question ("什么是内存屏障？", "What is a memory barrier?").
     * It introduces its own subject and starts a new topic even if a generic term overlaps the
     * active topic; if the subject is already the active topic/focus it stays a clarification.
     */
    private fun isIndependentConceptQuestion(
        clean: String,
        signals: QuestionSignals,
        previousState: ConversationTopicState?,
        lastTurn: InterviewTurn?,
        queueParents: List<String>,
    ): Boolean {
        if (signals.demonstrative || signals.backReference || signals.ordinalIndex != null) return false
        if (signals.continuationPrefix && clean.length <= 8) return false
        val subject = when {
            conceptQuestionZh.matches(clean) -> conceptQuestionZh.find(clean)?.groupValues?.getOrNull(1).orEmpty()
            conceptQuestionZhSuffix.matches(clean) -> {
                val suffixSubject = conceptQuestionZhSuffix.find(clean)?.groupValues?.getOrNull(1).orEmpty().trim()
                val looksTechnical = Regex("^[A-Za-z][A-Za-z0-9+#.\\- ]{0,24}$").matches(suffixSubject)
                val looksShortNoun = suffixSubject.length in 2..8 && suffixSubject.none { it in "的了" } &&
                    !Regex("(原因|结果|区别|作用|规划|困难|方案|优点|缺点|问题|步骤|流程|目标|计划|想法|意思|定义|原理|机制)").containsMatchIn(suffixSubject)
                if (looksTechnical || looksShortNoun) suffixSubject else ""
            }
            conceptQuestionEn.matches(clean) -> conceptQuestionEn.find(clean)?.groupValues?.getOrNull(1).orEmpty()
            else -> ""
        }.trim().trimEnd('？', '?', '。', '!', '！')
        if (subject.isBlank() || subject.length > 30) return false
        if (subject.any { it in "这个那个它它们这些那些刚才前面上述这种那种该此" }) return false
        if (Regex("^(?:为什么|为何|怎么|如何|具体|展开|详细)").containsMatchIn(subject)) return false
        val activeText = listOfNotNull(previousState?.rootQuestion, previousState?.currentFocus, lastTurn?.question)
            .joinToString(" ") + " " + queueParents.joinToString(" ")
        if (activeText.contains(subject, ignoreCase = true)) return false
        return true
    }

    private fun resolveFollowUp(
        input: ConversationContextInput,
        clean: String,
        signals: QuestionSignals,
        history: List<InterviewTurn>,
        previousState: ConversationTopicState?,
        target: InterviewTurn?,
        relation: QuestionRelation,
        resolvedEntity: String?,
        confidence: Float,
        queueParents: List<String> = emptyList(),
    ): ResolvedQuestionContext {
        if (target == null) return resolveUncertainNoHistory(input, clean, signals)
        val candidateActual = reliableCandidateActualAnswer(target)
        val aiSuggested = stripLocalKnowledgeReferenceBlocks(target.answer)
        val targetQuestion = cleanQuestion(target.question)
        val isPendingQuestion = target.answer.isBlank() && target.id == (input.pendingQuestionId ?: "pending-question")
        // A cross-turn follow-up that jumps to a turn from an earlier, unrelated topic must not
        // inherit the current topic's constraints/entities/approaches. A synthetic queued parent
        // question (empty id) is likewise a fresh root when it differs from the active topic.
        val queueRootQuestion = if (target.id.isBlank() && queueParents.isNotEmpty()) {
            cleanQuestion(queueParents.first())
        } else {
            null
        }
        val sameTopic = previousState != null && target.id.isNotBlank() && (
            target.id == previousState.rootTurnId ||
                target.id in previousState.sourceTurnIds ||
                target.id in previousState.referencedTurnIds
            )
        val queueParentNewRoot = target.id.isBlank() &&
            previousState != null &&
            !previousState.rootQuestion.equals(targetQuestion, ignoreCase = true) &&
            !previousState.rootQuestion.equals(queueRootQuestion, ignoreCase = true)
        val crossTopicReset = queueParentNewRoot || (relation == QuestionRelation.CROSS_TURN_FOLLOW_UP &&
            previousState != null && !sameTopic && target.id.isNotBlank())
        val previousRoot = previousState?.rootQuestion?.takeIf { it.isNotBlank() }
        val root = when (relation) {
            QuestionRelation.CROSS_TURN_FOLLOW_UP -> {
                if (crossTopicReset) targetQuestion
                else if (previousRoot != null && sameTopic) previousRoot
                else targetQuestion
            }
            else -> if (crossTopicReset) targetQuestion
            else if (target.id.isBlank() && !queueRootQuestion.isNullOrBlank()) previousRoot ?: queueRootQuestion
            else previousRoot ?: targetQuestion
        }
        val pureFollowUpCue = requiresPriorContextWithoutHistory(signals) ||
            (signals.followUpCue && signals.namedEntities.isEmpty() && signals.clean.length <= 20) ||
            (signals.clean.length <= 8 && (signals.questionLike || signals.followUpCue)) ||
            (signals.continuationPrefix && signals.clean.length <= 10)
        val concreteIssueFocus = if (
            pureFollowUpCue &&
            (signals.conditional || Regex("(失败|超时|宕机|挂了|积压|冲突|重复|抖动|异常)").containsMatchIn(clean))
        ) deriveFollowUpFocus(clean) else ""
        val targetFocus = when {
            candidateActual.isNotBlank() -> deriveCandidateFocus(candidateActual, targetQuestion)
            isPendingQuestion -> targetQuestion
            crossTopicReset -> sanitizeContextValue(clean, MAX_FOCUS_CHARS)
            relation == QuestionRelation.CROSS_TURN_FOLLOW_UP -> sanitizeContextValue(clean, MAX_FOCUS_CHARS)
            concreteIssueFocus.isNotBlank() -> concreteIssueFocus
            pureFollowUpCue && previousState?.currentFocus?.isNotBlank() == true -> previousState.currentFocus
            pureFollowUpCue -> targetQuestion
            else -> sanitizeContextValue(clean, MAX_FOCUS_CHARS)
        }
        val baseFocus = resolvedEntity?.takeIf { it.isNotBlank() } ?: targetFocus
        val constraints = LinkedHashSet<String>()
        if (!crossTopicReset) previousState?.confirmedConstraints?.forEach { constraints += it }
        constraints += extractExplicitConstraints(clean)
        val excluded = extractExclusions(clean)
        val candidatePoints = if (candidateActual.isNotBlank()) {
            extractCandidateConfirmedPoints(candidateActual).ifEmpty { listOf(sanitizeContextValue(candidateActual, 160)) }
        } else emptyList()
        val mergedCandidatePoints = if (crossTopicReset) candidatePoints.take(6)
        else mergeStrings(previousState?.candidateConfirmedPoints.orEmpty(), candidatePoints, max = 6)
        val discussed = if (crossTopicReset) {
            mergeApproaches(
                extractDiscussedApproaches(target.answer),
                extractDiscussedApproaches(candidateActual),
            ).filterNot { approach -> isExcluded(approach, excluded) }
        } else {
            mergeApproaches(
                if (relation == QuestionRelation.CROSS_TURN_FOLLOW_UP) {
                    extractDiscussedApproaches(target.answer).ifEmpty { extractDiscussedApproaches(candidateActual) }
                } else {
                    previousState?.discussedApproaches.orEmpty() + extractDiscussedApproaches(candidateActual.ifBlank { aiSuggested })
                },
                extractDiscussedApproaches(target.answer),
                extractDiscussedApproaches(candidateActual),
            ).filterNot { approach -> isExcluded(approach, excluded) }
        }
        val entities = mergeEntities(
            if (crossTopicReset) emptyList()
            else if (relation == QuestionRelation.CROSS_TURN_FOLLOW_UP) {
                previousState?.keyEntities.orEmpty() + extractNamedEntities(targetQuestion)
            } else previousState?.keyEntities.orEmpty(),
            signals.namedEntities,
            extractNamedEntities(baseFocus),
            extractNamedEntities(candidateActual),
        ).filterNot { entity -> isExcluded(entity, excluded) }
        val constraintsList = constraints.toList().take(MAX_CONSTRAINT_COUNT)
        val resolvedQuestion = buildResolvedQuestion(clean, root, baseFocus, resolvedEntity, relation)
        val referencedIds = listOf(target.id).filter { it.isNotBlank() }
        val topicState = ConversationTopicState(
            sessionId = input.sessionId,
            rootQuestion = root,
            currentFocus = sanitizeContextValue(baseFocus, MAX_FOCUS_CHARS),
            keyEntities = entities,
            discussedApproaches = discussed,
            confirmedConstraints = constraintsList,
            referencedTurnIds = referencedIds,
            sourceTurnIds = when {
                crossTopicReset -> referencedIds
                relation == QuestionRelation.CROSS_TURN_FOLLOW_UP ->
                    (mergeSourceTurnIds(previousState, referencedIds) + listOfNotNull(previousState?.rootTurnId)).distinct()
                else -> mergeSourceTurnIds(previousState, referencedIds)
            },
            rootTurnId = when {
                crossTopicReset -> target.id.takeIf { it.isNotBlank() }
                relation == QuestionRelation.CROSS_TURN_FOLLOW_UP -> target.id.takeIf { it.isNotBlank() } ?: previousState?.rootTurnId
                else -> previousState?.rootTurnId ?: target.id.takeIf { it.isNotBlank() }
            },
            candidateConfirmedPoints = mergedCandidatePoints,
            lastTurnId = history.lastOrNull()?.id?.takeIf { it.isNotBlank() },
        )
        val relevantTurns = if (relation == QuestionRelation.CROSS_TURN_FOLLOW_UP) listOf(target) else emptyList()
        val note = when (relation) {
            QuestionRelation.CLARIFICATION -> "The interviewer is asking for clarification of the current focus. Explain that object briefly in the current topic context."
            QuestionRelation.CROSS_TURN_FOLLOW_UP -> "The current question refers back to an earlier turn, not necessarily the immediately preceding one. Use the referenced turn; do not mechanically bind the question to the latest turn."
            else -> "The current question is a follow-up that relies on prior context. Answer the new part directly without repeating background already covered. Do not assume every question refers to the immediately preceding turn."
        }
        val context = renderPromptContext(
            relation = relation,
            confidence = confidence,
            root = root,
            focus = baseFocus,
            constraints = constraintsList,
            excluded = excluded,
            candidateActual = candidateActual,
            aiSuggested = if (isPendingQuestion) "" else aiSuggested,
            resolvedQuestion = resolvedQuestion,
            relevantTurns = relevantTurns,
            recentWindowIds = recentWindowIds(history),
            allHistory = history,
            entities = entities,
            approaches = discussed,
            note = note + if (isPendingQuestion) " The immediately preceding answer was still streaming when this question arrived; its partial output is not a completed or confirmed answer and must not be treated as a candidate fact." else "",
            ambiguousCandidates = emptyList(),
            noHistory = false,
            selectedTurnId = target.id.takeIf { it.isNotBlank() },
            queuedParentQuestions = history
                .filter { it.id.isBlank() && it.question.isNotBlank() }
                .map { cleanQuestion(it.question) }
                .filter { it.isNotBlank() && !it.equals(clean, ignoreCase = true) }
                .distinctBy { it.lowercase(Locale.ROOT) },
        )
        val query = buildRetrievalQuery(
            relation = relation,
            clean = clean,
            root = root,
            focus = baseFocus,
            resolvedEntity = resolvedEntity,
            entities = entities,
            approaches = discussed,
            constraints = constraintsList,
            excluded = excluded,
            contextExcerpt = sanitizeContextValue(
                stripLocalKnowledgeReferenceBlocks(if (candidateActual.isNotBlank()) candidateActual else aiSuggested),
                80,
            ),
        )
        return ResolvedQuestionContext(
            sessionId = input.sessionId,
            originalQuestion = clean,
            resolvedQuestion = resolvedQuestion,
            relation = relation,
            topicRoot = root,
            currentFocus = baseFocus,
            referencedTurnIds = referencedIds,
            retrievalQuery = query,
            promptContext = context,
            confidence = confidence,
            topicState = topicState,
            authorizationTurnIds = authorizationTurnIds(history, referencedIds, topicState),
            referencedCandidateActualAnswer = candidateActual,
            referencedAiSuggestedAnswer = sanitizeContextValue(aiSuggested, MAX_CONTEXT_VALUE_CHARS),
            excludedApproaches = excluded,
            confirmedConstraints = constraintsList,
            resolvedEntity = resolvedEntity,
            keyEntities = entities,
            localRetrievalQuery = query,
            remoteRetrievalQuery = buildRemoteRetrievalQuery(clean, safeRemoteTopicRoot(root, history, clean), relation),
            selectedTurnId = target.id.takeIf { it.isNotBlank() },
        )
    }

    private fun deriveFollowUpFocus(clean: String): String {
        val stripped = clean.trim().trimEnd('？', '?', '。', '！', '!', '，', ',')
            .removePrefix("那").removePrefix("那么")
            .removePrefix("如果").removePrefix("要是").removePrefix("假设").removePrefix("万一")
            .trim()
        val cleaned = Regex("(?:的话)?(?:怎么办|怎么处理|怎么解决|如何解决|如何做|怎么保证|怎么配置|怎么设置|有什么缺点|有什么优点|有哪些|是什么|呢|吗)$")
            .replace(stripped, "")
            .trim()
            .removeSuffix("了")
            .trim()
        return sanitizeContextValue(cleaned, 120)
    }

    private fun safeRemoteTopicRoot(root: String?, history: List<InterviewTurn>, clean: String): String? {
        val candidate = root?.let { sanitizeContextValue(stripSpokenBackground(it), 140) }?.takeIf { it.isNotBlank() } ?: return null
        if (candidate.equals(clean, ignoreCase = true) || clean.contains(candidate, ignoreCase = true)) return null
        val fromInterviewerQuestion = history.any { turn ->
            val q = cleanQuestion(turn.question)
            q.isNotBlank() && (q.equals(candidate, ignoreCase = true) || q.contains(candidate, ignoreCase = true))
        }
        return if (fromInterviewerQuestion) candidate else null
    }

    private fun buildRemoteRetrievalQuery(clean: String, safeRoot: String?, relation: QuestionRelation): String {
        val parts = LinkedHashSet<String>()
        val safeClean = sanitizeContextValue(stripSpokenBackground(clean), 200)
        if (safeClean.isNotBlank()) parts += safeClean
        if (relation != QuestionRelation.NEW_TOPIC && !safeRoot.isNullOrBlank()) {
            val root = sanitizeContextValue(safeRoot, 140)
            if (root.isNotBlank() && !safeClean.contains(root, ignoreCase = true)) parts += root
        }
        return sanitizeContextValue(parts.joinToString(" "), MAX_RETRIEVAL_QUERY_CHARS)
    }

    private fun emptyResolution(input: ConversationContextInput, clean: String): ResolvedQuestionContext {
        val state = ConversationTopicState(
            sessionId = input.sessionId,
            rootQuestion = clean,
            currentFocus = clean,
        )
        return ResolvedQuestionContext(
            sessionId = input.sessionId,
            originalQuestion = clean,
            resolvedQuestion = clean,
            relation = QuestionRelation.UNCERTAIN,
            topicRoot = null,
            currentFocus = null,
            referencedTurnIds = emptyList(),
            retrievalQuery = "",
            promptContext = "",
            confidence = 0f,
            topicState = state,
            ambiguous = true,
        )
    }

    private fun buildResolvedQuestion(
        clean: String,
        root: String,
        focus: String,
        resolvedEntity: String?,
        relation: QuestionRelation,
    ): String {
        if (clean.isBlank()) return ""
        // Preserve the original wording; only prefix bounded local context for internal use.
        val safeClean = sanitizeContextValue(clean, 260)
        val safeRoot = sanitizeContextValue(root, 160)
        val safeFocus = sanitizeContextValue(focus, 160)
        val entity = resolvedEntity?.takeIf { it.isNotBlank() }?.let { sanitizeContextValue(it, 120) }
        return when {
            relation == QuestionRelation.NEW_TOPIC -> safeClean
            relation == QuestionRelation.UNCERTAIN -> safeClean
            entity != null && !safeClean.contains(entity, ignoreCase = true) ->
                "围绕「$entity」（当前话题：$safeRoot）回答：$safeClean"
            relation == QuestionRelation.CORRECTION ->
                "在话题「$safeRoot」下，按最新纠正/限制（焦点：$safeFocus）回答：$safeClean"
            relation == QuestionRelation.CLARIFICATION ->
                "在当前话题「$safeRoot」下，澄清「$safeFocus」：$safeClean"
            else ->
                "在当前话题「$safeRoot」下，围绕「$safeFocus」回答：$safeClean"
        }
    }

    private fun buildRetrievalQuery(
        relation: QuestionRelation,
        clean: String,
        root: String,
        focus: String,
        resolvedEntity: String?,
        entities: List<String>,
        approaches: List<String>,
        constraints: List<String>,
        excluded: List<String>,
        contextExcerpt: String = "",
    ): String {
        val parts = LinkedHashSet<String>()
        parts += sanitizeContextValue(clean, 180)
        if (relation == QuestionRelation.CORRECTION) {
            parts += sanitizeContextValue(focus, 120)
            constraints.take(3).forEach { parts += sanitizeContextValue(it, 80) }
        } else {
            resolvedEntity?.takeIf { it.isNotBlank() }?.let { parts += sanitizeContextValue(it, 100) }
            if (root.isNotBlank() && !clean.contains(root, ignoreCase = true)) parts += sanitizeContextValue(root, 140)
            if (focus.isNotBlank() && !clean.contains(focus, ignoreCase = true) && !root.contains(focus, ignoreCase = true)) {
                parts += sanitizeContextValue(focus, 140)
            }
            if (contextExcerpt.isNotBlank() && parts.none { it.contains(contextExcerpt, ignoreCase = true) }) {
                parts += sanitizeContextValue(contextExcerpt, 100)
            }
            entities.take(8).forEach { entity -> parts += sanitizeContextValue(entity, 60) }
            approaches.take(5).forEach { approach -> parts += sanitizeContextValue(approach, 90) }
            constraints.take(3).forEach { parts += sanitizeContextValue(it, 80) }
        }
        val excludedList = excluded.filter { it.isNotBlank() }
        val filtered = parts.filter { part ->
            part.isNotBlank() && excludedList.none { ex ->
                part.equals(ex, ignoreCase = true) || (part.length <= ex.length + 4 && part.contains(ex, ignoreCase = true))
            }
        }
        return sanitizeContextValue(filtered.distinct().joinToString(" "), MAX_RETRIEVAL_QUERY_CHARS)
    }

    private fun renderPromptContext(
        relation: QuestionRelation,
        confidence: Float,
        root: String,
        focus: String,
        constraints: List<String>,
        excluded: List<String>,
        candidateActual: String,
        aiSuggested: String,
        resolvedQuestion: String,
        relevantTurns: List<InterviewTurn>,
        recentWindowIds: Set<String>,
        allHistory: List<InterviewTurn>,
        entities: List<String>,
        approaches: List<String>,
        note: String,
        ambiguousCandidates: List<String>,
        noHistory: Boolean,
        selectedTurnId: String? = null,
        queuedParentQuestions: List<String> = emptyList(),
    ): String {
        val safeRoot = sanitizeContextValue(root, MAX_TOPIC_ROOT_CHARS)
        val safeFocus = sanitizeContextValue(focus, MAX_FOCUS_CHARS)
        val safeResolved = sanitizeContextValue(resolvedQuestion, 420)
        val safeCandidateActual = sanitizeContextValue(candidateActual, MAX_CONTEXT_VALUE_CHARS)
        val safeAiSuggested = sanitizeContextValue(aiSuggested, MAX_CONTEXT_VALUE_CHARS)
        val outsideTurns = relevantTurns.filter { it.id !in recentWindowIds && it.id.isNotBlank() }
        val selectedTurnOutsideWindow = selectedTurnId != null && selectedTurnId.isNotBlank() && selectedTurnId !in recentWindowIds &&
            outsideTurns.any { it.id == selectedTurnId }
        return buildString {
            append("<conversation_context>\n")
            append("  <relation>").append(relation.name).append("</relation>\n")
            append("  <confidence>").append(String.format(Locale.US, "%.2f", confidence)).append("</confidence>\n")
            if (safeRoot.isNotBlank()) append("  <topic_root>").append(safeRoot).append("</topic_root>\n")
            if (safeFocus.isNotBlank()) append("  <current_focus>").append(safeFocus).append("</current_focus>\n")
            if (constraints.isNotEmpty()) {
                append("  <confirmed_constraints>")
                append(constraints.take(MAX_CONSTRAINT_COUNT).joinToString(" | ") { sanitizeContextValue(it, 180) })
                append("</confirmed_constraints>\n")
            }
            if (excluded.isNotEmpty()) {
                append("  <excluded_or_negated>")
                append(excluded.joinToString(" | ") { sanitizeContextValue(it, 120) })
                append("</excluded_or_negated>\n")
            }
            if (safeCandidateActual.isNotBlank()) {
                when {
                    selectedTurnOutsideWindow -> append("  <candidate_actual_answer>Candidate-confirmed actual answer is rendered with explicit role labels in relevant_previous_turns above.</candidate_actual_answer>\n")
                    else -> {
                        append("  <candidate_actual_answer>Candidate-confirmed actual answer: ")
                        append(safeCandidateActual).append("</candidate_actual_answer>\n")
                    }
                }
            } else {
                append("  <candidate_actual_answer>Not reliably captured. Never treat AI suggestions as the candidate's actual words or confirmed experience.</candidate_actual_answer>\n")
            }
            if (safeAiSuggested.isNotBlank()) {
                when {
                    selectedTurnOutsideWindow -> append("  <ai_suggested_answer>AI-generated previous reference is rendered with explicit role labels in relevant_previous_turns above (NOT the candidate's actual words).</ai_suggested_answer>\n")
                    else -> {
                        append("  <ai_suggested_answer>AI-generated previous reference (NOT the candidate's actual words; for understanding the discussion direction only): ")
                        append(safeAiSuggested).append("</ai_suggested_answer>\n")
                    }
                }
            }
            if (entities.isNotEmpty()) {
                append("  <key_entities>")
                append(entities.take(MAX_ENTITY_COUNT).joinToString(", ") { sanitizeContextValue(it, 80) })
                append("</key_entities>\n")
            }
            if (approaches.isNotEmpty()) {
                append("  <discussed_approaches>")
                append(approaches.take(MAX_APPROACH_COUNT).joinToString(" | ") { sanitizeContextValue(it, 120) })
                append("</discussed_approaches>\n")
            }
            if (queuedParentQuestions.isNotEmpty()) {
                append("  <queued_parent_questions>\n")
                queuedParentQuestions.distinctBy { it.trim().lowercase(Locale.ROOT) }.takeLast(3).forEach { q ->
                    append("    Interviewer queued question: ").append(sanitizeContextValue(q, 300)).append('\n')
                }
                append("  </queued_parent_questions>\n")
            }
            if (ambiguousCandidates.isNotEmpty()) {
                append("  <ambiguous_candidates>")
                append(ambiguousCandidates.joinToString(" | ") { sanitizeContextValue(it, 140) })
                append("</ambiguous_candidates>\n")
            }
            if (outsideTurns.isNotEmpty()) {
                append("  <relevant_previous_turns>\n")
                outsideTurns.takeLast(3).forEach { turn ->
                    val q = sanitizeContextValue(cleanQuestion(turn.question), 300)
                    append("    <turn id=\"").append(sanitizeAttribute(turn.id)).append("\" role=\"INTERVIEWER_QUESTION\">")
                    append("Interviewer question: ").append(q)
                    append("</turn>\n")
                    val actual = reliableCandidateActualAnswer(turn)
                    if (actual.isNotBlank()) {
                        append("    <turn id=\"").append(sanitizeAttribute(turn.id)).append("\" role=\"CANDIDATE_ACTUAL_ANSWER\">")
                        append("Candidate actual answer: ").append(sanitizeContextValue(actual, 300))
                        append("</turn>\n")
                    }
                    val ai = sanitizeContextValue(stripLocalKnowledgeReferenceBlocks(turn.answer), 300)
                    if (ai.isNotBlank()) {
                        append("    <turn id=\"").append(sanitizeAttribute(turn.id)).append("\" role=\"AI_SUGGESTED_ANSWER\">")
                        append("AI suggested reference answer (not the candidate's actual words): ").append(ai)
                        append("</turn>\n")
                    }
                }
                append("  </relevant_previous_turns>\n")
            } else if (relevantTurns.any { it.id in recentWindowIds }) {
                append("  <relevant_previous_turns>Referenced turns are rendered with explicit role labels in previous_turns below.</relevant_previous_turns>\n")
            }
            append("  <resolved_question>").append(safeResolved).append("</resolved_question>\n")
            if (note.isNotBlank()) append("  <context_note>").append(sanitizeContextValue(note, 360)).append("</context_note>\n")
            if (noHistory) append("  <history_available>false</history_available>\n")
            append("</conversation_context>")
        }
    }

    private fun reliableCandidateActualAnswer(turn: InterviewTurn): String {
        if (!turn.knowledgeProvenanceComplete) return ""
        val actual = turn.candidateActualAnswer.trim()
        if (actual.isBlank()) return ""
        if (turn.candidateAnswerSource !in reliableCandidateSources) return ""
        return stripLocalKnowledgeReferenceBlocks(actual)
    }

    private fun deriveCandidateFocus(candidateActual: String, fallbackQuestion: String): String {
        val entities = extractNamedEntities(candidateActual)
        if (entities.isNotEmpty()) return entities.take(3).joinToString("、")
        val approaches = extractDiscussedApproaches(candidateActual)
        if (approaches.isNotEmpty()) return approaches.first()
        val cleaned = sanitizeContextValue(candidateActual, 160)
        return cleaned.ifBlank { fallbackQuestion }
    }

    private fun extractCandidateConfirmedPoints(actualAnswer: String): List<String> {
        val text = sanitizeContextValue(actualAnswer, 300)
        if (text.isBlank()) return emptyList()
        val sentences = text.split(Regex("[。！？!?\\n]")).map(String::trim).filter { it.length >= 4 }
        val points = LinkedHashSet<String>()
        sentences.take(3).forEach { sentence ->
            val approach = extractDiscussedApproaches(sentence)
            if (approach.isNotEmpty()) points += approach.take(3)
            else points += sentence.take(120)
        }
        return points.take(4)
    }

    private fun extractExplicitConstraints(text: String): List<String> {
        val constraints = LinkedHashSet<String>()
        Regex("(?:先)?不考虑\\s*([^，。；,.;？?]+)").findAll(text).forEach { constraints += "先不考虑 ${it.groupValues[1].trim()}" }
        Regex("(?:如果)?(?:不允许|不能|不可|禁止|不用|不要)(?:使用|用|考虑)?\\s*([^，。；,.;？?]+)").findAll(text).forEach {
            val value = it.groupValues[1].trim().removeSuffix("呢").trim()
            if (value.isNotBlank() && value.length <= 40) constraints += "不允许使用 $value"
        }
        Regex("\\b(?:without|can'?t use|cannot use|not allowed to use|excluding|exclude)\\s+([A-Za-z0-9+#.\\- ]{2,40})", RegexOption.IGNORE_CASE).findAll(text).forEach {
            constraints += "Excluded: ${it.groupValues[1].trim()}"
        }
        return constraints.take(MAX_CONSTRAINT_COUNT)
    }

    private fun extractExclusions(text: String): List<String> {
        val excluded = LinkedHashSet<String>()
        val notXButY = Regex("(?:我说的)?不是\\s*([^，。；,.;？?]+?)\\s*[，,]?\\s*(?:而是|是|应该是)\\s*([^，。；,.;？?]+)").find(text)
        if (notXButY != null) notXButY.groupValues[1].trim().takeIf { it.isNotBlank() }?.let { excluded += it }
        Regex("(?:先)?不考虑\\s*([^，。；,.;？?]+)").findAll(text).forEach { excluded += it.groupValues[1].trim() }
        Regex("(?:如果)?(?:不允许|不能|不可|禁止|不用|不要)(?:使用|用|考虑)?\\s*([^，。；,.;？?]+)").findAll(text).forEach {
            val value = it.groupValues[1].trim().removeSuffix("呢").trim()
            if (value.isNotBlank() && value.length <= 40) excluded += value
        }
        Regex("\\b(?:without|can'?t use|cannot use|not allowed to use|excluding|exclude)\\s+([A-Za-z0-9+#.\\- ]{2,40})", RegexOption.IGNORE_CASE).findAll(text).forEach {
            excluded += it.groupValues[1].trim()
        }
        return excluded.filter { it.isNotBlank() }.take(6)
    }

    private fun isExcluded(approach: String, excluded: List<String>): Boolean {
        if (approach.isBlank()) return false
        val normalized = approach.lowercase(Locale.ROOT)
        return excluded.any { ex ->
            val target = ex.lowercase(Locale.ROOT).trim()
            target.isNotBlank() && (normalized == target || normalized.contains(target) || target.contains(normalized))
        }
    }

    private fun extractOrderedOptions(question: String, answer: String): List<String> {
        // An ordinal follow-up question ("第一种有什么缺点？") must never be extracted as an option
        // definition; only the referenced answer/question that actually enumerated options counts.
        val questionIsOrdinalFollowUp = isOrdinalFollowUpQuestion(cleanQuestion(question))
        val combined = buildList {
            if (!questionIsOrdinalFollowUp) add(question)
            add(stripLocalKnowledgeReferenceBlocks(answer))
        }.filter { it.isNotBlank() }
        // 1. Explicit ordinal definitions ("第一种是 RDB", "second approach: AOF").
        val explicit = sortedMapOf<Int, String>()
        combined.forEach { text ->
            Regex("第([一二两三四五1-5])种(?:方式|方案|方法|思路)?(?:是|为|叫|：|:)?\\s*([A-Za-z][A-Za-z0-9+#.\\-]{1,20}|[\\u4e00-\\u9fa5]{2,10})").findAll(text).forEach { match ->
                val index = zhOrdinalMap[match.groupValues[1]]
                val value = match.groupValues[2].trim()
                if (index != null && value.isNotBlank() && value !in setOf("一种", "两种", "方式", "方案", "方法")) {
                    explicit.putIfAbsent(index, value)
                }
            }
            Regex("\\b(first|second|third|fourth|fifth)\\s+(?:one|option|approach|method|way|scheme)?\\s*(?:is|:|=)?\\s*([A-Za-z][A-Za-z0-9+#.\\-]{1,20})", RegexOption.IGNORE_CASE).findAll(text).forEach { match ->
                val index = when (match.groupValues[1].lowercase(Locale.ROOT)) {
                    "first" -> 0
                    "second" -> 1
                    "third" -> 2
                    "fourth" -> 3
                    "fifth" -> 4
                    else -> null
                }
                val value = match.groupValues[2].trim()
                if (index != null && value.isNotBlank() && value.lowercase(Locale.ROOT) !in englishStopWords) {
                    explicit.putIfAbsent(index, value)
                }
            }
        }
        if (explicit.isNotEmpty()) return explicit.values.toList()

        // 2. Explicit pair/list ("RDB 和 AOF", "Redis、Caffeine 和 Memcached") only when the
        // question itself is an option/comparison question; arbitrary prose "X and Y" in an
        // answer must not fabricate an option list (and false ambiguity).
        val questionOnly = stripLocalKnowledgeReferenceBlocks(question)
        val questionAsksOptions = Regex(
            "(哪些|哪几种|哪两种|几种|方案|方式|方法|区别|对比|比较|difference|compare|options?|alternatives?|approaches?|methods?)",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(questionOnly)
        if (questionAsksOptions) {
            val asciiPair = Regex("([A-Za-z][A-Za-z0-9+#.\\-]{1,20})\\s*(?:和|与|、|及|,|，|/|\\band\\b)\\s*([A-Za-z][A-Za-z0-9+#.\\-]{1,20})", RegexOption.IGNORE_CASE).find(questionOnly)
            if (asciiPair != null) {
                val first = asciiPair.groupValues[1].trim()
                val second = asciiPair.groupValues[2].trim()
                if (first.lowercase(Locale.ROOT) !in englishStopWords && second.lowercase(Locale.ROOT) !in englishStopWords) {
                    return listOf(first, second)
                }
            }
        }
        combined.forEach { text ->
            val listMatch = Regex("(?:包括|主要有|有|分为|分别是|两种|三种|几种|方案有|方式有|方法有|options?|approaches?|methods?)\\s*[:：]?\\s*([^。；;\\n]{2,80})", RegexOption.IGNORE_CASE).find(text)
            if (listMatch != null) {
                val segment = listMatch.groupValues[1].trim()
                val items = segment.split(Regex("、|，|,|/|\\s+and\\s+|\\s+or\\s+|\\s*和\\s*"))
                    .map { it.trim().removeSuffix("两种").removeSuffix("三种").removeSuffix("等").trim() }
                    .filter { it.length in 2..16 }
                val meaningful = items.filter { item ->
                    item.any { it.isLetter() } && !Regex("^(?:什么|哪些|怎么|如何|为什么|一种|两种|三种|方式|方案|方法)$").matches(item)
                }
                if (meaningful.size >= 2) return meaningful.take(5)
            }
        }
        return emptyList()
    }

    private fun extractDiscussedApproaches(text: String): List<String> {
        val stripped = stripLocalKnowledgeReferenceBlocks(text)
        if (stripped.isBlank()) return emptyList()
        val approaches = LinkedHashSet<String>()
        // Technical tokens named in the answer/question.
        extractNamedEntities(stripped).forEach { approaches += it }
        val cueRegex = Regex("(?:采用|使用|通过|可以用|可以使用|方案有|方式有|方法有|包括|主要有|分为|先|再|然后|一是|二是|三是|比如|例如|use[sd]?|using|adopt|with|approach|solution|method|include[sd]?)\\s*[:：]?\\s*([^。；;\\n]{2,60})", RegexOption.IGNORE_CASE)
        cueRegex.findAll(stripped).forEach { match ->
            val segment = match.groupValues[1].trim()
            segment.split(Regex("、|，|,|/|；|;|\\s+and\\s+|\\s+or\\s+")).forEach { raw ->
                val item = raw.trim().trim('"', '“', '”', '「', '」').take(36)
                if (item.length in 2..36 && item.any { it.isLetterOrDigit() } &&
                    !Regex("^(?:什么|哪些|怎么|如何|为什么|呢|吗|吗？|呢？)$").matches(item)
                ) {
                    approaches += item
                }
            }
        }
        // "先...再..." pattern: keep the paired action as one approach.
        val sequence = Regex("(先[^，。；;？?]{2,20}(?:再|然后)[^，。；;？?]{2,20})").find(stripped)
        if (sequence != null) approaches += sequence.groupValues[1].trim().take(40)
        return approaches.map { sanitizeContextValue(it, 80) }
            .filter { it.length in 2..80 }
            .distinct()
            .take(MAX_APPROACH_COUNT)
    }

    private fun extractNamedEntities(text: String): List<String> {
        val cleaned = stripLocalKnowledgeReferenceBlocks(text)
        if (cleaned.isBlank()) return emptyList()
        val entities = LinkedHashSet<String>()
        Regex("\\b[A-Za-z][A-Za-z0-9+#.\\-]{1,24}\\b").findAll(cleaned).forEach { match ->
            val token = match.value.trim()
            if (token.length >= 2 && token.lowercase(Locale.ROOT) !in englishStopWords) {
                entities += token
            }
        }
        Regex("[「“\"《]([^」”\"》]{2,20})[」”\"》]").findAll(cleaned).forEach { match ->
            val token = match.groupValues[1].trim()
            if (token.length in 2..20) entities += token
        }
        return entities.distinct().take(MAX_ENTITY_COUNT)
    }

    private fun extractContentTerms(text: String): List<String> {
        val cleaned = stripLocalKnowledgeReferenceBlocks(text)
        if (cleaned.isBlank()) return emptyList()
        val terms = LinkedHashSet<String>()
        extractNamedEntities(cleaned).forEach { terms += it.lowercase(Locale.ROOT) }
        // Chinese content bigrams (excluding punctuation/stop bigrams) give lightweight overlap.
        val zhRuns = Regex("[\\u4e00-\\u9fa5]{2,}").findAll(cleaned).map { it.value }.toList()
        val stopBigrams = setOf(
            "什么", "怎么", "如何", "为什么", "为何", "这个", "那个", "这种", "那种", "这些", "那些", "我们", "你们",
            "他们", "可以", "应该", "是否", "如果", "那么", "然后", "还有", "以及", "或者", "但是", "因为", "所以",
            "一个", "一下", "一些", "具体", "详细", "展开", "说说", "讲讲", "聊聊", "问题", "时候", "目前", "现在",
            "就是", "不是", "没有", "需要", "能够", "进行", "通过", "使用", "采用", "对于", "关于", "方面", "情况",
        )
        zhRuns.forEach { run ->
            if (run.length <= 8 && run !in stopBigrams) terms += run
            if (run.length >= 2) {
                for (i in 0 until run.length - 1) {
                    val bigram = run.substring(i, i + 2)
                    if (bigram !in stopBigrams) terms += bigram
                }
            }
        }
        return terms.distinct().take(80)
    }

    private fun buildRecentContextText(
        history: List<InterviewTurn>,
        previousState: ConversationTopicState?,
        lastTurn: InterviewTurn?,
        maxTurns: Int,
    ): String = buildString {
        append(previousState?.rootQuestion.orEmpty()).append(' ')
        append(previousState?.currentFocus.orEmpty()).append(' ')
        previousState?.keyEntities.orEmpty().forEach { append(it).append(' ') }
        history.takeLast(maxTurns).forEach { turn ->
            append(cleanQuestion(turn.question)).append(' ')
            append(stripLocalKnowledgeReferenceBlocks(turn.answer).take(400)).append(' ')
        }
        lastTurn?.let { append(cleanQuestion(it.question)) }
    }

    private fun mergeEntities(vararg groups: List<String>): List<String> {
        val result = LinkedHashSet<String>()
        groups.forEach { group ->
            group.forEach { raw ->
                val value = sanitizeContextValue(raw, 60)
                if (value.length in 1..60) result += value
            }
        }
        return result.take(MAX_ENTITY_COUNT)
    }

    private fun mergeApproaches(vararg groups: List<String>): List<String> {
        val result = LinkedHashSet<String>()
        groups.forEach { group ->
            group.forEach { raw ->
                val value = sanitizeContextValue(raw, 80)
                if (value.length in 2..80) result += value
            }
        }
        return result.take(MAX_APPROACH_COUNT)
    }

    private fun mergeStrings(vararg groups: List<String>, max: Int): List<String> {
        val result = LinkedHashSet<String>()
        groups.forEach { group -> group.forEach { value -> if (value.isNotBlank()) result += value } }
        return result.take(max)
    }

    private fun mergeSourceTurnIds(previousState: ConversationTopicState?, extra: List<String>): List<String> {
        val result = LinkedHashSet<String>()
        previousState?.sourceTurnIds.orEmpty().forEach { result += it }
        previousState?.rootTurnId?.takeIf { it.isNotBlank() }?.let { result += it }
        extra.filter { it.isNotBlank() }.forEach { result += it }
        // Never truncate: every turn whose content contributed to the carried-over summary stays
        // tracked so revoking any of them invalidates the topic state.
        return result.toList()
    }

    private fun recentWindowIds(history: List<InterviewTurn>): Set<String> =
        history.takeLast(INTERVIEW_PROMPT_RENDERED_TURNS).map { it.id }.filter { it.isNotBlank() }.toSet()

    private fun authorizationTurnIds(
        history: List<InterviewTurn>,
        referencedTurnIds: List<String>,
        topicState: ConversationTopicState,
    ): Set<String> {
        val ids = LinkedHashSet<String>()
        history.takeLast(INTERVIEW_PROMPT_RENDERED_TURNS).forEach { ids += it.id }
        referencedTurnIds.forEach { ids += it }
        topicState.sourceTurnIds.forEach { ids += it }
        topicState.referencedTurnIds.forEach { ids += it }
        topicState.rootTurnId?.let { ids += it }
        ids.remove("")
        return ids
    }

    private fun stripSpokenBackground(text: String): String {
        if (text.isBlank()) return ""
        return text.replace(spokenBackgroundBlock, " ")
            .replace(spokenBackgroundTag, " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private fun cleanQuestion(raw: String): String {
        val withoutBackground = stripSpokenBackground(raw)
        val afterTag = withoutBackground.substringAfterLast("\nQuestion: ").let { candidate ->
            if (candidate == withoutBackground && withoutBackground.startsWith("Question:")) {
                withoutBackground.removePrefix("Question:").trim()
            } else candidate.trim()
        }
        return stripLocalKnowledgeReferenceBlocks(afterTag)
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    internal fun sanitizeContextValue(value: String, maxChars: Int): String {
        if (value.isBlank()) return ""
        val stripped = stripLocalKnowledgeReferenceBlocks(value)
        val neutralized = Regex(
            "(?i)<\\s*/?\\s*(?:conversation_context|topic_root|current_focus|confirmed_constraints|excluded_or_negated|" +
                "candidate_actual_answer|ai_suggested_answer|relevant_previous_turns|resolved_question|key_entities|" +
                "discussed_approaches|ambiguous_candidates|context_note|history_available|relation|confidence|" +
                "previous_turns|followup_context|local_knowledge_reference|spoken_background|resume|job_description|" +
                "project_material|remote_question_reference|custom_preference|system|assistant|user)\\b",
        ).replace(stripped, "‹")
        return neutralized.replace(Regex("\\s+"), " ").trim().take(maxChars)
    }

    private fun sanitizeAttribute(value: String): String =
        value.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(64).ifBlank { "turn" }
}
