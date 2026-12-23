package com.interviewassistant.android

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Synthetic, offline trace of the question Chinese-meaning path for the short English question
 * `Tell me about yourself.` (synthetic fixture, no user data):
 *
 * prompt/trigger -> provider request -> SSE streaming -> parser -> completeAnswerDelivery state.
 *
 * Also locks the retry-context fix: in ZH_CN mode an English question is answered in Chinese
 * (`effectiveLanguage == "zh-CN"`) while still requesting the `[中文释义]` header, so the
 * question-only retry snapshot must be registered even though the turn is not bilingual-English.
 */
class QuestionTranslationFailureTracingTest {
    private val syntheticQuestion = "Tell me about yourself."
    private val syntheticResume = "Synthetic resume: backend engineer, synthetic project."
    private val syntheticJd = "Synthetic JD: backend engineer."
    private val syntheticCredentials = Credentials(
        deepSeekKey = "synthetic-key",
        model = "deepseek-flash",
    )

    // ------------------------------------------------------------------
    // Fake offline SSE transport
    // ------------------------------------------------------------------

    private inner class SseTransport(private val contents: List<String>) {
        val requests = CopyOnWriteArrayList<Request>()
        private val index = AtomicInteger()
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val i = index.getAndIncrement()
            val content = contents.getOrNull(i) ?: error("unexpected extra request #$i")
            sseChunkedResponse(request, content)
        }.build()

        fun shutdown() {
            client.dispatcher.executorService.shutdown()
        }
    }

    private fun sseChunkedResponse(request: Request, content: String): Response {
        val frames = StringBuilder()
        // Split into tiny chunks so partial markers like "[中" cross stream events.
        content.chunked(2).forEach { piece ->
            frames.append("data: {\"choices\":[{\"delta\":{\"content\":${JSONObject.quote(piece)}}}]}\n\n")
        }
        frames.append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n")
        frames.append("data: [DONE]\n\n")
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Content-Type", "text/event-stream")
            .body(frames.toString().toResponseBody("text/event-stream".toMediaType()))
            .build()
    }

    private fun requestBodyJson(request: Request): JSONObject =
        JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())

    private fun runRequest(
        transport: SseTransport,
        prompt: String,
        question: String,
        purpose: AnswerPurpose = AnswerPurpose.INTERVIEW,
        onStreamingToken: (String, String) -> Unit = { _, _ -> },
    ): String {
        val output = StringBuffer()
        val done = CountDownLatch(1)
        var error: String? = "not-called"
        val call = InterviewNetwork.requestAnswer(
            credentials = syntheticCredentials,
            system = prompt,
            question = question,
            purpose = purpose,
            onToken = { token ->
                synchronized(output) { output.append(token) }
                onStreamingToken(output.toString(), token)
            },
            onDone = { err ->
                error = err
                done.countDown()
            },
            requestClient = transport.client,
            maxRetries = 0,
            retryBaseDelayMs = 0L,
        )
        assertTrue("request did not complete", done.await(10, TimeUnit.SECONDS))
        assertNull("request failed: $error (call=$call)", error)
        return output.toString()
    }

    private fun deliver(
        rawOutput: String,
        completed: InterviewState,
        requestChineseTranslation: Boolean,
        answerLanguage: String,
        englishSpokenStyle: String = "",
        answerChineseOverride: String? = null,
        recorded: MutableList<HistoryTurnRecord> = mutableListOf(),
    ): InterviewState {
        val coordinator = LiveHistorySaveCoordinator(isEnglishUiProvider = { false })
        return coordinator.completeAnswerDelivery(
            completed = completed,
            rawOutput = rawOutput,
            question = syntheticQuestion,
            displayQuestion = syntheticQuestion,
            requestChineseTranslation = requestChineseTranslation,
            historyWriteToken = null,
            turnStartedAt = 1_799_300_000_000L,
            selectedResumeName = "Synthetic Resume",
            recordTurn = { _, turn, _, _, _ ->
                recorded += turn
                LiveTurnRecordResult(LiveTurnRecordStatus.SAVED)
            },
            turnId = "turn-synthetic-short",
            answerLanguage = answerLanguage,
            englishSpokenStyle = englishSpokenStyle,
            answerChineseOverride = answerChineseOverride,
        )
    }

    private fun retryContextFor(delivered: InterviewState): TranslationRetryTurnContext =
        TranslationRetryTurnContext(
            turnId = delivered.history.lastOrNull()?.id ?: "turn-synthetic-short",
            questionId = 7L,
            revision = 2,
            sessionId = null,
            historyWriteToken = null,
            requestSessionId = null,
            requestSessionEpoch = 0L,
            sessionGeneration = 0L,
            question = syntheticQuestion,
            displayQuestion = syntheticQuestion,
            rawQuestion = syntheticQuestion,
            answer = delivered.answer,
            answerShort = delivered.answerShort,
            answerLanguage = delivered.activeAnswerEffectiveLanguage,
            effectiveLanguage = delivered.activeAnswerEffectiveLanguage,
            preserveTerms = emptyList(),
            requestChineseTranslation = true,
        )

    // ------------------------------------------------------------------
    // Trace: ZH_CN mode English short question, well-formed header -> READY
    // ------------------------------------------------------------------

    @Test
    fun zhCnEnglishShortQuestionWithHeaderStreamsReadyAndKeepsChineseAnswer() {
        val mode = InterviewLanguageMode.ZH_CN
        val effectiveLanguage = BilingualTranslation.resolveEffectiveAnswerLanguage(mode, syntheticQuestion)
        assertEquals("zh-CN", effectiveLanguage)
        val requestChineseTranslation = BilingualTranslation.shouldRequestQuestionChineseTranslation(
            mode = mode,
            question = syntheticQuestion,
            bilingualTranslationEnabled = true,
        )
        assertTrue(requestChineseTranslation)
        assertTrue(shouldRetainTranslationRetryContext(effectiveLanguage, requestChineseTranslation))

        val prompt = interviewPrompt(
            resume = syntheticResume,
            jd = syntheticJd,
            language = effectiveLanguage,
            history = emptyList(),
            includeChineseTranslation = requestChineseTranslation,
        )
        assertTrue(prompt.contains("Use Simplified Chinese"))
        assertTrue(prompt.contains(BilingualTranslation.HEADER_TAG))
        assertTrue(prompt.contains(BilingualTranslation.SHORT_ANSWER_TAG))
        assertFalse(prompt.contains(BilingualTranslation.ENGLISH_SHORT_ANSWER_TAG))

        val shortAnswer = "我是合成候选人，有后端服务开发经验。"
        val answerBody = "我是合成候选人，有后端服务开发经验。\n- 我会先说明背景。\n- 我会补充项目经验。\n- 我会强调协作能力。"
        val rawContent = "${BilingualTranslation.HEADER_TAG} 请介绍一下你自己。\n" +
            "${BilingualTranslation.SHORT_ANSWER_TAG}$shortAnswer\n" +
            "${BilingualTranslation.FULL_ANSWER_TAG}$answerBody"
        val transport = SseTransport(listOf(rawContent))
        try {
            val body = requestBodyJson(
                InterviewNetwork.buildRequest(
                    syntheticCredentials,
                    prompt,
                    syntheticQuestion,
                    AnswerPurpose.INTERVIEW,
                ),
            )
            assertEquals("deepseek-flash", body.getString("model"))
            assertEquals(AnswerPurpose.INTERVIEW.maxTokens, body.getInt("max_tokens"))
            assertTrue(body.getBoolean("stream"))
            val messages = body.getJSONArray("messages")
            assertEquals(prompt, messages.getJSONObject(0).getString("content"))
            assertEquals(syntheticQuestion, messages.getJSONObject(1).getString("content"))

            var sawTranslation = false
            var sawHeaderLeak = false
            val raw = runRequest(
                transport = transport,
                prompt = prompt,
                question = syntheticQuestion,
                onStreamingToken = { accumulated, _ ->
                    val parsed = BilingualTranslation.parseStreamingResponse(
                        accumulated,
                        expectTranslationHeader = true,
                        isFinal = false,
                    )
                    if (parsed.questionTranslation.isNotBlank()) sawTranslation = true
                    if (parsed.answerBody.contains(BilingualTranslation.HEADER_TAG) ||
                        parsed.answerBody.contains(BilingualTranslation.SHORT_ANSWER_TAG) ||
                        parsed.answerBody.contains(BilingualTranslation.FULL_ANSWER_TAG)
                    ) {
                        sawHeaderLeak = true
                    }
                },
            )
            assertTrue(sawTranslation)
            assertFalse(sawHeaderLeak)

            val streamingParsed = BilingualTranslation.parseStreamingResponse(
                raw,
                expectTranslationHeader = true,
                isFinal = true,
            )
            assertEquals("请介绍一下你自己。", streamingParsed.questionTranslation)
            assertEquals(answerBody, streamingParsed.answerBody)

            val completed = InterviewState(
                language = "zh-CN",
                activeAnswerEffectiveLanguage = effectiveLanguage,
                generating = true,
                activeQuestion = syntheticQuestion,
                activeQuestionRaw = syntheticQuestion,
                activeQuestionId = 7L,
                activeQuestionRevision = 2,
                activeQuestionTranslation = streamingParsed.questionTranslation,
                activeQuestionTranslationStatus = BilingualTranslationStatus.READY,
                answerTranslationStatus = BilingualTranslationStatus.NOT_NEEDED,
            )
            val recorded = mutableListOf<HistoryTurnRecord>()
            val delivered = deliver(
                rawOutput = raw,
                completed = completed,
                requestChineseTranslation = requestChineseTranslation,
                answerLanguage = effectiveLanguage,
                recorded = recorded,
            )
            assertEquals(BilingualTranslationStatus.READY, delivered.activeQuestionTranslationStatus)
            assertEquals("请介绍一下你自己。", delivered.activeQuestionTranslation)
            assertEquals("", delivered.activeQuestionTranslationError)
            assertEquals("zh-CN", delivered.activeAnswerEffectiveLanguage)
            assertEquals(BilingualTranslationStatus.NOT_NEEDED, delivered.answerTranslationStatus)
            assertEquals(answerBody, delivered.answer)
            assertEquals(shortAnswer, delivered.answerShort)
            assertEquals("", delivered.answerError)
            assertEquals("请介绍一下你自己。", recorded.single().questionTranslation)
            assertEquals("zh-CN", recorded.single().answerLanguage)
            assertEquals(answerBody, recorded.single().aiSuggestedAnswer)
        } finally {
            transport.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // Trace: ZH_CN short question missing header -> FAILED by design, answer unaffected,
    // question-only retry context is retained and retry succeeds through the translation scene.
    // ------------------------------------------------------------------

    @Test
    fun zhCnShortQuestionMissingHeaderFailsNormallyAndQuestionOnlyRetrySucceeds() {
        assertEquals("zh-CN", BilingualTranslation.resolveEffectiveAnswerLanguage(InterviewLanguageMode.ZH_CN, syntheticQuestion))
        assertTrue(
            BilingualTranslation.shouldRequestQuestionChineseTranslation(
                InterviewLanguageMode.ZH_CN,
                syntheticQuestion,
                bilingualTranslationEnabled = true,
            ),
        )

        val answerBody = "我是合成候选人，有后端服务开发经验。"
        val wholeAnswer = "${BilingualTranslation.SHORT_ANSWER_TAG}$answerBody\n" +
            "${BilingualTranslation.FULL_ANSWER_TAG}$answerBody\n- 合成要点一。\n- 合成要点二。\n- 合成要点三。"
        // Response follows the Chinese answer markers but omits the requested [中文释义] header.
        val completed = InterviewState(
            language = "zh-CN",
            activeAnswerEffectiveLanguage = "zh-CN",
            generating = true,
            activeQuestion = syntheticQuestion,
            activeQuestionRaw = syntheticQuestion,
            activeQuestionId = 7L,
            activeQuestionRevision = 2,
            answerTranslationStatus = BilingualTranslationStatus.NOT_NEEDED,
        )
        val delivered = deliver(
            rawOutput = wholeAnswer,
            completed = completed,
            requestChineseTranslation = true,
            answerLanguage = "zh-CN",
        )
        assertEquals(BilingualTranslationStatus.FAILED, delivered.activeQuestionTranslationStatus)
        assertEquals("", delivered.activeQuestionTranslation)
        assertEquals("题目中文释义未返回", delivered.activeQuestionTranslationError)
        // Same-turn Chinese answer is generated directly and stays intact.
        assertTrue(delivered.answer.contains(answerBody))
        assertFalse(delivered.generating)
        assertEquals("", delivered.answerError)
        // Registration guard retains a context for a ZH_CN English-question turn that requested meaning.
        assertEquals(
            true,
            shouldRetainTranslationRetryContext(delivered.activeAnswerEffectiveLanguage, requestChineseTranslation = true),
        )
        // Old bug shape: no context => stale and no retry possible.
        val noContext = TranslationRetryPolicy.plan(delivered, context = null, contextStillCurrent = false)
        assertFalse(noContext.allowed)
        assertEquals(TranslationRetryBlockReason.STALE_TURN, noContext.blockedReason)

        val context = retryContextFor(delivered)
        assertTrue(context.matchesActiveState(delivered))
        val decision = TranslationRetryPolicy.plan(delivered, context, contextStillCurrent = true)
        assertTrue(decision.allowed)
        assertTrue(decision.plan.retryQuestionTranslation)
        assertFalse(decision.plan.retryAnswerTranslation)
        assertFalse(decision.plan.requestsMainAnswer)

        // Question-only retry uses the dedicated translation purpose/model route and parses one line.
        val transport = SseTransport(listOf("${BilingualTranslation.HEADER_TAG} 请简单介绍一下你自己。"))
        try {
            val builtRequest = InterviewNetwork.buildRequest(
                syntheticCredentials,
                BilingualTranslation.questionChineseTranslationPrompt(),
                syntheticQuestion,
                AnswerPurpose.BILINGUAL_TRANSLATION,
            )
            val body = requestBodyJson(builtRequest)
            assertEquals(AnswerPurpose.BILINGUAL_TRANSLATION.maxTokens, body.getInt("max_tokens"))
            assertEquals(30L, AnswerPurpose.BILINGUAL_TRANSLATION.timeoutSeconds)
            assertEquals(syntheticQuestion, body.getJSONArray("messages").getJSONObject(1).getString("content"))
            val retryRaw = runRequest(
                transport = transport,
                prompt = BilingualTranslation.questionChineseTranslationPrompt(),
                question = syntheticQuestion,
                purpose = AnswerPurpose.BILINGUAL_TRANSLATION,
            )
            val parsed = BilingualTranslation.parseQuestionChineseTranslationRetry(retryRaw)
            assertEquals("请简单介绍一下你自己。", parsed)
            assertTrue(BilingualTranslation.checkNumericConsistency(syntheticQuestion, parsed).isConsistent)
            val retried = delivered.copy(
                activeQuestionTranslation = parsed,
                activeQuestionTranslationStatus = BilingualTranslationStatus.READY,
                activeQuestionTranslationError = "",
            )
            assertEquals(BilingualTranslationStatus.READY, retried.activeQuestionTranslationStatus)
            assertEquals(delivered.answer, retried.answer)
            assertTrue(retried.answer.contains(answerBody))
            assertFalse(retried.hasFailedTranslation())
        } finally {
            transport.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // Trace: EN_US short question can have question FAILED while answer translation is READY,
    // and question-only retry is still available.
    // ------------------------------------------------------------------

    @Test
    fun englishShortQuestionQuestionFailedCanCoexistWithReadyChineseAnswerTranslation() {
        val mode = InterviewLanguageMode.EN_US
        val effectiveLanguage = BilingualTranslation.resolveEffectiveAnswerLanguage(mode, syntheticQuestion)
        assertEquals("en-US", effectiveLanguage)
        assertTrue(
            BilingualTranslation.shouldRequestQuestionChineseTranslation(
                mode,
                syntheticQuestion,
                bilingualTranslationEnabled = true,
            ),
        )
        val prompt = interviewPrompt(
            resume = syntheticResume,
            jd = syntheticJd,
            language = effectiveLanguage,
            history = emptyList(),
            includeChineseTranslation = true,
        )
        assertTrue(prompt.contains(BilingualTranslation.HEADER_TAG))
        assertTrue(prompt.contains(BilingualTranslation.CHINESE_ANSWER_TAG))

        val englishShort = "I am a synthetic backend engineer."
        val englishFull = "I am a synthetic backend engineer with service experience.\n- Synthetic point one.\n- Synthetic point two.\n- Synthetic point three."
        val chineseAnswer = "我是合成后端工程师，有服务开发经验。\n- 合成要点一。\n- 合成要点二。\n- 合成要点三。"
        // Header omitted, but embedded Chinese answer translation is present and valid.
        val rawOutput = "${BilingualTranslation.ENGLISH_SHORT_ANSWER_TAG}$englishShort\n" +
            "${BilingualTranslation.CHINESE_SHORT_ANSWER_TAG}我是合成后端工程师。\n" +
            "${BilingualTranslation.FULL_ANSWER_TAG}$englishFull\n" +
            "${BilingualTranslation.CHINESE_ANSWER_TAG}$chineseAnswer"
        val parsed = BilingualTranslation.parseStreamingResponse(rawOutput, expectTranslationHeader = true, isFinal = true)
        assertEquals("", parsed.questionTranslation)
        assertEquals(englishFull, parsed.answerBody)
        assertEquals(chineseAnswer, parsed.embeddedChineseAnswer)

        val completed = InterviewState(
            language = "en-US",
            activeAnswerEffectiveLanguage = "en-US",
            generating = true,
            activeQuestion = syntheticQuestion,
            activeQuestionRaw = syntheticQuestion,
            activeQuestionId = 7L,
            activeQuestionRevision = 2,
            answerTranslationStatus = BilingualTranslationStatus.READY,
            answerChinese = chineseAnswer,
        )
        val delivered = deliver(
            rawOutput = rawOutput,
            completed = completed,
            requestChineseTranslation = true,
            answerLanguage = "en-US",
            englishSpokenStyle = EnglishSpokenStyle.NATURAL.wireValue,
        )
        assertEquals(BilingualTranslationStatus.FAILED, delivered.activeQuestionTranslationStatus)
        assertEquals("题目中文释义未返回", delivered.activeQuestionTranslationError)
        assertEquals(BilingualTranslationStatus.READY, delivered.answerTranslationStatus)
        assertEquals(chineseAnswer, delivered.answerChinese)
        assertTrue(delivered.hasFailedTranslation())

        val decision = TranslationRetryPolicy.plan(delivered, retryContextFor(delivered), contextStillCurrent = true)
        assertTrue(decision.allowed)
        assertTrue(decision.plan.retryQuestionTranslation)
        // The answer translation is already READY, so only the failed question meaning is retried.
        assertFalse(decision.plan.retryAnswerTranslation)
    }

    // ------------------------------------------------------------------
    // Registration wiring contract
    // ------------------------------------------------------------------

    @Test
    fun retryContextRegistrationHelperAndWiringCoverChineseModeEnglishQuestion() {
        assertFalse(shouldRetainTranslationRetryContext("zh-CN", requestChineseTranslation = false))
        assertTrue(shouldRetainTranslationRetryContext("zh-CN", requestChineseTranslation = true))
        assertTrue(shouldRetainTranslationRetryContext("en-US", requestChineseTranslation = false))
        assertTrue(shouldRetainTranslationRetryContext("en-US", requestChineseTranslation = true))

        val viewModelFile = listOf(
            File("src/main/java/com/interviewassistant/android/InterviewViewModel.kt"),
            File("app/src/main/java/com/interviewassistant/android/InterviewViewModel.kt"),
        ).firstOrNull { it.isFile } ?: error("InterviewViewModel.kt not found")
        val source = viewModelFile.readText()
        assertFalse(
            "translation retry registration must not be gated on en-US alone",
            source.contains("effectiveLanguage != \"en-US\""),
        )
        assertTrue(
            source.contains("shouldRetainTranslationRetryContext(effectiveAnswerLanguage, requestChineseTranslation)"),
        )
        assertTrue(source.contains("!shouldRetainTranslationRetryContext(effectiveLanguage, requestChineseTranslation)"))
    }
}
