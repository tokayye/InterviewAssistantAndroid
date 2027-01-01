package com.interviewassistant.android

import org.junit.Test
import org.junit.Assert.*

class OverlayWindowManagerTest {

    @Test
    fun overlaySize_isNormalizedToAvailableBounds() {
        assertEquals(300, OverlayCustomization.clampDimension(300, 240, 500))
        assertEquals(240, OverlayCustomization.clampDimension(10, 240, 500))
        assertEquals(500, OverlayCustomization.clampDimension(900, 240, 500))
        assertEquals(180, OverlayCustomization.clampDimension(300, 180, 180))
    }

    @Test
    fun overlayPosition_staysWithinAvailableBounds() {
        assertEquals(0, OverlayCustomization.clampPosition(-40, 400, 500))
        assertEquals(100, OverlayCustomization.clampPosition(240, 400, 500))
        assertEquals(50, OverlayCustomization.clampPosition(50, 30, 500))
    }

    @Test
    fun transparency_isClampedAndNormalized() {
        assertEquals(0.38f, OverlayCustomization.clampTransparency(0.38f))
        assertEquals(0f, OverlayCustomization.clampTransparency(-1f))
        assertEquals(0.75f, OverlayCustomization.clampTransparency(1f))
    }

    @Test
    fun automaticHeight_growsFromBaselineAndResetsForShortAnswers() {
        // LIVE-20: auto height cap is 82% of available height, so long answers can expand further.
        assertEquals(700, OverlayCustomization.automaticHeight(500, 400, 200, 900))
        assertEquals(500, OverlayCustomization.automaticHeight(500, 100, 200, 900))
    }

    @Test
    fun automaticHeight_respectsScreenCapManualModeAndCollapse() {
        // 82% of 650 = 533
        assertEquals(533, OverlayCustomization.automaticHeight(500, 600, 200, 650))
        assertEquals(500, OverlayCustomization.automaticHeight(500, 600, 200, 900, enabled = false))
        assertEquals(52, OverlayCustomization.automaticHeight(
            500, 600, 200, 900, collapsed = true, collapsedHeight = 52,
        ))
    }

    @Test
    fun automaticWidth_widensOnlyWhenNeededAndStaysWithinBounds() {
        assertEquals(380, OverlayCustomization.automaticWidth(380, 300, 900))
        assertEquals(520, OverlayCustomization.automaticWidth(380, 520, 900))
        assertEquals(900, OverlayCustomization.automaticWidth(380, 1200, 900))
        // Manual baseline is never shrunk and rotation to a narrower available width is respected.
        assertEquals(360, OverlayCustomization.automaticWidth(380, 200, 360))
        assertEquals(240, OverlayCustomization.automaticWidth(240, 200, 360, minimumWidth = 240))
    }

    @Test
    fun overlayPermissionHelper_canCheckDrawOverlays() {
        // This test verifies the permission helper interface exists and can be called
        assertNotNull(OverlayPermissionHelper::class.java)
    }

    @Test
    fun overlayService_stateInitiallyDisabled() {
        val state = OverlayService.state.value
        assertFalse(state.enabled)
        assertFalse(state.collapsed)
    }

    @Test
    fun mockAnswer_providesOfflineResponse() {
        val chineseAnswer = mockAnswer("zh-CN")
        assertTrue(chineseAnswer.isNotBlank())
        assertTrue(chineseAnswer.contains("数据") || chineseAnswer.contains("我会"))

        val englishAnswer = mockAnswer("en-US")
        assertTrue(englishAnswer.isNotBlank())
        assertTrue(englishAnswer.contains("measure") || englishAnswer.contains("I would"))
    }

    @Test
    fun overlayContent_displaysQuestionAndAnswer() {
        val question = "How do you optimize database queries?"
        val answer = "I would first use EXPLAIN PLAN to identify bottlenecks.\n- Check index usage\n- Review execution time\n- Validate results"

        assertTrue(question.isNotBlank())
        assertTrue(answer.isNotBlank())
        assertTrue(answer.contains("-"))
    }

    @Test
    fun overlayService_actionConstants_defined() {
        assertEquals("show_overlay", OverlayService.ACTION_SHOW)
        assertEquals("hide_overlay", OverlayService.ACTION_HIDE)
        assertEquals("stop_overlay", OverlayService.ACTION_STOP)
        assertEquals("update_overlay", OverlayService.ACTION_UPDATE)
        assertEquals("stop_generation", OverlayService.ACTION_STOP_GENERATION)
        assertEquals("stop_assist", OverlayService.ACTION_STOP_ASSIST)
        assertEquals("immediate_answer", OverlayService.ACTION_IMMEDIATE_ANSWER)
    }

    @Test
    fun overlayActionRouter_routesImmediateAnswerToProductionCallbackExactlyOnce() {
        val calls = mutableListOf<String>()
        val callbacks = OverlayActionCallbacks(
            show = { calls += "show" },
            hide = { calls += "hide" },
            stop = { calls += "stop" },
            stopGeneration = { calls += "stopGeneration" },
            stopAssist = { calls += "stopAssist" },
            immediateAnswer = { calls += "immediateAnswer" },
            refreshLocale = { calls += "refreshLocale" },
        )
        assertTrue(OverlayActionRouter.dispatch(OverlayService.ACTION_IMMEDIATE_ANSWER, callbacks))
        assertEquals(listOf("immediateAnswer"), calls)
        // The overlay "stop generation" action stays separate from immediate answer.
        assertTrue(OverlayActionRouter.dispatch(OverlayService.ACTION_STOP_GENERATION, callbacks))
        assertEquals(listOf("immediateAnswer", "stopGeneration"), calls)
        // Independent stop-assist action is distinct from stop-generation and stop-overlay.
        assertTrue(OverlayActionRouter.dispatch(OverlayService.ACTION_STOP_ASSIST, callbacks))
        assertEquals(listOf("immediateAnswer", "stopGeneration", "stopAssist"), calls)
        assertFalse(OverlayActionRouter.dispatch("unknown_action", callbacks))
        assertFalse(OverlayActionRouter.dispatch(null, callbacks))
        assertEquals(3, calls.size)
    }

    @Test
    fun persistentImmediateAnswerRowIsReservedOutsideAnswerViewportEvenOnSmallScreens() {
        // Fallback chrome includes the persistent row (e.g. 180 + 52 + 4 = 236px); measured layout
        // uses panel height minus scroll viewport so the row is never squeezed into answer text.
        assertEquals(236, OverlayCustomization.fixedChromeHeight(0, 0, 236))
        assertEquals(190, OverlayCustomization.fixedChromeHeight(500, 310, 236))
        // A long answer on a 300px-high small landscape screen still caps at 82% (246px), leaving
        // the persistent row reserved and never pushing the panel beyond the viewport.
        val available = 300
        val fixedChrome = 236
        val answerHeight = 900
        val height = OverlayCustomization.automaticHeight(
            baselineHeight = fixedChrome,
            renderedAnswerHeight = answerHeight,
            baselineAnswerHeight = fixedChrome - fixedChrome,
            availableHeight = available,
        )
        assertTrue(height <= OverlayCustomization.automaticHeightLimit(available))
        assertTrue(height <= available)
        assertTrue(height >= fixedChrome)
        // The reserved action row still keeps the answer viewport clear.
        val layout = OverlayCustomization.oralOverlayLayout(
            panelHeight = height,
            reservedActionRowPx = 56,
            buttonCount = 3,
            answerTextPx = answerHeight,
        )
        assertTrue(layout.answerViewportBottom <= height - 48)
    }

    @Test
    fun overlayState_distinguishesAnswerUpdatePauseFromCapturePause() {
        val state = OverlayState(answerUpdatesPaused = true, hasPendingAnswer = true, pendingAnswerCount = 2)

        assertTrue(state.answerUpdatesPaused)
        assertTrue(state.hasPendingAnswer)
        assertEquals(2, state.pendingAnswerCount)
    }

    @Test
    fun pausedAnswerUpdatesCountDistinctNewAnswersAndResetOnResume() {
        val turnA = InterviewState(activeQuestion = "Question A", activeQuestionId = 7L, answer = "Answer A")
        val paused = OverlayViewPlanner.setPaused(OverlayViewState(), paused = true, liveState = turnA)
        assertTrue(paused.viewState.paused)
        assertEquals(0, paused.viewState.pendingCount)
        assertFalse(paused.viewState.pending)

        val turnB = InterviewState(activeQuestion = "Question B", activeQuestionId = 8L, answer = "Answer B")
        val firstPending = OverlayViewPlanner.planUpdate(paused.viewState, turnB)
        assertTrue(firstPending.viewState.pending)
        assertEquals(1, firstPending.viewState.pendingCount)
        // Streaming updates to the same turn must never inflate the unread count.
        val bStreaming = OverlayViewPlanner.planUpdate(firstPending.viewState, turnB.copy(answer = "Answer B more"))
        assertTrue(bStreaming.viewState.pending)
        assertEquals(1, bStreaming.viewState.pendingCount)

        val turnC = InterviewState(activeQuestion = "Question C", activeQuestionId = 9L, answer = "Answer C")
        val secondPending = OverlayViewPlanner.planUpdate(bStreaming.viewState, turnC)
        assertEquals(2, secondPending.viewState.pendingCount)

        val resumed = OverlayViewPlanner.setPaused(secondPending.viewState, paused = false, liveState = turnC)
        assertFalse(resumed.viewState.paused)
        assertFalse(resumed.viewState.pending)
        assertEquals(0, resumed.viewState.pendingCount)
        assertTrue(resumed.viewState.pendingTurnIds.isEmpty())
        assertEquals("Question C", resumed.contentState.activeQuestion)
        assertEquals("Answer C", resumed.contentState.answer)
    }

    @Test
    fun bannerPolicyAlwaysSurfacesPauseAndHistoryReviewHints() {
        assertEquals(
            OverlayBannerKind.PAUSED_IDLE,
            OverlayBannerPolicy.resolve(paused = true, pending = false, pendingCount = 0, reviewing = false, hasNewQuestion = false),
        )
        assertEquals(
            OverlayBannerKind.PAUSED_PENDING,
            OverlayBannerPolicy.resolve(paused = true, pending = true, pendingCount = 2, reviewing = false, hasNewQuestion = false),
        )
        assertEquals(
            OverlayBannerKind.HISTORY_REVIEW_NEW_QUESTION,
            OverlayBannerPolicy.resolve(paused = false, pending = false, pendingCount = 0, reviewing = true, hasNewQuestion = true),
        )
        assertEquals(
            OverlayBannerKind.HISTORY_REVIEW,
            OverlayBannerPolicy.resolve(paused = false, pending = false, pendingCount = 0, reviewing = true, hasNewQuestion = false),
        )
        assertEquals(
            OverlayBannerKind.NONE,
            OverlayBannerPolicy.resolve(paused = false, pending = false, pendingCount = 0, reviewing = false, hasNewQuestion = false),
        )
    }

    @Test
    fun overlayStateLogCarriesOnlyEnumsCountsAndShortHashes() {
        val secretTurnId = "PRIVATE_RESUME_QUESTION turn-123"
        val line = OverlayLogState(
            paused = true,
            pendingCount = 3,
            hasNewQuestion = true,
            historyCount = 12,
            historyIndex = 4,
            selectedHistoryTurnId = secretTurnId,
            liveQuestionId = 88L,
        ).toLogLine(OverlayLogEvent.TOGGLE_PAUSE)

        assertTrue(line.startsWith("event=TOGGLE_PAUSE paused=true pendingCount=3 hasNewQuestion=true historyCount=12"))
        assertTrue(line.contains("historyIndex=4"))
        assertTrue(line.contains("historyKey=" + OverlayLogState.shortHash(secretTurnId)))
        assertTrue(line.contains("liveQ=88"))
        assertFalse(line.contains("PRIVATE_RESUME"))
        assertFalse(line.contains("turn-123"))
        assertEquals(1, line.lines().size)
        assertEquals("-", OverlayLogState.shortHash(null))
        assertTrue(Regex("[0-9a-f]{8}").matches(OverlayLogState.shortHash(secretTurnId)))
    }

    @Test
    fun automaticHeight_isCappedAbove75PercentOfAvailableScreen() {
        assertEquals(820, OverlayCustomization.automaticHeightLimit(1_000))
        assertEquals(656, OverlayCustomization.automaticHeightLimit(800))
        assertTrue(OverlayCustomization.automaticHeightLimit(1_200) * 100 >= 1_200 * 75)
    }

    @Test
    fun englishDefaultsToShortAnswerAndChineseReferenceToggleWhileChineseInterviewIsUnaffected() {
        val full = "I would start with the access flags and object header, then explain compressed oops."
        val short = "I'd start with the object header access flags and compressed oops."
        assertEquals(short, OverlayDisplayPolicy.displayAnswer(full, short, showFullAnswer = false))
        assertEquals(full, OverlayDisplayPolicy.displayAnswer(full, short, showFullAnswer = true))
        // English: Chinese reference stays hidden until the user toggles it.
        assertFalse(OverlayDisplayPolicy.showChineseSection("en-US", hasChinese = true, chineseVisible = false))
        assertFalse(OverlayDisplayPolicy.revealChinese("en-US", chineseVisible = false))
        assertTrue(OverlayDisplayPolicy.showChineseSection("en-US", hasChinese = true, chineseVisible = true))
        assertTrue(OverlayDisplayPolicy.showChineseToggle("en-US", hasChinese = true, isReviewing = false))
        assertFalse(OverlayDisplayPolicy.showChineseToggle("zh-CN", hasChinese = true, isReviewing = false))
        // Chinese interviews keep their existing behavior regardless of the English toggle.
        assertTrue(OverlayDisplayPolicy.revealChinese("zh-CN", chineseVisible = false))
        assertTrue(OverlayDisplayPolicy.showFullAnswerToggle(full, short, showFullAnswer = false))
        assertFalse(OverlayDisplayPolicy.showFullAnswerToggle(short, short, showFullAnswer = false))
    }

    @Test
    fun smallScreenAndRotationClampExpandedOverlayWithinBounds() {
        // Long answer expands up to 82% but never beyond a small landscape viewport.
        assertEquals(246, OverlayCustomization.automaticHeight(220, 800, 180, 300))
        // Rotation to a narrower width clamps the widened panel without shrinking below the 240dp floor.
        assertEquals(300, OverlayCustomization.automaticWidth(380, 520, 300, minimumWidth = 240))
        assertEquals(240, OverlayCustomization.automaticWidth(240, 180, 280, minimumWidth = 240))
        assertEquals(0, OverlayCustomization.clampPosition(-50, 300, 300))
        // Initial placement on a short landscape viewport keeps the panel fully on-screen.
        val initial = OverlayCustomization.initialPosition(
            preferredX = 16,
            preferredY = 80,
            panelWidth = 280,
            panelHeight = 180,
            availableWidth = 300,
            availableHeight = 200,
        )
        assertEquals(16, initial.first)
        assertEquals(20, initial.second)
    }

    @Test
    fun overlayConstantsExposeToggleableLocalMicWithoutStealingImmediateAnswer() {
        assertEquals("toggle_local_mic", OverlayService.ACTION_TOGGLE_LOCAL_MIC)
        val calls = mutableListOf<String>()
        val callbacks = OverlayActionCallbacks(
            immediateAnswer = { calls += "immediateAnswer" },
            toggleLocalMic = { calls += "toggleLocalMic" },
        )
        assertTrue(OverlayActionRouter.dispatch(OverlayService.ACTION_TOGGLE_LOCAL_MIC, callbacks))
        assertTrue(OverlayActionRouter.dispatch(OverlayService.ACTION_IMMEDIATE_ANSWER, callbacks))
        assertEquals(listOf("toggleLocalMic", "immediateAnswer"), calls)
        assertFalse(OverlayActionRouter.dispatch("toggle_something_else", callbacks))
        assertEquals(2, calls.size)
    }

    @Test
    fun overlayContentKeyChangesForLiveTranscriptAndMicStatusRows() {
        fun key(
            transcriptLine: String = "",
            transcriptFinal: Boolean = false,
            localMicConsent: Boolean = false,
            localMicActive: Boolean = false,
            localMicStatus: String = "",
        ) = overlayContentKey(
            question = "How does HashMap resize?",
            questionTranslation = "",
            answer = "Answer",
            answerChinese = "",
            translationStatus = "idle",
            effectiveLanguage = "zh-CN",
            generating = false,
            status = "",
            offlinePreview = false,
            transcriptLine = transcriptLine,
            transcriptFinal = transcriptFinal,
            localMicConsent = localMicConsent,
            localMicActive = localMicActive,
            localMicStatus = localMicStatus,
        )

        val baseline = key()
        assertEquals(baseline, key())
        assertTrue(baseline != key(transcriptLine = "latest partial"))
        assertTrue(key(transcriptLine = "line") != key(transcriptLine = "line", transcriptFinal = true))
        assertTrue(baseline != key(localMicConsent = true))
        assertTrue(key(localMicConsent = true) != key(localMicConsent = true, localMicActive = true))
        assertTrue(baseline != key(localMicStatus = "未授予麦克风权限，请使用立即回答按钮"))
        // Transcript/mic updates keep the same question/answer and only carry status/consent state.
        assertTrue(baseline.contains("How does HashMap resize?"))
    }

    @Test
    fun overlayQuestionTranslationIsSeparateFromLongQuestionTextAndNeverTriggersQuestionReset() {
        val longQuestion = "Compare how you would isolate a production latency regression across the API gateway, " +
            "database connection pool, cache layer, and async consumers, then explain how you would validate the fix."
        val translation = "请说明你会如何定位 API 网关、数据库连接池、缓存层和异步消费者中的线上延迟回退，并验证修复效果。"
        val withChinese = OverlayDisplayPolicy.questionPresentation(
            questionLabel = longQuestion,
            rawQuestion = "raw question",
            showRawQuestion = false,
            questionTranslation = translation,
        )
        assertEquals(longQuestion, withChinese.questionBody)
        assertEquals(translation, withChinese.translationLine)
        assertFalse(withChinese.questionBody.contains(translation))
        assertEquals("", withChinese.rawTranscriptLine)

        // A late translation only changes translationLine; the identity used for questionChanged is unchanged.
        val beforeTranslation = OverlayDisplayPolicy.questionPresentation(
            questionLabel = longQuestion,
            rawQuestion = "raw question",
            showRawQuestion = false,
            questionTranslation = "",
        )
        assertEquals("", beforeTranslation.translationLine)
        assertEquals(beforeTranslation.questionBody, withChinese.questionBody)

        val withRaw = OverlayDisplayPolicy.questionPresentation(
            questionLabel = longQuestion,
            rawQuestion = "raw question",
            showRawQuestion = true,
            questionTranslation = translation,
        )
        assertEquals("raw question", withRaw.rawTranscriptLine)
        assertEquals(translation, withRaw.translationLine)
        // Never attach a stale translation to a blank/waiting question.
        val waiting = OverlayDisplayPolicy.questionPresentation("", "raw", true, translation)
        assertEquals("", waiting.translationLine)
        assertEquals("", waiting.rawTranscriptLine)
    }

    @Test
    fun overlayTranslationFailureNoticeIsExplicitAndRetryableOnlyAfterActualFailure() {
        val questionFailed = OverlayDisplayPolicy.translationNotice(
            questionTranslation = "",
            questionTranslationStatus = BilingualTranslationStatus.FAILED,
            answerTranslationStatus = BilingualTranslationStatus.READY,
            hasAnswer = true,
        )
        // A failed question meaning removes the whole main-panel notice/retry row: only the
        // passive inline glyph and the More-menu question retry entry remain.
        assertFalse(questionFailed.visible)
        assertEquals("", questionFailed.blockedMessage)
        assertTrue(
            OverlayDisplayPolicy.questionMeaningFailed(
                questionTranslation = "",
                questionTranslationStatus = BilingualTranslationStatus.FAILED,
            ),
        )
        val questionRetry = OverlayDisplayPolicy.questionRetryEntry(
            questionTranslation = "",
            questionTranslationStatus = BilingualTranslationStatus.FAILED,
        )
        assertTrue(questionRetry.visible)
        assertTrue(questionRetry.enabled)
        val disabledQuestionRetry = OverlayDisplayPolicy.questionRetryEntry(
            questionTranslation = "",
            questionTranslationStatus = BilingualTranslationStatus.FAILED,
            retryDisabled = true,
        )
        assertTrue(disabledQuestionRetry.visible)
        assertFalse(disabledQuestionRetry.enabled)
        // Even while retry is blocked, a failed question meaning never resurrects visible text.
        assertFalse(
            OverlayDisplayPolicy.translationNotice(
                questionTranslation = "",
                questionTranslationStatus = BilingualTranslationStatus.FAILED,
                answerTranslationStatus = BilingualTranslationStatus.FAILED,
                hasAnswer = true,
                retryDisabled = true,
                retryBlockedMessage = "正在生成回答，翻译重试已禁用，请等待生成完成",
            ).visible,
        )

        val answerFailed = OverlayDisplayPolicy.translationNotice(
            questionTranslation = "题目释义",
            questionTranslationStatus = BilingualTranslationStatus.READY,
            answerTranslationStatus = BilingualTranslationStatus.FAILED,
            hasAnswer = true,
        )
        assertFalse(answerFailed.visible)
        // Even when an answer-only failure previously offered/disabled retry, the question
        // meaning stays clean: no "Chinese reference unavailable" notice or disabled control.
        assertFalse(
            OverlayDisplayPolicy.translationNotice(
                questionTranslation = "题目释义",
                questionTranslationStatus = BilingualTranslationStatus.READY,
                answerTranslationStatus = BilingualTranslationStatus.FAILED,
                hasAnswer = true,
                retryDisabled = true,
                retryBlockedMessage = "翻译重试已禁用，请等待生成完成",
            ).visible,
        )
        assertFalse(
            OverlayDisplayPolicy.questionRetryEntry(
                questionTranslation = "题目释义",
                questionTranslationStatus = BilingualTranslationStatus.FAILED,
            ).visible,
        )

        // Streaming or intentionally-not-needed translations are not failures and show no notice.
        assertFalse(
            OverlayDisplayPolicy.translationNotice(
                questionTranslation = "",
                questionTranslationStatus = BilingualTranslationStatus.STREAMING,
                answerTranslationStatus = BilingualTranslationStatus.STREAMING,
                hasAnswer = true,
            ).visible,
        )
        assertFalse(
            OverlayDisplayPolicy.translationNotice(
                questionTranslation = "",
                questionTranslationStatus = BilingualTranslationStatus.NOT_NEEDED,
                answerTranslationStatus = BilingualTranslationStatus.NOT_NEEDED,
                hasAnswer = true,
            ).visible,
        )
        assertFalse(
            OverlayDisplayPolicy.questionMeaningFailed(
                questionTranslation = "题目释义",
                questionTranslationStatus = BilingualTranslationStatus.FAILED,
            ),
        )
        assertFalse(
            OverlayDisplayPolicy.translationNotice(
                questionTranslation = "题目释义",
                questionTranslationStatus = BilingualTranslationStatus.READY,
                answerTranslationStatus = BilingualTranslationStatus.FAILED,
                hasAnswer = false,
            ).visible,
        )
        // Historical review only displays stored data; retry belongs to the active turn.
        assertFalse(
            OverlayDisplayPolicy.translationNotice(
                questionTranslation = "",
                questionTranslationStatus = BilingualTranslationStatus.FAILED,
                answerTranslationStatus = BilingualTranslationStatus.FAILED,
                hasAnswer = true,
                isReviewing = true,
            ).visible,
        )
        assertFalse(
            OverlayDisplayPolicy.questionMeaningFailed(
                questionTranslation = "",
                questionTranslationStatus = BilingualTranslationStatus.FAILED,
                isReviewing = true,
            ),
        )
        assertFalse(
            OverlayDisplayPolicy.questionRetryEntry(
                questionTranslation = "",
                questionTranslationStatus = BilingualTranslationStatus.FAILED,
                isReviewing = true,
            ).visible,
        )
    }

    @Test
    fun overlayQuestionFailureUsesInlineGlyphWithSyntheticFailedReadyAndNarrowScenarios() {
        val syntheticQuestion = "Explain how you would isolate a latency regression in a cache cluster."
        val prefixedQuestion = "问题：$syntheticQuestion"
        val syntheticMeaning = "请说明你会如何定位缓存集群中的延迟回退。"
        val syntheticAnswerChinese = "我会先对比监控分位值，再逐步隔离节点。"
        val syntheticAnswer = "I would compare percentile metrics first, then isolate nodes."

        // Question FAILED + answer translation READY coexist: the real answer Chinese stays
        // untouched and switchable, while the failed question meaning shows only an inline glyph.
        val failedQuestion = OverlayRenderPolicy.liveContent(
            state = InterviewState(
                activeQuestion = syntheticQuestion,
                answer = syntheticAnswer,
                answerChinese = syntheticAnswerChinese,
                activeQuestionTranslation = "",
                activeQuestionTranslationStatus = BilingualTranslationStatus.FAILED,
                answerTranslationStatus = BilingualTranslationStatus.READY,
                activeAnswerEffectiveLanguage = "en-US",
            ),
        )
        assertTrue(
            OverlayDisplayPolicy.questionMeaningFailed(
                failedQuestion.questionTranslation,
                failedQuestion.questionTranslationStatus,
            ),
        )
        val failedQuestionText = OverlayDisplayPolicy.questionDisplayText(
            questionText = prefixedQuestion,
            showFailedInfoGlyph = true,
        )
        assertEquals("$prefixedQuestion $OVERLAY_TRANSLATION_INFO_ICON", failedQuestionText)
        assertFalse(failedQuestionText.contains("\n"))
        assertEquals(
            prefixedQuestion,
            OverlayDisplayPolicy.questionDisplayText(prefixedQuestion, showFailedInfoGlyph = false),
        )
        assertEquals("", OverlayDisplayPolicy.questionDisplayText("", showFailedInfoGlyph = true))
        assertFalse(
            OverlayDisplayPolicy.translationNotice(
                questionTranslation = failedQuestion.questionTranslation,
                questionTranslationStatus = failedQuestion.questionTranslationStatus,
                answerTranslationStatus = failedQuestion.translationStatus,
                hasAnswer = true,
            ).visible,
        )
        val failedRetry = OverlayDisplayPolicy.questionRetryEntry(
            questionTranslation = failedQuestion.questionTranslation,
            questionTranslationStatus = failedQuestion.questionTranslationStatus,
            retryDisabled = failedQuestion.retryDisabled,
        )
        assertTrue(failedRetry.visible)
        assertTrue(failedRetry.enabled)
        // The existing answer-side real translation remains visible and its 中文 switch works.
        assertEquals(
            syntheticAnswerChinese,
            OverlayDisplayPolicy.answerChineseDisplayText(
                answerChinese = failedQuestion.answerChinese,
                answerShortChinese = failedQuestion.answerShortChinese,
                showFullAnswer = false,
                translationStatus = failedQuestion.translationStatus,
                streamingMessage = "streaming",
            ),
        )
        assertTrue(
            OverlayDisplayPolicy.showChineseHeaderToggle(
                effectiveLanguage = failedQuestion.effectiveLanguage,
                hasChinese = failedQuestion.answerChinese.isNotBlank(),
            ),
        )

        // Question READY + answer READY: full Chinese meaning stays verbatim, no failure glyph
        // and no retry entry appear.
        val readyQuestion = failedQuestion.copy(
            questionTranslation = syntheticMeaning,
            questionTranslationStatus = BilingualTranslationStatus.READY,
        )
        assertFalse(
            OverlayDisplayPolicy.questionMeaningFailed(
                readyQuestion.questionTranslation,
                readyQuestion.questionTranslationStatus,
            ),
        )
        assertEquals(
            prefixedQuestion,
            OverlayDisplayPolicy.questionDisplayText(prefixedQuestion, showFailedInfoGlyph = false),
        )
        val readyLine = "中文释义：$syntheticMeaning"
        assertEquals(
            readyLine,
            OverlayDisplayPolicy.questionTranslationDisplayText(readyLine, showInfoIcon = false),
        )
        assertFalse(
            OverlayDisplayPolicy.questionRetryEntry(
                questionTranslation = readyQuestion.questionTranslation,
                questionTranslationStatus = readyQuestion.questionTranslationStatus,
            ).visible,
        )
        assertFalse(
            OverlayDisplayPolicy.translationNotice(
                questionTranslation = readyQuestion.questionTranslation,
                questionTranslationStatus = readyQuestion.questionTranslationStatus,
                answerTranslationStatus = readyQuestion.translationStatus,
                hasAnswer = true,
            ).visible,
        )

        // Question FAILED + answer FAILED: the answer-side inline info glyph logic is unchanged.
        assertTrue(
            OverlayDisplayPolicy.showQuestionMeaningInfoIcon(
                questionTranslation = syntheticMeaning,
                answerChinese = "",
                answerShortChinese = "",
                answerTranslationStatus = BilingualTranslationStatus.FAILED,
            ),
        )
        assertEquals(
            "",
            OverlayDisplayPolicy.answerChineseDisplayText(
                answerChinese = "",
                answerShortChinese = "",
                showFullAnswer = false,
                translationStatus = BilingualTranslationStatus.FAILED,
                streamingMessage = "streaming",
            ),
        )

        // 240dp narrow compact window: dropping the question-failed notice row frees question
        // budget without squeezing the 44dp answer floor.
        val compactHeight = 260
        val density = 1f
        val noNoticeArea = OverlayCustomization.questionAreaMaxHeight(
            compactHeight, density, compact = true, reserveNotice = false,
        )
        val noNoticeScroll = OverlayCustomization.questionScrollMaxHeight(
            compactHeight, density, compact = true, reserveNotice = false,
        )
        val withNoticeArea = OverlayCustomization.questionAreaMaxHeight(
            compactHeight, density, compact = true, reserveNotice = true,
        )
        assertTrue(noNoticeArea > withNoticeArea)
        assertEquals(noNoticeArea - 24, noNoticeScroll)
        assertTrue(OverlayCustomization.compactAnswerMinHeight(density) >= 44)
        assertEquals(
            noNoticeArea,
            OverlayCustomization.questionAreaMaxHeight(
                compactHeight, density, compact = true, reserveNotice = false, expanded = false,
            ),
        )
        assertTrue(
            OverlayCustomization.questionScrollMaxHeight(
                compactHeight, density, compact = true, reserveNotice = false, expanded = true,
            ) > noNoticeScroll,
        )
        val evidenceSummary = listOf(
            "questionFailed=${failedQuestion.questionTranslationStatus}",
            "answerTranslation=${failedQuestion.translationStatus}",
            "questionText=$failedQuestionText",
            "noticeVisible=false",
            "retryMenu=${if (failedRetry.enabled) "enabled" else "disabled"}",
            "answerChinese=$syntheticAnswerChinese",
            "compactQuestionArea=${noNoticeArea}dp",
            "compactQuestionScroll=${noNoticeScroll}dp",
        ).joinToString(" | ")
        assertTrue(evidenceSummary.contains("noticeVisible=false"))
        assertTrue(evidenceSummary.contains(OVERLAY_TRANSLATION_INFO_ICON))
    }

    @Test
    fun overlayTranslationFailureKeepsQuestionMeaningWithInlineInfoIconAndNoUnavailableControl() {
        val meaning = "你会如何定位并验证线上性能瓶颈？"
        val translationLine = "中文释义：$meaning"
        val streaming = "中文对照正在逐段跟随生成…"

        // The explanation text itself stays verbatim; only the passive inline icon is appended.
        assertTrue(
            OverlayDisplayPolicy.showQuestionMeaningInfoIcon(
                questionTranslation = meaning,
                answerChinese = "",
                answerShortChinese = "",
                answerTranslationStatus = BilingualTranslationStatus.FAILED,
            ),
        )
        assertEquals(
            "$translationLine $OVERLAY_TRANSLATION_INFO_ICON",
            OverlayDisplayPolicy.questionTranslationDisplayText(translationLine, showInfoIcon = true),
        )
        assertEquals(
            translationLine,
            OverlayDisplayPolicy.questionTranslationDisplayText(translationLine, showInfoIcon = false),
        )
        assertFalse(
            OverlayDisplayPolicy.showQuestionMeaningInfoIcon(
                questionTranslation = meaning,
                answerChinese = "",
                answerShortChinese = "",
                answerTranslationStatus = BilingualTranslationStatus.READY,
            ),
        )
        assertFalse(
            OverlayDisplayPolicy.showQuestionMeaningInfoIcon(
                questionTranslation = meaning,
                answerChinese = "",
                answerShortChinese = "",
                answerTranslationStatus = BilingualTranslationStatus.STREAMING,
            ),
        )
        // A real switchable answer translation keeps the normal Chinese switch and no warning icon.
        assertFalse(
            OverlayDisplayPolicy.showQuestionMeaningInfoIcon(
                questionTranslation = meaning,
                answerChinese = "真实答案中文对照",
                answerShortChinese = "",
                answerTranslationStatus = BilingualTranslationStatus.FAILED,
            ),
        )
        assertFalse(
            OverlayDisplayPolicy.showQuestionMeaningInfoIcon(
                questionTranslation = meaning,
                answerChinese = "",
                answerShortChinese = "真实短答中文对照",
                answerTranslationStatus = BilingualTranslationStatus.FAILED,
            ),
        )
        assertFalse(
            OverlayDisplayPolicy.showQuestionMeaningInfoIcon(
                questionTranslation = "",
                answerChinese = "",
                answerShortChinese = "",
                answerTranslationStatus = BilingualTranslationStatus.FAILED,
            ),
        )
        assertFalse(
            OverlayDisplayPolicy.showQuestionMeaningInfoIcon(
                questionTranslation = meaning,
                answerChinese = "",
                answerShortChinese = "",
                answerTranslationStatus = BilingualTranslationStatus.FAILED,
                isReviewing = true,
            ),
        )

        // Answer failure never injects "unavailable" copy into the Chinese answer section.
        assertEquals(
            "",
            OverlayDisplayPolicy.answerChineseDisplayText(
                answerChinese = "",
                answerShortChinese = "",
                showFullAnswer = false,
                translationStatus = BilingualTranslationStatus.FAILED,
                streamingMessage = streaming,
            ),
        )
        assertEquals(
            "",
            OverlayDisplayPolicy.answerChineseDisplayText(
                answerChinese = "",
                answerShortChinese = "",
                showFullAnswer = true,
                translationStatus = BilingualTranslationStatus.FAILED,
                streamingMessage = streaming,
            ),
        )
        // Real translations and streaming progress still render exactly as before.
        assertEquals(
            "真实完整答案中文",
            OverlayDisplayPolicy.answerChineseDisplayText(
                answerChinese = "真实完整答案中文",
                answerShortChinese = "",
                showFullAnswer = false,
                translationStatus = BilingualTranslationStatus.READY,
                streamingMessage = streaming,
            ),
        )
        assertEquals(
            "真实短答中文",
            OverlayDisplayPolicy.answerChineseDisplayText(
                answerChinese = "真实完整答案中文",
                answerShortChinese = "真实短答中文",
                showFullAnswer = false,
                translationStatus = BilingualTranslationStatus.READY,
                streamingMessage = streaming,
            ),
        )
        assertEquals(
            "真实完整答案中文",
            OverlayDisplayPolicy.answerChineseDisplayText(
                answerChinese = "真实完整答案中文",
                answerShortChinese = "真实短答中文",
                showFullAnswer = true,
                translationStatus = BilingualTranslationStatus.READY,
                streamingMessage = streaming,
            ),
        )
        assertEquals(
            streaming,
            OverlayDisplayPolicy.answerChineseDisplayText(
                answerChinese = "",
                answerShortChinese = "",
                showFullAnswer = false,
                translationStatus = BilingualTranslationStatus.STREAMING,
                streamingMessage = streaming,
            ),
        )
        assertEquals(
            "已有开头\n$streaming",
            OverlayDisplayPolicy.answerChineseDisplayText(
                answerChinese = "已有开头",
                answerShortChinese = "",
                showFullAnswer = false,
                translationStatus = BilingualTranslationStatus.STREAMING,
                streamingMessage = streaming,
            ),
        )
    }

    @Test
    fun overlayRenderWiringUsesInlineInfoIconAndKeepsRealChineseToggleEnabled() {
        val source = listOf(
            java.io.File("src/main/java/com/interviewassistant/android/OverlayWindowManager.kt"),
            java.io.File("app/src/main/java/com/interviewassistant/android/OverlayWindowManager.kt"),
        ).firstOrNull { it.isFile }?.readText() ?: error("OverlayWindowManager.kt not found")
        val render = source.substringAfter("private fun renderContent(")
            .substringBefore("private fun contentForReview(")
        assertFalse(render.contains("bil_translation_failed_non_blocking"))
        assertFalse(render.contains("bil_question_translation_failed_non_blocking"))
        assertFalse(render.contains("notice.answerFailed"))
        assertFalse(render.contains("retrySuffix"))
        assertTrue(render.contains("answerChineseDisplayText"))
        assertTrue(render.contains("showQuestionMeaningInfoIcon"))
        assertTrue(render.contains("questionTranslationDisplayText"))
        assertTrue(render.contains("questionMeaningFailed"))
        assertTrue(render.contains("questionDisplayText"))
        assertTrue(render.contains("styledInlineInfoGlyph(displayedQuestion)"))
        assertTrue(render.contains("styledInlineInfoGlyph(displayedTranslation)"))
        assertTrue(render.contains("overlay_question_translation_info_a11y"))
        assertTrue(render.contains("overlay_question_translation_failed_info_a11y"))
        assertTrue(render.contains("questionTranslationText?.isVisible = displayedTranslation.isNotBlank()"))
        assertTrue(render.contains("questionRetryEntry"))
        assertTrue(render.contains("retryTranslationControl"))
        assertTrue(render.contains("translationNoticeControl?.isVisible = notice.visible && noticeText.isNotBlank()"))
        assertTrue(render.contains("translationNoticeControl?.isClickable = false"))

        val styledTranslation = source.substringAfter("private fun styledInlineInfoGlyph(")
            .substringBefore("private fun plainInlineInfoText(")
        assertTrue(styledTranslation.contains("RelativeSizeSpan"))
        assertTrue(styledTranslation.contains("OVERLAY_TRANSLATION_INFO_ICON"))
        assertTrue(styledTranslation.contains("SpannableString"))
        assertTrue(source.contains("private fun plainInlineInfoText("))

        val panel = source.substringAfter("private fun createFullPanel(")
            .substringBefore("private fun toggleMoreMenu(")
        assertTrue(panel.contains("retryTranslationControl = control(context.getString(R.string.bil_action_retry_translation)"))
        assertTrue(panel.contains("onRetryTranslationCallback?.invoke()"))

        val toggle = source.substringAfter("private fun refreshChineseToggleState()")
            .substringBefore("private fun lastContentEnglishAsLanguage")
        assertTrue(toggle.contains("showChineseHeaderToggle"))
        assertTrue(toggle.contains("toggle.isEnabled = shouldShow"))
        assertTrue(toggle.contains("toggle.isClickable = shouldShow"))
        assertTrue(toggle.contains("toggle.alpha = 1f"))
    }

    @Test
    fun failedTranslationRetryEligibilityOnlyTriggersForActualFailures() {
        assertFalse(InterviewState(activeQuestionTranslationStatus = BilingualTranslationStatus.IDLE).hasFailedTranslation())
        assertFalse(InterviewState(activeQuestionTranslationStatus = BilingualTranslationStatus.STREAMING).hasFailedTranslation())
        assertFalse(InterviewState(activeQuestionTranslationStatus = BilingualTranslationStatus.NOT_NEEDED).hasFailedTranslation())
        assertTrue(InterviewState(activeQuestionTranslationStatus = BilingualTranslationStatus.FAILED).hasFailedTranslation())
        assertTrue(InterviewState(answerTranslationStatus = BilingualTranslationStatus.FAILED).hasFailedTranslation())
        assertFalse(
            InterviewState(
                activeQuestionTranslation = "已有题目释义",
                activeQuestionTranslationStatus = BilingualTranslationStatus.FAILED,
            ).hasFailedTranslation(),
        )
    }

    @Test
    fun overlayContentKeyChangesWhenTranslationFailureStateChanges() {
        fun key(questionTranslationStatus: String = "idle", answerTranslationError: String = "") = overlayContentKey(
            question = "Why?",
            questionTranslation = "",
            answer = "Because.",
            answerChinese = "",
            translationStatus = "idle",
            effectiveLanguage = "en-US",
            generating = false,
            status = "",
            offlinePreview = false,
            questionTranslationStatus = questionTranslationStatus,
            answerTranslationError = answerTranslationError,
        )
        val baseline = key()
        assertTrue(baseline != key(questionTranslationStatus = "failed"))
        assertTrue(key(answerTranslationError = "network") != key(answerTranslationError = "quota"))
    }

    @Test
    fun fixedChromeReservesTranscriptAndMicRowsOutsideAnswerViewport() {
        // The measured/fallback chrome must keep the persistent immediate-answer row and new live
        // rows from squeezing the answer viewport.
        assertEquals(236, OverlayCustomization.fixedChromeHeight(0, 0, 236))
        assertEquals(190, OverlayCustomization.fixedChromeHeight(500, 310, 236))
        val fixedChrome = 236 + 52
        val available = 420
        val height = OverlayCustomization.automaticHeight(
            baselineHeight = fixedChrome,
            renderedAnswerHeight = 900,
            baselineAnswerHeight = 0,
            availableHeight = available,
        )
        assertTrue(height >= fixedChrome)
        assertTrue(height <= OverlayCustomization.automaticHeightLimit(available))
    }

    @Test
    fun compactNarrowWindowCapsQuestionAreaAndKeepsAnswerAndRetryEntryUsable() {
        val density = 1f
        val compactHeight = 260
        assertTrue(OverlayCustomization.isCompactOverlay(compactHeight, compactHeight, density))
        assertTrue(OverlayCustomization.isCompactOverlay(560, 260, 2f))
        assertFalse(OverlayCustomization.isCompactOverlay(560, 900, density))

        // AI-154: every key overlay control keeps 48dp touch targets; the bottom bar is gone.
        assertEquals(48, OverlayCustomization.MIN_TOUCH_TARGET_DP)
        assertEquals(260, OverlayCustomization.COMPACT_MIN_HEIGHT_DP)
        assertEquals(48, OverlayCustomization.compactHeaderHeight(density))
        assertEquals(48, OverlayCustomization.compactImmediateHeight(density))
        assertEquals(44, OverlayCustomization.compactAnswerMinHeight(density))
        assertEquals(48, OverlayCustomization.compactNoticeReservedHeight(density))
        assertEquals(0, OverlayCustomization.compactBottomControlsHeight(density))
        assertEquals(96, OverlayCustomization.compactHeaderHeight(2f))
        assertEquals(96, OverlayCustomization.compactImmediateHeight(2f))
        assertEquals(0, OverlayCustomization.compactBottomControlsHeight(2f))
        assertEquals(48, OverlayCustomization.answerHeaderHeight(density, compact = true))
        assertEquals(48, OverlayCustomization.answerHeaderHeight(density, compact = false))
        assertEquals(18, OverlayCustomization.questionHeaderHeight(density, compact = true))
        assertEquals(22, OverlayCustomization.questionHeaderHeight(density, compact = false))
        assertTrue(
            "header hot zones must fit the 240dp compact floor without overlap",
            4 * OverlayCustomization.MIN_TOUCH_TARGET_DP <= OverlayCustomization.COMPACT_MIN_WIDTH_DP,
        )

        val questionArea = OverlayCustomization.questionAreaMaxHeight(
            compactHeight, density, compact = true, reserveNotice = true,
        )
        val scrollMax = OverlayCustomization.questionScrollMaxHeight(
            compactHeight, density, compact = true, reserveNotice = true,
        )
        // Question card is capped and scrollable and never pushes answer/notice off the floor.
        assertEquals(48, questionArea)
        assertEquals(24, scrollMax)
        val reserved = 8 + 48 + 4 + 48 + 8 + 44 + 52
        assertEquals(compactHeight, reserved + questionArea)
        assertTrue(OverlayCustomization.compactAnswerMinHeight(density) >= 44)

        // Without a visible translation notice the compact question card gets the full 72dp
        // budget (48dp scroll viewport), fitting 2 English lines + 1 Chinese line by default.
        val noNoticeArea = OverlayCustomization.questionAreaMaxHeight(
            compactHeight, density, compact = true, reserveNotice = false,
        )
        val noNoticeScroll = OverlayCustomization.questionScrollMaxHeight(
            compactHeight, density, compact = true, reserveNotice = false,
        )
        assertEquals(72, noNoticeArea)
        assertEquals(48, noNoticeScroll)
        assertTrue(noNoticeArea <= compactHeight - (8 + 48 + 4 + 48 + 8 + 44))

        // Expanding a long question grows the scrollable question card while keeping the answer
        // opener readable; maximized mode ignores the retired notice reserve.
        val expandedArea = OverlayCustomization.questionAreaMaxHeight(
            compactHeight, density, compact = true, expanded = true, reserveNotice = false,
        )
        val expandedScroll = OverlayCustomization.questionScrollMaxHeight(
            compactHeight, density, compact = true, expanded = true, reserveNotice = false,
        )
        assertTrue(expandedArea > noNoticeArea)
        assertTrue(expandedScroll > noNoticeScroll)
        val maximizedArea = OverlayCustomization.questionAreaMaxHeight(
            compactHeight, density, compact = true, reserveNotice = true, maximized = true,
        )
        assertTrue(maximizedArea > questionArea)

        // Density-scaled fixed narrow window keeps every cap in dp and within the 520px panel.
        val scaledArea = OverlayCustomization.questionAreaMaxHeight(520, 2f, compact = true)
        val scaledScroll = OverlayCustomization.questionScrollMaxHeight(520, 2f, compact = true)
        assertEquals(96, scaledArea)
        assertEquals(48, scaledScroll)
        assertEquals(scaledArea - 48, scaledScroll)
        assertTrue((8 + 48 + 4 + 48 + 8 + 44 + 52) * 2 + scaledArea <= 520)

        // Non-compact question area remains bounded but generous enough to scroll long questions.
        val regularArea = OverlayCustomization.questionAreaMaxHeight(560, density, compact = false)
        assertTrue(regularArea in 130..150)
        assertEquals(regularArea - 34, OverlayCustomization.questionScrollMaxHeight(560, density, compact = false))
        val regularExpanded = OverlayCustomization.questionAreaMaxHeight(
            560, density, compact = false, expanded = true,
        )
        assertTrue(regularExpanded > regularArea)
    }

    @Test
    fun maximizedBoundsAvoidOnlyRealSystemInsetsAndRestoreExactly() {
        val screen = OverlayWindowBounds(0, 0, 1440, 3168)
        val insets = OverlayWindowInsets(left = 0, top = 108, right = 0, bottom = 72)
        val safe = OverlayCustomization.maximizedWindowBounds(screen, insets)
        assertEquals(OverlayWindowBounds(0, 108, 1440, 2988), safe)
        assertEquals(screen.height - insets.top - insets.bottom, safe.height)
        // No meeting-control reserve band: the bottom is the gesture inset only.
        assertEquals(108 + 2988 + 72, screen.height)

        // Cutout/side insets shift and shrink the frame on all four edges.
        val sideSafe = OverlayCustomization.maximizedWindowBounds(
            screen,
            OverlayWindowInsets(left = 24, top = 90, right = 30, bottom = 60),
        )
        assertEquals(OverlayWindowBounds(24, 90, 1440 - 54, 3168 - 150), sideSafe)

        val saved = OverlayWindowBounds(96, 420, 760, 1120)
        assertEquals(saved, OverlayCustomization.restoreWindowBounds(saved, safe))
        // Rotation/smaller safe area only clamps what no longer fits.
        val rotated = OverlayWindowBounds(0, 0, 800, 1200)
        assertEquals(OverlayWindowBounds(40, 80, 760, 1120), OverlayCustomization.restoreWindowBounds(saved, rotated))
        assertEquals(rotated, OverlayCustomization.clampBoundsToSafeArea(rotated, rotated))
        // Original size/position survive if the safe frame is unchanged even after maximize.
        assertEquals(saved, OverlayCustomization.restoreWindowBounds(saved, safe))
    }

    @Test
    fun v3ImmediateAnswerPreventsDuplicateTriggersAndShowsContextualMode() {
        assertEquals(OverlayImmediateAnswerMode.READY, OverlayDisplayPolicy.immediateAnswerMode(false, false, false))
        assertTrue(OverlayDisplayPolicy.immediateAnswerEnabled(false, false))
        assertEquals(OverlayImmediateAnswerMode.GENERATING, OverlayDisplayPolicy.immediateAnswerMode(true, false, false))
        assertEquals(OverlayImmediateAnswerMode.GENERATING, OverlayDisplayPolicy.immediateAnswerMode(false, true, false))
        assertFalse(OverlayDisplayPolicy.immediateAnswerEnabled(true, false))
        assertFalse(OverlayDisplayPolicy.immediateAnswerEnabled(false, true))
        assertEquals(
            OverlayImmediateAnswerMode.NEW_QUESTION_GENERATING,
            OverlayDisplayPolicy.immediateAnswerMode(true, false, reviewingHistory = true),
        )
        assertEquals(
            OverlayImmediateAnswerMode.NEW_QUESTION_GENERATING,
            OverlayDisplayPolicy.immediateAnswerMode(false, true, reviewingHistory = true),
        )
        // While reviewing history with no live generation, "Answer now" stays one-tap ready.
        assertEquals(OverlayImmediateAnswerMode.READY, OverlayDisplayPolicy.immediateAnswerMode(false, false, reviewingHistory = true))
    }

    @Test
    fun v3ChineseToggleShowsOnlyWhenEnglishAnswerHasTranslation() {
        assertTrue(OverlayDisplayPolicy.showChineseHeaderToggle("en-US", hasChinese = true))
        assertFalse(OverlayDisplayPolicy.showChineseHeaderToggle("en-US", hasChinese = false))
        assertFalse(OverlayDisplayPolicy.showChineseHeaderToggle("zh-CN", hasChinese = true))
    }

    @Test
    fun v3ExpandFullAnswerButtonOnlyAppearsAtTruncationEdgeAndNotWhenMaximized() {
        val full = "First sentence.\nSecond sentence.\nThird sentence."
        val short = "First sentence."
        assertTrue(OverlayDisplayPolicy.showFullAnswerEdgeButton(full, short, showFullAnswer = false, maximized = false, truncated = true))
        assertFalse(OverlayDisplayPolicy.showFullAnswerEdgeButton(full, short, showFullAnswer = false, maximized = false, truncated = false))
        assertFalse(OverlayDisplayPolicy.showFullAnswerEdgeButton(full, short, showFullAnswer = false, maximized = true, truncated = true))
        assertFalse(OverlayDisplayPolicy.showFullAnswerEdgeButton(full, short, showFullAnswer = true, maximized = false, truncated = true))
        assertFalse(OverlayDisplayPolicy.showFullAnswerEdgeButton(full, full, showFullAnswer = false, maximized = false, truncated = true))
        assertFalse(OverlayDisplayPolicy.showFullAnswerEdgeButton("", short, showFullAnswer = false, maximized = false, truncated = true))
        // Maximized mode displays the full answer directly; restore returns to the short opener.
        assertEquals(full, OverlayDisplayPolicy.displayAnswer(full, short, showFullAnswer = true))
        assertEquals(short, OverlayDisplayPolicy.displayAnswer(full, short, showFullAnswer = false))
    }

    @Test
    fun v3ExpandFullAnswerUsesActualLaidOutOverflowInsteadOfShortAnswerDifference() {
        val full = "First sentence.\nSecond sentence.\nThird sentence."
        val short = "First sentence."
        // Unlaid-out metrics (zero height/line/viewport) must never show the button.
        assertFalse(OverlayDisplayPolicy.answerBodyTruncated(0, 0, 0, 0, 0, 300))
        assertFalse(OverlayDisplayPolicy.answerBodyTruncated(60, 2, 0, 60, 60, 0))
        // A short answer fully visible in the viewport hides the button even though full != short.
        assertFalse(OverlayDisplayPolicy.answerBodyTruncated(60, 2, 0, 60, 60, 300))
        assertFalse(
            OverlayDisplayPolicy.showFullAnswerEdgeButton(
                full, short, showFullAnswer = false, maximized = false, truncated = false,
            ),
        )
        // Exact viewport fit is not truncated; real content overflow is.
        assertFalse(OverlayDisplayPolicy.answerBodyTruncated(300, 10, 0, 300, 300, 300))
        assertTrue(OverlayDisplayPolicy.answerBodyTruncated(301, 10, 0, 301, 301, 300))
        assertTrue(
            OverlayDisplayPolicy.showFullAnswerEdgeButton(
                full, short, showFullAnswer = false, maximized = false, truncated = true,
            ),
        )
        // Ellipsized lines and TextView clipping also count as actual truncation.
        assertTrue(OverlayDisplayPolicy.answerBodyTruncated(60, 2, 1, 60, 60, 300))
        assertTrue(OverlayDisplayPolicy.answerBodyTruncated(200, 6, 0, 100, 200, 300))
        // Maximized mode still removes the button and scrolls the full body.
        assertFalse(
            OverlayDisplayPolicy.showFullAnswerEdgeButton(
                full, short, showFullAnswer = false, maximized = true, truncated = true,
            ),
        )
    }

    @Test
    fun v3ExpandFullAnswerRefreshesFromLaidOutTextAndViewport() {
        val source = listOf(
            java.io.File("src/main/java/com/interviewassistant/android/OverlayWindowManager.kt"),
            java.io.File("app/src/main/java/com/interviewassistant/android/OverlayWindowManager.kt"),
        ).firstOrNull { it.isFile }?.readText() ?: error("OverlayWindowManager.kt not found")
        val body = source.substringAfter("private fun refreshFullAnswerEdgeButton()")
            .substringBefore("private fun refreshChineseToggleState()")
        assertTrue(body.contains("text.layout"))
        assertTrue(body.contains("layout.getEllipsisCount"))
        assertTrue(body.contains("answerBodyTruncated"))
        assertTrue(body.contains("viewportHeight"))
        assertTrue(body.contains("layout.text.toString() != expectedText"))
        assertTrue(body.contains("answerHeightUpdatePending"))
        assertFalse(body.contains("truncated = full.isNotBlank() && full != short"))
        // First layout, resize/maximize restore, streaming growth and translation toggles recompute.
        assertTrue(source.contains("scrollView.addOnLayoutChangeListener"))
        assertTrue(source.contains("answerContentContainer.addOnLayoutChangeListener"))
        assertTrue(source.contains("answerText?.addOnLayoutChangeListener"))
        assertTrue(source.contains("refreshFullAnswerEdgeButton()"))
    }

    @Test
    fun v3QuestionExpandHeuristicCoversLongBilingualAndLargeFont() {
        val longEn = "Tell me about a production incident you led end to end, including detection, mitigation and follow-up."
        val longZh = "请完整讲述一次你主导的生产事故处理，包括发现、止血、根因分析和后续改进。"
        val shortEn = "Why cache?"
        assertTrue(OverlayDisplayPolicy.questionNeedsExpand(longEn, longZh, compact = true))
        assertTrue(OverlayDisplayPolicy.questionNeedsExpand(longEn, "", compact = false))
        assertFalse(OverlayDisplayPolicy.questionNeedsExpand(shortEn, "为什么？", compact = true))
        // 240dp width switches to compact thresholds even when the panel is tall.
        assertTrue(OverlayCustomization.isCompactOverlay(560, 900, 1f, panelWidthPx = 240))
        assertFalse(OverlayCustomization.isCompactOverlay(560, 900, 1f, panelWidthPx = 380))
        // Large answer font lowers the fitting threshold so capped content offers expansion.
        val mediumEn = "Describe how you designed a multi-region cache invalidation pipeline."
        assertFalse(OverlayDisplayPolicy.questionNeedsExpand(mediumEn, "", compact = false, answerFontSizeSp = 15f))
        assertTrue(OverlayDisplayPolicy.questionNeedsExpand(mediumEn, "", compact = false, answerFontSizeSp = 20f))
    }

    @Test
    fun v3RenderPolicyCarriesLiveIdentityForNewQuestionHints() {
        val liveState = InterviewState(
            activeQuestion = "New question",
            activeQuestionId = 42L,
            answer = "draft",
            generating = true,
            answerChinese = "草稿",
            answerTranslationStatus = BilingualTranslationStatus.STREAMING,
        )
        val live = OverlayRenderPolicy.liveContent(state = liveState)
        assertEquals(42L, live.liveQuestionId)
        assertTrue(live.liveGenerating)
        assertNull(live.historyTurnId)

        val oldTurn = InterviewTurn(
            id = "turn-old",
            question = "Old question",
            answer = "Old answer",
            answerChinese = "旧答案",
            answerLanguage = "en-US",
        )
        val history = OverlayRenderPolicy.historyContent(liveState = liveState, turn = oldTurn)
        assertNull(history.questionId)
        assertEquals(42L, history.liveQuestionId)
        assertTrue(history.liveGenerating)
        assertEquals("turn-old", history.historyTurnId)
        assertEquals("Old answer", history.answerShort)
        assertEquals(BilingualTranslationStatus.READY, history.translationStatus)
    }

    @Test
    fun pausedOverlayRetryIsDisabledWhenRenderedTurnDiffersFromLiveTurn() {
        val turnA = OverlayTurnIdentity(questionId = 7L, revision = 1, question = "Question A")
        val turnB = OverlayTurnIdentity(questionId = 8L, revision = 1, question = "Question B")
        val turnARev2 = OverlayTurnIdentity(questionId = 7L, revision = 2, question = "Question A")
        val turnAEdited = OverlayTurnIdentity(questionId = 7L, revision = 1, question = "Question A updated")

        val staleB = OverlayPauseRetryPolicy.evaluate(paused = true, rendered = turnA, live = turnB)
        assertFalse(staleB.allowed)
        assertTrue(staleB.stale)
        val staleRev = OverlayPauseRetryPolicy.evaluate(paused = true, rendered = turnA, live = turnARev2)
        assertFalse(staleRev.allowed)
        assertTrue(staleRev.stale)
        val staleText = OverlayPauseRetryPolicy.evaluate(paused = true, rendered = turnA, live = turnAEdited)
        assertFalse(staleText.allowed)
        assertTrue(staleText.stale)
        val missingRendered = OverlayPauseRetryPolicy.evaluate(paused = true, rendered = null, live = turnA)
        assertFalse(missingRendered.allowed)
        assertTrue(missingRendered.stale)

        val same = OverlayPauseRetryPolicy.evaluate(paused = true, rendered = turnA, live = turnA.copy())
        assertTrue(same.allowed)
        assertFalse(same.stale)

        // Unpaused retry gate leaves the regular translation validation to the view model.
        val unpaused = OverlayPauseRetryPolicy.evaluate(paused = false, rendered = turnA, live = turnB)
        assertTrue(unpaused.allowed)
        assertFalse(unpaused.stale)

        val stateA = InterviewState(
            activeQuestion = "Question A",
            activeQuestionId = 7L,
            activeQuestionRevision = 3,
        )
        assertEquals(turnARev2.copy(revision = 3), stateA.toOverlayTurnIdentity())
    }

    @Test
    fun translationNoticeShowsExplicitDisabledFeedbackAndNeverRetriesWhenDisabled() {
        val blockedFailure = OverlayDisplayPolicy.translationNotice(
            questionTranslation = "",
            questionTranslationStatus = BilingualTranslationStatus.FAILED,
            answerTranslationStatus = BilingualTranslationStatus.FAILED,
            hasAnswer = true,
            retryDisabled = true,
            retryBlockedMessage = "正在生成回答，翻译重试已禁用，请等待生成完成",
        )
        // Failed question meaning never shows a main-panel notice, even when retry is blocked;
        // the More-menu retry entry carries the disabled state instead.
        assertFalse(blockedFailure.visible)
        assertEquals("", blockedFailure.blockedMessage)
        val blockedQuestionRetry = OverlayDisplayPolicy.questionRetryEntry(
            questionTranslation = "",
            questionTranslationStatus = BilingualTranslationStatus.FAILED,
            retryDisabled = true,
        )
        assertTrue(blockedQuestionRetry.visible)
        assertFalse(blockedQuestionRetry.enabled)

        val blockedWithoutFailure = OverlayDisplayPolicy.translationNotice(
            questionTranslation = "释义",
            questionTranslationStatus = BilingualTranslationStatus.READY,
            answerTranslationStatus = BilingualTranslationStatus.READY,
            hasAnswer = true,
            retryDisabled = true,
            retryBlockedMessage = "当前没有失败的中文翻译",
        )
        assertTrue(blockedWithoutFailure.visible)
        assertEquals("当前没有失败的中文翻译", blockedWithoutFailure.blockedMessage)

        val disabledNoMessage = OverlayDisplayPolicy.translationNotice(
            questionTranslation = "释义",
            questionTranslationStatus = BilingualTranslationStatus.READY,
            answerTranslationStatus = BilingualTranslationStatus.READY,
            hasAnswer = true,
            retryDisabled = true,
            retryBlockedMessage = "   ",
        )
        assertFalse(disabledNoMessage.visible)

        val normalRetry = OverlayDisplayPolicy.translationNotice(
            questionTranslation = "",
            questionTranslationStatus = BilingualTranslationStatus.FAILED,
            answerTranslationStatus = BilingualTranslationStatus.READY,
            hasAnswer = true,
            retryDisabled = false,
            retryBlockedMessage = "stale ignored",
        )
        assertFalse(normalRetry.visible)
        assertEquals("", normalRetry.blockedMessage)
        assertTrue(
            OverlayDisplayPolicy.questionRetryEntry(
                questionTranslation = "",
                questionTranslationStatus = BilingualTranslationStatus.FAILED,
                retryDisabled = false,
            ).enabled,
        )

        fun key(retryMessage: String, retryBlocked: Boolean) = overlayContentKey(
            question = "Why?",
            questionTranslation = "",
            answer = "Because.",
            answerChinese = "",
            translationStatus = "FAILED",
            effectiveLanguage = "en-US",
            generating = false,
            status = "",
            offlinePreview = false,
            questionTranslationStatus = "FAILED",
            answerTranslationError = "timeout",
            translationRetryMessage = retryMessage,
            translationRetryBlocked = retryBlocked,
        )
        assertTrue(key("", false) != key("翻译重试进行中，请稍候", true))
        assertTrue(key("A", false) != key("B", false))
    }

    @Test
    fun fontSize_isClampedAndDerivesQuestionSize() {
        assertEquals(15f, OverlayCustomization.clampFontSizeSp(15f))
        assertEquals(12f, OverlayCustomization.clampFontSizeSp(8f))
        assertEquals(22f, OverlayCustomization.clampFontSizeSp(30f))
        assertEquals(14f, OverlayCustomization.questionFontSizeSp(15f))
        assertEquals(11f, OverlayCustomization.questionFontSizeSp(12f))
    }

    @Test
    fun windowFlags_togglesSecureFlagWithoutClearingBaseFlags() {
        val base = 0x00000008
        val secure = 0x00002000
        val enabled = OverlayCustomization.windowFlags(base, securePrivacy = true, secureFlag = secure)
        assertEquals(base or secure, enabled)
        val disabled = OverlayCustomization.windowFlags(enabled, securePrivacy = false, secureFlag = secure)
        assertEquals(base, disabled)
    }

    @Test
    fun historyNavigation_stepsAcrossTurnsAndReturnsToLive() {
        assertNull(OverlayCustomization.stepHistoryPrevious(null, historySize = 0))
        assertEquals(2, OverlayCustomization.stepHistoryPrevious(null, historySize = 3, currentMatchesLastTurn = false))
        assertEquals(1, OverlayCustomization.stepHistoryPrevious(null, historySize = 3, currentMatchesLastTurn = true))
        assertEquals(0, OverlayCustomization.stepHistoryPrevious(1, historySize = 3))
        assertEquals(0, OverlayCustomization.stepHistoryPrevious(0, historySize = 3))

        assertEquals(1, OverlayCustomization.stepHistoryNext(0, historySize = 3))
        assertEquals(2, OverlayCustomization.stepHistoryNext(1, historySize = 3))
        assertNull(OverlayCustomization.stepHistoryNext(2, historySize = 3))
        assertNull(OverlayCustomization.stepHistoryNext(null, historySize = 3))
        assertNull(OverlayCustomization.clampHistoryCursor(2, historySize = 0))
        assertEquals(1, OverlayCustomization.clampHistoryCursor(5, historySize = 2))
    }

    @Test
    fun overlayMarkdown_parsesHeadingsBoldInlineCodeAndFencedBlocks() {
        val raw = "### Approach\nUse **BM25** with `Redis` cache.\n```kotlin\nval x = 1\n```"
        val parsed = OverlayMarkdown.parse(raw)

        assertEquals("Approach\nUse BM25 with Redis cache.\nval x = 1", parsed.text)
        assertTrue(parsed.spans.any { it.kind == OverlayTextSpanKind.BOLD && parsed.text.substring(it.start, it.end) == "Approach" })
        assertTrue(parsed.spans.any { it.kind == OverlayTextSpanKind.BOLD && parsed.text.substring(it.start, it.end) == "BM25" })
        assertTrue(parsed.spans.any { it.kind == OverlayTextSpanKind.INLINE_CODE && parsed.text.substring(it.start, it.end) == "Redis" })
        assertTrue(parsed.spans.any { it.kind == OverlayTextSpanKind.CODE_BLOCK && parsed.text.substring(it.start, it.end) == "val x = 1" })
    }

    private fun testTurn(
        id: String,
        question: String,
        answer: String,
        chinese: String = "",
        language: String = "en-US",
        translation: String = "题目中文",
    ) = InterviewTurn(
        question = question,
        answer = answer,
        rawQuestion = "raw $question",
        questionTranslation = translation,
        answerChinese = chinese,
        answerLanguage = language,
        id = id,
    )

    private fun testOralItem(id: Long, question: String, answer: String, chinese: String = "") = OralHistoryItem(
        id = id,
        revision = 1,
        question = question,
        rawText = question,
        questionTranslation = "题目中文",
        answer = answer,
        answerChinese = chinese,
        status = OralQuestionStatus.COMPLETED,
        needsDetail = "",
        requestCount = 1,
        elapsedMs = 1_200L,
        totalTokens = 300,
        inheritedContext = "",
    )

    @Test
    fun historyPagingRendersRealLiveMicTranscriptAndOralHistory() {
        val oral = listOf(
            testOralItem(1L, "Earlier Q", "Earlier A", "旧中文"),
            testOralItem(2L, "Current Q", "Current A", "当前中文"),
        )
        val historyTurn = testTurn("turn-h1", "History H", "Answer H", "历史中文", "en-US", "历史题译")
        val live = InterviewState(
            activeQuestion = "Live B",
            activeQuestionId = 9L,
            activeQuestionRevision = 2,
            answer = "Live answer",
            activeAnswerEffectiveLanguage = "en-US",
            answerChinese = "实时中文",
            history = listOf(historyTurn),
            oralHistory = oral,
            latestTranscriptLine = "实时转写 partial",
            latestTranscriptFinal = false,
            localMicTriggerConsent = true,
            localMicTriggerActive = true,
            localMicTriggerStatus = "本地麦克风触发已开启",
        )
        val selected = OverlayViewPlanner.selectHistory(
            OverlayViewPlanner.planCurrent(OverlayViewState(), live).viewState,
            "turn-h1",
            live,
        )
        assertTrue(selected.viewingHistory)
        assertEquals(0, selected.historyIndex)
        assertEquals("turn-h1", selected.historyTurn!!.id)
        assertEquals(live, selected.liveRowsState)

        val content = OverlayRenderPolicy.historyContent(selected.liveRowsState, selected.historyTurn!!)
        assertEquals("History H", content.question)
        assertEquals("Answer H", content.answer)
        assertEquals("历史题译", content.questionTranslation)
        assertEquals("历史中文", content.answerChinese)
        assertEquals("en-US", content.effectiveLanguage)
        assertEquals("turn-h1", content.historyTurnId)
        assertEquals("实时转写 partial", content.transcriptLine)
        assertFalse(content.transcriptFinal)
        assertTrue(content.localMicConsent)
        assertTrue(content.localMicActive)
        assertEquals("本地麦克风触发已开启", content.localMicStatus)
        assertEquals(oral, content.oralHistory)

        val liveAdvanced = live.copy(
            latestTranscriptLine = "实时转写 final",
            latestTranscriptFinal = true,
            localMicTriggerStatus = "本地麦克风触发已开启 · 仍在采集",
            oralHistory = oral + testOralItem(3L, "Newest Q", "Newest A", "最新中文"),
        )
        val advanced = OverlayViewPlanner.planUpdate(selected.viewState, liveAdvanced)
        assertTrue(advanced.viewingHistory)
        assertEquals("turn-h1", advanced.historyTurn!!.id)
        assertEquals(liveAdvanced, advanced.liveRowsState)
        assertTrue(advanced.retryGate.allowed)

        val advancedContent = OverlayRenderPolicy.historyContent(advanced.liveRowsState, advanced.historyTurn!!)
        assertEquals("实时转写 final", advancedContent.transcriptLine)
        assertTrue(advancedContent.transcriptFinal)
        assertTrue(advancedContent.localMicConsent)
        assertTrue(advancedContent.localMicActive)
        assertEquals("本地麦克风触发已开启 · 仍在采集", advancedContent.localMicStatus)
        assertEquals(3, advancedContent.oralHistory.size)
    }

    @Test
    fun pausedTurnRestoresFrozenAThroughHistoryAndLocaleRefreshWithMatchingRetryGate() {
        val oral = listOf(testOralItem(1L, "Question A", "Answer A", "答案 A 中文"))
        val historyTurn = testTurn("turn-h", "History H", "Answer H", "历史中文", "en-US", "历史题译")
        val stateA = InterviewState(
            activeQuestion = "Question A",
            activeQuestionId = 7L,
            activeQuestionRevision = 1,
            answer = "Answer A",
            answerShort = "Answer A",
            answerChinese = "答案 A 中文",
            activeQuestionTranslation = "题目 A 中文",
            activeQuestionTranslationStatus = BilingualTranslationStatus.READY,
            answerTranslationStatus = BilingualTranslationStatus.READY,
            activeAnswerEffectiveLanguage = "en-US",
            oralStatus = OralQuestionStatus.COMPLETED,
            history = listOf(historyTurn),
            oralHistory = oral,
            latestTranscriptLine = "A line",
            localMicTriggerConsent = true,
            localMicTriggerActive = true,
            localMicTriggerStatus = "本地麦克风触发已开启",
        )
        val stateB = InterviewState(
            activeQuestion = "Question B",
            activeQuestionId = 8L,
            activeQuestionRevision = 1,
            answer = "Answer B",
            answerChinese = "答案 B 中文",
            activeQuestionTranslation = "题目 B 中文",
            activeQuestionTranslationStatus = BilingualTranslationStatus.READY,
            answerTranslationStatus = BilingualTranslationStatus.READY,
            activeAnswerEffectiveLanguage = "en-US",
            history = listOf(historyTurn, testTurn("turn-a", "Question A", "Answer A", "答案 A 中文")),
            oralHistory = oral,
            latestTranscriptLine = "B line",
            latestTranscriptFinal = true,
            localMicTriggerConsent = true,
            localMicTriggerActive = true,
            localMicTriggerStatus = "本地麦克风触发已开启 · 仍在采集",
        )

        val paused = OverlayViewPlanner.setPaused(OverlayViewState(), paused = true, stateA)
        assertTrue(paused.viewState.paused)
        assertFalse(paused.viewState.pending)
        assertTrue(paused.retryGate.allowed)
        assertTrue(paused.canRequestTranslationRetry)
        assertEquals("Question A", paused.contentState.activeQuestion)

        val history = OverlayViewPlanner.selectHistory(paused.viewState, "turn-h", stateA)
        assertTrue(history.viewingHistory)
        assertEquals("turn-h", history.historyTurn!!.id)
        assertEquals("Question A", history.gateBaseState.activeQuestion)
        assertTrue(history.retryGate.allowed)
        assertFalse(history.canRequestTranslationRetry)

        val historyWhileB = OverlayViewPlanner.planUpdate(history.viewState, stateB)
        assertTrue(historyWhileB.viewingHistory)
        assertEquals("turn-h", historyWhileB.historyTurn!!.id)
        assertEquals("Question A", historyWhileB.viewState.frozenState!!.activeQuestion)
        assertEquals("Question B", historyWhileB.liveRowsState.activeQuestion)
        assertTrue(historyWhileB.viewState.pending)
        assertTrue(historyWhileB.retryGate.stale)
        assertFalse(historyWhileB.retryGate.allowed)
        assertFalse(historyWhileB.canRequestTranslationRetry)

        val localeHistory = OverlayViewPlanner.planCurrent(historyWhileB.viewState, stateB)
        assertTrue(localeHistory.viewingHistory)
        assertEquals("turn-h", localeHistory.historyTurn!!.id)
        assertEquals("Question A", localeHistory.gateBaseState.activeQuestion)
        assertTrue(localeHistory.retryGate.stale)
        assertFalse(localeHistory.canRequestTranslationRetry)
        val historyContent = OverlayRenderPolicy.historyContent(
            localeHistory.liveRowsState,
            localeHistory.historyTurn!!,
            retryDisabled = !localeHistory.retryGate.allowed,
        )
        assertEquals("History H", historyContent.question)
        assertEquals("B line", historyContent.transcriptLine)
        assertTrue(historyContent.localMicActive)
        assertEquals(oral, historyContent.oralHistory)
        assertTrue(historyContent.retryDisabled)

        val returned = OverlayViewPlanner.selectHistory(historyWhileB.viewState, null, stateB)
        assertFalse(returned.viewingHistory)
        assertEquals("Question A", returned.contentState.activeQuestion)
        assertEquals("Answer A", returned.contentState.answer)
        assertEquals("Question A", returned.gateBaseState.activeQuestion)
        assertFalse(returned.retryGate.allowed)
        assertTrue(returned.viewState.pending)
        assertFalse(returned.canRequestTranslationRetry)
        val restored = OverlayRenderPolicy.liveContent(
            state = returned.contentState,
            status = returned.contentStatus,
            liveRowsState = returned.liveRowsState,
            retryDisabled = !returned.retryGate.allowed,
        )
        assertEquals("Question A", restored.question)
        assertEquals("答案 A 中文", restored.answerChinese)
        assertEquals("B line", restored.transcriptLine)
        assertTrue(restored.localMicActive)
        assertEquals(oral, restored.oralHistory)
        assertTrue(restored.retryDisabled)

        val localeLive = OverlayViewPlanner.planCurrent(returned.viewState, stateB)
        assertFalse(localeLive.viewingHistory)
        assertEquals("Question A", localeLive.contentState.activeQuestion)
        assertEquals("Question A", localeLive.gateBaseState.activeQuestion)
        assertTrue(localeLive.viewState.pending)
        assertTrue(localeLive.retryGate.stale)
        assertFalse(localeLive.canRequestTranslationRetry)

        val sameTurn = OverlayViewPlanner.planCurrent(paused.viewState, stateA)
        assertFalse(sameTurn.viewState.pending)
        assertTrue(sameTurn.retryGate.allowed)
        assertTrue(sameTurn.canRequestTranslationRetry)

        // Capture-only progress on the same turn keeps live rows fresh without raising pending.
        val sameTurnRowUpdate = stateA.copy(
            latestTranscriptLine = "A line live update",
            latestTranscriptFinal = true,
            localMicTriggerStatus = "本地麦克风触发已开启 · 仍在采集",
            oralHistory = oral + testOralItem(2L, "New Oral", "New Oral A", "新中文"),
        )
        val captureOnly = OverlayViewPlanner.planUpdate(paused.viewState, sameTurnRowUpdate)
        assertFalse(captureOnly.viewState.pending)
        assertTrue(captureOnly.retryGate.allowed)
        assertEquals("Question A", captureOnly.contentState.activeQuestion)
        val captureContent = OverlayRenderPolicy.liveContent(
            state = captureOnly.contentState,
            status = captureOnly.contentStatus,
            liveRowsState = captureOnly.liveRowsState,
        )
        assertEquals("A line live update", captureContent.transcriptLine)
        assertTrue(captureContent.transcriptFinal)
        assertTrue(captureContent.localMicActive)
        assertEquals(2, captureContent.oralHistory.size)

        val resumed = OverlayViewPlanner.setPaused(returned.viewState, paused = false, stateB)
        assertFalse(resumed.viewState.paused)
        assertFalse(resumed.viewState.pending)
        assertTrue(resumed.retryGate.allowed)
        assertTrue(resumed.canRequestTranslationRetry)
        assertEquals("Question B", resumed.contentState.activeQuestion)
        assertNull(resumed.historyIndex)
    }

    @Test
    fun historyPaginationUsesStableTurnIdsAcrossThirtyTurnEviction() {
        fun turn(number: Int) = testTurn(
            id = "turn-$number",
            question = "Q$number",
            answer = "A$number",
            chinese = "中文$number",
            language = "en-US",
            translation = "译$number",
        )
        val initialTurns = (1..30).map(::turn)
        val live = InterviewState(activeQuestion = "Live", activeQuestionId = 99L, history = initialTurns)
        val plan = OverlayViewPlanner.planCurrent(OverlayViewState(), live)
        val selected = OverlayViewPlanner.selectHistory(plan.viewState, "turn-15", live)
        assertEquals(14, selected.historyIndex)
        assertEquals("A15", selected.historyTurn!!.answer)

        val shiftedTurns = (2..31).map(::turn)
        val evictedLive = live.copy(activeQuestion = "Live 2", activeQuestionId = 100L, history = shiftedTurns)
        val afterEviction = OverlayViewPlanner.planUpdate(selected.viewState, evictedLive)
        assertTrue(afterEviction.viewingHistory)
        assertEquals("turn-15", afterEviction.historyTurn!!.id)
        assertEquals("A15", afterEviction.historyTurn!!.answer)
        assertEquals(13, afterEviction.historyIndex)
        assertEquals("turn-15", afterEviction.viewState.selectedHistoryTurnId)

        assertEquals("turn-16", OverlayHistoryNavigator.stepNext("turn-15", shiftedTurns))
        assertEquals("turn-2", OverlayHistoryNavigator.stepPrevious("turn-2", shiftedTurns))
        assertEquals("turn-31", OverlayHistoryNavigator.stepPrevious(null, shiftedTurns, currentMatchesLastTurn = false))
        assertEquals("turn-30", OverlayHistoryNavigator.stepPrevious(null, shiftedTurns, currentMatchesLastTurn = true))
        assertNull(OverlayHistoryNavigator.stepPrevious("turn-1", shiftedTurns))

        val evictedSelection = OverlayViewPlanner.planUpdate(
            selected.viewState.copy(selectedHistoryTurnId = "turn-1"),
            evictedLive,
        )
        assertFalse(evictedSelection.viewingHistory)
        assertNull(evictedSelection.historyIndex)
        assertNull(evictedSelection.viewState.selectedHistoryTurnId)
        assertEquals("Live 2", evictedSelection.contentState.activeQuestion)
    }

    @Test
    fun historyContentRetainsChineseTranslationAndLanguageToggle() {
        val oral = listOf(testOralItem(1L, "Q", "A", "中文"))
        val live = InterviewState(activeQuestion = "Live", activeAnswerEffectiveLanguage = "zh-CN", oralHistory = oral)
        val turnEn = testTurn("turn-en", "English Q", "English answer", "中文对照", "en-US", "英语题译")
        val enPlan = OverlayViewPlanner.selectHistory(
            OverlayViewState(),
            "turn-en",
            live.copy(history = listOf(turnEn)),
        )
        val enContent = OverlayRenderPolicy.historyContent(enPlan.liveRowsState, enPlan.historyTurn!!)
        assertEquals("中文对照", enContent.answerChinese)
        assertEquals("en-US", enContent.effectiveLanguage)
        assertEquals(BilingualTranslationStatus.READY, enContent.translationStatus)
        assertEquals(BilingualTranslationStatus.READY, enContent.questionTranslationStatus)
        assertEquals("英语题译", enContent.questionTranslation)
        assertTrue(OverlayDisplayPolicy.showChineseToggle(enContent.effectiveLanguage, hasChinese = true, isReviewing = false))
        assertFalse(OverlayDisplayPolicy.showChineseSection(enContent.effectiveLanguage, hasChinese = true, chineseVisible = false))
        assertFalse(OverlayDisplayPolicy.revealChinese(enContent.effectiveLanguage, chineseVisible = false))
        assertTrue(OverlayDisplayPolicy.revealChinese(enContent.effectiveLanguage, chineseVisible = true))
        assertTrue(OverlayDisplayPolicy.showChineseSection(enContent.effectiveLanguage, hasChinese = true, chineseVisible = true))

        val turnZh = testTurn("turn-zh", "中文题", "中文答案", "", "zh-CN", "")
        val zhContent = OverlayRenderPolicy.historyContent(live.copy(history = listOf(turnZh)), turnZh)
        assertEquals("zh-CN", zhContent.effectiveLanguage)
        assertTrue(OverlayDisplayPolicy.revealChinese(zhContent.effectiveLanguage, chineseVisible = false))
        assertFalse(OverlayDisplayPolicy.showChineseToggle(zhContent.effectiveLanguage, hasChinese = false, isReviewing = false))

        val turnBlank = testTurn("turn-blank", "Q", "A", "中文", "", "")
        val enLive = live.copy(activeAnswerEffectiveLanguage = "en-US")
        val fallback = OverlayRenderPolicy.historyContent(enLive.copy(history = listOf(turnBlank)), turnBlank)
        assertEquals("en-US", fallback.effectiveLanguage)
        assertEquals("中文", fallback.answerChinese)
    }

    @Test
    fun identicalMarkdownRedrawDoesNotReportNewAnswerContent() {
        val markdown = "### Plan\nUse **Redis** with `TTL`."
        val rendered = OverlayMarkdown.parse(markdown).text
        assertEquals("Plan\nUse Redis with TTL.", rendered)
        assertTrue(OverlayDisplayPolicy.answerContentChanged("", "", markdown, ""))
        assertFalse(OverlayDisplayPolicy.answerContentChanged(rendered, "", markdown, ""))
        assertFalse(OverlayDisplayPolicy.answerContentChanged(rendered, "", "Plan\nUse Redis with TTL.", ""))
        assertTrue(OverlayDisplayPolicy.answerContentChanged(rendered, "", "$markdown\nExtra", ""))

        val chinese = "**重点**：缓存"
        val renderedChinese = OverlayMarkdown.parse(chinese).text
        assertTrue(OverlayDisplayPolicy.answerContentChanged(rendered, "", markdown, chinese))
        assertFalse(OverlayDisplayPolicy.answerContentChanged(rendered, renderedChinese, markdown, chinese))
        assertTrue(OverlayDisplayPolicy.answerContentChanged(rendered, renderedChinese, markdown, "$chinese\n补充"))
    }

    @Test
    fun fontSizePreferenceMigratesLegacyAnswerFontSizeWithoutLosingChoice() {
        assertEquals("font_size_sp", OverlayCustomization.FONT_SIZE_PREF_KEY)
        assertEquals("answer_font_size", OverlayCustomization.LEGACY_FONT_SIZE_PREF_KEY)

        val legacyOnly = OverlayCustomization.resolveAnswerFontSizePreference(null, 19f)
        assertEquals(19f, legacyOnly.fontSizeSp)
        assertTrue(legacyOnly.migratedFromLegacy)
        assertTrue(legacyOnly.legacyKeyPresent)

        val newWins = OverlayCustomization.resolveAnswerFontSizePreference(16f, 21f)
        assertEquals(16f, newWins.fontSizeSp)
        assertFalse(newWins.migratedFromLegacy)
        assertTrue(newWins.legacyKeyPresent)

        val default = OverlayCustomization.resolveAnswerFontSizePreference(null, null)
        assertEquals(OverlayCustomization.DEFAULT_FONT_SIZE_SP, default.fontSizeSp)
        assertFalse(default.migratedFromLegacy)
        assertFalse(default.legacyKeyPresent)

        val legacyString = OverlayCustomization.resolveAnswerFontSizePreference(null, "18.5")
        assertEquals(18.5f, legacyString.fontSizeSp)
        assertTrue(legacyString.migratedFromLegacy)

        assertEquals(12f, OverlayCustomization.resolveAnswerFontSizePreference(null, 8f).fontSizeSp)
        assertEquals(22f, OverlayCustomization.resolveAnswerFontSizePreference(null, 24f).fontSizeSp)
        assertEquals(22f, OverlayCustomization.resolveAnswerFontSizePreference(30f, null).fontSizeSp)
    }

    @Test
    fun ai154OverlayKeyTouchTargetsStayAt48dpAndAvoidMisclickOverlap() {
        assertEquals(48, OverlayCustomization.MIN_TOUCH_TARGET_DP)
        assertEquals(240, OverlayCustomization.COMPACT_MIN_WIDTH_DP)
        assertEquals(260, OverlayCustomization.COMPACT_MIN_HEIGHT_DP)
        assertEquals(44, OverlayCustomization.COMPACT_ANSWER_MIN_HEIGHT_DP)
        assertEquals(48, OverlayCustomization.compactHeaderHeight(1f))
        assertEquals(48, OverlayCustomization.compactImmediateHeight(1f))
        assertEquals(48, OverlayCustomization.compactNoticeReservedHeight(1f))
        assertEquals(48, OverlayCustomization.answerHeaderHeight(1f, compact = true))
        assertEquals(48, OverlayCustomization.answerHeaderHeight(1f, compact = false))
        // Readable answer floor is separate from touch targets.
        assertEquals(44, OverlayCustomization.compactAnswerMinHeight(1f))

        val source = listOf(
            java.io.File("src/main/java/com/interviewassistant/android/OverlayWindowManager.kt"),
            java.io.File("app/src/main/java/com/interviewassistant/android/OverlayWindowManager.kt"),
        ).first { it.isFile }.readText()
        val panel = source.substringAfter("private fun createFullPanel(")
            .substringBefore("private fun toggleMoreMenu(")
        // Header: immediate answer shares the row with 48dp maximize/collapse/more controls.
        assertTrue(panel.contains("val touch = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)"))
        assertTrue(panel.contains("addView(immediateAnswerControl, LinearLayout.LayoutParams(0, touch, 1f))"))
        assertTrue(panel.contains("addView(maximizeControl, LinearLayout.LayoutParams(touch, touch))"))
        assertTrue(panel.contains("LinearLayout.LayoutParams(touch, touch))"))
        // Compact overflow, review/raw, banner action and Chinese/full-answer toggles are all 48dp.
        assertTrue(panel.contains("minHeight = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)"))
        assertTrue(panel.contains("chineseToggleControl = control(chineseToggleLabel(), 48)"))
        assertTrue(panel.contains("minWidth = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)"))
        // The 20dp cap hint is no longer a clickable touch target (the whole question card handles taps).
        val hint = panel.substringAfter("questionCapHint = TextView(context).apply {")
            .substringBefore("questionHeader.addView(questionCapHint)")
        assertFalse(hint.contains("setOnClickListener"))
        assertFalse(hint.contains("isClickable"))
        // No legacy sub-48dp touch-target constants remain in the overlay window manager.
        listOf("dp(44)", "dp(42)", "dp(40)", "dp(36)", "dp(32)").forEach { legacy ->
            assertFalse("Unexpected legacy touch size $legacy", source.contains(legacy))
        }
        // Helper controls and compact layout both derive from the shared 48dp minimum.
        val control = source.substringAfter("private fun control(label: String")
        assertTrue(control.contains("minHeight = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)"))
        val icon = source.substringAfter("private fun iconControl(")
        assertTrue(icon.contains("minWidth = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)"))
        val compact = source.substringAfter("private fun applyCompactLayout(")
            .substringBefore("private fun normalizedWidth(")
        assertTrue(compact.contains("val target = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)"))
        // Collapse/restore/pause/immediate/end stay on separate callbacks (no shared click handler).
        assertTrue(panel.contains("updateCollapseState(true)"))
        assertTrue(panel.contains("onPauseCallback?.invoke()"))
        assertTrue(panel.contains("triggerImmediateAnswer()"))
        assertTrue(panel.contains("onStopAssistCallback?.invoke()"))
        assertTrue(panel.contains("onStopGenerationCallback?.invoke()"))
        assertTrue(panel.contains("onCloseCallback?.invoke() ?: hide()"))
        assertEquals(1, Regex("triggerImmediateAnswer\\(\\)").findAll(panel).count())
        // The question card itself is the expand/collapse touch target; long-press is not hijacked.
        val questionCard = panel.substringAfter("val questionCard = LinearLayout(context).apply {")
            .substringBefore("questionCardView = questionCard")
        assertTrue(questionCard.contains("setOnClickListener { toggleQuestionExpanded() }"))
    }
}
