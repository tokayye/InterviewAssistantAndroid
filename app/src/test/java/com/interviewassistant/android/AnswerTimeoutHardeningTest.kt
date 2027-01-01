package com.interviewassistant.android

import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Offline coverage for P0-1: tightened interview timeouts, early warning, hedged racing, local points and safe logs. */
class AnswerTimeoutHardeningTest {
    @Test
    fun interviewUsesTightenedPerAttemptTotalTimeoutsAndRetryBackoff() {
        assertEquals(18L, AnswerPurpose.INTERVIEW.timeoutSeconds)
        assertEquals(15L, AnswerPurpose.INTERVIEW.attemptTimeoutSeconds)
        assertEquals(4L, INTERVIEW_CONNECT_TIMEOUT_SECONDS)
        assertEquals(6L, INTERVIEW_READ_TIMEOUT_SECONDS)
        assertEquals(6_000L, INTERVIEW_FIRST_TOKEN_TIMEOUT_MS)
        assertEquals(6_000L, ANSWER_SSE_IDLE_TIMEOUT_MS)
        assertEquals(2_500L, INTERVIEW_EARLY_WARNING_MS)
        assertEquals(3_000L, INTERVIEW_HEDGE_DELAY_MS)
        assertEquals(200L, INTERVIEW_RETRY_BASE_DELAY_MS)

        val base = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
        val interview = InterviewNetwork.answerClientForPurpose(base, AnswerPurpose.INTERVIEW)
        assertEquals(4_000, interview.connectTimeoutMillis)
        assertEquals(6_000, interview.readTimeoutMillis)
        assertEquals(15_000, interview.callTimeoutMillis)

        val mock = InterviewNetwork.answerClientForPurpose(base, AnswerPurpose.MOCK_INTERVIEW)
        assertEquals(180_000, mock.callTimeoutMillis)
    }

    @Test
    fun sseHeartbeatsBeforeFirstTokenHitFirstTokenTimeout() {
        var now = 0L
        var reads = 0
        val reader = object : BufferedReader(StringReader("")) {
            override fun readLine(): String {
                reads += 1
                now += 3_000L
                return ": keep-alive"
            }
        }

        val failure = assertThrows(IOException::class.java) {
            readAnswerStream(
                reader = reader,
                onToken = {},
                providerName = "DeepSeek",
                idleTimeoutMs = ANSWER_SSE_IDLE_TIMEOUT_MS,
                firstTokenTimeoutMs = ANSWER_SSE_FIRST_TOKEN_TIMEOUT_MS,
                clockMs = { now },
            )
        }
        assertEquals("DeepSeek 响应超时，未收到有效内容", failure.message)
        assertEquals(2, reads)
        assertTrue(isRetryableAnswerFailureMessage(failure.message!!))
        assertEquals("TIMEOUT", classifyLiveFailure(failure.message!!))
    }

    @Test
    fun ssePostTokenSilenceHitsIdleTimeoutAfterFirstVisibleToken() {
        var now = 0L
        val lines = ArrayDeque(
            listOf(
                "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}",
                "",
                ": keep-alive",
                ": keep-alive",
            )
        )
        val reader = object : BufferedReader(StringReader("")) {
            override fun readLine(): String? {
                now += 3_000L
                return lines.removeFirstOrNull()
            }
        }
        val tokens = mutableListOf<String>()
        val failure = assertThrows(IOException::class.java) {
            readAnswerStream(
                reader = reader,
                onToken = tokens::add,
                providerName = "DeepSeek",
                idleTimeoutMs = ANSWER_SSE_IDLE_TIMEOUT_MS,
                firstTokenTimeoutMs = ANSWER_SSE_FIRST_TOKEN_TIMEOUT_MS,
                clockMs = { now },
            )
        }
        assertEquals("DeepSeek 响应超时，未收到有效内容", failure.message)
        assertEquals(listOf("你好"), tokens)
    }

    @Test
    fun validDataPayloadResetsPostTokenIdleWindow() {
        var now = 0L
        val lines = ArrayDeque(
            listOf(
                "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}",
                "",
                ": keep-alive",
                "data: {\"choices\":[{\"delta\":{\"content\":\"世界\"}}]}",
                "",
                "data: [DONE]",
                "",
            )
        )
        val reader = object : BufferedReader(StringReader("")) {
            override fun readLine(): String? {
                now += 2_000L
                return lines.removeFirstOrNull()
            }
        }
        val tokens = mutableListOf<String>()
        readAnswerStream(
            reader = reader,
            onToken = tokens::add,
            providerName = "DeepSeek",
            idleTimeoutMs = ANSWER_SSE_IDLE_TIMEOUT_MS,
            firstTokenTimeoutMs = ANSWER_SSE_FIRST_TOKEN_TIMEOUT_MS,
            clockMs = { now },
        )
        assertEquals(listOf("你好", "世界"), tokens)
    }

    @Test
    fun retryBackoffUsesTwoHundredAndFourHundredMilliseconds() {
        val provider = TextProvider(
            name = "DeepSeek",
            baseUrl = "https://api.example.test/v1/chat/completions",
            apiKey = "synthetic-key",
            model = "synthetic-model",
        )
        val credentials = Credentials(deepSeekKey = "synthetic-key", model = "synthetic-model")
        val request: Request = InterviewNetwork.buildRequestForProvider(
            credentials = credentials,
            provider = provider,
            system = "Synthetic system",
            question = "Synthetic question",
            purpose = AnswerPurpose.INTERVIEW,
        )
        val calls = AtomicInteger(0)
        val retryTimes = java.util.Collections.synchronizedList(mutableListOf<Long>())
        val startedAt = System.nanoTime()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                calls.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .body("busy".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()
        val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "test-answer-retry").apply { isDaemon = true }
        }
        val done = CountDownLatch(1)
        val terminal = AtomicReference<String?>()
        val finishedAt = AtomicLong(0L)
        try {
            val call = RetryingAnswerCall(
                request = request,
                attemptRequestProvider = { _, _ -> request },
                primaryProvider = provider,
                fallbackProvider = null,
                fallbackAuthorized = null,
                selectedClient = client,
                maxRetries = 2,
                baseDelayMs = INTERVIEW_RETRY_BASE_DELAY_MS,
                totalBudgetMs = 5_000L,
                onToken = {},
                onDone = { message ->
                    terminal.set(message)
                    finishedAt.set(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt))
                    done.countDown()
                },
                onRetry = { attempt, _, _ ->
                    retryTimes += TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                },
                onUsage = null,
                scheduler = scheduler,
                activeRequests = AtomicInteger(0),
                attemptSendLock = null,
            )
            call.start()
            assertTrue("terminal callback did not fire", done.await(10, TimeUnit.SECONDS))
            assertEquals(3, calls.get())
            assertEquals(2, retryTimes.size)
            assertTrue("first retry notified too late: ${retryTimes[0]}ms", retryTimes[0] < 150L)
            assertTrue("first retry backoff must be 200ms: ${retryTimes[1]}ms", retryTimes[1] >= 180L)
            assertTrue(
                "second retry backoff must be 400ms: ${finishedAt.get() - retryTimes[1]}ms",
                finishedAt.get() - retryTimes[1] >= 380L,
            )
            assertTrue("total backoff 200+400ms expected: ${finishedAt.get()}ms", finishedAt.get() >= 560L)
            assertTrue(terminal.get().orEmpty().contains("HTTP 503"))
        } finally {
            scheduler.shutdownNow()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun retryWrapperStopsAtTotalBudgetInsteadOfSchedulingAnotherAttempt() {
        val provider = TextProvider(
            name = "DeepSeek",
            baseUrl = "https://api.example.test/v1/chat/completions",
            apiKey = "synthetic-key",
            model = "synthetic-model",
        )
        val credentials = Credentials(deepSeekKey = "synthetic-key", model = "synthetic-model")
        val request: Request = InterviewNetwork.buildRequestForProvider(
            credentials = credentials,
            provider = provider,
            system = "Synthetic system",
            question = "Synthetic question",
            purpose = AnswerPurpose.INTERVIEW,
        )
        val calls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                calls.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .body("busy".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()
        val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "test-answer-retry").apply { isDaemon = true }
        }
        val done = CountDownLatch(1)
        val terminal = AtomicReference<String?>()
        val retries = AtomicInteger(0)
        try {
            val call = RetryingAnswerCall(
                request = request,
                attemptRequestProvider = { _, _ -> request },
                primaryProvider = provider,
                fallbackProvider = null,
                fallbackAuthorized = null,
                selectedClient = client,
                maxRetries = 2,
                baseDelayMs = 5_000L,
                totalBudgetMs = 3_000L,
                clockMs = { 0L },
                monoMs = { 0L },
                onToken = {},
                onDone = { message ->
                    terminal.set(message)
                    done.countDown()
                },
                onRetry = { _, _, _ -> retries.incrementAndGet() },
                onUsage = null,
                scheduler = scheduler,
                activeRequests = AtomicInteger(0),
                attemptSendLock = null,
            )
            call.start()
            assertTrue("terminal callback did not fire", done.await(10, TimeUnit.SECONDS))
            assertEquals("DeepSeek 请求超时，未能完成", terminal.get())
            assertEquals(1, calls.get())
            assertEquals(0, retries.get())
        } finally {
            scheduler.shutdownNow()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun earlyWarningFiresAtTwoPointFiveSecondsAndHedgeLaunchesAtThreeSeconds() {
        val provider = TextProvider(
            name = "DeepSeek",
            baseUrl = "https://api.example.test/v1/chat/completions",
            apiKey = "synthetic-key",
            model = "synthetic-model",
        )
        val credentials = Credentials(deepSeekKey = "synthetic-key", model = "synthetic-model")
        val request: Request = InterviewNetwork.buildRequestForProvider(
            credentials = credentials,
            provider = provider,
            system = "Synthetic system",
            question = "Synthetic question",
            purpose = AnswerPurpose.INTERVIEW,
        )
        val attempts = AtomicInteger(0)
        val hosts = java.util.Collections.synchronizedList(mutableListOf<String>())
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                hosts += chain.request().url.host
                if (attempts.incrementAndGet() == 1) {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
                    while (!chain.call().isCanceled() && System.nanoTime() < deadline) {
                        Thread.sleep(10)
                    }
                    throw IOException("synthetic slow request canceled")
                }
                sseResponse(chain, "fast hedge answer")
            }
            .build()
        val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "test-answer-retry").apply { isDaemon = true }
        }
        val startedAt = System.nanoTime()
        fun elapsedMs(): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
        val warningLatch = CountDownLatch(1)
        val hedgeLatch = CountDownLatch(1)
        val done = CountDownLatch(1)
        val doneCalls = AtomicInteger(0)
        val warningAt = AtomicLong(-1L)
        val hedgeAt = AtomicLong(-1L)
        val tokens = java.util.Collections.synchronizedList(mutableListOf<String>())
        val terminal = AtomicReference<String?>()
        try {
            val call = RetryingAnswerCall(
                request = request,
                attemptRequestProvider = { _, _ -> request },
                primaryProvider = provider,
                fallbackProvider = null,
                fallbackAuthorized = null,
                selectedClient = client,
                maxRetries = 0,
                baseDelayMs = 1L,
                totalBudgetMs = 15_000L,
                onToken = { tokens += it },
                onDone = { message ->
                    terminal.set(message)
                    doneCalls.incrementAndGet()
                    done.countDown()
                },
                onRetry = null,
                onUsage = null,
                scheduler = scheduler,
                activeRequests = AtomicInteger(0),
                attemptSendLock = null,
                earlyWarningMs = INTERVIEW_EARLY_WARNING_MS,
                hedgeDelayMs = INTERVIEW_HEDGE_DELAY_MS,
                onEarlyWarning = {
                    warningAt.compareAndSet(-1L, elapsedMs())
                    warningLatch.countDown()
                },
                onHedgeStarted = {
                    hedgeAt.compareAndSet(-1L, elapsedMs())
                    hedgeLatch.countDown()
                },
                firstTokenTimeoutMs = INTERVIEW_FIRST_TOKEN_TIMEOUT_MS,
                sseIdleTimeoutMs = ANSWER_SSE_IDLE_TIMEOUT_MS,
            )
            call.start()
            assertTrue("2.5s early warning did not fire", warningLatch.await(4, TimeUnit.SECONDS))
            assertTrue("early warning fired too early: ${warningAt.get()}ms", warningAt.get() >= 2_300L)
            assertTrue("3.0s hedge did not launch", hedgeLatch.await(4, TimeUnit.SECONDS))
            assertTrue("hedge launched too early: ${hedgeAt.get()}ms", hedgeAt.get() >= 2_800L)
            assertTrue("hedge must not precede warning", hedgeAt.get() >= warningAt.get())
            assertTrue("winner did not complete", done.await(4, TimeUnit.SECONDS))
            Thread.sleep(100)

            assertNull(terminal.get())
            assertEquals(1, doneCalls.get())
            assertEquals(listOf("fast hedge answer"), tokens)
            assertEquals(2, attempts.get())
            assertEquals(listOf("api.example.test", "api.example.test"), hosts)
        } finally {
            scheduler.shutdownNow()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun hedgeWinnerPrefersAuthorizedFallbackAndCancelsSlowPrimaryDeliveringOnce() {
        val fallback = ProviderProfile(
            id = "fallback",
            name = "Fallback",
            baseUrl = "https://fallback.example.invalid/v1",
            apiKey = "synthetic-fallback-key",
            models = listOf("fallback-model"),
            selectedModel = "fallback-model",
        )
        val credentials = Credentials(
            deepSeekKey = "synthetic-deepseek-key",
            providers = listOf(fallback),
            fallbackEnabled = true,
            fallbackProviderId = fallback.id,
            fallbackModel = "fallback-model",
        )
        val requests = java.util.Collections.synchronizedList(mutableListOf<Request>())
        val primaryCanceled = CountDownLatch(1)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request
                if (request.url.host == "api.deepseek.com") {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
                    while (!chain.call().isCanceled() && System.nanoTime() < deadline) {
                        Thread.sleep(10)
                    }
                    if (chain.call().isCanceled()) primaryCanceled.countDown()
                    throw IOException("synthetic slow primary canceled")
                }
                sseResponse(chain, "fallback fast answer")
            }
            .build()
        val warning = AtomicInteger(0)
        val hedge = AtomicInteger(0)
        val done = CountDownLatch(1)
        val doneCalls = AtomicInteger(0)
        val tokens = java.util.Collections.synchronizedList(mutableListOf<String>())
        val terminal = AtomicReference<String?>()
        val usage = AtomicReference<AnswerUsageReport?>()
        try {
            InterviewNetwork.requestAnswer(
                credentials = credentials,
                system = "fixture",
                question = "fixture",
                onToken = { tokens += it },
                onDone = { message ->
                    terminal.set(message)
                    doneCalls.incrementAndGet()
                    done.countDown()
                },
                requestClient = client,
                maxRetries = 0,
                retryBaseDelayMs = 1L,
                onUsage = { usage.set(it) },
                fallbackAuthorized = { true },
                onEarlyWarning = { warning.incrementAndGet() },
                onHedgeStarted = { hedge.incrementAndGet() },
                earlyWarningMs = 40L,
                hedgeDelayMs = 60L,
            )
            assertTrue("hedged winner did not complete", done.await(5, TimeUnit.SECONDS))
            assertTrue("slow primary request was not canceled", primaryCanceled.await(2, TimeUnit.SECONDS))
            Thread.sleep(100)

            assertNull(terminal.get())
            assertEquals(1, doneCalls.get())
            assertEquals(listOf("fallback fast answer"), tokens)
            assertEquals(2, requests.size)
            val hedgeRequest = requests.first { it.url.host == "fallback.example.invalid" }
            assertEquals("fallback-model", requestJson(hedgeRequest).getString("model"))
            assertTrue(requireNotNull(usage.get()).usedFallback)
            assertEquals("Fallback", requireNotNull(usage.get()).finalProviderName)
            assertEquals(1, warning.get())
            assertEquals(1, hedge.get())
        } finally {
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun earlyWarningAndHedgeDoNotFireWhenFirstTokenArrivesQuickly() {
        val credentials = Credentials(deepSeekKey = "synthetic-key", model = "synthetic-model")
        val attempts = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                attempts.incrementAndGet()
                sseResponse(chain, "quick answer")
            }
            .build()
        val warning = AtomicInteger(0)
        val hedge = AtomicInteger(0)
        val done = CountDownLatch(1)
        val tokens = java.util.Collections.synchronizedList(mutableListOf<String>())
        try {
            InterviewNetwork.requestAnswer(
                credentials = credentials,
                system = "fixture",
                question = "fixture",
                onToken = { tokens += it },
                onDone = { done.countDown() },
                requestClient = client,
                maxRetries = 0,
                onEarlyWarning = { warning.incrementAndGet() },
                onHedgeStarted = { hedge.incrementAndGet() },
                earlyWarningMs = 80L,
                hedgeDelayMs = 120L,
            )
            assertTrue(done.await(5, TimeUnit.SECONDS))
            Thread.sleep(180)
            assertEquals(listOf("quick answer"), tokens)
            assertEquals(1, attempts.get())
            assertEquals(0, warning.get())
            assertEquals(0, hedge.get())
        } finally {
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun localKnowledgeHighlightsShowBeforeFirstTokenAndReplaceSeamlessly() {
        fun hit(text: String, title: String) = KnowledgeSearchHit(
            chunk = KnowledgeChunk(id = "c-$title", chunkIndex = 0, text = text),
            source = KnowledgeSourceRef(
                libraryId = "lib",
                libraryName = "Library",
                documentId = "doc-$title",
                documentTitle = title,
                sourceType = KnowledgeSourceType.TEXT,
            ),
            score = 1.0,
        )
        val highlights = buildLocalAnswerHighlights(
            listOf(
                hit("STAR 法则：先讲清情境与任务。后面还有很长的一段不适合展示的正文内容。", "d1"),
                hit("**量化结果** 是面试回答的关键亮点，用数字说明影响与收益。", "d2"),
                hit("STAR 法则：先讲清情境与任务。后面还有很长的一段不适合展示的正文内容。", "d3"),
                hit("复盘时要总结可迁移的方法论。", "d4"),
            )
        )
        assertEquals(3, highlights.size)
        assertTrue(highlights.all { it.length <= 36 })
        assertFalse(highlights.any { it.contains("**") })
        assertEquals(highlights.size, highlights.toSet().size)
        assertTrue(highlights[0].startsWith("STAR 法则"))

        val localState = InterviewState(
            generating = true,
            activeQuestion = "Q",
            localAnswerHighlights = highlights,
        )
        val localContent = OverlayRenderPolicy.liveContent(localState)
        assertEquals(highlights, localContent.localAnswerHighlights)
        assertEquals("", localContent.answer)
        assertFalse(localContent.answerEarlyWarning)
        assertTrue(
            "content key must change when local points arrive",
            overlayStateContentKey(localState) != overlayStateContentKey(localState.copy(localAnswerHighlights = emptyList())),
        )

        // First valid AI body token replaces the placeholder seamlessly (no mixing with formal answer).
        val answeredState = localState.copy(
            answer = "正式回答正文",
            answerShort = "正式回答正文",
            localAnswerHighlights = emptyList(),
        )
        val answeredContent = OverlayRenderPolicy.liveContent(answeredState)
        assertEquals("正式回答正文", answeredContent.answer)
        assertTrue(answeredContent.localAnswerHighlights.isEmpty())
        assertFalse(answeredContent.answerEarlyWarning)

        // Even a stale highlight list must never mix into an answer that already has visible text.
        val staleState = localState.copy(answer = "正式回答正文", answerShort = "正式回答正文")
        val staleContent = OverlayRenderPolicy.liveContent(staleState)
        assertTrue(staleContent.localAnswerHighlights.isEmpty())

        // No local hit + 2.5s early warning: show warning + transition hint instead.
        val warningState = InterviewState(
            generating = true,
            activeQuestion = "Q",
            answerEarlyWarning = true,
        )
        val warningContent = OverlayRenderPolicy.liveContent(warningState)
        assertTrue(warningContent.localAnswerHighlights.isEmpty())
        assertTrue(warningContent.answerEarlyWarning)
        assertTrue(
            overlayStateContentKey(warningState) != overlayStateContentKey(warningState.copy(answerEarlyWarning = false)),
        )

        val zh = resourceText("src/main/res/values-zh-rCN/strings.xml", "app/src/main/res/values-zh-rCN/strings.xml")
        val en = resourceText("src/main/res/values/strings.xml", "app/src/main/res/values/strings.xml")
        assertNotNull(zh)
        assertNotNull(en)
        assertTrue(zh!!.contains("<string name=\"overlay_local_points_preview_title\">⚡ 本地要点先看（AI 生成中…）</string>"))
        assertTrue(zh.contains("响应偏慢，正在加速切换…"))
        assertTrue(zh.contains("可先复述题意/拆解维度过渡"))
        assertTrue(en!!.contains("overlay_local_points_preview_title"))
        assertTrue(en.contains("overlay_answer_early_warning"))
    }

    @Test
    fun answerAttemptLogContainsOnlyTimingsEnumsAndNoContent() {
        assertEquals(
            "attempt=2 errorClass=TIMEOUT firstTokenMs=850 elapsedMs=40123 outcome=RETRY",
            formatAnswerAttemptLog(2, "TIMEOUT", 850L, 40_123L, "RETRY"),
        )
        val hostile = formatAnswerAttemptLog(
            attempt = 1,
            errorClass = "sk-secret-key 题目正文",
            firstTokenMs = 0L,
            elapsedMs = 10L,
            outcome = "回答正文",
        )
        assertEquals("attempt=1 errorClass=UNKNOWN firstTokenMs=0 elapsedMs=10 outcome=UNKNOWN", hostile)
        assertFalse(hostile.contains("secret"))
        assertFalse(hostile.contains("题目"))
        assertFalse(hostile.contains("回答"))
    }

    @Test
    fun overlayRetryStatusIsExposedOnlyWhileGeneratingAndRetrying() {
        val retrying = OverlayRenderPolicy.liveContent(
            state = InterviewState(
                generating = true,
                answerRetryAttempt = 2,
                answerRetryMax = 2,
                answerRetryReason = "TIMEOUT",
            )
        )
        assertEquals("请求超时，正在自动重试（2/2）", retrying.answerRetryStatus)

        val firstAttempt = OverlayRenderPolicy.liveContent(state = InterviewState(generating = true))
        assertEquals("", firstAttempt.answerRetryStatus)

        val stopped = OverlayRenderPolicy.liveContent(
            state = InterviewState(
                generating = false,
                answerRetryAttempt = 1,
                answerRetryMax = 2,
                answerRetryReason = "NETWORK",
            )
        )
        assertEquals("", stopped.answerRetryStatus)

        val history = OverlayRenderPolicy.historyContent(
            liveState = InterviewState(),
            turn = InterviewTurn("Question", "Answer"),
        )
        assertEquals("", history.answerRetryStatus)
    }

    @Test
    fun pausedWithPendingAnswerUsesResumePendingActionAndExplicitCopy() {
        assertEquals(OverlayAnswerUpdatesAction.PAUSE, overlayAnswerUpdatesAction(paused = false, pending = false))
        assertEquals(OverlayAnswerUpdatesAction.PAUSE, overlayAnswerUpdatesAction(paused = false, pending = true))
        assertEquals(OverlayAnswerUpdatesAction.RESUME, overlayAnswerUpdatesAction(paused = true, pending = false))
        assertEquals(OverlayAnswerUpdatesAction.RESUME_PENDING, overlayAnswerUpdatesAction(paused = true, pending = true))

        val zh = resourceText("src/main/res/values-zh-rCN/strings.xml", "app/src/main/res/values-zh-rCN/strings.xml")
        val en = resourceText("src/main/res/values/strings.xml", "app/src/main/res/values/strings.xml")
        assertNotNull(zh)
        assertTrue(zh!!.contains("<string name=\"overlay_paused_pending_banner\">⏸ 已暂停更新 · 有 %1\$d 个新回答待查看（点击恢复）</string>"))
        assertTrue(zh.contains("<string name=\"overlay_action_paused_pending_answer_updates\">已暂停更新 · 有 %1\$d 个新回答（点击恢复）</string>"))
        assertTrue(zh.contains("<string name=\"overlay_paused_idle_banner\">⏸ 已暂停更新 · 点击恢复</string>"))
        assertTrue(en!!.contains("overlay_paused_pending_banner"))
        assertTrue(en.contains("overlay_action_paused_pending_answer_updates"))
        assertTrue(en.contains("overlay_paused_idle_banner"))
        assertTrue(en.contains("%1\$d new answer(s) waiting"))
    }

    @Test
    fun localHighlightsFilterLabelsQuestionsHeadingsAndShortFragments() {
        fun hit(text: String, title: String = "doc", score: Double = 1.0) = KnowledgeSearchHit(
            chunk = KnowledgeChunk(id = "c-$title-${text.hashCode()}", chunkIndex = 0, text = text),
            source = KnowledgeSourceRef(
                libraryId = "lib",
                libraryName = "Library",
                documentId = "doc-$title",
                documentTitle = title,
                sourceType = KnowledgeSourceType.TEXT,
            ),
            score = score,
        )
        // Every pure noise line is rejected on its own (never falls back to title/heading).
        listOf(
            "A2.", "A20.", "Q1:", "1.", "（1）", "(1)", "一、", "**短**。", "## 标题",
            "项目中有哪些亮点？", "什么是 IoC？", "目录", "Table of Contents",
            "一、Java 基础", "纯标题没有标点", "问题：Spring 是什么？", "标题：",
        ).forEach { noise ->
            assertTrue(
                "noise line must not produce a point: $noise",
                buildLocalAnswerHighlights(listOf(hit(noise))).isEmpty(),
            )
        }
        // A chunk whose leading lines are noise still yields its first real answer line.
        val mixed = buildLocalAnswerHighlights(
            listOf(
                hit(
                    "A2.\nA20.\nQ1: 项目中有哪些亮点？\n# Spring Core\n" +
                        "Spring Core 的核心是 IoC 容器与 AOP 动态代理。\n" +
                        "另一条无关要点不应该出现。",
                    "mixed",
                ),
            ),
        )
        assertEquals(listOf("Spring Core 的核心是 IoC 容器与 AOP 动态代理。"), mixed)
    }

    @Test
    fun localHighlightsRequireHighRelevanceToCurrentQuestion() {
        fun hit(text: String, title: String, score: Double = 1.0, semanticScore: Double = 0.0) =
            KnowledgeSearchHit(
                chunk = KnowledgeChunk(id = "c-$title", chunkIndex = 0, text = text),
                source = KnowledgeSourceRef(
                    libraryId = "lib",
                    libraryName = "Library",
                    documentId = "doc-$title",
                    documentTitle = title,
                    sourceType = KnowledgeSourceType.TEXT,
                ),
                score = score,
                semanticScore = semanticScore,
            )
        val hits = listOf(
            // Unrelated generic interview content that used to leak into "Spring Core".
            hit("项目中有哪些亮点？回答时突出业务价值与量化结果。", "项目中有哪些亮点？"),
            hit("Spring Boot 自动配置通过条件注解装配 Bean。", "Spring Boot"),
            // Only partially overlapping (spring but no core) and below the overlap threshold.
            hit("Spring 事务通过代理与线程绑定连接实现。", "Spring 事务"),
            // Low retrieval score is rejected even when text matches.
            hit("Spring Core 的低分片段不应展示。", "Spring Core 低分", score = 0.2),
            // High relevance: both core keywords present with a strong score.
            hit("Spring Core 的核心是 IoC 容器与 AOP 动态代理。", "Spring Core 面试要点", score = 0.9),
        )
        val highlights = buildLocalAnswerHighlights(hits, query = "介绍一下 Spring Core。")
        assertEquals(listOf("Spring Core 的核心是 IoC 容器与 AOP 动态代理。"), highlights)

        // With no query context (legacy callers/tests), only the score gate applies.
        val legacy = buildLocalAnswerHighlights(
            listOf(hit("复盘时要总结可迁移的方法论。", "d", score = 1.0)),
        )
        assertEquals(listOf("复盘时要总结可迁移的方法论。"), legacy)
    }

    @Test
    fun localHighlightsStayHiddenWhenAiFirstTokenArrivesBeforeDelay() {
        val clock = FakeRevealClock()
        val published = mutableListOf<List<String>>()
        val scheduler = LocalHighlightRevealScheduler(
            delayMs = LOCAL_HIGHLIGHT_REVEAL_DELAY_MS,
            schedule = clock::schedule,
            publish = { published += it },
        )
        assertEquals(800L, LOCAL_HIGHLIGHT_REVEAL_DELAY_MS)
        val token = scheduler.begin()
        scheduler.offer(listOf("Spring Core 通过 IoC 容器管理 Bean 生命周期。"), token)
        clock.advanceTo(300L)
        assertTrue("nothing may flash before 800ms", published.isEmpty())

        // AI first valid body token arrives at 300ms (<800ms): cancel the pending reveal.
        scheduler.onFirstBodyToken(token)
        clock.advanceTo(800L)
        clock.advanceTo(5_000L)
        assertTrue("fast AI reply must never flash local points", published.isEmpty())

        // Overlay content never contained local points for this fast turn.
        val fastState = InterviewState(
            generating = true,
            activeQuestion = "介绍一下 Spring Core。",
            answer = "正式回答正文",
            answerShort = "正式回答正文",
        )
        val fastContent = OverlayRenderPolicy.liveContent(fastState)
        assertEquals("正式回答正文", fastContent.answer)
        assertTrue(fastContent.localAnswerHighlights.isEmpty())
    }

    @Test
    fun localHighlightsAppearAfter800msAndReplaceSeamlesslyOnFirstToken() {
        val clock = FakeRevealClock()
        val published = mutableListOf<List<String>>()
        val scheduler = LocalHighlightRevealScheduler(
            delayMs = LOCAL_HIGHLIGHT_REVEAL_DELAY_MS,
            schedule = clock::schedule,
            publish = { published += it },
        )
        val token = scheduler.begin()
        val points = listOf(
            "Spring Core 的核心是 IoC 容器与 AOP 动态代理机制。",
            "Bean 默认单例，可通过作用域与生命周期回调管理。",
        )
        scheduler.offer(points, token)
        clock.advanceTo(799L)
        assertTrue("points must not appear before 800ms", published.isEmpty())
        clock.advanceTo(800L)
        assertEquals(listOf(points), published)

        // Placeholder is visible after 800ms while AI has not produced a body token.
        val waitingState = InterviewState(
            generating = true,
            activeQuestion = "介绍一下 Spring Core。",
            localAnswerHighlights = published.single(),
        )
        val waitingContent = OverlayRenderPolicy.liveContent(waitingState)
        assertEquals(points, waitingContent.localAnswerHighlights)
        assertEquals("", waitingContent.answer)
        assertTrue(
            overlayStateContentKey(waitingState) !=
                overlayStateContentKey(waitingState.copy(localAnswerHighlights = emptyList())),
        )

        // First AI body token arrives later: placeholder is removed and real answer replaces it.
        scheduler.onFirstBodyToken(token)
        val answeredState = waitingState.copy(
            answer = "Spring Core 是 Spring 框架的基础模块……",
            answerShort = "Spring Core 是 Spring 框架的基础模块……",
            localAnswerHighlights = emptyList(),
        )
        val answeredContent = OverlayRenderPolicy.liveContent(answeredState)
        assertEquals("Spring Core 是 Spring 框架的基础模块……", answeredContent.answer)
        assertTrue(answeredContent.localAnswerHighlights.isEmpty())
        assertTrue(published.size == 1)
    }

    private class FakeRevealClock {
        private data class Task(val dueAt: Long, val block: () -> Unit, var cancelled: Boolean = false)
        private var now = 0L
        private val tasks = mutableListOf<Task>()

        fun schedule(delayMs: Long, block: () -> Unit): LocalHighlightRevealHandle {
            val task = Task(now + delayMs, block)
            tasks += task
            return object : LocalHighlightRevealHandle {
                override fun cancel() {
                    task.cancelled = true
                }
            }
        }

        fun advanceTo(target: Long) {
            now = target
            tasks.filter { !it.cancelled && it.dueAt <= target }
                .sortedBy { it.dueAt }
                .forEach { task ->
                    if (!task.cancelled) {
                        task.cancelled = true
                        task.block()
                    }
                }
        }
    }

    private fun sseResponse(chain: okhttp3.Interceptor.Chain, content: String): Response {
        val payload = "data: {\"choices\":[{\"delta\":{\"content\":\"$content\"},\"finish_reason\":\"stop\"}]}\n\n" +
            "data: [DONE]\n\n"
        return Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(payload.toResponseBody("text/event-stream; charset=utf-8".toMediaType()))
            .build()
    }

    private fun requestJson(request: Request): JSONObject {
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        return JSONObject(buffer.readUtf8())
    }

    private fun resourceText(vararg candidates: String): String? =
        candidates.map(::File).firstOrNull { it.isFile }?.readText()
}
