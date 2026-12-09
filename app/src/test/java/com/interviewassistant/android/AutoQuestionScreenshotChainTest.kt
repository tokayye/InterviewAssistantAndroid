package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Purely synthetic reproduction of the code33 "asked twice before it answered" report.
 * The two strings are the technical ASR finals described by the manager (no device screenshot,
 * audio, resume or key is read). They flow through the real TranscriptStore -> TranscriptQuestionDispatcher
 * -> QuestionQueue.collectCorrected (built-in 158-term vocabulary + legacy normalizer) -> fake answer.
 */
class AutoQuestionScreenshotChainTest {
    private val firstFinal = "spring spring mBCsp boot有什么关系以及不同点。"
    private val greeting = "你好。"
    private val secondFinal = "解释一下spring spring m bC spring boot之间有什么关系及不同点。"
    private val syntheticHints = "Java 后端工程师，熟悉 Spring Boot、MySQL、Redis。"

    private fun builtInEntries(): List<TechnicalVocabularyEntry> {
        val file = listOf(
            File("src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
            File("app/src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
        ).first { it.isFile }
        val seed = TechnicalVocabularySeedLoader.parseSeedJson(file.readText(StandardCharsets.UTF_8))
        return seed.entries.filter { it.isActive }
    }

    private class Harness(
        entries: List<TechnicalVocabularyEntry>,
        private val hints: String,
        val clock: LongArray = longArrayOf(1_000_000L),
        diagnostics: (AutoQuestionEvent) -> Unit = {},
    ) {
        val initialCount = TranscriptStore.state.value.finalizedCount
        val generation = TranscriptStore.begin()
        val queue = QuestionQueue { clock[0] }.apply { baseline(initialCount) }
        val dispatcher = TranscriptQuestionDispatcher(queue, { clock[0] }, diagnostics)
        val vocabulary = entries
        var generating = false
        var answerError = false
        val answerCalls = mutableListOf<String>()
        private var finals = 0L
        val fakeAnswer: (String) -> Unit = { question -> answerCalls += question; generating = true; answerError = false }

        fun partial(text: String) {
            TranscriptStore.update(generation) { it.copy(active = true, partial = text) }
            collect()
        }

        fun final(text: String) {
            finals++
            TranscriptStore.update(generation) {
                it.copy(active = true, partial = "", finalized = (it.finalized + text).takeLast(100),
                    finalizedCount = initialCount + finals)
            }
            collect()
        }

        fun collect(autoAssist: Boolean = true) = dispatcher.collect(
            TranscriptStore.state.value,
            autoAssist = autoAssist,
            contextHints = hints,
            isGenerating = { generating },
            canSubmit = { !answerError },
            vocabularyEntries = vocabulary,
            submitAnswer = fakeAnswer,
        )

        fun finishAnswer() { generating = false; dispatcher.drain({ generating }, { !answerError }, fakeAnswer) }
        fun failAnswer() { generating = false; answerError = true; dispatcher.onAnswerFailed() }
        fun stopAnswer() { generating = false; dispatcher.onAnswerStopped() }
    }

    @Test fun screenshotFirstUtteranceSubmitsExactlyOnceWithoutWaitingForTheRepeat() {
        TranscriptStore.clear()
        val chain = Harness(builtInEntries(), syntheticHints)

        chain.partial("spring spring mBCsp boot有什么")
        assertEquals("partial text must never submit", 0, chain.answerCalls.size)

        chain.final(firstFinal)
        assertEquals("first final must submit immediately (code33 submitted 0 here)", 1, chain.answerCalls.size)
        assertTrue(chain.answerCalls.single().contains("有什么关系以及不同点"))
        assertTrue("garbled ASR token mBCsp must not be blindly replaced", chain.answerCalls.single().contains("mBCsp"))
        assertEquals("raw transcript must stay unmodified", firstFinal, TranscriptStore.state.value.finalized.first())

        // Recount of the same finalized index must not resubmit.
        chain.collect()
        assertEquals(1, chain.answerCalls.size)

        chain.final(greeting)
        chain.final(secondFinal) // arrives while the first answer is still streaming
        chain.finishAnswer()
        assertEquals("repeat of an already in-flight question must not start a second paid request",
            1, chain.answerCalls.size)
        assertEquals(0, chain.queue.size)
    }

    @Test fun newQuestionAfterAnswerErrorIsSubmittedAutomatically() {
        TranscriptStore.clear()
        val chain = Harness(builtInEntries(), syntheticHints)
        chain.final("MySQL和Redis的区别。")
        assertEquals(1, chain.answerCalls.size)
        chain.failAnswer()

        chain.final("那索引为什么会失效？")
        assertEquals("a new finalized question must recover from the previous answer error", 2, chain.answerCalls.size)
        assertTrue(chain.answerCalls.last().contains("索引为什么会失效"))
    }

    @Test fun spokenRelationAndDifferenceVariantsAreRecognizedWithoutCorrectTechnicalNames() {
        listOf(
            firstFinal,
            "spring spring mBCsp boot有什么关系以及不同点",
            secondFinal,
            "spring，spring boot有什么关系以及不同点",
            "MySQL，Redis有什么区别",
            "Spring，Spring MVC，Spring Boot有什么关系以及不同点",
            "进程 线程 协程有什么关系以及不同点",
            "你好，spring和spring boot有什么区别",
            "Spring 和 Spring Boot 之间有什么关系及不同点",
            "Spring以及Spring Boot的关系和区别",
            "进程和线程的关系和区别",
            "进程和线程的异同",
            "有状态和无状态有什么区别",
            "无状态和有状态有什么区别",
            "spring mvc spring boot有什么区别",
            "kafka rabbitmq有什么差异",
            "进程和线程有什么关系",
            "进程、线程、协程有什么区别",
            "Redis跟Memcached到底有啥不一样",
            "HashMap和Hashtable的区别是什么",
            "两者之间有什么不同点",
            "这几种锁有什么区别呢",
            "TCP和UDP的异同",
            "MySQL和Redis都有什么区别",
            "那Spring Cloud和Dubbo的优缺点",
        ).forEach { phrase ->
            assertEquals("Should auto-submit spoken relation/difference prompt: $phrase", true, isUsefulQuestion(phrase))
        }
        assertEquals(QuestionReason.RELATION_OR_DIFFERENCE, classifyQuestion(firstFinal))
    }

    @Test fun narrationQuotesAndNegationsMentioningDifferenceStayBackground() {
        listOf(
            "我知道Spring和Spring Boot有什么区别。",
            "他问我Redis和MySQL有什么区别。",
            "他刚才问我Spring和Spring Boot有什么关系以及不同点。",
            "面试官昨天问了Spring Boot跟Spring的区别。",
            "面试官说Spring和Spring Boot的区别很大。",
            "文档里写了Spring和Spring Boot的区别。",
            "我们讨论过Spring和Spring Boot的关系。",
            "Redis和MySQL没有什么区别。",
            "Redis和MySQL之间有很大的区别。",
            "Redis和MySQL存在本质区别。",
            "这个方案和那个方案完全不同。",
            "这两个方案没什么不同。",
            "Redis和MySQL有区别。",
            "Kafka和RabbitMQ有关系。",
            "我们两个项目的架构不同。",
            "Redis和MySQL的使用场景不同。",
            "Spring Boot和Spring Cloud各有不同。",
            "Kafka和RabbitMQ在不同场景下各有优势。",
            "他们之间的关系很好。",
            "它们之间的关系。",
            "我和团队的关系",
            "不同的业务用不同的数据库。",
            "Spring Boot 用了不同的配置。",
            "你好。",
        ).forEach { phrase ->
            assertEquals("Should not auto-submit narration/quote/negation: $phrase", false, isUsefulQuestion(phrase))
        }
    }

    @Test fun relationTailFinalizedSeparatelyJoinsOnlyTheImmediatelyPrecedingFragment() {
        TranscriptStore.clear()
        val chain = Harness(builtInEntries(), syntheticHints)
        chain.final("spring spring mBCsp boot")
        assertEquals(0, chain.answerCalls.size)
        chain.final("有什么关系以及不同点。")
        assertEquals(1, chain.answerCalls.size)
        assertTrue(chain.answerCalls.single().contains("boot有什么关系以及不同点"))
        assertEquals(SpeechDecision.JOINED_FRAGMENT_QUESTION, chain.dispatcher.recentEvents()
            .last { it.kind == AutoQuestionEventKind.CLASSIFIED }.decision)

        TranscriptStore.clear()
        val separated = Harness(builtInEntries(), syntheticHints)
        separated.final("今天天气不错")
        separated.final("有什么关系以及不同点。")
        assertEquals(0, separated.answerCalls.size)
    }

    @Test fun answeredQuestionRepeatedWithinWindowIsNotChargedAgainButLaterOrAfterFailureIs() {
        TranscriptStore.clear()
        val chain = Harness(builtInEntries(), syntheticHints)
        chain.final(firstFinal)
        chain.finishAnswer()
        chain.clock[0] += 30_000
        chain.final(secondFinal)
        assertEquals("answered question repeated 30 s later", 1, chain.answerCalls.size)
        assertEquals(SpeechDecision.DUPLICATE_RECENT, chain.dispatcher.recentEvents()
            .last { it.kind == AutoQuestionEventKind.CLASSIFIED }.decision)

        chain.clock[0] += 121_000
        chain.final(secondFinal)
        assertEquals("outside the duplicate window the question is asked again", 2, chain.answerCalls.size)

        chain.failAnswer()
        chain.final(firstFinal)
        assertEquals("after a failed answer the repeat recovers automatically", 3, chain.answerCalls.size)

        chain.stopAnswer()
        chain.final(secondFinal)
        assertEquals("after the user stops an answer the repeat is allowed", 4, chain.answerCalls.size)
    }

    @Test fun similarButDifferentQuestionsAndShortFollowupsAreNotSuppressed() {
        assertEquals(false, isSameQuestion(questionCore("Spring和Spring Boot的区别"), questionCore("Spring Boot和Spring Cloud的区别")))
        assertEquals(false, isSameQuestion(questionCore("Redis和MySQL的区别"), questionCore("Redis和MongoDB的区别")))
        assertEquals(false, isSameQuestion(questionCore("MySQL的索引原理是什么"), questionCore("MySQL的事务原理是什么")))
        assertEquals(false, isSameQuestion(questionCore("Redis的RDB持久化机制是什么"), questionCore("Redis的AOF持久化机制是什么")))
        assertEquals(false, isSameQuestion(questionCore("介绍一下你在第一个项目中的职责"), questionCore("介绍一下你在第二个项目中的职责")))
        assertEquals(false, isSameQuestion(questionCore("HTTP 1.1和HTTP 2有什么区别"), questionCore("HTTP 2和HTTP 3有什么区别")))
        assertEquals(false, isSameQuestion(questionCore("Redis缓存雪崩和缓存穿透的区别"), questionCore("Redis缓存雪崩和缓存击穿的区别")))
        assertEquals(true, isSameQuestion(questionCore(firstFinal), questionCore(secondFinal)))

        TranscriptStore.clear()
        val chain = Harness(builtInEntries(), syntheticHints)
        chain.final("为什么？")
        chain.finishAnswer()
        chain.final("为什么？")
        chain.finishAnswer()
        chain.final("Redis和MySQL的区别。")
        chain.finishAnswer()
        chain.final("Redis和MongoDB的区别。")
        assertEquals(4, chain.answerCalls.size)
    }

    @Test fun questionsArrivingWhileGeneratingAreQueuedInOrderAndNotLost() {
        TranscriptStore.clear()
        val chain = Harness(builtInEntries(), syntheticHints)
        chain.final(firstFinal)
        chain.final("进程和线程有什么关系。")
        chain.partial("TCP")
        chain.final("TCP和UDP的异同。")
        assertEquals(1, chain.answerCalls.size)
        assertEquals(2, chain.queue.size)
        assertEquals(AutoQuestionBlock.GENERATING, chain.dispatcher.recentEvents()
            .last { it.kind == AutoQuestionEventKind.HELD }.blockedBy)
        chain.finishAnswer()
        assertTrue(chain.answerCalls[1].contains("进程和线程"))
        chain.finishAnswer()
        assertTrue(chain.answerCalls[2].contains("TCP和UDP"))
        assertEquals(0, chain.queue.size)
    }

    @Test fun answerErrorHoldsBacklogUntilANewQuestionThenRecordsRecoveryTiming() {
        TranscriptStore.clear()
        val chain = Harness(builtInEntries(), syntheticHints)
        chain.final(firstFinal)
        chain.final("进程和线程有什么关系。") // queued behind the in-flight answer
        chain.failAnswer()
        chain.partial("嗯")
        chain.final("我们主要使用 Java 和 MySQL")
        chain.dispatcher.drain({ chain.generating }, { !chain.answerError }, chain.fakeAnswer)
        assertEquals("non-question speech must not auto-retry after an error", 1, chain.answerCalls.size)
        assertEquals(AutoQuestionBlock.ANSWER_ERROR, chain.dispatcher.recentEvents()
            .last { it.kind == AutoQuestionEventKind.HELD }.blockedBy)

        chain.clock[0] += 4_000
        chain.final("TCP和UDP的异同。")
        assertEquals(2, chain.answerCalls.size)
        assertTrue("held backlog is submitted first, nothing is lost", chain.answerCalls[1].contains("进程和线程"))
        val recovered = chain.dispatcher.recentEvents().last { it.kind == AutoQuestionEventKind.RECOVERED_AFTER_ERROR }
        assertEquals(4_000L, recovered.sinceErrorMs)
        chain.finishAnswer()
        assertTrue(chain.answerCalls[2].contains("TCP和UDP"))
    }

    @Test fun pausedAndStartupFinalsAreNeverReplayedAfterResume() {
        TranscriptStore.clear()
        val chain = Harness(builtInEntries(), syntheticHints)
        chain.final(firstFinal)
        chain.finishAnswer()
        // Pause: finals during pause are baselined, never submitted later.
        TranscriptStore.update(chain.generation) {
            it.copy(finalized = it.finalized + "进程和线程有什么关系。", finalizedCount = it.finalizedCount + 1)
        }
        chain.collect(autoAssist = false)
        assertEquals(AutoQuestionBlock.PAUSED, chain.dispatcher.recentEvents().last().blockedBy)
        chain.collect(autoAssist = true)
        assertEquals(1, chain.answerCalls.size)
        // Resume clears duplicate memory, so a repeated question after an explicit pause/resume is answered.
        TranscriptStore.update(chain.generation) {
            it.copy(finalized = it.finalized + secondFinal, finalizedCount = it.finalizedCount + 1)
        }
        chain.collect()
        assertEquals(2, chain.answerCalls.size)
    }

    @Test fun diagnosticsCarryOnlyEnumsCountsAndTimings() {
        TranscriptStore.clear()
        val lines = mutableListOf<String>()
        val chain = Harness(builtInEntries(), syntheticHints, diagnostics = { lines += it.toLogLine() })
        chain.final(firstFinal)
        chain.final(greeting)
        chain.final(secondFinal)
        chain.failAnswer()
        chain.clock[0] += 1_500
        chain.dispatcher.onAnswerRetry()
        chain.finishAnswer()
        val exported = chain.dispatcher.exportDiagnostics()
        assertTrue(lines.any { it.startsWith("event=CLASSIFIED final=") && it.contains("decision=QUESTION reason=RELATION_OR_DIFFERENCE") })
        assertTrue(lines.any { it.contains("decision=BACKGROUND reason=NONE") })
        assertTrue(lines.any { it.contains("decision=DUPLICATE_RECENT") })
        assertTrue(lines.any { it.startsWith("event=DISPATCHED") && it.contains("waitMs=0") })
        assertTrue(lines.any { it.startsWith("event=ANSWER_FAILED") && it.contains("blockedBy=ANSWER_ERROR") })
        assertTrue(lines.any { it.startsWith("event=RETRY_DISPATCHED") && it.contains("sinceErrorMs=1500") })
        assertTrue(exported.contains("event=RETRY_DISPATCHED"))
        val forbidden = listOf("spring", "boot", "mbcsp", "关系", "不同", "你好", "解释", "Java", "Question:")
        (lines + exported.lines()).forEach { line -> forbidden.forEach { word ->
            assertTrue("diagnostic leaked text: $line", !line.lowercase().contains(word.lowercase()))
        } }
    }

    @Test fun pipelineStageNeverMasksActiveAnswerOrErrorAsNotQuestion() {
        assertEquals(
            AssistPipelineStage.ANSWER_IN_FLIGHT,
            resolveAutoAssistPipelineStage(
                currentStage = AssistPipelineStage.ANSWER_IN_FLIGHT,
                transcriptStage = AssistPipelineStage.TRANSCRIPT_FINALIZED,
                newFinalizedSpeech = true,
                generating = true,
                hasAnswerError = false,
                queuedQuestions = 0,
                lastDecision = SpeechDecision.QUESTION,
                hasActiveQuestion = true,
            ),
        )
        assertEquals(
            AssistPipelineStage.ANSWER_IN_FLIGHT,
            resolveAutoAssistPipelineStage(
                currentStage = AssistPipelineStage.ANSWER_IN_FLIGHT,
                transcriptStage = AssistPipelineStage.TRANSCRIPT_FINALIZED,
                newFinalizedSpeech = true,
                generating = true,
                hasAnswerError = false,
                queuedQuestions = 1,
                lastDecision = SpeechDecision.QUESTION,
                hasActiveQuestion = true,
            ),
        )
        assertEquals(
            AssistPipelineStage.ANSWER_ERROR,
            resolveAutoAssistPipelineStage(
                currentStage = AssistPipelineStage.ANSWER_ERROR,
                transcriptStage = AssistPipelineStage.WAITING_FOR_SPEECH,
                newFinalizedSpeech = true,
                generating = false,
                hasAnswerError = true,
                queuedQuestions = 0,
                lastDecision = SpeechDecision.BACKGROUND,
                hasActiveQuestion = true,
            ),
        )
        assertEquals(
            AssistPipelineStage.ANSWER_DELIVERED,
            resolveAutoAssistPipelineStage(
                currentStage = AssistPipelineStage.ANSWER_DELIVERED,
                transcriptStage = AssistPipelineStage.TRANSCRIPT_FINALIZED,
                newFinalizedSpeech = true,
                generating = false,
                hasAnswerError = false,
                queuedQuestions = 0,
                lastDecision = SpeechDecision.DUPLICATE_RECENT,
                hasActiveQuestion = true,
            ),
        )
        assertEquals(
            AssistPipelineStage.NOT_QUESTION,
            resolveAutoAssistPipelineStage(
                currentStage = AssistPipelineStage.WAITING_FOR_SPEECH,
                transcriptStage = AssistPipelineStage.TRANSCRIPT_FINALIZED,
                newFinalizedSpeech = true,
                generating = false,
                hasAnswerError = false,
                queuedQuestions = 0,
                lastDecision = SpeechDecision.BACKGROUND,
                hasActiveQuestion = false,
            ),
        )
    }
}
