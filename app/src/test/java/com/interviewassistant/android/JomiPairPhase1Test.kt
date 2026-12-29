package com.interviewassistant.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class JomiPairPhase1Test {
    private val token = "0123abcd".repeat(8)
    private val fingerprint = "fedcba98".repeat(8)
    private val pairing = JomiPairing(host = "192.168.1.2", port = 10001, token = token, fingerprintSha256 = fingerprint)

    private class FakeJomiApi : JomiApi {
        val afterCalls = CopyOnWriteArrayList<Long>()
        val sendCalls = CopyOnWriteArrayList<String>()
        val closed = AtomicBoolean(false)

        @Volatile
        var fetchHandler: (Long) -> JomiStateResult = {
            JomiStateResult.Success(JomiStateSnapshot(packets = emptyList(), hostBoardOpen = true))
        }

        @Volatile
        var sendHandler: (String) -> JomiSendResult = { JomiSendResult.Success }

        override fun fetchState(afterSequence: Long): JomiStateResult {
            afterCalls += afterSequence
            return fetchHandler(afterSequence)
        }

        override fun sendCommand(commandText: String): JomiSendResult {
            sendCalls += commandText
            return sendHandler(commandText)
        }

        override fun close() {
            closed.set(true)
        }
    }

    private fun waitUntil(message: String, timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting for: $message")
            Thread.sleep(10)
        }
    }

    private fun connectedController(
        api: FakeJomiApi,
        packets: CopyOnWriteArrayList<JomiPacket>,
    ): JomiPairController {
        api.fetchHandler = { JomiStateResult.Success(JomiStateSnapshot(packets.toList(), hostBoardOpen = true)) }
        val controller = JomiPairController(apiFactory = { api }, pollIntervalMs = 15)
        controller.start(pairing)
        waitUntil("connected") {
            controller.state.value.connection == JomiConnectionState.CONNECTED &&
                controller.state.value.conversation.lastSequence >= packets.first().sequence
        }
        return controller
    }

    @Test
    fun parseReadsOptionalTranslationStatesAndEnabledFlag() {
        val body = """
            {
              "packets": [
                {"sequence": 1, "kind": "question", "text": "Q1", "questionTranslationState": "loading", "translationEnabled": true},
                {"sequence": 2, "kind": "answerTranslation", "text": "", "answerTranslationState": "failed", "translationState": "failed"},
                {"sequence": 3, "kind": "translation", "questionTranslation": "", "translationState": "disabled", "translationEnabled": false}
              ],
              "hostBoardOpen": true
            }
        """.trimIndent()
        val snapshot = parseJomiStateSnapshot(body)
        assertNotNull(snapshot)
        snapshot!!
        assertEquals("loading", snapshot.packets[0].questionTranslationState)
        assertEquals(true, snapshot.packets[0].translationEnabled)
        assertEquals("failed", snapshot.packets[1].answerTranslationState)
        assertEquals("failed", snapshot.packets[1].translationState)
        assertEquals("disabled", snapshot.packets[2].translationState)
        assertEquals(false, snapshot.packets[2].translationEnabled)
        assertFalse(snapshot.packets[0].toString().contains("Q1"))
    }

    @Test
    fun translationStatusesDistinguishLoadingFailedDisabledAndHideWhenNotRequested() {
        var state = JomiConversationState()
        state = reduceJomiConversation(
            state,
            JomiStateSnapshot(
                packets = listOf(JomiPacket(sequence = 1, kind = "question", text = "What is a HashMap?")),
                hostBoardOpen = true,
            ),
        )
        assertEquals(JomiTranslationStatus.NONE, state.questionTranslationStatus)
        assertFalse(jomiQuestionTranslationDisplay(state).visible)
        assertFalse(jomiAnswerTranslationDisplay(state).visible)

        state = reduceJomiConversation(
            state,
            JomiStateSnapshot(
                packets = listOf(
                    JomiPacket(sequence = 2, kind = "translation", translationState = "loading", translationEnabled = true),
                ),
                hostBoardOpen = true,
            ),
        )
        assertEquals(JomiTranslationStatus.LOADING, state.questionTranslationStatus)
        val loading = jomiQuestionTranslationDisplay(state)
        assertTrue(loading.visible)
        assertEquals(JomiTranslationStatus.LOADING, loading.status)

        state = reduceJomiConversation(
            state,
            JomiStateSnapshot(
                packets = listOf(JomiPacket(sequence = 3, kind = "translation", questionTranslation = "什么是 HashMap？")),
                hostBoardOpen = true,
            ),
        )
        val ready = jomiQuestionTranslationDisplay(state)
        assertTrue(ready.visible)
        assertEquals(JomiTranslationStatus.READY, ready.status)
        assertEquals("什么是 HashMap？", ready.text)

        state = reduceJomiConversation(
            state,
            JomiStateSnapshot(
                packets = listOf(
                    JomiPacket(sequence = 4, kind = "answer", text = "A hash map stores key-value pairs."),
                    JomiPacket(sequence = 5, kind = "answerTranslation", answerTranslationState = "failed"),
                ),
                hostBoardOpen = true,
            ),
        )
        assertEquals(JomiTranslationStatus.FAILED, state.answerTranslationStatus)
        val failed = jomiAnswerTranslationDisplay(state)
        assertTrue(failed.visible)
        assertEquals(JomiTranslationStatus.FAILED, failed.status)

        state = reduceJomiConversation(
            state,
            JomiStateSnapshot(
                packets = listOf(JomiPacket(sequence = 6, kind = "state", translationEnabled = false)),
                hostBoardOpen = true,
            ),
        )
        assertEquals("existing question translation stays readable", JomiTranslationStatus.READY, state.questionTranslationStatus)
        assertEquals(JomiTranslationStatus.DISABLED, state.answerTranslationStatus)
        val disabled = jomiAnswerTranslationDisplay(state)
        assertTrue(disabled.visible)
        assertEquals(JomiTranslationStatus.DISABLED, disabled.status)

        // A new question clears stale translations and hides both cards again when not requested.
        state = reduceJomiConversation(
            state,
            JomiStateSnapshot(
                packets = listOf(JomiPacket(sequence = 7, kind = "question", text = "Q2")),
                hostBoardOpen = true,
            ),
        )
        assertEquals("", state.questionTranslation)
        assertEquals("", state.answerTranslation)
        assertEquals(JomiTranslationStatus.NONE, state.questionTranslationStatus)
        assertEquals(JomiTranslationStatus.NONE, state.answerTranslationStatus)
        assertFalse(jomiQuestionTranslationDisplay(state).visible)
        assertFalse(jomiAnswerTranslationDisplay(state).visible)
    }

    @Test
    fun translationDisplayRequiresAnchorAndDropsStaleReadyWithoutText() {
        val stale = JomiConversationState(
            question = "Q",
            questionTranslationStatus = JomiTranslationStatus.READY,
            answer = "A",
            answerTranslationStatus = JomiTranslationStatus.READY,
        )
        assertFalse(jomiQuestionTranslationDisplay(stale).visible)
        assertFalse(jomiAnswerTranslationDisplay(stale).visible)
        val noQuestion = JomiConversationState(questionTranslationStatus = JomiTranslationStatus.LOADING)
        assertFalse(jomiQuestionTranslationDisplay(noQuestion).visible)
        val thinking = JomiConversationState(
            isThinking = true,
            answerTranslationStatus = JomiTranslationStatus.LOADING,
        )
        assertTrue(jomiAnswerTranslationDisplay(thinking).visible)
    }

    @Test
    fun unavailableReasonMatchesCanRequestAcrossStatesAndCoversRequiredCopy() {
        val connections = listOf(
            JomiConnectionState.IDLE,
            JomiConnectionState.CONNECTING,
            JomiConnectionState.CONNECTED,
            JomiConnectionState.RECONNECTING,
            JomiConnectionState.AUTH_EXPIRED,
        )
        val sequences = listOf(0L, 3L)
        val thinking = listOf(false, true)
        val submitting = listOf(false, true)
        val submitted = listOf(0L, 3L)
        val inFlight = listOf(null, "audio:system")
        for (connection in connections) {
            for (sequence in sequences) {
                for (isThinking in thinking) {
                    for (isSubmitting in submitting) {
                        for (submittedSeq in submitted) {
                            for (command in inFlight) {
                                val state = JomiPairUiState(
                                    connection = connection,
                                    conversation = JomiConversationState(
                                        latestQuestionSequence = sequence,
                                        isThinking = isThinking,
                                    ),
                                    answerSubmitting = isSubmitting,
                                    answerSubmittedForSequence = submittedSeq,
                                    commandInFlight = command,
                                )
                                val reason = jomiAnswerUnavailableReason(state)
                                assertEquals(
                                    "canRequest mismatch for $state -> $reason",
                                    state.canRequestLatestAnswer,
                                    reason == null,
                                )
                            }
                        }
                    }
                }
            }
        }
        val ready = JomiPairUiState(
            connection = JomiConnectionState.CONNECTED,
            conversation = JomiConversationState(latestQuestionSequence = 3L),
        )
        assertEquals(JomiRemoteUnavailableReason.NO_QUESTION, jomiAnswerUnavailableReason(ready.copy(conversation = JomiConversationState())))
        assertEquals(JomiRemoteUnavailableReason.GENERATING, jomiAnswerUnavailableReason(ready.copy(conversation = ready.conversation.copy(isThinking = true))))
        assertEquals(JomiRemoteUnavailableReason.SUBMITTED, jomiAnswerUnavailableReason(ready.copy(answerSubmittedForSequence = 3L)))
        assertEquals(JomiRemoteUnavailableReason.SUBMITTING, jomiAnswerUnavailableReason(ready.copy(answerSubmitting = true)))
        assertEquals(JomiRemoteUnavailableReason.RECONNECTING, jomiAnswerUnavailableReason(ready.copy(connection = JomiConnectionState.RECONNECTING)))
        assertEquals(JomiRemoteUnavailableReason.COMMAND_IN_FLIGHT, jomiAnswerUnavailableReason(ready.copy(commandInFlight = "audio:system")))
        assertNull(jomiAnswerUnavailableReason(ready))
        assertNull(jomiAudioUnavailableReason(ready))
        assertEquals(JomiRemoteUnavailableReason.COMMAND_IN_FLIGHT, jomiAudioUnavailableReason(ready.copy(commandInFlight = "answer:latest")))
        assertEquals(JomiRemoteUnavailableReason.RECONNECTING, jomiAudioUnavailableReason(ready.copy(connection = JomiConnectionState.RECONNECTING)))
    }

    @Test
    fun scrollPolicyAutoScrollsOnlyNearTopAndOffersBackToLatestOtherwise() {
        assertTrue(shouldAutoScrollToNewQuestion(0))
        assertTrue(shouldAutoScrollToNewQuestion(JOMI_SCROLL_NEAR_TOP_THRESHOLD_PX))
        assertFalse(shouldAutoScrollToNewQuestion(JOMI_SCROLL_NEAR_TOP_THRESHOLD_PX + 1))
        assertTrue(shouldShowJumpToLatest(hasUnseenNewQuestion = true, scrollOffsetPx = 0))
        assertTrue(shouldShowJumpToLatest(hasUnseenNewQuestion = false, scrollOffsetPx = 120))
        assertFalse(shouldShowJumpToLatest(hasUnseenNewQuestion = false, scrollOffsetPx = 0))
        assertFalse(shouldShowJumpToLatest(hasUnseenNewQuestion = false, scrollOffsetPx = JOMI_SCROLL_NEAR_TOP_THRESHOLD_PX))
    }

    @Test
    fun fontScalesAndNarrowScreensStackRemoteControls() {
        assertTrue(jomiStacksControlsFor(screenWidthDp = 360, fontScale = 1.0f))
        assertFalse(jomiStacksControlsFor(screenWidthDp = 390, fontScale = 1.0f))
        assertTrue(jomiStacksControlsFor(screenWidthDp = 390, fontScale = 1.3f))
        assertTrue(jomiStacksControlsFor(screenWidthDp = 390, fontScale = 1.5f))
        assertTrue(jomiStacksControlsFor(screenWidthDp = 412, fontScale = 1.5f))
    }

    @Test
    fun endDeliveredFlagDistinguishesComputerAckFromOfflineEnd() {
        assertTrue(jomiEndDeliveredToComputer(JomiStatusNotice.SESSION_ENDED))
        assertFalse(jomiEndDeliveredToComputer(JomiStatusNotice.SESSION_ENDED_OFFLINE))
        assertFalse(jomiEndDeliveredToComputer(JomiStatusNotice.DISCONNECTED))
        assertFalse(jomiEndDeliveredToComputer(null))
    }

    @Test
    fun repeatedImmediateAnswerClicksSubmitOncePerQuestionAndResetForNewQuestion() {
        val api = FakeJomiApi()
        val packets = CopyOnWriteArrayList<JomiPacket>()
        packets += JomiPacket(sequence = 1, kind = "question", text = "Q1")
        val gate = CountDownLatch(1)
        val sendCalls = AtomicInteger(0)
        api.sendHandler = {
            sendCalls.incrementAndGet()
            gate.await(2, TimeUnit.SECONDS)
            JomiSendResult.Success
        }
        val controller = connectedController(api, packets)
        waitUntil("Q1 ready") {
            controller.state.value.conversation.latestQuestionSequence == 1L &&
                controller.state.value.canRequestLatestAnswer
        }
        repeat(10) { controller.requestLatestAnswer() }
        waitUntil("first send started") { sendCalls.get() >= 1 }
        Thread.sleep(60)
        assertEquals("rapid repeated clicks must not double-submit", 1, sendCalls.get())
        gate.countDown()
        waitUntil("Q1 submitted") {
            controller.state.value.latestAnswerSubmitted &&
                controller.state.value.commandInFlight == null
        }
        repeat(5) { controller.requestLatestAnswer() }
        Thread.sleep(60)
        assertEquals("submitted question must stay deduplicated", 1, sendCalls.get())
        assertEquals(1L, controller.state.value.answerSubmittedForSequence)

        packets += JomiPacket(sequence = 2, kind = "question", text = "Q2")
        waitUntil("Q2 applied") { controller.state.value.conversation.latestQuestionSequence == 2L }
        assertTrue(controller.state.value.canRequestLatestAnswer)
        controller.requestLatestAnswer()
        waitUntil("Q2 submitted") {
            controller.state.value.answerSubmittedForSequence == 2L &&
                controller.state.value.commandInFlight == null
        }
        assertEquals(2, sendCalls.get())
        assertEquals(listOf("answer:latest", "answer:latest"), api.sendCalls.toList())
        controller.close()
    }

    @Test
    fun reconnectResumesCursorVerifiesQuestionSequenceAndKeepsSubmissionState() {
        val api = FakeJomiApi()
        val packets = CopyOnWriteArrayList<JomiPacket>()
        packets += JomiPacket(sequence = 1, kind = "question", text = "Q1")
        val failing = AtomicBoolean(false)
        api.fetchHandler = { after ->
            if (failing.get()) {
                JomiStateResult.Failure(JomiFailure.Network(JomiTransportErrorKind.IO))
            } else {
                JomiStateResult.Success(JomiStateSnapshot(packets.toList(), hostBoardOpen = true))
            }
        }
        val controller = JomiPairController(apiFactory = { api }, pollIntervalMs = 15)
        controller.start(pairing)
        waitUntil("Q1 connected") {
            controller.state.value.connection == JomiConnectionState.CONNECTED &&
                controller.state.value.conversation.latestQuestionSequence == 1L
        }
        controller.requestLatestAnswer()
        waitUntil("Q1 submitted") {
            controller.state.value.latestAnswerSubmitted &&
                controller.state.value.commandInFlight == null
        }
        failing.set(true)
        waitUntil("reconnecting") {
            controller.state.value.connection == JomiConnectionState.RECONNECTING
        }
        assertFalse(controller.state.value.canRequestLatestAnswer)
        assertEquals(JomiRemoteUnavailableReason.RECONNECTING, jomiAnswerUnavailableReason(controller.state.value))
        failing.set(false)
        waitUntil("reconnected") {
            controller.state.value.connection == JomiConnectionState.CONNECTED
        }
        // Re-sent old packets stay ignored; the cursor resumes at the last applied sequence.
        packets += JomiPacket(sequence = 2, kind = "answer", text = "A1")
        waitUntil("answer applied after reconnect") { controller.state.value.conversation.answer == "A1" }
        var state = controller.state.value
        assertEquals("Q1", state.conversation.question)
        assertEquals(1L, state.conversation.latestQuestionSequence)
        assertEquals(2L, state.conversation.lastSequence)
        assertTrue(api.afterCalls.contains(1L))
        assertTrue(state.latestAnswerSubmitted)
        assertFalse(state.canRequestLatestAnswer)

        packets += JomiPacket(
            sequence = 3,
            kind = "question",
            text = "Q2",
            questionTranslation = "问题翻译 2",
            questionTranslationState = "ready",
        )
        waitUntil("Q2 applied after reconnect") {
            controller.state.value.conversation.latestQuestionSequence == 3L
        }
        state = controller.state.value
        assertEquals("Q2", state.conversation.question)
        assertEquals("", state.conversation.answer)
        assertEquals(3L, state.conversation.lastSequence)
        assertEquals(1L, state.answerSubmittedForSequence)
        assertTrue(state.canRequestLatestAnswer)
        val translation = jomiQuestionTranslationDisplay(state.conversation)
        assertTrue(translation.visible)
        assertEquals(JomiTranslationStatus.READY, translation.status)
        assertEquals("问题翻译 2", translation.text)
        controller.close()
    }

    @Test
    fun disconnectLeavesLocallyWhileEndReportsWhetherComputerReceivedIt() {
        val api = FakeJomiApi()
        val packets = CopyOnWriteArrayList<JomiPacket>()
        packets += JomiPacket(sequence = 1, kind = "question", text = "Q1")
        val controller = connectedController(api, packets)
        controller.disconnect()
        var state = controller.state.value
        assertEquals(JomiConnectionState.IDLE, state.connection)
        assertEquals(JomiStatusNotice.DISCONNECTED, state.statusNotice)
        assertTrue(api.sendCalls.isEmpty())
        assertFalse(jomiEndDeliveredToComputer(state.statusNotice))

        val successApi = FakeJomiApi()
        val successPackets = CopyOnWriteArrayList<JomiPacket>()
        successPackets += JomiPacket(sequence = 1, kind = "question", text = "Q1")
        val successController = connectedController(successApi, successPackets)
        successApi.sendHandler = { JomiSendResult.Success }
        successController.endSession()
        waitUntil("ended online") { successController.state.value.connection == JomiConnectionState.IDLE }
        state = successController.state.value
        assertEquals(JomiStatusNotice.SESSION_ENDED, state.statusNotice)
        assertTrue(jomiEndDeliveredToComputer(state.statusNotice))
        assertEquals(listOf("session:exit"), successApi.sendCalls.toList())

        val offlineApi = FakeJomiApi()
        val offlinePackets = CopyOnWriteArrayList<JomiPacket>()
        offlinePackets += JomiPacket(sequence = 1, kind = "question", text = "Q1")
        val offlineController = connectedController(offlineApi, offlinePackets)
        offlineApi.sendHandler = { JomiSendResult.Failure(JomiFailure.Network(JomiTransportErrorKind.IO)) }
        offlineController.endSession()
        waitUntil("ended offline") { offlineController.state.value.connection == JomiConnectionState.IDLE }
        state = offlineController.state.value
        assertEquals(JomiStatusNotice.SESSION_ENDED_OFFLINE, state.statusNotice)
        assertFalse(jomiEndDeliveredToComputer(state.statusNotice))
        assertEquals(listOf("session:exit"), offlineApi.sendCalls.toList())
    }

    @Test
    fun screenPrioritizesQuestionAndAnswerWithConditionalTranslationsAndRemoteReasons() {
        val screen = source("JomiPairScreen.kt")
        val questionCard = screen.indexOf("R.string.jomi_pair_question_label")
        val answerCard = screen.indexOf("R.string.jomi_pair_answer_label")
        val questionTranslation = screen.indexOf("if (questionTranslation.visible)")
        val answerTranslation = screen.indexOf("if (answerTranslation.visible)")
        val noticeCard = screen.indexOf("R.string.jomi_pair_notice_label")
        val previewCard = screen.indexOf("R.string.jomi_pair_preview_label")
        assertTrue("question card must come first", questionCard >= 0)
        assertTrue("answer must follow question", answerCard > questionCard)
        assertTrue("translations come after question/answer", questionTranslation > answerCard)
        assertTrue("answer translation follows question translation", answerTranslation > questionTranslation)
        assertTrue("notice moved after prioritized content", noticeCard > answerTranslation)
        assertTrue("preview moved after prioritized content", previewCard > noticeCard)

        assertTrue(screen.contains("jomiQuestionTranslationDisplay(conversation)"))
        assertTrue(screen.contains("jomiAnswerTranslationDisplay(conversation)"))
        assertTrue(screen.contains("R.string.jomi_pair_question_translation_label"))
        assertTrue(screen.contains("R.string.jomi_pair_answer_translation_label"))
        assertTrue(screen.contains("R.string.jomi_pair_translation_loading"))
        assertTrue(screen.contains("R.string.jomi_pair_translation_failed"))
        assertTrue(screen.contains("R.string.jomi_pair_translation_disabled"))
        assertTrue(screen.contains("JomiTranslationStatus.LOADING"))
        assertTrue(screen.contains("JomiTranslationStatus.FAILED"))
        assertTrue(screen.contains("JomiTranslationStatus.DISABLED"))
        assertTrue(screen.contains("SchemeBFormattedAnswer(text = body)"))

        // Scroll policy: auto-scroll only near top, otherwise keep position + show Back to latest.
        assertTrue(screen.contains("shouldAutoScrollToNewQuestion(scrollState.value)"))
        assertTrue(screen.contains("shouldShowJumpToLatest(hasUnseenNewQuestion, scrollState.value)"))
        assertTrue(screen.contains("R.string.jomi_pair_jump_to_latest"))
        assertTrue(screen.contains("scrollState.scrollTo(0)"))
        assertTrue(screen.contains("scrollState.animateScrollTo(0)"))

        // Remote reasons/failures live next to the buttons, outside the scrollable content.
        val scrollColumn = screen.indexOf("verticalScroll(scrollState)")
        val errorBlock = screen.indexOf("if (commandErrorText != null)")
        val reasonBlock = screen.indexOf("if (unavailableReasonText != null)")
        val answerButton = screen.indexOf("onClick = onRequestLatestAnswer")
        assertTrue(scrollColumn >= 0 && errorBlock > scrollColumn)
        assertTrue(reasonBlock > scrollColumn)
        assertTrue(answerButton > reasonBlock)
        assertTrue(screen.contains("jomiAnswerUnavailableReason(state)"))
        assertTrue(screen.contains("JomiRemoteUnavailableReason.NO_QUESTION"))
        assertTrue(screen.contains("JomiRemoteUnavailableReason.GENERATING"))
        assertTrue(screen.contains("JomiRemoteUnavailableReason.SUBMITTED"))
        assertTrue(screen.contains("JomiRemoteUnavailableReason.RECONNECTING"))
        assertTrue(screen.contains("R.string.jomi_pair_error_network"))
        assertTrue(screen.contains("R.string.jomi_pair_error_http"))
        assertTrue(screen.contains("R.string.jomi_pair_error_invalid_response"))

        // Disconnect vs End interview are distinct and stack at larger font scales.
        assertTrue(screen.contains("R.string.jomi_pair_disconnect"))
        assertTrue(screen.contains("R.string.jomi_pair_end_session"))
        assertTrue(screen.contains("R.string.jomi_pair_action_distinction"))
        assertTrue(screen.contains("R.string.jomi_pair_confirm_end"))
        assertTrue(screen.contains("jomiStacksControlsFor(configuration.screenWidthDp, density.fontScale)"))
        assertTrue(screen.contains("if (stackControls)"))
        assertTrue(screen.contains("maxLines = 2"))

        // QR scan return keeps the landing state and back leaves locally without sending session:exit.
        assertTrue(screen.contains("if (state.isActive) controller.disconnect()"))
        assertTrue(screen.contains("showScanner -> showScanner = false"))
        assertTrue(screen.contains("onClose = { showScanner = false }"))
        assertTrue(screen.contains("invalidQr = true"))
        assertTrue(screen.contains("controller.start(parsed.pairing)"))
        assertTrue(screen.contains("JomiStatusNotice.SESSION_ENDED_OFFLINE"))
    }

    @Test
    fun jomiStringsArePairedAndUseRequiredChineseAndEnglishCopy() {
        val en = stringMap("values")
        val zh = stringMap("values-zh-rCN")
        listOf(
            "jomi_pair_question_translation_label",
            "jomi_pair_answer_translation_label",
            "jomi_pair_translation_loading",
            "jomi_pair_translation_failed",
            "jomi_pair_translation_disabled",
            "jomi_pair_jump_to_latest",
            "jomi_pair_disconnect",
            "jomi_pair_end_session",
            "jomi_pair_confirm_end",
            "jomi_pair_action_distinction",
            "jomi_pair_waiting_question",
            "jomi_pair_generating",
            "jomi_pair_answer_submitted",
            "jomi_pair_status_reconnecting",
            "jomi_pair_error_network",
            "jomi_pair_error_http",
            "jomi_pair_error_invalid_response",
        ).forEach { key ->
            assertTrue("Missing $key", en.containsKey(key) && zh.containsKey(key))
        }
        assertEquals("问题翻译", zh["jomi_pair_question_translation_label"])
        assertEquals("回答翻译", zh["jomi_pair_answer_translation_label"])
        assertEquals("Question translation", en["jomi_pair_question_translation_label"])
        assertEquals("Answer translation", en["jomi_pair_answer_translation_label"])
        assertEquals("翻译中", zh["jomi_pair_translation_loading"])
        assertEquals("翻译失败", zh["jomi_pair_translation_failed"])
        assertEquals("已关闭", zh["jomi_pair_translation_disabled"])
        assertEquals("Translating", en["jomi_pair_translation_loading"])
        assertEquals("Translation failed", en["jomi_pair_translation_failed"])
        assertEquals("Turned off", en["jomi_pair_translation_disabled"])
        assertEquals("回到最新", zh["jomi_pair_jump_to_latest"])
        assertEquals("Back to latest", en["jomi_pair_jump_to_latest"])
        assertEquals("断开连接", zh["jomi_pair_disconnect"])
        assertEquals("Disconnect", en["jomi_pair_disconnect"])
        assertEquals("结束面试", zh["jomi_pair_end_session"])
        assertEquals("End interview", en["jomi_pair_end_session"])
        assertEquals("暂无题目", zh["jomi_pair_waiting_question"])
        assertEquals("No question yet", en["jomi_pair_waiting_question"])
        assertEquals("生成中", zh["jomi_pair_generating"])
        assertEquals("Generating", en["jomi_pair_generating"])
        assertEquals("已提交", zh["jomi_pair_answer_submitted"])
        assertEquals("Submitted", en["jomi_pair_answer_submitted"])
        assertTrue(zh["jomi_pair_status_reconnecting"]!!.contains("连接中断"))
        assertTrue(zh["jomi_pair_disconnected"]!!.contains("仅本机退出"))
        assertEquals("已通知电脑结束本场面试（电脑已收到结束指令）。", zh["jomi_pair_ended"])
        assertFalse(zh["jomi_pair_ended"]!!.contains("停止收音"))
        assertTrue(zh["jomi_pair_ended_offline"]!!.contains("未确认收到"))
        assertTrue(en["jomi_pair_disconnected"]!!.contains("Only this phone"))
        assertEquals("End command received by computer.", en["jomi_pair_ended"])
        assertFalse(en["jomi_pair_ended"]!!.contains("stopped capturing"))
        assertTrue(en["jomi_pair_ended_offline"]!!.contains("did not confirm"))
        assertFalse(zh.values.any { it == "题译" || it == "答译" })
        assertFalse(en.values.any { it == "题译" || it == "答译" })
    }

    @Test
    fun bilingualReadmesDocumentDualPhoneReadingAndRemoteControls() {
        val zh = readme("README.md")
        val en = readme("README.en.md")
        listOf("AI-151/152/153", "问题翻译", "回答翻译", "翻译中", "翻译失败", "已关闭", "回到最新", "断开连接", "结束面试", "暂无题目", "生成中", "已提交").forEach { marker ->
            assertTrue("README.md missing $marker", zh.contains(marker))
        }
        listOf(
            "AI-151/152/153",
            "Question translation",
            "Answer translation",
            "Translating",
            "Translation failed",
            "Turned off",
            "Back to latest",
            "Disconnect",
            "End interview",
            "No question yet",
            "Generating",
            "Submitted",
        ).forEach { marker ->
            assertTrue("README.en.md missing $marker", en.contains(marker))
        }
    }

    private fun source(path: String): String = listOf(
        File("src/main/java/com/interviewassistant/android/$path"),
        File("app/src/main/java/com/interviewassistant/android/$path"),
    ).firstOrNull { it.isFile }?.readText() ?: error("$path not found")

    private fun readme(name: String): String = listOf(File("../$name"), File(name))
        .firstOrNull { it.isFile }?.readText() ?: error("$name not found")

    private fun stringMap(dir: String): Map<String, String> {
        val root = listOf(File("src/main/res/$dir"), File("app/src/main/res/$dir"))
            .firstOrNull { it.isDirectory } ?: error("$dir not found")
        val result = LinkedHashMap<String, String>()
        root.listFiles { file -> file.extension == "xml" }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                val raw = file.readText()
                Regex("<string name=\"([^\"]+)\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(raw)
                    .forEach { match ->
                        result[match.groupValues[1]] = match.groupValues[2]
                    }
            }
        return result
    }
}
