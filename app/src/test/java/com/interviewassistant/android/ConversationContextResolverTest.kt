package com.interviewassistant.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * AI-170 (LIVE-CTX-01): automated coverage for the unified conversation context resolver,
 * role separation between candidate actual answers and AI suggestions, topic memory lifecycle,
 * authorization/revocation handling, and request-level retry/cancel behavior.
 */
class ConversationContextResolverTest {

    private fun turn(
        id: String,
        question: String,
        answer: String,
        actual: String = "",
        source: CandidateAnswerSource = CandidateAnswerSource.NONE,
    ): InterviewTurn = InterviewTurn(
        question = question,
        answer = answer,
        id = id,
        candidateActualAnswer = actual,
        candidateAnswerSource = source,
    )

    private fun resolve(
        question: String,
        history: List<InterviewTurn>,
        sessionId: String = "s1",
        state: ConversationTopicState? = null,
        pendingQuestionId: String? = null,
        pendingQuestion: String? = null,
    ): ResolvedQuestionContext = ConversationContextResolver.resolve(
        ConversationContextInput(
            sessionId = sessionId,
            currentQuestion = question,
            authorizedHistory = history,
            previousTopicState = state,
            pendingQuestionId = pendingQuestionId,
            pendingQuestion = pendingQuestion,
        ),
    )

    /** Mirrors production ordering: resolve against committed history + tracker, then record on success. */
    private class LiveSim(val sessionId: String = "s1") {
        val history = mutableListOf<InterviewTurn>()
        val tracker = ConversationTopicTracker()
        private var seq = 0

        fun ask(
            question: String,
            answer: String = "",
            actual: String = "",
            source: CandidateAnswerSource = CandidateAnswerSource.NONE,
            record: Boolean = true,
        ): ResolvedQuestionContext {
            val resolved = ConversationContextResolver.resolve(
                ConversationContextInput(
                    sessionId = sessionId,
                    currentQuestion = question,
                    authorizedHistory = history.toList(),
                    previousTopicState = tracker.current(sessionId),
                ),
            )
            if (record) {
                val id = "turn-${seq++}"
                history += InterviewTurn(
                    question = question,
                    answer = answer,
                    id = id,
                    candidateActualAnswer = actual,
                    candidateAnswerSource = source,
                )
                tracker.recordCompleted(sessionId, resolved, id)
            }
            return resolved
        }
    }

    // ---------- 01. 高并发 -> 缓存一致性 -> 删除失败 -> 更好的方案 ----------
    @Test
    fun scenario01_highConcurrencyChainKeepsRootAndResolvesEachFollowUp() {
        val sim = LiveSim()
        val q1 = sim.ask("你们项目中怎么解决高并发问题？", "通过 Redis 缓存、限流、异步处理等方式。")
        assertEquals(QuestionRelation.NEW_TOPIC, q1.relation)

        val q2 = sim.ask("缓存和数据库一致性怎么保证？", "先更新数据库再删除缓存。")
        assertTrue(q2.isFollowUp)
        assertEquals(q1.originalQuestion, q2.topicRoot)
        assertTrue(q2.retrievalQuery.contains("缓存"))
        assertEquals(listOf("turn-0"), q2.referencedTurnIds)

        val q3 = sim.ask("那如果删除缓存失败了呢？", "可以引入消息队列重试。")
        assertTrue(q3.isFollowUp)
        assertEquals(q1.originalQuestion, q3.topicRoot)
        assertTrue(q3.promptContext.contains("<relation>DIRECT_FOLLOW_UP</relation>"))
        assertTrue(q3.retrievalQuery.contains("删除缓存"))

        val q4 = sim.ask("有没有更好的方案？", "可以订阅 binlog 异步删除缓存。")
        assertTrue(q4.isFollowUp)
        assertEquals(q1.originalQuestion, q4.topicRoot)
        assertTrue(q4.promptContext.contains(q1.originalQuestion))
        assertTrue(q4.resolvedQuestion.contains("有没有更好的方案"))
    }

    // ---------- 02. 连续追问至少 5 次，仍能正确关联根问题 ----------
    @Test
    fun scenario02_fivePlusFollowUpsStillLinkToRootTopic() {
        val sim = LiveSim()
        val root = sim.ask("Redis 缓存穿透怎么解决？", "可以用布隆过滤器，也可以缓存空对象。")
        val followUps = listOf(
            "布隆过滤器有什么缺点？",
            "那怎么减少误判率？",
            "还有别的方法吗？",
            "缓存空对象会不会有内存问题？",
            "那这个过期时间怎么设置？",
            "如果并发很高呢？",
        )
        followUps.forEach { question ->
            val resolved = sim.ask(question, "补充说明。")
            assertTrue("expected follow-up: $question", resolved.isFollowUp)
            assertEquals("root lost for: $question", root.originalQuestion, resolved.topicRoot)
            assertTrue(resolved.promptContext.contains(root.originalQuestion))
        }
        assertEquals(7, sim.history.size)
        val tracked = sim.tracker.current("s1")!!
        assertEquals(7, tracked.sourceTurnIds.size)
        assertTrue(tracked.sourceTurnIds.containsAll((0 until 7).map { "turn-$it" }))
    }

    // ---------- 03. “为什么”关联上一轮具体方案 ----------
    @Test
    fun scenario03_whyLinksToPreviousConcreteApproach() {
        val sim = LiveSim()
        sim.ask("高并发下怎么保证数据一致性？", "我们采用先更新数据库再删除缓存，并用消息队列重试。")
        val resolved = sim.ask("为什么？")
        assertEquals(QuestionRelation.DIRECT_FOLLOW_UP, resolved.relation)
        assertEquals(listOf("turn-0"), resolved.referencedTurnIds)
        assertTrue(resolved.resolvedQuestion.contains("为什么"))
        assertTrue(resolved.retrievalQuery.contains("消息队列重试") || resolved.retrievalQuery.contains("缓存"))
        assertTrue(resolved.promptContext.contains("高并发下怎么保证数据一致性"))
        assertTrue(ConversationContextResolver.looksLikeFollowUp("为什么？"))
    }

    // ---------- 04. “然后呢”继续上一轮处理流程 ----------
    @Test
    fun scenario04_thenWhatContinuesPreviousFlow() {
        val sim = LiveSim()
        sim.ask("线上出现 OOM 一般怎么排查？", "先用 jmap 导出堆快照，再用 MAT 分析大对象。")
        val resolved = sim.ask("然后呢？")
        assertEquals(QuestionRelation.DIRECT_FOLLOW_UP, resolved.relation)
        assertTrue(resolved.resolvedQuestion.contains("然后呢"))
        assertTrue(resolved.retrievalQuery.contains("jmap") || resolved.retrievalQuery.contains("OOM"))
        assertTrue(resolved.promptContext.contains("线上出现 OOM 一般怎么排查"))
        assertEquals("turn-0", resolved.topicState.rootTurnId)
    }

    // ---------- 05. “具体怎么做”识别当前讨论对象 ----------
    @Test
    fun scenario05_howExactlyIdentifiesCurrentObject() {
        val sim = LiveSim()
        sim.ask("分布式锁怎么设计？", "可以用 Redis SETNX 加过期时间，配合 Redisson 看门狗。")
        val resolved = sim.ask("具体怎么做？")
        assertEquals(QuestionRelation.DIRECT_FOLLOW_UP, resolved.relation)
        assertEquals("分布式锁怎么设计？", resolved.topicRoot)
        assertTrue(resolved.retrievalQuery.contains("Redis"))
        assertTrue(resolved.resolvedQuestion.contains("分布式锁怎么设计"))
        assertTrue(resolved.promptContext.contains("<current_focus>"))
    }

    // ---------- 06. Redis -> RDB -> AOF -> 第一种有什么缺点（回指 RDB） ----------
    @Test
    fun scenario06_ordinalCrossTurnReferencesEarlierRdbTurn() {
        val sim = LiveSim()
        sim.ask("Redis 持久化有哪些方式？", "第一种是 RDB，第二种是 AOF。")
        sim.ask("AOF 是怎么工作的？", "AOF 通过追加写日志记录每条写命令。")
        val resolved = sim.ask("第一种有什么缺点？")
        assertEquals(QuestionRelation.CROSS_TURN_FOLLOW_UP, resolved.relation)
        assertEquals("RDB", resolved.resolvedEntity)
        assertEquals(listOf("turn-0"), resolved.referencedTurnIds)
        assertEquals("Redis 持久化有哪些方式？", resolved.topicRoot)
        assertTrue(resolved.promptContext.contains("RDB"))
        assertTrue(resolved.retrievalQuery.contains("RDB"))
        assertTrue(resolved.resolvedQuestion.contains("RDB"))
        assertFalse(resolved.resolvedQuestion.contains("围绕「AOF」"))
    }

    // ---------- 07. 多个候选方案中识别第二种、前者、后者 ----------
    @Test
    fun scenario07_ordinalAndFormerLatterResolveToExactOption() {
        val history = listOf(
            turn("t0", "本地缓存方案有哪些？", "方案有 Redis、Caffeine、Memcached。"),
        )
        val second = resolve("第二种有什么优点？", history)
        assertEquals("Caffeine", second.resolvedEntity)
        assertEquals(QuestionRelation.DIRECT_FOLLOW_UP, second.relation)
        assertTrue(second.retrievalQuery.contains("Caffeine"))

        val former = resolve("前者有什么缺点？", history)
        assertEquals("Redis", former.resolvedEntity)
        assertEquals(QuestionRelation.DIRECT_FOLLOW_UP, former.relation)

        val latter = resolve("后者适合什么场景？", history)
        assertEquals("Caffeine", latter.resolvedEntity)
        assertEquals(QuestionRelation.DIRECT_FOLLOW_UP, latter.relation)

        val third = resolve("第三种适合什么场景？", history)
        assertEquals("Memcached", third.resolvedEntity)
        assertEquals(QuestionRelation.DIRECT_FOLLOW_UP, third.relation)
        assertTrue(third.retrievalQuery.contains("Memcached"))
    }

    // ---------- 08. 超过 48 字符的长句追问 ----------
    @Test
    fun scenario08_longFollowUpOver48CharsIsNotTreatedAsNewTopic() {
        val sim = LiveSim()
        sim.ask(
            "缓存和数据库一致性怎么保证？",
            "先更新数据库再删除缓存，并用消息队列重试删除失败的缓存。",
        )
        val longQuestion = "如果我们刚才提到的那个方案在生产环境中遇到网络抖动，并且消息队列也出现积压，" +
            "删除缓存这一环迟迟没有完成，同时数据库里的新值已经被后续请求读取，你觉得应该怎么处理才更可靠？"
        assertTrue(longQuestion.length > 48)
        assertTrue(ConversationContextResolver.looksLikeFollowUp(longQuestion, hasConversationContext = true))
        val resolved = sim.ask(longQuestion, "可以增加重试与补偿任务。")
        assertEquals(QuestionRelation.DIRECT_FOLLOW_UP, resolved.relation)
        assertEquals("缓存和数据库一致性怎么保证？", resolved.topicRoot)
        assertTrue(resolved.promptContext.contains("消息队列"))
        assertTrue(resolved.resolvedQuestion.contains(longQuestion.take(20)))
    }

    // ---------- 09. 无显式追问关键词的隐式追问 ----------
    @Test
    fun scenario09_implicitFollowUpLinksToPreviousTopic() {
        val sim = LiveSim()
        sim.ask("如何保证接口幂等性？", "可以用唯一业务键、去重表和幂等 token。")
        val resolved = sim.ask("如果两个请求同时进来呢？")
        assertEquals(QuestionRelation.DIRECT_FOLLOW_UP, resolved.relation)
        assertEquals("如何保证接口幂等性？", resolved.topicRoot)
        assertEquals(listOf("turn-0"), resolved.referencedTurnIds)
        assertTrue(resolved.retrievalQuery.contains("幂等"))
        assertTrue(resolved.promptContext.contains("如何保证接口幂等性"))
    }

    // ---------- 10. 面试官明确否定上一轮方案 ----------
    @Test
    fun scenario10_explicitNegationExcludesPreviousApproach() {
        val sim = LiveSim()
        sim.ask("高并发怎么解决？", "通过 Redis 缓存、限流、异步处理。")
        val resolved = sim.ask("先不考虑 Redis 缓存，还有别的方案吗？", "可以做本地缓存与请求合并。")
        assertEquals(QuestionRelation.CORRECTION, resolved.relation)
        assertTrue(resolved.confirmedConstraints.any { it.contains("Redis") })
        assertTrue(resolved.excludedApproaches.any { it.contains("Redis") })
        assertTrue(resolved.promptContext.contains("<excluded_or_negated>"))
        assertFalse(resolved.promptContext.contains("<discussed_approaches>Redis"))
        assertTrue(resolved.promptContext.contains("Redis 缓存"))
        assertTrue(resolved.retrievalQuery.contains("Redis 缓存"))
    }

    // ---------- 11. 面试官纠正 AI 理解错误 ----------
    @Test
    fun scenario11_interviewerCorrectionOverridesMisunderstanding() {
        val sim = LiveSim()
        sim.ask("高并发怎么解决？", "用 Redis 缓存抗住热点请求。")
        val resolved = sim.ask("不是，我问的是数据库层面。", "可以用读写分离和分库分表。")
        assertEquals(QuestionRelation.CORRECTION, resolved.relation)
        assertEquals("数据库层面", resolved.resolvedEntity)
        assertTrue(resolved.confirmedConstraints.any { it.contains("数据库层面") })
        assertTrue(resolved.promptContext.contains("<relation>CORRECTION</relation>"))
        assertTrue(resolved.promptContext.contains("数据库层面"))
        assertTrue(resolved.resolvedQuestion.contains("数据库层面"))
    }

    // ---------- 12. Redis 切换到 JVM，不串题 ----------
    @Test
    fun scenario12_switchingFromRedisToJvmStartsNewTopic() {
        val sim = LiveSim()
        sim.ask("Redis 缓存穿透怎么解决？", "使用布隆过滤器和空对象缓存。")
        sim.ask("布隆过滤器有什么缺点？", "存在误判率且不支持删除。")
        val switched = sim.ask("那你介绍一下 JVM 垃圾回收机制。", "JVM 分代回收包括新生代和老年代。")
        assertEquals(QuestionRelation.NEW_TOPIC, switched.relation)
        assertEquals("那你介绍一下 JVM 垃圾回收机制。", switched.topicRoot)
        assertFalse(switched.promptContext.contains("Redis 缓存穿透"))
        assertFalse(switched.retrievalQuery.contains("Redis"))

        val independent = resolve("MySQL 索引优化有哪些方法？", sim.history)
        assertEquals(QuestionRelation.NEW_TOPIC, independent.relation)
        assertFalse(independent.isFollowUp)
        assertFalse(independent.promptContext.contains("JVM"))
    }

    // ---------- 13. 技术面试切换到 HR 问题，不串题 ----------
    @Test
    fun scenario13_techToHrSwitchDoesNotCarryTechnicalTopic() {
        val sim = LiveSim()
        sim.ask("Kafka 怎么保证消息不丢？", "acks=all 加上重试和幂等生产者。")
        val hr = sim.ask("我们换个话题，聊聊你为什么想离开现在的公司？", "希望寻找更有挑战的业务方向。")
        assertEquals(QuestionRelation.NEW_TOPIC, hr.relation)
        assertEquals("我们换个话题，聊聊你为什么想离开现在的公司？", hr.topicRoot)
        assertFalse(hr.promptContext.contains("Kafka"))
        assertFalse(hr.retrievalQuery.contains("Kafka"))
        assertFalse(hr.isFollowUp)
    }

    // ---------- 14. 经过其他话题后明确回指之前的问题 ----------
    @Test
    fun scenario14_explicitBackReferenceAfterOtherTopics() {
        val sim = LiveSim()
        sim.ask("Redis 持久化有哪些方式？", "RDB 和 AOF 两种方式。")
        sim.ask("JVM 垃圾回收机制是什么？", "分代收集，新生代用复制算法。")
        sim.ask("HashMap 底层原理是什么？", "数组加链表，JDK8 引入红黑树。")
        val resolved = sim.ask("回到刚才 Redis 持久化的问题，RDB 有什么缺点？", "RDB 会丢失最后一次快照后的数据。")
        assertEquals(QuestionRelation.CROSS_TURN_FOLLOW_UP, resolved.relation)
        assertEquals(listOf("turn-0"), resolved.referencedTurnIds)
        assertEquals("Redis 持久化有哪些方式？", resolved.topicRoot)
        assertTrue(resolved.promptContext.contains("Redis 持久化"))
        assertTrue(resolved.promptContext.contains("CROSS_TURN_FOLLOW_UP"))
        assertTrue(resolved.retrievalQuery.contains("Redis"))
        assertTrue(resolved.retrievalQuery.contains("RDB"))
    }

    // ---------- 15. AI 建议 Redis，本人可靠回答 Caffeine，追问过期策略 ----------
    @Test
    fun scenario15_candidateActualAnswerOverridesAiSuggestionForFocus() {
        val sim = LiveSim()
        sim.ask(
            "本地缓存用什么？",
            "建议使用 Redis 分布式缓存。",
            actual = "我们项目实际用的是 Caffeine 本地缓存。",
            source = CandidateAnswerSource.MANUAL_SUPPLEMENT,
        )
        val resolved = sim.ask("那它的过期策略怎么配置？", "Caffeine 使用 expireAfterWrite。")
        assertEquals(QuestionRelation.DIRECT_FOLLOW_UP, resolved.relation)
        assertTrue(resolved.currentFocus!!.contains("Caffeine"))
        assertTrue(resolved.referencedCandidateActualAnswer.contains("Caffeine"))
        assertTrue(resolved.referencedAiSuggestedAnswer.contains("Redis"))
        assertTrue(resolved.promptContext.contains("<candidate_actual_answer>Candidate-confirmed actual answer: 我们项目实际用的是 Caffeine 本地缓存。</candidate_actual_answer>"))
        assertTrue(resolved.promptContext.contains("<ai_suggested_answer>AI-generated previous reference"))
        assertTrue(resolved.retrievalQuery.contains("Caffeine"))
        assertFalse(resolved.topicState.candidateConfirmedPoints.any { it.contains("Redis") })
    }

    // ---------- 16. 无本人实际转写时，不把 AI 参考答案当成本人事实 ----------
    @Test
    fun scenario16_aiSuggestionIsNeverTreatedAsCandidateFactWithoutActualTranscript() {
        val history = listOf(turn("t0", "本地缓存用什么？", "建议使用 Redis 缓存。"))
        val resolved = resolve("那它的过期策略呢？", history)
        assertTrue(resolved.referencedCandidateActualAnswer.isBlank())
        assertTrue(resolved.topicState.candidateConfirmedPoints.isEmpty())
        assertTrue(resolved.promptContext.contains("Not reliably captured. Never treat AI suggestions as the candidate's actual words"))
        assertFalse(resolved.promptContext.contains("Candidate-confirmed actual answer: 建议使用 Redis"))

        // Even if text was somehow attached without a reliable source, it must not be trusted.
        val untrusted = listOf(
            turn("t0", "本地缓存用什么？", "建议使用 Redis 缓存。", actual = "我实际用了 Caffeine", source = CandidateAnswerSource.NONE),
        )
        val untrustedResolved = resolve("那它的过期策略呢？", untrusted)
        assertTrue(untrustedResolved.referencedCandidateActualAnswer.isBlank())
        assertTrue(untrustedResolved.promptContext.contains("Not reliably captured"))

        val prompt = interviewPrompt(
            "Synthetic résumé",
            "Synthetic JD",
            "zh-CN",
            history,
            conversationContext = resolved.promptContext,
        )
        assertTrue(prompt.contains("role=\"ai_suggested_answer\""))
        assertTrue(prompt.contains("AI suggested reference answer (NOT the candidate's actual words): 建议使用 Redis 缓存。"))
        assertFalse(prompt.contains("role=\"candidate_actual_answer\""))
        assertTrue(prompt.contains("<conversation_context>"))
    }

    // ---------- 17. 英文 Why / What if it fails / Any alternatives ----------
    @Test
    fun scenario17_englishFollowUpsRecognized() {
        val history = listOf(turn("t0", "How do you handle high concurrency?", "We use Redis caching and rate limiting."))
        listOf("Why?", "What if it fails?", "Any alternatives?").forEach { question ->
            val resolved = resolve(question, history)
            assertTrue("expected English follow-up: $question", resolved.isFollowUp)
            assertEquals("expected direct follow-up: $question", QuestionRelation.DIRECT_FOLLOW_UP, resolved.relation)
            assertEquals(listOf("t0"), resolved.referencedTurnIds)
            assertTrue(resolved.promptContext.contains("How do you handle high concurrency?"))
            assertTrue(resolved.retrievalQuery.contains("Redis") || resolved.retrievalQuery.contains("concurrency"))
            assertTrue(ConversationContextResolver.looksLikeFollowUp(question, hasConversationContext = true))
        }
    }

    // ---------- 18. 中文与英文技术词混合追问 ----------
    @Test
    fun scenario18_mixedChineseEnglishFollowUp() {
        val sim = LiveSim()
        sim.ask("Kafka 怎么保证消息不丢？", "通过 acks=all、重试和幂等生产者保证。")
        val resolved = sim.ask("那这个 transaction 怎么处理？", "开启事务并配合 exactly-once 语义。")
        assertTrue(resolved.isFollowUp)
        assertEquals("Kafka 怎么保证消息不丢？", resolved.topicRoot)
        assertTrue(resolved.retrievalQuery.contains("transaction"))
        assertTrue(resolved.retrievalQuery.contains("Kafka"))
        assertTrue(resolved.promptContext.contains("Kafka"))
        assertTrue(resolved.promptContext.contains("transaction"))

        val mixed2 = sim.ask("如果 MQ down 了怎么办？", "降级到本地落盘并重试。")
        assertTrue(mixed2.isFollowUp)
        assertEquals("Kafka 怎么保证消息不丢？", mixed2.topicRoot)
    }

    // ---------- 19. 知识库使用正确补全后的检索意图 ----------
    @Test
    fun scenario19_retrievalQueryUsesCompletedContext() {
        val sim = LiveSim()
        sim.ask(
            "本地缓存用什么？",
            "建议使用 Redis。",
            actual = "我们项目实际用的是 Caffeine 本地缓存。",
            source = CandidateAnswerSource.VERIFIED_SELF_TRANSCRIPT,
        )
        val resolved = sim.ask("那它的过期策略呢？")
        assertTrue(resolved.retrievalQuery.contains("Caffeine"))
        assertTrue(resolved.retrievalQuery.contains("过期策略"))

        val documents = listOf(
            ProjectDocument("doc-caffeine", "Caffeine 缓存笔记", "Caffeine 使用 expireAfterWrite 配置过期策略。"),
            ProjectDocument("doc-redis", "Redis 命令笔记", "Redis 使用 EXPIRE 设置键的存活时间。"),
        )
        val retrieved = ProjectRetrieval.retrieve(
            documents = documents,
            question = resolved.retrievalQuery,
            history = sim.history,
            inheritHistoryOnFollowUp = false,
        )
        assertTrue(retrieved.contains("Caffeine"))
        assertTrue(retrieved.contains("expireAfterWrite"))
        assertTrue(retrieved.indexOf("Caffeine") <= retrieved.indexOf("Redis").let { if (it < 0) Int.MAX_VALUE else it })

        val legacyHistory = listOf(
            turn(
                "t0",
                "Redis 分布式锁怎么设计？",
                "用 SETNX。<local_knowledge_reference>\nSECRET_KB_SNIPPET\n</local_knowledge_reference>",
            ),
        )
        val legacyQuery = FollowUpContextResolver.buildRetrievalQuery("具体怎么实现", legacyHistory.last())
        assertTrue(legacyQuery.contains("Redis 分布式锁怎么设计"))
        assertTrue(legacyQuery.contains("具体怎么实现"))
        assertFalse(legacyQuery.contains("SECRET_KB_SNIPPET"))
        assertFalse(legacyQuery.contains("local_knowledge_reference"))

        val legacyNote = FollowUpContextResolver.buildPromptFollowUpNote("为什么", legacyHistory.last())
        assertTrue(legacyNote.contains("Redis 分布式锁怎么设计"))
        assertFalse(legacyNote.contains("SECRET_KB_SNIPPET"))
        assertFalse(legacyNote.contains("local_knowledge_reference"))
        assertEquals("", FollowUpContextResolver.buildPromptFollowUpNote("为什么", null))
    }

    // ---------- 20. 知识库撤权后，摘要、派生引用及缓存不得泄漏旧内容 ----------
    @Test
    fun scenario20_revocationInvalidatesSummaryDerivedProvenanceAndCachedState() = runBlocking {
        val controller = LocalKnowledgeController(
            storage = InMemoryKnowledgeStorage(),
            remoteImporter = KnowledgeRemoteImporter(
                object : KnowledgeHttpClient {
                    override suspend fun get(url: String, maxBytes: Int, accept: String?): KnowledgeHttpResult =
                        error("unexpected network call: $url")
                },
            ),
            semanticEncoder = HashedKnowledgeSemanticEncoder(),
            now = { 1_700_000_000_000L },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val lib = controller.createLibrary("AI-170 撤权测试").getOrThrow()
        assertTrue(controller.setLibrarySelectedForSession(lib.id, true).isSuccess)
        val secret = "SECRET_AI170_KB_TOKEN"
        controller.importLocalFile(
            lib.id,
            "cache.txt",
            "$secret Caffeine 使用 expireAfterWrite 配置过期策略。".toByteArray(),
        ) as KnowledgeImportOutcome.Success
        val injection = KnowledgeAnswerInjectionResolver.retrieve(controller, "Caffeine 过期策略")
        assertTrue(injection.context.contains(secret))
        assertEquals(1, injection.sources.size)

        val knowledgeTurn = turn("t0", "Caffeine 过期策略怎么配置？", "$secret 使用 expireAfterWrite。").copy(
            localKnowledgeSources = injection.sources,
        )
        val filler = (1..5).map { index -> turn("f$index", "普通问题 $index", "普通回答 $index") }
        val history = listOf(knowledgeTurn) + filler

        // Out-of-window referenced turn must still contribute provenance while authorized.
        val provenance = LocalKnowledgeHistoryGuard.derivedProvenanceFor(history, controller, listOf("t0"))
        assertTrue(provenance.sources.containsAll(injection.sources))
        assertTrue(provenance.libraryIds.contains(lib.id))
        // Without the referenced id, the out-of-window turn is not aggregated.
        val windowOnly = LocalKnowledgeHistoryGuard.derivedProvenanceFor(history, controller)
        assertTrue(windowOnly.sources.isEmpty())

        val authorizedBefore = LocalKnowledgeHistoryGuard.authorizedHistory(history, controller)
        assertEquals(6, authorizedBefore.size)
        val resolvedBefore = resolve("回到刚才 Caffeine 过期策略的问题，它怎么配置？", authorizedBefore)
        assertTrue(resolvedBefore.promptContext.contains(secret))
        val stateBefore = resolvedBefore.topicState
        assertTrue(stateBefore.isUsableFor("s1", authorizedBefore))

        // Revoke/unselect the library.
        assertTrue(controller.setLibrarySelectedForSession(lib.id, false).isSuccess)
        val authorizedAfter = LocalKnowledgeHistoryGuard.authorizedHistory(history, controller)
        assertFalse(authorizedAfter.any { it.id == "t0" })
        assertNull(LocalKnowledgeHistoryGuard.followUpSourceTurn(history, controller)?.takeIf { it.id == "t0" })
        assertTrue(LocalKnowledgeHistoryGuard.derivedProvenanceFor(history, controller, listOf("t0")).sources.isEmpty())
        assertTrue(LocalKnowledgeHistoryGuard.derivedProvenanceFor(history, controller, listOf("t0")).libraryIds.isEmpty())

        // Stored topic summary referencing the revoked turn must be rejected, not reused.
        assertFalse(stateBefore.isUsableFor("s1", authorizedAfter))
        val resolvedAfter = resolve("回到刚才 Caffeine 过期策略的问题，它怎么配置？", authorizedAfter, state = stateBefore)
        assertFalse(resolvedAfter.promptContext.contains(secret))
        assertFalse(resolvedAfter.retrievalQuery.contains(secret))
        assertFalse(resolvedAfter.topicState.rootQuestion.contains("Caffeine"))
        assertFalse(resolvedAfter.topicState.currentFocus.contains("Caffeine"))

        val legacyQuery = FollowUpContextResolver.buildRetrievalQuery("那它的过期策略呢？", null)
        assertFalse(legacyQuery.contains(secret))
    }

    // ---------- 21. 第一题仍在流式回答时收到第二题追问 ----------
    @Test
    fun scenario21_followUpWhileFirstAnswerStillStreamingUsesPendingQuestionOnly() {
        val pendingQuestion = "缓存和数据库一致性怎么保证？"
        val resolved = resolve(
            question = "那删除缓存失败了怎么办？",
            history = emptyList(),
            pendingQuestionId = "pending-streaming-question",
            pendingQuestion = pendingQuestion,
        )
        assertEquals(QuestionRelation.DIRECT_FOLLOW_UP, resolved.relation)
        assertEquals(listOf("pending-streaming-question"), resolved.referencedTurnIds)
        assertEquals(pendingQuestion, resolved.topicRoot)
        assertEquals(pendingQuestion, resolved.currentFocus)
        assertTrue(resolved.referencedCandidateActualAnswer.isBlank())
        assertTrue(resolved.referencedAiSuggestedAnswer.isBlank())
        assertTrue(resolved.promptContext.contains(pendingQuestion))
        assertTrue(resolved.promptContext.contains("Not reliably captured"))
        assertFalse(resolved.promptContext.contains("Candidate-confirmed actual answer"))
        assertTrue(resolved.retrievalQuery.contains("删除缓存"))
        assertTrue(resolved.retrievalQuery.contains("一致性"))
    }

    // ---------- 22. 取消、重试和旧请求延迟返回，不污染当前上下文 ----------
    @Test
    fun scenario22_cancelRetryAndLateCallbacksDoNotPolluteContext() = runBlocking {
        // Tracker only accepts explicit completed records; late/stale resolutions never mutate it.
        val tracker = ConversationTopicTracker()
        val sim = LiveSim()
        val rootResolved = sim.ask("Kafka 怎么保证消息不丢？", "acks=all 与重试。")
        val state = sim.tracker.current("s1")!!
        tracker.recordCompleted("s1", rootResolved, "turn-0")
        assertEquals("turn-0", tracker.current("s1")!!.lastTurnId)

        // A stale retry resolution computed from older history does not overwrite the tracker.
        val lateResolved = resolve("为什么？", emptyList(), sessionId = "s1")
        assertEquals(QuestionRelation.UNCERTAIN, lateResolved.relation)
        assertFalse(state.copy(lastTurnId = "turn-old").isUsableFor("s1", sim.history))
        assertEquals("turn-0", tracker.current("s1")!!.lastTurnId)

        // Session-scoped clear only clears the matching session.
        tracker.clearIfSession("other-session")
        assertNotNull(tracker.current("s1"))
        tracker.clearIfSession("s1")
        assertNull(tracker.current("s1"))

        // Revocation mid-attempt rebuilds the prompt under the authorization lock.
        val controller = LocalKnowledgeController(
            storage = InMemoryKnowledgeStorage(),
            remoteImporter = KnowledgeRemoteImporter(
                object : KnowledgeHttpClient {
                    override suspend fun get(url: String, maxBytes: Int, accept: String?): KnowledgeHttpResult =
                        error("unexpected network call: $url")
                },
            ),
            semanticEncoder = HashedKnowledgeSemanticEncoder(),
            now = { 1_700_000_000_000L },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val lib = controller.createLibrary("AI-170 重试撤权").getOrThrow()
        assertTrue(controller.setLibrarySelectedForSession(lib.id, true).isSuccess)
        val secret = "SECRET_RETRY_REVOKED_170"
        controller.importLocalFile(lib.id, "retry.txt", "$secret 重试测试内容".toByteArray()) as KnowledgeImportOutcome.Success
        val injection = KnowledgeAnswerInjectionResolver.retrieve(controller, "重试测试内容")
        val history = listOf(turn("t0", "Kafka 怎么保证消息不丢？", "acks=all 与重试。"))
        val resolved = resolve("为什么？", history)
        var renderCount = 0
        val gate = AnswerAttemptAuthorizationGate(
            controller = controller,
            initialInjection = injection,
            initialRendered = RenderedAnswerPrompt(
                prompt = "initial",
                provenance = AnswerPromptProvenance(localKnowledgeSources = injection.sources),
            ),
            isSessionValid = { true },
            renderPrompt = { next ->
                renderCount += 1
                val context = resolve("为什么？", history)
                RenderedAnswerPrompt(
                    prompt = interviewPrompt(
                        "Synthetic résumé",
                        "Synthetic JD",
                        "zh-CN",
                        history,
                        localKnowledgeContext = next.context,
                        conversationContext = context.promptContext,
                    ),
                    provenance = AnswerPromptProvenance(localKnowledgeSources = next.sources),
                )
            },
            onInjectionChanged = {},
        )
        gate.postValidationPreEnqueueHookForTest = { attemptIndex ->
            if (attemptIndex == 0) {
                // Revocation happens between validation and the actual enqueue boundary.
                controller.setLibrarySelectedForSession(lib.id, false)
            }
        }
        val prompt = gate.prepareAttempt(0)!!
        assertEquals(1, gate.preparedAttemptCount())
        assertFalse(prompt.contains(secret))
        assertTrue(gate.currentProvenance().localKnowledgeSources.isEmpty())
        assertTrue(prompt.contains("<conversation_context>"))
        assertTrue(renderCount >= 2)

        // Session invalid -> null prompt, no request is enqueued.
        val invalidGate = AnswerAttemptAuthorizationGate(
            controller = null,
            initialInjection = KnowledgeAnswerInjection.EMPTY,
            initialPrompt = "unused",
            isSessionValid = { false },
            buildPrompt = { "should-not-render" },
            onInjectionChanged = {},
        )
        assertNull(invalidGate.prepareAttempt(0))
        assertEquals(0, invalidGate.preparedAttemptCount())
        assertEquals("", invalidGate.currentPrompt())
    }

    // ---------- 22b. Real request path: retry reuses the same context; rejected attempt sends nothing ----------
    @Test
    fun scenario22b_requestRetryCountAndCancelBoundary() {
        val transport = RecordingTransport { index, request ->
            if (index == 1) throw IOException("simulated transient failure")
            sseResponse(request, "第二问的回答。")
        }
        val history = listOf(turn("t0", "Redis 缓存穿透怎么解决？", "使用布隆过滤器和空对象缓存。"))
        val resolved = resolve("那布隆过滤器有什么缺点？", history)
        val systemPrompt = interviewPrompt(
            "Synthetic résumé",
            "Synthetic JD",
            "zh-CN",
            history,
            conversationContext = resolved.promptContext,
        )
        try {
            val latch = CountDownLatch(1)
            var error: String? = "not-called"
            val output = StringBuilder()
            InterviewNetwork.requestAnswer(
                credentials = Credentials(deepSeekKey = "offline-test"),
                system = systemPrompt,
                question = resolved.resolvedQuestion,
                purpose = AnswerPurpose.INTERVIEW,
                onToken = { output.append(it) },
                onDone = { err ->
                    error = err
                    latch.countDown()
                },
                requestClient = transport.client,
                maxRetries = 1,
                retryBaseDelayMs = 0,
                earlyWarningMs = 0,
                hedgeDelayMs = 60_000,
            )
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            assertNull(error)
            assertEquals(2, transport.count)
            assertEquals("第二问的回答。", output.toString())
            val bodies = transport.requests.map { request ->
                val buffer = okio.Buffer()
                request.body!!.writeTo(buffer)
                buffer.readUtf8()
            }
            bodies.forEach { body ->
                val json = JSONObject(body)
                val serialized = json.toString()
                assertTrue(serialized.contains("<conversation_context>"))
                assertTrue(serialized.contains("DIRECT_FOLLOW_UP"))
                assertTrue(serialized.contains("role=\\\"interviewer_question\\\""))
                assertTrue(serialized.contains("role=\\\"ai_suggested_answer\\\""))
                assertFalse(serialized.contains("role=\\\"candidate_actual_answer\\\""))
                assertTrue(json.toString().contains(resolved.resolvedQuestion.take(10)))
            }
            assertEquals(bodies[0], bodies[1])
            awaitNoActiveRequests()

            // Cancelled/invalid session before attempt 0: guard rejects, zero network requests.
            val cancelledLatch = CountDownLatch(1)
            var cancelledError: String? = null
            InterviewNetwork.requestAnswer(
                credentials = Credentials(deepSeekKey = "offline-test"),
                system = systemPrompt,
                question = resolved.resolvedQuestion,
                purpose = AnswerPurpose.INTERVIEW,
                onToken = {},
                onDone = { err ->
                    cancelledError = err
                    cancelledLatch.countDown()
                },
                requestClient = transport.client,
                maxRetries = 0,
                retryBaseDelayMs = 0,
                earlyWarningMs = 0,
                hedgeDelayMs = 60_000,
                beforeAttempt = { null },
            )
            assertTrue(cancelledLatch.await(5, TimeUnit.SECONDS))
            assertNotNull(cancelledError)
            assertEquals(2, transport.count)
            awaitNoActiveRequests()
        } finally {
            transport.shutdown()
        }
    }

    // ---------- 23. 新面试会话不继承上一场面试内容 ----------
    @Test
    fun scenario23_newSessionDoesNotInheritPreviousSession() {
        val simA = LiveSim("session-A")
        simA.ask("Redis 缓存穿透怎么解决？", "使用布隆过滤器。")
        val stateA = simA.tracker.current("session-A")!!
        assertNull(simA.tracker.current("session-B"))
        assertFalse(stateA.isUsableFor("session-B", simA.history))

        val resolvedB = ConversationContextResolver.resolve(
            ConversationContextInput(
                sessionId = "session-B",
                currentQuestion = "为什么？",
                authorizedHistory = emptyList(),
                previousTopicState = stateA,
            ),
        )
        assertEquals(QuestionRelation.UNCERTAIN, resolvedB.relation)
        assertTrue(resolvedB.ambiguous)
        assertFalse(resolvedB.promptContext.contains("Redis"))
        assertFalse(resolvedB.promptContext.contains("布隆过滤器"))
        assertTrue(resolvedB.promptContext.contains("<history_available>false</history_available>"))
        assertTrue(resolvedB.referencedTurnIds.isEmpty())
        assertNull(resolvedB.topicRoot)
    }

    // ---------- 24. 无历史时收到“为什么”，安全降级不虚构前文 ----------
    @Test
    fun scenario24_whyWithoutHistoryDegradesSafely() {
        val resolved = resolve("为什么？", emptyList())
        assertEquals(QuestionRelation.UNCERTAIN, resolved.relation)
        assertTrue(resolved.ambiguous)
        assertEquals("为什么？", resolved.resolvedQuestion)
        assertTrue(resolved.topicRoot == null)
        assertTrue(resolved.currentFocus == null)
        assertTrue(resolved.referencedTurnIds.isEmpty())
        assertTrue(resolved.referencedCandidateActualAnswer.isBlank())
        assertTrue(resolved.referencedAiSuggestedAnswer.isBlank())
        assertTrue(resolved.promptContext.contains("No authorized previous context is available"))
        assertTrue(resolved.promptContext.contains("<history_available>false</history_available>"))
        assertEquals("为什么？", resolved.retrievalQuery)
        assertTrue(resolved.confidence < 0.5f)
    }

    // ---------- 25. 指代对象存在歧义时不强行补全错误对象 ----------
    @Test
    fun scenario25_ambiguousPronounDoesNotForceWrongObject() {
        val history = listOf(turn("t0", "本地缓存方案有哪些？", "方案有 Redis、Caffeine、Memcached。"))
        val resolved = resolve("它有什么缺点？", history)
        assertEquals(QuestionRelation.UNCERTAIN, resolved.relation)
        assertTrue(resolved.ambiguous)
        assertEquals("它有什么缺点？", resolved.resolvedQuestion)
        assertNull(resolved.resolvedEntity)
        assertTrue(resolved.promptContext.contains("<ambiguous_candidates>"))
        listOf("Redis", "Caffeine", "Memcached").forEach { option ->
            assertTrue("missing candidate $option", resolved.promptContext.contains(option))
        }
        assertTrue(resolved.promptContext.contains("Do not guess a single object"))
        assertFalse(resolved.resolvedQuestion.contains("围绕「"))
    }

    // ---------- Non-technical scenario A: 项目经历 -> 困难 -> 如何解决 -> 最后结果 ----------
    @Test
    fun nonTechnicalA_projectExperienceChain() {
        val sim = LiveSim()
        val q0 = sim.ask(
            "介绍一下你最有代表性的项目经历。",
            "我负责订单系统的重构，把单体拆分成了订单、库存和支付三个服务。",
        )
        assertEquals(QuestionRelation.NEW_TOPIC, q0.relation)
        val q1 = sim.ask("这个项目遇到的最大困难是什么？", "库存和订单在高并发下经常出现超卖。")
        assertTrue(q1.isFollowUp)
        assertEquals(q0.originalQuestion, q1.topicRoot)
        val q2 = sim.ask("那你们是怎么解决的？", "我们用 Redis 预扣库存，并在数据库加乐观锁兜底。")
        assertTrue(q2.isFollowUp)
        assertEquals(q0.originalQuestion, q2.topicRoot)
        assertTrue(q2.retrievalQuery.contains("超卖") || q2.retrievalQuery.contains("库存"))
        val q3 = sim.ask("最后结果怎么样？", "超卖问题归零，下单峰值提升了三倍。")
        assertTrue(q3.isFollowUp)
        assertEquals(q0.originalQuestion, q3.topicRoot)
        assertTrue(q3.promptContext.contains(q0.originalQuestion))
        assertTrue(q3.promptContext.contains("库存") || q3.promptContext.contains("Redis"))
        assertTrue(q3.promptContext.contains("最后结果怎么样"))
        assertTrue(q3.retrievalQuery.contains("结果"))
    }

    // ---------- Non-technical scenario B: 团队冲突 -> 分歧原因 -> 自己做了什么 -> 如何复盘 ----------
    @Test
    fun nonTechnicalB_teamConflictChain() {
        val sim = LiveSim()
        val q0 = sim.ask("讲一次你和同事发生团队冲突的经历。", "之前和测试同事在上线节奏上有过分歧。")
        assertEquals(QuestionRelation.NEW_TOPIC, q0.relation)
        val q1 = sim.ask("分歧的原因是什么？", "测试希望多留回归时间，业务希望尽快上线。")
        assertTrue(q1.isFollowUp)
        assertEquals(q0.originalQuestion, q1.topicRoot)
        val q2 = sim.ask("那你自己做了什么来推动解决？", "我拉齐了业务和测试负责人，把风险拆成可灰度项。")
        assertTrue(q2.isFollowUp)
        assertEquals(q0.originalQuestion, q2.topicRoot)
        assertTrue(q2.retrievalQuery.contains("测试") || q2.retrievalQuery.contains("解决"))
        val q3 = sim.ask("最后是如何复盘的？", "我们复盘后沉淀了上线检查清单和灰度回滚流程。")
        assertTrue(q3.isFollowUp)
        assertEquals(q0.originalQuestion, q3.topicRoot)
        assertTrue(q3.promptContext.contains("团队冲突"))
        assertTrue(q3.promptContext.contains("复盘"))
        assertTrue(q3.retrievalQuery.contains("复盘"))
    }

    // ---------- Non-technical scenario C: 离职原因 -> 职业规划 -> 为什么选择我们公司 ----------
    @Test
    fun nonTechnicalC_hrMotivationChain() {
        val sim = LiveSim()
        val q0 = sim.ask("你为什么离开上一家公司？", "希望接触更大的业务规模和更完整的架构体系。")
        assertEquals(QuestionRelation.NEW_TOPIC, q0.relation)
        val q1 = sim.ask("那你接下来的职业规划是什么？", "未来三年希望成为能独立负责系统的后端工程师。")
        assertTrue(q1.isFollowUp)
        assertEquals(q0.originalQuestion, q1.topicRoot)
        val q2 = sim.ask("为什么选择我们公司？", "贵公司的业务规模和工程文化符合我的规划。")
        assertTrue(q2.isFollowUp)
        assertEquals(q0.originalQuestion, q2.topicRoot)
        val finalPrompt = interviewPrompt(
            "Synthetic résumé",
            "Synthetic JD",
            "zh-CN",
            sim.history.dropLast(1),
            conversationContext = q2.promptContext,
        )
        assertTrue(finalPrompt.contains("职业规划"))
        assertTrue(q2.retrievalQuery.contains("公司"))
        assertTrue(q2.resolvedQuestion.contains("为什么选择我们公司"))
    }

    // ---------- Role separation in final prompt ----------
    @Test
    fun promptSeparatesCandidateActualAnswerFromAiSuggestedAnswer() {
        val history = listOf(
            turn(
                id = "t0",
                question = "本地缓存用什么？",
                answer = "建议使用 Redis 分布式缓存。",
                actual = "我们项目实际用的是 Caffeine 本地缓存。",
                source = CandidateAnswerSource.MANUAL_SUPPLEMENT,
            ),
        )
        val resolved = resolve("那它的过期策略怎么配置？", history)
        val prompt = interviewPrompt(
            "Synthetic résumé",
            "Synthetic JD",
            "zh-CN",
            history,
            conversationContext = resolved.promptContext,
        )
        assertTrue(prompt.contains("<turn id=\"t0\" role=\"interviewer_question\">"))
        assertTrue(prompt.contains("<turn id=\"t0\" role=\"candidate_actual_answer\">"))
        assertTrue(prompt.contains("Candidate actual answer (confirmed by the candidate): 我们项目实际用的是 Caffeine 本地缓存。"))
        assertTrue(prompt.contains("<turn id=\"t0\" role=\"ai_suggested_answer\">"))
        assertTrue(prompt.contains("AI suggested reference answer (NOT the candidate's actual words): 建议使用 Redis 分布式缓存。"))
        assertTrue(prompt.contains("<conversation_context>"))
        assertTrue(prompt.contains("<resolved_question>"))
        assertTrue(prompt.contains("Multi-turn conversation rules:"))
        assertTrue(prompt.contains("AI suggested answers in previous turns are reference suggestions only"))
        // Unconfirmed provenance turns must not render a candidate_actual_answer block.
        val unconfirmed = history.map { it.copy(knowledgeProvenanceComplete = false) }
        val unconfirmedPrompt = interviewPrompt("Synthetic résumé", "Synthetic JD", "zh-CN", unconfirmed)
        assertFalse(unconfirmedPrompt.contains("role=\"candidate_actual_answer\""))
        assertTrue(unconfirmedPrompt.contains("role=\"ai_suggested_answer\""))
    }

    @Test
    fun historyRecordRoundTripPreservesCandidateAnswerFields() {
        val record = HistoryTurnRecord(
            id = "turn-h",
            timestampEpochMs = 1_700_000_000_000L,
            question = "本地缓存用什么？",
            aiSuggestedAnswer = "建议使用 Redis。",
            candidateActualAnswer = "我们项目实际用的是 Caffeine。",
            candidateAnswerSource = CandidateAnswerSource.MANUAL_SUPPLEMENT,
        )
        val restored = record.toInterviewTurn()
        assertEquals("建议使用 Redis。", restored.answer)
        assertEquals("我们项目实际用的是 Caffeine。", restored.candidateActualAnswer)
        assertEquals(CandidateAnswerSource.MANUAL_SUPPLEMENT, restored.candidateAnswerSource)
    }

    @Test
    fun lookalikeStatementsAreNotMisclassifiedAsFollowUps() {
        listOf(
            "我当时的做法是加了本地缓存和限流",
            "我们之前讨论过缓存",
            "你刚才提到了缓存",
            "这个项目需要高可用",
            "我负责订单系统",
            "刚才已经讲过这个问题怎么处理",
            "The principles of HashMap are important.",
            "We discussed HashMap internal structure.",
        ).forEach { statement ->
            assertFalse("should not be follow-up: $statement", ConversationContextResolver.looksLikeFollowUp(statement, true))
        }
    }

    // ---------- 26. Independent concept short question starts NEW_TOPIC ----------
    @Test
    fun scenario26_independentConceptQuestionStartsNewTopic() {
        val sim = LiveSim()
        sim.ask("Redis 缓存穿透怎么解决？", "使用布隆过滤器和空对象缓存。")
        sim.ask("那布隆过滤器有什么缺点？", "存在误判率且不支持删除。")
        val q = sim.ask("什么是内存屏障？", "内存屏障用于禁止指令重排序。")
        assertEquals(QuestionRelation.NEW_TOPIC, q.relation)
        assertFalse(q.isFollowUp)
        assertEquals("什么是内存屏障？", q.topicRoot)
        assertEquals("什么是内存屏障？", q.retrievalQuery)
        assertEquals("什么是内存屏障？", q.remoteRetrievalQuery)
        assertTrue(q.authorizationTurnIds.isEmpty())
        assertFalse(q.promptContext.contains("布隆过滤器"))
        assertFalse(q.promptContext.contains("Redis"))
        assertFalse(q.retrievalQuery.contains("布隆过滤器"))

        // Production NEW_TOPIC path renders empty history into the final prompt.
        val renderedHistory = if (q.relation == QuestionRelation.NEW_TOPIC) emptyList() else sim.history.dropLast(1)
        val prompt = interviewPrompt(
            "Synthetic résumé",
            "Synthetic JD",
            "zh-CN",
            renderedHistory,
            conversationContext = q.promptContext,
            excludeAnswerTurnIds = setOfNotNull(q.selectedTurnId),
        )
        assertTrue(prompt.contains("什么是内存屏障"))
        assertTrue(prompt.contains("<relation>NEW_TOPIC</relation>"))
        assertFalse(prompt.contains("布隆过滤器"))
        assertFalse(prompt.contains("存在误判率"))
    }

    // ---------- 27. Ordinal list extraction scoped to relevant topic; follow-up is not a definition ----------
    @Test
    fun scenario27_ordinalListExtractionScopedAndIgnoresFollowUpQuestion() {
        val sim = LiveSim()
        sim.ask("Redis 持久化有哪些方式？", "第一种是 RDB，第二种是 AOF。")
        sim.ask("第一种有什么缺点？", "RDB 会丢失最后一次快照后的数据。")
        val second = sim.ask("第二种有什么优点？", "AOF 通过追加写日志记录每条写命令。")
        assertEquals("AOF", second.resolvedEntity)
        assertTrue(second.resolvedQuestion.contains("AOF"))
        assertTrue(second.retrievalQuery.contains("AOF"))
        assertTrue(second.promptContext.contains("AOF"))

        // An unrelated older topic's list must not shadow the active topic.
        val oldSim = LiveSim()
        oldSim.ask("缓存方案有哪些？", "第一种是 Redis，第二种是 Caffeine。")
        val jvm = oldSim.ask("介绍一下 JVM 垃圾回收机制。", "分代回收，新生代使用复制算法。")
        assertEquals(QuestionRelation.NEW_TOPIC, jvm.relation)
        val scoped = oldSim.ask("第一种有什么缺点？", "不知道。")
        assertNull("old unrelated topic list must not resolve ordinal", scoped.resolvedEntity)
        assertTrue(scoped.ambiguous)
        assertFalse(scoped.resolvedQuestion.contains("Redis"))
        assertFalse(scoped.retrievalQuery.contains("Redis"))
    }

    @Test
    fun scenario27b_ordinalQuestionWithOptionWordIsNeverExtractedAsDefinition() {
        val sim = LiveSim()
        sim.ask("Redis 持久化有哪些方式？", "第一种方案是 RDB，第二种方案是 AOF。")
        val first = sim.ask("第一种方案有什么缺点？", "RDB 会丢失最后一次快照后的数据。")
        assertEquals("RDB", first.resolvedEntity)
        assertTrue(first.resolvedQuestion.contains("RDB"))
        assertTrue(first.retrievalQuery.contains("RDB"))
        assertTrue(first.promptContext.contains("RDB"))
        val again = sim.ask("那第一种呢？", "快照 fork 时会阻塞。")
        assertEquals("RDB", again.resolvedEntity)
        assertTrue(again.retrievalQuery.contains("RDB"))
        assertFalse(again.retrievalQuery.contains("有什么缺点"))
        assertTrue(again.promptContext.contains("RDB"))
    }

    @Test
    fun scenario27c_statelessOrdinalRestoreDoesNotGrabUnrelatedOlderTopicList() {
        val redis = turn("t0", "Redis 持久化有哪些方式？", "第一种方案是 RDB，第二种方案是 AOF。")
        val jvmIntro = turn("t1", "介绍一下 JVM 垃圾回收机制。", "分代回收，新生代使用复制算法。")
        val scoped = resolve("第一种方案有什么缺点？", listOf(redis, jvmIntro), state = null)
        assertNull("stateless restore must not resolve Redis ordinal after topic switch", scoped.resolvedEntity)
        assertTrue(scoped.ambiguous)
        assertFalse(scoped.resolvedQuestion.contains("Redis"))
        assertFalse(scoped.resolvedQuestion.contains("RDB"))
        assertFalse(scoped.retrievalQuery.contains("Redis"))
        assertFalse(scoped.retrievalQuery.contains("RDB"))
        assertFalse(scoped.promptContext.contains("Redis"))

        val jvmConcept = turn("t1", "JVM 垃圾回收机制是什么？", "分代回收，新生代使用复制算法。")
        val scopedConcept = resolve("第一种有什么缺点？", listOf(redis, jvmConcept), state = null)
        assertNull(scopedConcept.resolvedEntity)
        assertFalse(scopedConcept.retrievalQuery.contains("Redis"))
        assertFalse(scopedConcept.promptContext.contains("RDB"))

        // A contiguous same-topic suffix (no topic switch) still resolves the earlier list.
        val redisFollowUp = turn("t1", "第二种方案有什么优点？", "AOF 通过追加写日志记录每条写命令。")
        val contiguous = resolve("第一种方案有什么缺点？", listOf(redis, redisFollowUp), state = null)
        assertEquals("RDB", contiguous.resolvedEntity)
        assertTrue(contiguous.retrievalQuery.contains("RDB"))
        assertTrue(contiguous.promptContext.contains("RDB"))
    }

    // ---------- 28. Cross-topic back-reference resets previous topic constraints/entities ----------
    @Test
    fun scenario28_crossTopicBackReferenceResetsPreviousTopicState() {
        val sim = LiveSim()
        sim.ask("Redis 持久化有哪些方式？", "第一种是 RDB，第二种是 AOF。")
        val jvm = sim.ask("介绍一下 JVM 垃圾回收机制。", "分代回收，新生代使用复制算法。")
        assertEquals(QuestionRelation.NEW_TOPIC, jvm.relation)
        val constrained = sim.ask("JVM 垃圾回收机制中不用考虑 CMS 吗？", "CMS 已在新版本中移除。")
        assertEquals(QuestionRelation.CORRECTION, constrained.relation)
        assertTrue(constrained.confirmedConstraints.any { it.contains("CMS") })
        assertTrue(constrained.topicRoot?.contains("JVM") == true)

        val back = sim.ask("回到刚才 Redis 持久化的问题，第一种有什么缺点？", "RDB 会丢失最后一次快照后的数据。")
        assertEquals(QuestionRelation.CROSS_TURN_FOLLOW_UP, back.relation)
        assertTrue(back.topicRoot?.contains("Redis 持久化") == true)
        assertFalse(back.topicRoot?.contains("JVM") == true)
        assertFalse(back.confirmedConstraints.any { it.contains("CMS") })
        assertFalse(back.keyEntities.any { it.contains("CMS") })
        assertFalse(back.promptContext.contains("CMS"))
        assertTrue(back.referencedTurnIds.contains("turn-0"))
    }

    // ---------- 29. Consecutive follow-ups keep root and concrete focus; cross-turn negation persists ----------
    @Test
    fun scenario29_consecutiveFollowUpsPreserveRootFocusAndCrossTurnNegation() {
        val sim = LiveSim()
        val root = sim.ask("你们项目中怎么解决高并发问题？", "通过 Redis 缓存、限流、异步处理等方式。")
        val q1 = sim.ask("缓存和数据库一致性怎么保证？", "先更新数据库再删除缓存。")
        val q2 = sim.ask("那如果删除缓存失败了呢？", "可以引入消息队列重试。")
        assertTrue(q2.currentFocus?.contains("删除缓存") == true)
        val q3 = sim.ask("有没有更好的方案？", "可以订阅 binlog 异步删除缓存。")
        assertEquals(root.originalQuestion, q3.topicRoot)
        assertEquals(q2.currentFocus, q3.currentFocus)
        assertTrue(q3.currentFocus?.contains("删除缓存") == true)
        assertTrue(q3.retrievalQuery.contains("删除缓存"))
        assertTrue(q3.promptContext.contains("删除缓存"))
        assertTrue(q3.resolvedQuestion.contains(root.originalQuestion))

        // Cross-turn negation: excluding Redis on a correction remains active on the next follow-up.
        val sim2 = LiveSim()
        sim2.ask("高并发怎么解决？", "通过 Redis 缓存、限流、异步处理。")
        val correction = sim2.ask("先不考虑 Redis 缓存，还有别的方案吗？", "可以做本地缓存与请求合并。")
        assertEquals(QuestionRelation.CORRECTION, correction.relation)
        val next = sim2.ask("那本地缓存怎么选？", "按热点数据大小选择。")
        assertTrue(next.isFollowUp)
        assertTrue(next.confirmedConstraints.any { it.contains("Redis") })
        assertTrue(next.promptContext.contains("<confirmed_constraints>"))
        assertTrue(next.promptContext.contains("先不考虑 Redis 缓存"))
        assertFalse(next.keyEntities.any { it.contains("Redis") })
    }

    // ---------- 30. Final prompt renders selected out-of-window answer exactly once ----------
    @Test
    fun scenario30_finalPromptRendersSelectedAnswerOnceAndExcludesNewTopicHistory() {
        val secretActual = "ACTUAL_UNIQUE_MARKER_170 我们项目用 Caffeine。"
        val secretAi = "AI_UNIQUE_MARKER_170 建议使用 Redis。"
        val history = mutableListOf(
            turn(
                id = "t0",
                question = "Caffeine 过期策略怎么配置？",
                answer = secretAi,
                actual = secretActual,
                source = CandidateAnswerSource.MANUAL_SUPPLEMENT,
            ),
        )
        (1..5).forEach { i -> history += turn("f$i", "普通问题 $i", "普通回答 $i") }
        val resolved = resolve("回到刚才 Caffeine 过期策略的问题，它怎么配置？", history)
        assertEquals(QuestionRelation.CROSS_TURN_FOLLOW_UP, resolved.relation)
        assertEquals("t0", resolved.selectedTurnId)
        // Inline candidate/AI answer tags must point to relevant_previous_turns, not duplicate content.
        val candidateTag = Regex("<candidate_actual_answer>(.*?)</candidate_actual_answer>").find(resolved.promptContext)?.groupValues?.get(1).orEmpty()
        val aiTag = Regex("<ai_suggested_answer>(.*?)</ai_suggested_answer>").find(resolved.promptContext)?.groupValues?.get(1).orEmpty()
        assertFalse(candidateTag.contains("ACTUAL_UNIQUE_MARKER_170"))
        assertFalse(aiTag.contains("AI_UNIQUE_MARKER_170"))
        assertTrue(candidateTag.contains("relevant_previous_turns"))
        assertTrue(aiTag.contains("relevant_previous_turns"))

        val prompt = interviewPrompt(
            "Synthetic résumé",
            "Synthetic JD",
            "zh-CN",
            history,
            conversationContext = resolved.promptContext,
            excludeAnswerTurnIds = setOfNotNull(resolved.selectedTurnId),
        )
        assertEquals(1, Regex("ACTUAL_UNIQUE_MARKER_170").findAll(prompt).count())
        assertEquals(1, Regex("AI_UNIQUE_MARKER_170").findAll(prompt).count())

        // NEW_TOPIC final prompt must not inject unrelated old turns.
        val oldSecret = "OLD_TOPIC_SECRET_170"
        val oldHistory = listOf(turn("t0", "Redis 缓存穿透怎么解决？", "$oldSecret 使用布隆过滤器。"))
        val newTopic = resolve("什么是内存屏障？", oldHistory)
        assertEquals(QuestionRelation.NEW_TOPIC, newTopic.relation)
        val rendered = if (newTopic.relation == QuestionRelation.NEW_TOPIC) emptyList() else oldHistory
        val newPrompt = interviewPrompt(
            "Synthetic résumé",
            "Synthetic JD",
            "zh-CN",
            rendered,
            conversationContext = newTopic.promptContext,
            excludeAnswerTurnIds = setOfNotNull(newTopic.selectedTurnId),
        )
        assertFalse(newPrompt.contains(oldSecret))
        assertFalse(newPrompt.contains("布隆过滤器"))
        assertTrue(newPrompt.contains("什么是内存屏障"))
    }

    // ---------- 31. Out-of-window ambiguous candidate provenance + complete + revoke + resend ----------
    @Test
    fun scenario31_outOfWindowAmbiguityTracksProvenanceAndRevocationDropsIt() = runBlocking {
        val controller = LocalKnowledgeController(
            storage = InMemoryKnowledgeStorage(),
            remoteImporter = KnowledgeRemoteImporter(
                object : KnowledgeHttpClient {
                    override suspend fun get(url: String, maxBytes: Int, accept: String?): KnowledgeHttpResult =
                        error("unexpected network call: $url")
                },
            ),
            semanticEncoder = HashedKnowledgeSemanticEncoder(),
            now = { 1_700_000_000_000L },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val lib = controller.createLibrary("AI-170 越窗歧义撤权").getOrThrow()
        assertTrue(controller.setLibrarySelectedForSession(lib.id, true).isSuccess)
        val secret = "SECRET_AMBIG_OUT_OF_WINDOW_170"
        controller.importLocalFile(
            lib.id,
            "cache.txt",
            "$secret Caffeine 与 Redis 本地缓存方案。".toByteArray(),
        ) as KnowledgeImportOutcome.Success
        val injection = KnowledgeAnswerInjectionResolver.retrieve(controller, "本地缓存方案")
        assertTrue(injection.context.contains(secret))

        val t0 = turn(
            id = "t0",
            question = "本地缓存方案有哪些？",
            answer = "$secret 方案有 Redis、Caffeine、Memcached。",
        ).copy(localKnowledgeSources = injection.sources)
        val fillers = (1..5).map { i -> turn("f$i", "普通问题 $i", "普通回答 $i") }
        val history = mutableListOf<InterviewTurn>()
        history += t0
        history += fillers

        val authorizedBefore = LocalKnowledgeHistoryGuard.authorizedHistory(history, controller)
        assertEquals(6, authorizedBefore.size)
        val rootResolved = resolve("本地缓存方案有哪些？", listOf(t0), state = null)
        val tracker = ConversationTopicTracker()
        tracker.recordCompleted("s1", rootResolved, "t0")
        // Keep t0 as a tracked source while advancing the topic's last completed turn to f5.
        val withLast = rootResolved.copy(topicState = tracker.current("s1")!!)
        tracker.recordCompleted("s1", withLast, "f5")
        val stateBefore = tracker.current("s1")!!
        assertTrue(stateBefore.sourceTurnIds.contains("t0"))
        assertEquals("f5", stateBefore.lastTurnId)

        // t0 is outside the rendered last-4 window but is an ambiguous candidate via topic state.
        val ambiguous = ConversationContextResolver.resolve(
            ConversationContextInput(
                sessionId = "s1",
                currentQuestion = "刚才的结论是什么？",
                authorizedHistory = authorizedBefore,
                previousTopicState = stateBefore,
            ),
        )
        assertTrue(ambiguous.ambiguous)
        assertTrue("out-of-window candidate turn must be provenance-tracked", "t0" in ambiguous.authorizationTurnIds)
        assertTrue(ambiguous.referencedTurnIds.contains("t0"))
        assertTrue(ambiguous.topicState.sourceTurnIds.contains("t0"))
        assertTrue(ambiguous.promptContext.contains("本地缓存方案有哪些"))
        val provenanceBefore = LocalKnowledgeHistoryGuard.derivedProvenanceFor(
            authorizedBefore,
            controller,
            ambiguous.authorizationTurnIds,
        )
        assertTrue(provenanceBefore.sources.containsAll(injection.sources))

        // Complete the ambiguous turn, then revoke the local knowledge library.
        val ambiguousTurn = turn("t6", "刚才的结论是什么？", "Redis 与 Caffeine 各有取舍。")
        history += ambiguousTurn
        tracker.recordCompleted("s1", ambiguous, "t6")
        val completedState = tracker.current("s1")!!
        assertTrue(completedState.sourceTurnIds.contains("t0"))

        assertTrue(controller.setLibrarySelectedForSession(lib.id, false).isSuccess)
        val authorizedAfter = LocalKnowledgeHistoryGuard.authorizedHistory(history, controller)
        assertFalse(authorizedAfter.any { it.id == "t0" })
        assertFalse(completedState.isUsableFor("s1", authorizedAfter))
        assertTrue(LocalKnowledgeHistoryGuard.derivedProvenanceFor(history, controller, completedState.sourceTurnIds).sources.isEmpty())

        // Resend with the stale completed state must not leak the revoked out-of-window candidate.
        val resent = ConversationContextResolver.resolve(
            ConversationContextInput(
                sessionId = "s1",
                currentQuestion = "刚才的结论是什么？",
                authorizedHistory = authorizedAfter,
                previousTopicState = completedState,
            ),
        )
        assertFalse(resent.promptContext.contains(secret))
        assertFalse(resent.retrievalQuery.contains(secret))
        assertFalse(resent.promptContext.contains("本地缓存方案有哪些"))
        assertFalse("t0" in resent.authorizationTurnIds)
        assertTrue(
            LocalKnowledgeHistoryGuard.derivedProvenanceFor(history, controller, resent.authorizationTurnIds).sources.isEmpty(),
        )
    }

    // ---------- 32. Coding question final prompt keeps baseline output contract ----------
    @Test
    fun scenario32_codingQuestionFinalPromptKeepsOutputContract() {
        val history = listOf(turn("t0", "Redis 持久化有哪些方式？", "RDB 与 AOF。"))
        val resolved = resolve("请手写一个支持过期时间的 LRU 缓存。", history)
        val prompt = interviewPrompt(
            "Synthetic résumé",
            "Synthetic JD",
            "zh-CN",
            history,
            conversationContext = resolved.promptContext,
            excludeAnswerTurnIds = setOfNotNull(resolved.selectedTurnId),
        )
        assertTrue(prompt.contains("请手写一个支持过期时间的 LRU 缓存"))
        assertTrue(
            prompt.contains(
                "For an explicit coding exercise, keep the short answer as 2-3 spoken sentences on the approach, " +
                    "and use the sections Approach, Steps, Code, and Complexity in the full answer, with runnable code in a fenced block.",
            ),
        )
    }

    // ---------- 33. Queued parent context validation, dedup, and fresh root behavior ----------
    @Test
    fun scenario33_inheritedQueueContextBindingValidationDedupAndFreshRoot() {
        val parentA = "你们项目中怎么解决高并发问题？"
        val parentB = "缓存和数据库一致性怎么保证？"
        val current = "那如果删除缓存失败了呢？"
        val meta = InheritedQueueContextMeta(
            questionId = 42L,
            sessionId = "s1",
            revision = 2,
            text = "$parentA -> $parentB",
        )
        val resolved = ConversationContextResolver.resolve(
            ConversationContextInput(
                sessionId = "s1",
                currentQuestion = current,
                authorizedHistory = emptyList(),
                inheritedQueueContextMeta = meta,
                currentQuestionId = 42L,
                currentQuestionRevision = 2,
            ),
        )
        assertTrue(resolved.isFollowUp)
        assertEquals(parentA, resolved.topicRoot)
        assertTrue(resolved.promptContext.contains(parentA))
        assertTrue(resolved.promptContext.contains(parentB))
        assertTrue(resolved.retrievalQuery.contains("删除缓存"))
        assertFalse(resolved.remoteRetrievalQuery.contains("删除缓存失败了呢？ ->"))

        // Wrong binding metadata must be ignored (stale session/id/revision).
        listOf(
            meta.copy(sessionId = "other-session"),
            meta.copy(questionId = 7L),
            meta.copy(revision = 1),
        ).forEach { stale ->
            val ignored = ConversationContextResolver.resolve(
                ConversationContextInput(
                    sessionId = "s1",
                    currentQuestion = current,
                    authorizedHistory = emptyList(),
                    inheritedQueueContextMeta = stale,
                    currentQuestionId = 42L,
                    currentQuestionRevision = 2,
                ),
            )
            assertEquals(QuestionRelation.UNCERTAIN, ignored.relation)
            assertTrue(ignored.ambiguous)
            assertFalse(ignored.promptContext.contains(parentA))
            assertFalse(ignored.promptContext.contains(parentB))
        }

        // Parent already present in authorized history is deduplicated, not injected twice.
        val existing = listOf(
            turn("h1", parentB, "先更新数据库再删除缓存。"),
        )
        val deduped = ConversationContextResolver.resolve(
            ConversationContextInput(
                sessionId = "s1",
                currentQuestion = current,
                authorizedHistory = existing,
                inheritedQueueContextMeta = meta,
                currentQuestionId = 42L,
                currentQuestionRevision = 2,
            ),
        )
        assertTrue(deduped.isFollowUp)
        assertEquals(parentA, deduped.topicRoot)
        assertTrue(deduped.authorizationTurnIds.contains("h1"))
        assertTrue(deduped.promptContext.contains(parentA))
        // parentB is already in authorized history, so it is not duplicated as a synthetic queue parent.
        assertFalse(deduped.promptContext.contains("Interviewer queued question: $parentB"))
        val dedupedPrompt = interviewPrompt(
            "Synthetic résumé",
            "Synthetic JD",
            "zh-CN",
            existing,
            conversationContext = deduped.promptContext,
            excludeAnswerTurnIds = setOfNotNull(deduped.selectedTurnId),
        )
        assertEquals(1, Regex(Regex.escape(parentB)).findAll(dedupedPrompt).count())
        assertEquals(1, Regex(Regex.escape("Interviewer queued question: $parentA")).findAll(dedupedPrompt).count())
        val previousTurnsSection = dedupedPrompt.substringAfter("<previous_turns>").substringBefore("</previous_turns>")
        assertTrue(previousTurnsSection.contains(parentB))
        assertFalse(previousTurnsSection.contains(parentA))

        // Fresh queued root (different from active topic) resets old topic constraints/entities.
        val oldState = resolve(
            "什么是 JVM 垃圾回收机制？假设不允许使用 CMS。",
            listOf(turn("t0", "Redis 持久化有哪些方式？", "RDB 与 AOF。")),
        ).topicState
        val fresh = ConversationContextResolver.resolve(
            ConversationContextInput(
                sessionId = "s1",
                currentQuestion = "它有什么缺点？",
                authorizedHistory = listOf(turn("t0", "Redis 持久化有哪些方式？", "RDB 与 AOF。")),
                previousTopicState = oldState,
                inheritedQueueContextMeta = InheritedQueueContextMeta(
                    questionId = 43L,
                    sessionId = "s1",
                    revision = 1,
                    text = parentA,
                ),
                currentQuestionId = 43L,
                currentQuestionRevision = 1,
            ),
        )
        assertEquals(parentA, fresh.topicRoot)
        assertFalse(fresh.confirmedConstraints.any { it.contains("CMS") })
        assertFalse(fresh.promptContext.contains("CMS"))
    }

    // ---------- 34. Same-topic >=18 turns keeps all summary provenance; revoking turn 2 drops it ----------
    @Test
    fun scenario34_eighteenTurnTopicKeepsEarlyNonRootSourceAndRevocationDropsSummary() = runBlocking {
        val controller = LocalKnowledgeController(
            storage = InMemoryKnowledgeStorage(),
            remoteImporter = KnowledgeRemoteImporter(
                object : KnowledgeHttpClient {
                    override suspend fun get(url: String, maxBytes: Int, accept: String?): KnowledgeHttpResult =
                        error("unexpected network call: $url")
                },
            ),
            semanticEncoder = HashedKnowledgeSemanticEncoder(),
            now = { 1_700_000_000_000L },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val lib = controller.createLibrary("AI-170 18 轮来源追踪撤权").getOrThrow()
        assertTrue(controller.setLibrarySelectedForSession(lib.id, true).isSuccess)
        val secret = "RevokedLegacyCache170"
        controller.importLocalFile(
            lib.id,
            "legacy-cache.txt",
            "$secret 缓存穿透方案说明。".toByteArray(),
        ) as KnowledgeImportOutcome.Success
        val injection = KnowledgeAnswerInjectionResolver.retrieve(controller, "缓存穿透方案")
        assertTrue(injection.context.contains(secret))

        val rootQuestion = "Redis 缓存穿透怎么解决？"
        val pairs = listOf(
            rootQuestion to "可以用布隆过滤器，也可以缓存空对象。",
            "布隆过滤器有什么缺点？" to "采用 $secret 方案时误判率较高。",
            "那怎么减少误判率？" to "可以增大位数组并增加哈希函数。",
            "还有别的方法吗？" to "可以结合缓存空对象。",
            "缓存空对象会不会有内存问题？" to "可以设置较短过期时间。",
            "那这个过期时间怎么设置？" to "一般设置较短过期时间并加随机抖动。",
            "如果并发很高呢？" to "可以增加限流和本地缓存。",
            "布隆过滤器容量怎么估算？" to "按数据量和误判率估算位数组大小。",
            "那误判率怎么控制？" to "通过调整哈希函数数量控制误判率。",
            "缓存空对象和布隆过滤器可以一起用吗？" to "可以组合使用以覆盖不同场景。",
            "那热点数据过期怎么办？" to "可以采用互斥重建和逻辑过期。",
            "如果缓存和数据库不一致呢？" to "先更新数据库再删除缓存。",
            "那删除缓存失败怎么办？" to "可以通过消息队列重试删除。",
            "还有更稳妥的方案吗？" to "可以订阅 binlog 异步删除缓存。",
            "那这个方案的成本高吗？" to "需要评估消息队列和运维成本。",
            "如果布隆过滤器宕机了呢？" to "可以降级到缓存空对象并限流。",
            "那怎么监控缓存穿透？" to "统计未命中率和空值缓存数量。",
            "最后还有什么需要注意的？" to "注意预热和容量规划。",
        )
        assertEquals(18, pairs.size)

        val history = mutableListOf<InterviewTurn>()
        val tracker = ConversationTopicTracker()
        pairs.forEachIndexed { index, (question, answer) ->
            val id = "t$index"
            val authorizedBefore = LocalKnowledgeHistoryGuard.authorizedHistory(history, controller)
            val resolved = ConversationContextResolver.resolve(
                ConversationContextInput(
                    sessionId = "s1",
                    currentQuestion = question,
                    authorizedHistory = authorizedBefore,
                    previousTopicState = tracker.current("s1"),
                ),
            )
            if (index == 0) {
                assertEquals(QuestionRelation.NEW_TOPIC, resolved.relation)
            } else {
                assertTrue("turn $index must stay in the same topic: $question", resolved.isFollowUp)
                assertEquals("root lost at turn $index", rootQuestion, resolved.topicRoot)
            }
            history += InterviewTurn(
                question = question,
                answer = answer,
                id = id,
                localKnowledgeSources = if (index == 1) injection.sources else emptyList(),
            )
            tracker.recordCompleted("s1", resolved, id)
        }

        val stateBefore = tracker.current("s1")!!
        assertEquals(18, stateBefore.sourceTurnIds.size)
        assertTrue(stateBefore.sourceTurnIds.containsAll((0 until 18).map { "t$it" }))
        assertTrue("turn 2 (non-root) must remain tracked", "t1" in stateBefore.sourceTurnIds)
        assertTrue(
            "revoked turn content must still be part of the accumulated summary before revocation",
            stateBefore.discussedApproaches.any { it.contains(secret) },
        )
        val provenanceBefore = LocalKnowledgeHistoryGuard.derivedProvenanceFor(
            history,
            controller,
            stateBefore.sourceTurnIds,
        )
        assertTrue(provenanceBefore.sources.containsAll(injection.sources))

        val authorizedBefore = LocalKnowledgeHistoryGuard.authorizedHistory(history, controller)
        assertEquals(18, authorizedBefore.size)
        val before = ConversationContextResolver.resolve(
            ConversationContextInput(
                sessionId = "s1",
                currentQuestion = "那这个方案还有什么风险？",
                authorizedHistory = authorizedBefore,
                previousTopicState = stateBefore,
            ),
        )
        assertTrue(before.promptContext.contains(secret))
        assertTrue(before.retrievalQuery.contains(secret))

        // Revoke the library backing the second (non-root) turn, which is far outside the 16-turn cap.
        assertTrue(controller.setLibrarySelectedForSession(lib.id, false).isSuccess)
        val authorizedAfter = LocalKnowledgeHistoryGuard.authorizedHistory(history, controller)
        assertEquals(17, authorizedAfter.size)
        assertFalse(authorizedAfter.any { it.id == "t1" })
        assertFalse(stateBefore.isUsableFor("s1", authorizedAfter))
        assertTrue(
            LocalKnowledgeHistoryGuard.derivedProvenanceFor(history, controller, stateBefore.sourceTurnIds).sources.isEmpty(),
        )

        val resent = ConversationContextResolver.resolve(
            ConversationContextInput(
                sessionId = "s1",
                currentQuestion = "那这个方案还有什么风险？",
                authorizedHistory = authorizedAfter,
                previousTopicState = stateBefore,
            ),
        )
        assertFalse(resent.promptContext.contains(secret))
        assertFalse(resent.retrievalQuery.contains(secret))
        assertFalse(resent.topicState.discussedApproaches.any { it.contains(secret) })
        assertFalse("t1" in resent.authorizationTurnIds)
        assertFalse(
            LocalKnowledgeHistoryGuard.derivedProvenanceFor(history, controller, resent.authorizationTurnIds)
                .sources.isNotEmpty(),
        )
        val fullPrompt = interviewPrompt(
            "Synthetic résumé",
            "Synthetic JD",
            "zh-CN",
            authorizedAfter,
            conversationContext = resent.promptContext,
            excludeAnswerTurnIds = setOfNotNull(resent.selectedTurnId),
        )
        assertFalse(fullPrompt.contains(secret))
    }

    private class RecordingTransport(
        private val responder: (Int, Request) -> Response,
    ) {
        val requests = CopyOnWriteArrayList<Request>()
        private val counter = AtomicInteger()
        val count: Int get() = requests.size
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val index = counter.incrementAndGet()
            requests += request
            responder(index, request)
        }.build()

        fun shutdown() {
            client.dispatcher.executorService.shutdown()
        }
    }

    private fun sseResponse(request: Request, content: String): Response {
        val frame = "data: {\"choices\":[{\"delta\":{\"content\":${JSONObject.quote(content)}},\"finish_reason\":\"stop\"}]}\n\n" +
            "data: [DONE]\n\n"
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Content-Type", "text/event-stream")
            .body(frame.toResponseBody("text/event-stream".toMediaType()))
            .build()
    }

    private fun awaitNoActiveRequests(timeoutMs: Long = 5_000L) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (InterviewNetwork.hasActiveRequests() && System.nanoTime() < deadline) Thread.sleep(5)
        assertFalse(InterviewNetwork.hasActiveRequests())
    }
}
