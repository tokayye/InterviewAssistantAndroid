package com.interviewassistant.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class JomiPairControllerTest {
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

    private class FakePairTransport : JomiPairTransport {
        val sendBodies = CopyOnWriteArrayList<String>()

        @Volatile
        var postResponse: JomiTransportResult = JomiTransportResult.Response(200, """{"ok":true}""")

        override fun request(method: String, pathAndQuery: String, body: String?): JomiTransportResult {
            if (method == "GET" && pathAndQuery.startsWith("/api/state?")) {
                return JomiTransportResult.Response(
                    200,
                    """{"packets":[{"sequence":1,"kind":"preview","text":"待答题","questionTranslation":"","isThinking":false,"audioMode":""}],"hostBoardOpen":true}""",
                )
            }
            if (method == "POST" && pathAndQuery == "/api/send") {
                sendBodies += body.orEmpty()
                return postResponse
            }
            return JomiTransportResult.Error(JomiTransportErrorKind.IO)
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
        initialPacket: JomiPacket,
        extra: (JomiPairController) -> Unit = {},
    ): JomiPairController {
        val packets = CopyOnWriteArrayList<JomiPacket>()
        packets += initialPacket
        api.fetchHandler = { JomiStateResult.Success(JomiStateSnapshot(packets.toList(), hostBoardOpen = true)) }
        val controller = JomiPairController(
            apiFactory = { api },
            pollIntervalMs = 15,
        )
        controller.start(pairing)
        waitUntil("connected with initial packet") {
            controller.state.value.connection == JomiConnectionState.CONNECTED &&
                controller.state.value.conversation.lastSequence >= initialPacket.sequence
        }
        extra(controller)
        return controller
    }

    @Test
    fun pollsIncrementallyEveryCycleAndAppliesSnapshotsInOrder() {
        val api = FakeJomiApi()
        val polls = AtomicInteger(0)
        api.fetchHandler = { after ->
            when (polls.incrementAndGet()) {
                1 -> JomiStateResult.Success(
                    JomiStateSnapshot(
                        packets = listOf(JomiPacket(sequence = 1, kind = "question", text = "第一题", questionTranslation = "题译")),
                        hostBoardOpen = true,
                    ),
                )
                2 -> JomiStateResult.Success(
                    JomiStateSnapshot(
                        packets = listOf(JomiPacket(sequence = 2, kind = "answer", text = "完整回答")),
                        hostBoardOpen = true,
                    ),
                )
                else -> JomiStateResult.Success(
                    JomiStateSnapshot(packets = emptyList(), hostBoardOpen = (after >= 2L)),
                )
            }
        }
        val controller = JomiPairController(apiFactory = { api }, pollIntervalMs = 15)
        controller.start(pairing)
        waitUntil("answer applied") {
            controller.state.value.conversation.answer == "完整回答" &&
                controller.state.value.connection == JomiConnectionState.CONNECTED
        }
        val state = controller.state.value
        assertEquals("192.168.1.2", state.host)
        assertEquals(10001, state.port)
        assertEquals("第一题", state.conversation.question)
        assertEquals("题译", state.conversation.questionTranslation)
        assertEquals(true, state.conversation.hostBoardOpen)
        assertEquals(2L, state.conversation.lastSequence)
        // First cursor is always 0; each later cursor advances with the last applied sequence.
        assertTrue(api.afterCalls.size >= 2)
        assertEquals(0L, api.afterCalls[0])
        assertEquals(listOf(0L, 1L), api.afterCalls.take(2))
        controller.close()
        assertTrue(api.closed.get())
    }

    @Test
    fun temporaryNetworkFailureEntersReconnectingAndRecoversAutomatically() {
        val api = FakeJomiApi()
        val failing = AtomicBoolean(true)
        val attempts = AtomicInteger(0)
        api.fetchHandler = {
            attempts.incrementAndGet()
            if (failing.get()) {
                JomiStateResult.Failure(JomiFailure.Network(JomiTransportErrorKind.IO))
            } else {
                JomiStateResult.Success(JomiStateSnapshot(packets = emptyList(), hostBoardOpen = true))
            }
        }
        val controller = JomiPairController(apiFactory = { api }, pollIntervalMs = 15)
        controller.start(pairing)
        waitUntil("reconnecting after failure") {
            controller.state.value.connection == JomiConnectionState.RECONNECTING
        }
        assertTrue(controller.state.value.isActive)
        assertFalse(controller.state.value.canRequestLatestAnswer)
        failing.set(false)
        waitUntil("recovered connection") {
            controller.state.value.connection == JomiConnectionState.CONNECTED
        }
        assertTrue("expected at least two polls, got ${attempts.get()}", attempts.get() >= 2)
        assertTrue(controller.state.value.conversation.hostBoardOpen)
        controller.close()
        assertTrue(api.closed.get())
    }

    @Test
    fun authRejectedDuringPollingStopsRetryingAndAsksForNewScan() {
        val api = FakeJomiApi()
        val attempts = AtomicInteger(0)
        api.fetchHandler = {
            attempts.incrementAndGet()
            JomiStateResult.AuthRejected
        }
        val controller = JomiPairController(apiFactory = { api }, pollIntervalMs = 15)
        controller.start(pairing)
        waitUntil("auth expired") {
            controller.state.value.connection == JomiConnectionState.AUTH_EXPIRED
        }
        val state = controller.state.value
        assertEquals(JomiStatusNotice.PAIRING_EXPIRED, state.statusNotice)
        assertFalse(state.isActive)
        assertEquals("", state.host)
        assertTrue(api.closed.get())
        val callsAtExpiry = attempts.get()
        Thread.sleep(120)
        assertEquals("polling must stop after 403", callsAtExpiry, attempts.get())
    }

    @Test
    fun invalidPairingIsIgnored() {
        val api = FakeJomiApi()
        val controller = JomiPairController(apiFactory = { api }, pollIntervalMs = 15)
        controller.start(pairing.copy(host = "8.8.8.8"))
        controller.start(pairing.copy(port = 10002))
        controller.start(pairing.copy(token = "not-a-token"))
        controller.start(pairing.copy(fingerprintSha256 = ""))
        controller.start(pairing.copy(fingerprintSha256 = fingerprint.uppercase()))
        Thread.sleep(50)
        assertEquals(JomiConnectionState.IDLE, controller.state.value.connection)
        assertTrue(api.afterCalls.isEmpty())
        controller.close()
    }

    @Test
    fun requestLatestAnswerPreventsDuplicateSubmissionsAndAllowsNextQuestion() {
        val api = FakeJomiApi()
        val packets = CopyOnWriteArrayList<JomiPacket>()
        packets += JomiPacket(sequence = 1, kind = "question", text = "Q1")
        api.fetchHandler = { JomiStateResult.Success(JomiStateSnapshot(packets.toList(), hostBoardOpen = true)) }
        val sendEntered = CountDownLatch(1)
        val releaseSend = CountDownLatch(1)
        api.sendHandler = {
            sendEntered.countDown()
            releaseSend.await(3, TimeUnit.SECONDS)
            JomiSendResult.Success
        }
        val controller = JomiPairController(apiFactory = { api }, pollIntervalMs = 15)
        controller.start(pairing)
        waitUntil("question ready") {
            controller.state.value.canRequestLatestAnswer
        }

        controller.requestLatestAnswer()
        controller.requestLatestAnswer()
        assertTrue(sendEntered.await(3, TimeUnit.SECONDS))
        assertTrue(controller.state.value.answerSubmitting)
        assertFalse(controller.state.value.canRequestLatestAnswer)
        Thread.sleep(50)
        assertEquals("duplicate submit must be blocked", 1, api.sendCalls.size)
        assertEquals("answer:latest", api.sendCalls.single())

        releaseSend.countDown()
        waitUntil("submission accepted") {
            !controller.state.value.answerSubmitting &&
                controller.state.value.latestAnswerSubmitted
        }
        assertEquals(1L, controller.state.value.answerSubmittedForSequence)
        assertFalse(controller.state.value.canRequestLatestAnswer)

        // A new question becomes answerable again without resubmitting the old one.
        packets += JomiPacket(sequence = 2, kind = "question", text = "Q2")
        waitUntil("new question ready") {
            controller.state.value.conversation.question == "Q2" &&
                controller.state.value.conversation.latestQuestionSequence == 2L &&
                controller.state.value.canRequestLatestAnswer
        }
        controller.requestLatestAnswer()
        waitUntil("second submission accepted") {
            api.sendCalls.size == 2 &&
                controller.state.value.answerSubmittedForSequence == 2L &&
                !controller.state.value.answerSubmitting
        }
        assertEquals(listOf("answer:latest", "answer:latest"), api.sendCalls.toList())
        controller.close()
    }

    @Test
    fun previewQuestionAllowsImmediateAnswerAndDeduplicatesInFlightAndAfterSuccess() {
        val api = FakeJomiApi()
        val packets = CopyOnWriteArrayList<JomiPacket>()
        packets += JomiPacket(sequence = 1, kind = "preview", text = "待答Q1")
        api.fetchHandler = { JomiStateResult.Success(JomiStateSnapshot(packets.toList(), hostBoardOpen = true)) }
        val sendEntered = CountDownLatch(1)
        val releaseSend = CountDownLatch(1)
        api.sendHandler = {
            sendEntered.countDown()
            releaseSend.await(3, TimeUnit.SECONDS)
            JomiSendResult.Success
        }
        val controller = JomiPairController(apiFactory = { api }, pollIntervalMs = 15)
        controller.start(pairing)
        waitUntil("preview ready") {
            controller.state.value.connection == JomiConnectionState.CONNECTED &&
                controller.state.value.conversation.preview == "待答Q1" &&
                controller.state.value.canRequestLatestAnswer
        }

        controller.requestLatestAnswer()
        controller.requestLatestAnswer()
        assertTrue(sendEntered.await(3, TimeUnit.SECONDS))
        assertTrue(controller.state.value.answerSubmitting)
        assertFalse(controller.state.value.canRequestLatestAnswer)
        Thread.sleep(50)
        assertEquals("in-flight duplicate click must be blocked", 1, api.sendCalls.size)

        releaseSend.countDown()
        waitUntil("preview submission accepted") {
            !controller.state.value.answerSubmitting &&
                controller.state.value.latestAnswerSubmitted
        }
        assertEquals(1L, controller.state.value.answerSubmittedForSequence)
        controller.requestLatestAnswer()
        Thread.sleep(50)
        assertEquals("successful duplicate click must be blocked", 1, api.sendCalls.size)

        packets += JomiPacket(sequence = 2, kind = "preview", text = "待答Q2")
        waitUntil("new preview ready") {
            controller.state.value.conversation.preview == "待答Q2" &&
                controller.state.value.conversation.latestQuestionSequence == 2L &&
                controller.state.value.canRequestLatestAnswer
        }
        controller.requestLatestAnswer()
        waitUntil("new preview submission accepted") {
            api.sendCalls.size == 2 &&
                controller.state.value.answerSubmittedForSequence == 2L &&
                !controller.state.value.answerSubmitting
        }
        controller.close()
    }

    @Test
    fun latestAnswerIsMarkedSubmittedOnlyAfterConfirmedOkTrue() {
        val transport = FakePairTransport()
        val controller = JomiPairController(
            apiFactory = { JomiPairClient(pairing, transport) },
            pollIntervalMs = 15,
        )
        controller.start(pairing)
        waitUntil("preview ready through real client") {
            controller.state.value.connection == JomiConnectionState.CONNECTED &&
                controller.state.value.conversation.preview == "待答题" &&
                controller.state.value.canRequestLatestAnswer
        }

        fun submitAndExpectFailure(
            response: JomiTransportResult,
            expectedError: JomiCommandError,
            label: String,
        ) {
            transport.postResponse = response
            controller.requestLatestAnswer()
            waitUntil("$label failure handled") {
                !controller.state.value.answerSubmitting &&
                    controller.state.value.commandInFlight == null &&
                    controller.state.value.commandError == expectedError
            }
            val state = controller.state.value
            assertFalse("$label must not mark submitted", state.latestAnswerSubmitted)
            assertTrue("$label must allow retry", state.canRequestLatestAnswer)
            assertEquals(0L, state.answerSubmittedForSequence)
        }

        submitAndExpectFailure(
            JomiTransportResult.Error(JomiTransportErrorKind.IO),
            JomiCommandError.NETWORK,
            "short read or disconnect",
        )
        submitAndExpectFailure(
            JomiTransportResult.Error(JomiTransportErrorKind.TIMEOUT),
            JomiCommandError.NETWORK,
            "timeout",
        )
        submitAndExpectFailure(
            JomiTransportResult.Response(500, """{"ok":true}"""),
            JomiCommandError.HTTP,
            "HTTP 500",
        )
        submitAndExpectFailure(
            JomiTransportResult.Response(200, """{"ok":false}"""),
            JomiCommandError.INVALID_RESPONSE,
            "ok=false",
        )
        submitAndExpectFailure(
            JomiTransportResult.Response(200, """{"ok":"true"}"""),
            JomiCommandError.INVALID_RESPONSE,
            "non-boolean ok",
        )
        submitAndExpectFailure(
            JomiTransportResult.Response(200, """{"ok":true"""),
            JomiCommandError.INVALID_RESPONSE,
            "malformed JSON",
        )

        transport.postResponse = JomiTransportResult.Response(200, """{"ok":true}""")
        controller.requestLatestAnswer()
        waitUntil("confirmed ok=true marks submitted") {
            controller.state.value.latestAnswerSubmitted &&
                !controller.state.value.answerSubmitting &&
                controller.state.value.commandInFlight == null
        }
        assertEquals(1L, controller.state.value.answerSubmittedForSequence)
        assertFalse(controller.state.value.canRequestLatestAnswer)
        assertEquals(7, transport.sendBodies.size)
        for (body in transport.sendBodies) {
            val json = JSONObject(body)
            assertEquals("command", json.getString("kind"))
            assertEquals("answer:latest", json.getString("text"))
        }

        controller.requestLatestAnswer()
        Thread.sleep(50)
        assertEquals("duplicate click after success must not send", 7, transport.sendBodies.size)
        controller.close()
    }

    @Test
    fun allCommandFailuresReleaseSubmittingStateAndAllowRetry() {
        val cases = listOf(
            JomiFailure.Network(JomiTransportErrorKind.IO) to JomiCommandError.NETWORK,
            JomiFailure.Network(JomiTransportErrorKind.TIMEOUT) to JomiCommandError.NETWORK,
            JomiFailure.Http(500) to JomiCommandError.HTTP,
            JomiFailure.Http(400) to JomiCommandError.HTTP,
            JomiFailure.InvalidResponse to JomiCommandError.INVALID_RESPONSE,
        )
        for ((failure, expectedError) in cases) {
            val api = FakeJomiApi()
            val controller = connectedController(api, JomiPacket(sequence = 1, kind = "question", text = "Q1"))
            try {
                waitUntil("question ready for $failure") { controller.state.value.canRequestLatestAnswer }
                api.sendHandler = { JomiSendResult.Failure(failure) }
                controller.requestLatestAnswer()
                waitUntil("failure handled for $failure") {
                    !controller.state.value.answerSubmitting &&
                        controller.state.value.commandInFlight == null &&
                        controller.state.value.commandError == expectedError
                }
                val state = controller.state.value
                assertEquals(expectedError, state.commandError)
                assertFalse(state.latestAnswerSubmitted)
                assertTrue("retry must be allowed after $failure", state.canRequestLatestAnswer)
                assertEquals(0L, state.answerSubmittedForSequence)

                api.sendHandler = { JomiSendResult.Success }
                controller.requestLatestAnswer()
                waitUntil("retry accepted for $failure") {
                    controller.state.value.latestAnswerSubmitted &&
                        !controller.state.value.answerSubmitting &&
                        controller.state.value.commandInFlight == null
                }
                assertEquals(2, api.sendCalls.size)
                assertEquals(listOf("answer:latest", "answer:latest"), api.sendCalls.toList())
            } finally {
                controller.close()
            }
        }
    }

    @Test
    fun failedLatestAnswerSubmissionCanBeRetried() {
        val api = FakeJomiApi()
        val connected = connectedController(api, JomiPacket(sequence = 1, kind = "question", text = "Q1"))
        api.sendHandler = { JomiSendResult.Failure(JomiFailure.Network(JomiTransportErrorKind.TIMEOUT)) }
        waitUntil("question ready") { connected.state.value.canRequestLatestAnswer }
        connected.requestLatestAnswer()
        waitUntil("failure handled") {
            !connected.state.value.answerSubmitting &&
                connected.state.value.commandInFlight == null
        }
        val state = connected.state.value
        assertEquals(JomiCommandError.NETWORK, state.commandError)
        assertFalse(state.latestAnswerSubmitted)
        assertTrue(state.canRequestLatestAnswer)

        api.sendHandler = { JomiSendResult.Success }
        connected.requestLatestAnswer()
        waitUntil("retry accepted") {
            connected.state.value.latestAnswerSubmitted &&
                connected.state.value.commandInFlight == null
        }
        assertEquals(null, connected.state.value.commandError)
        assertEquals(2, api.sendCalls.size)
        connected.close()
    }

    @Test
    fun authRejectedOnLatestAnswerExpiresPairing() {
        val api = FakeJomiApi()
        val controller = connectedController(api, JomiPacket(sequence = 1, kind = "question", text = "Q1"))
        api.sendHandler = { JomiSendResult.AuthRejected }
        waitUntil("question ready") { controller.state.value.canRequestLatestAnswer }
        controller.requestLatestAnswer()
        waitUntil("auth expired after command") {
            controller.state.value.connection == JomiConnectionState.AUTH_EXPIRED
        }
        assertEquals(JomiStatusNotice.PAIRING_EXPIRED, controller.state.value.statusNotice)
        assertTrue(api.closed.get())
        controller.close()
    }

    @Test
    fun audioModeSelectionSendsCommandsAndUpdatesFromStatePackets() {
        val api = FakeJomiApi()
        val packets = CopyOnWriteArrayList<JomiPacket>()
        packets += JomiPacket(sequence = 1, kind = "state", audioMode = "microphone")
        api.fetchHandler = { JomiStateResult.Success(JomiStateSnapshot(packets.toList(), hostBoardOpen = true)) }
        api.sendHandler = { command ->
            if (command == "audio:system") {
                packets += JomiPacket(sequence = 2, kind = "state", audioMode = "system")
            }
            JomiSendResult.Success
        }
        val controller = JomiPairController(apiFactory = { api }, pollIntervalMs = 15)
        controller.start(pairing)
        waitUntil("microphone active") {
            controller.state.value.connection == JomiConnectionState.CONNECTED &&
                controller.state.value.conversation.audioMode == "microphone"
        }
        controller.selectAudioMode("system")
        waitUntil("system audio applied") {
            controller.state.value.conversation.audioMode == "system" &&
                controller.state.value.commandInFlight == null &&
                controller.state.value.conversation.lastSequence == 2L
        }
        assertEquals(listOf("audio:system"), api.sendCalls.toList())
        controller.selectAudioMode("unsupported")
        controller.selectAudioMode("")
        Thread.sleep(50)
        assertEquals(listOf("audio:system"), api.sendCalls.toList())
        controller.close()
    }

    @Test
    fun confirmEndSendsSessionExitAndAlwaysDisconnectsLocally() {
        val api = FakeJomiApi()
        val controller = connectedController(api, JomiPacket(sequence = 1, kind = "question", text = "Q1"))
        api.sendHandler = { JomiSendResult.Success }
        controller.endSession()
        waitUntil("session ended") {
            controller.state.value.connection == JomiConnectionState.IDLE
        }
        assertEquals(JomiStatusNotice.SESSION_ENDED, controller.state.value.statusNotice)
        assertEquals(listOf("session:exit"), api.sendCalls.toList())
        assertTrue(api.closed.get())
        assertFalse(controller.state.value.isActive)

        val offlineApi = FakeJomiApi()
        val offline = connectedController(offlineApi, JomiPacket(sequence = 1, kind = "question", text = "Q1"))
        offlineApi.sendHandler = { JomiSendResult.Failure(JomiFailure.Network(JomiTransportErrorKind.IO)) }
        offline.endSession()
        waitUntil("offline session ended") {
            offline.state.value.connection == JomiConnectionState.IDLE
        }
        assertEquals(JomiStatusNotice.SESSION_ENDED_OFFLINE, offline.state.value.statusNotice)
        assertEquals(listOf("session:exit"), offlineApi.sendCalls.toList())
        assertTrue(offlineApi.closed.get())
    }

    @Test
    fun manualDisconnectStopsPollingWithoutSendingCommands() {
        val api = FakeJomiApi()
        val controller = connectedController(api, JomiPacket(sequence = 1, kind = "question", text = "Q1"))
        val callsBefore = api.afterCalls.size
        controller.disconnect()
        val state = controller.state.value
        assertEquals(JomiConnectionState.IDLE, state.connection)
        assertEquals(JomiStatusNotice.DISCONNECTED, state.statusNotice)
        assertEquals("", state.host)
        assertTrue(api.closed.get())
        assertTrue(api.sendCalls.isEmpty())
        Thread.sleep(100)
        assertEquals("no new polls after manual disconnect", callsBefore, api.afterCalls.size)
        assertEquals(JomiConnectionState.IDLE, controller.state.value.connection)
        controller.close()
    }

    @Test
    fun closingControllerStopsPollingAndClearsState() {
        val api = FakeJomiApi()
        val controller = connectedController(api, JomiPacket(sequence = 1, kind = "question", text = "Q1"))
        controller.close()
        assertTrue(api.closed.get())
        assertEquals(JomiConnectionState.IDLE, controller.state.value.connection)
        assertEquals(JomiConversationState(), controller.state.value.conversation)
        val calls = api.afterCalls.size
        Thread.sleep(80)
        assertEquals(calls, api.afterCalls.size)
    }

    @Test
    fun uiStateSubmissionGuardsMatchQuestionState() {
        val base = JomiPairUiState(
            connection = JomiConnectionState.CONNECTED,
            conversation = JomiConversationState(latestQuestionSequence = 3L),
        )
        assertTrue(base.canRequestLatestAnswer)
        assertFalse(base.copy(answerSubmitting = true).canRequestLatestAnswer)
        assertFalse(base.copy(commandInFlight = "audio:system").canRequestLatestAnswer)
        assertFalse(
            base.copy(conversation = base.conversation.copy(isThinking = true)).canRequestLatestAnswer,
        )
        assertFalse(base.copy(answerSubmittedForSequence = 3L).canRequestLatestAnswer)
        assertTrue(base.copy(answerSubmittedForSequence = 3L).latestAnswerSubmitted)
        assertTrue(base.copy(answerSubmittedForSequence = 2L).canRequestLatestAnswer)
        assertFalse(base.copy(connection = JomiConnectionState.RECONNECTING).canRequestLatestAnswer)
    }
}
