package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class JomiPairLogTest {
    private val allowedLine = Regex(
        "^ts=\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z " +
            "status=(OK|RECONNECTING|AUTH_REJECTED|DISCONNECTED|COMMAND_FAILED) " +
            "seq=\\d+ disconnectCount=\\d+ " +
            "error=(NONE|TIMEOUT|IO|TLS|HTTP|INVALID_RESPONSE|INVALID_ENDPOINT|INVALID_COMMAND|AUTH)$",
    )

    private fun tempDir(): File = Files.createTempDirectory("jomi-log-test").toFile()

    private fun logFiles(directory: File): List<File> =
        directory.listFiles { file -> file.isFile && file.name.startsWith("jomi-pair") }
            ?.sortedBy { it.name }
            .orEmpty()

    private fun readAllLogs(directory: File): String =
        logFiles(directory).joinToString("\n") { it.readText(Charsets.UTF_8) }

    private fun waitUntil(message: String, timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting for: $message")
            Thread.sleep(10)
        }
    }

    @Test
    fun recordWritesOnlyAllowedRedactedFields() {
        val directory = tempDir()
        try {
            val log = JomiPairRollingLog(
                directory = directory,
                clock = { 1_700_000_000_123L },
            )
            log.record(
                status = JomiLogStatus.OK,
                sequence = 42L,
                disconnectCount = 3,
                errorType = JomiLogError.TLS,
            )
            val files = logFiles(directory)
            assertEquals(1, files.size)
            assertEquals(JomiPairRollingLog.CURRENT_FILE_NAME, files.single().name)
            val line = files.single().readText(Charsets.UTF_8).trimEnd('\n')
            assertEquals(
                "ts=2023-11-14T22:13:20.123Z status=OK seq=42 disconnectCount=3 error=TLS",
                line,
            )
            assertTrue("line must only contain allowed fields: $line", allowedLine.matches(line))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun expiredLogsArePrunedByAgeAndUnrelatedFilesAreUntouched() {
        val directory = tempDir()
        try {
            directory.mkdirs()
            val oldRotated = File(directory, "jomi-pair.1.log")
            oldRotated.writeText("old\n")
            val oldTime = 1_700_000_000_000L - 60_000L
            assertTrue(oldRotated.setLastModified(oldTime))
            val unrelated = File(directory, "keep.txt")
            unrelated.writeText("keep")
            assertTrue(unrelated.setLastModified(oldTime))

            val log = JomiPairRollingLog(
                directory = directory,
                retentionMs = 10_000L,
                clock = { 1_700_000_000_000L },
            )
            log.record(JomiLogStatus.OK, 1L, 0, JomiLogError.NONE)

            assertFalse("expired rotated log must be deleted", oldRotated.exists())
            assertTrue("unrelated file must remain", unrelated.exists())
            val files = logFiles(directory)
            assertEquals(listOf(JomiPairRollingLog.CURRENT_FILE_NAME), files.map { it.name })
            val lines = files.single().readLines()
            assertEquals(1, lines.size)
            assertTrue(allowedLine.matches(lines.single()))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rotationKeepsBoundedNewestCompleteLines() {
        val directory = tempDir()
        try {
            val clock = AtomicLong(1_700_000_000_000L)
            val log = JomiPairRollingLog(
                directory = directory,
                maxFileBytes = 95L,
                maxFiles = 3,
                retentionMs = 24L * 60L * 60L * 1000L,
                clock = { clock.getAndAdd(1_000L) },
            )
            for (sequence in 1L..12L) {
                log.record(
                    status = if (sequence % 2L == 0L) JomiLogStatus.OK else JomiLogStatus.RECONNECTING,
                    sequence = sequence,
                    disconnectCount = sequence.toInt(),
                    errorType = if (sequence % 2L == 0L) JomiLogError.NONE else JomiLogError.IO,
                )
            }
            val files = logFiles(directory)
            assertTrue("rolling log must be bounded, got ${files.map { it.name }}", files.size <= 3)
            assertTrue(files.any { it.name == JomiPairRollingLog.CURRENT_FILE_NAME })
            val allLines = files.flatMap { it.readLines() }
            assertTrue("expected newest sequence to be retained", allLines.any { it.contains("seq=12 ") })
            assertTrue("expected at most three retained entries, got $allLines", allLines.size <= 3)
            for (line in allLines) {
                assertTrue("partial or non-whitelisted line: $line", allowedLine.matches(line))
            }
            assertEquals(3, files.size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun singleFileModeKeepsOnlyLatestEntry() {
        val directory = tempDir()
        try {
            val clock = AtomicLong(1_700_000_000_000L)
            val log = JomiPairRollingLog(
                directory = directory,
                maxFileBytes = 80L,
                maxFiles = 1,
                clock = { clock.getAndAdd(1_000L) },
            )
            log.record(JomiLogStatus.OK, 1L, 0, JomiLogError.NONE)
            log.record(JomiLogStatus.OK, 2L, 0, JomiLogError.NONE)
            log.record(JomiLogStatus.OK, 3L, 0, JomiLogError.NONE)
            val files = logFiles(directory)
            assertEquals(1, files.size)
            val lines = files.single().readLines()
            assertEquals(1, lines.size)
            assertTrue(lines.single().contains("seq=3 "))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun controllerLogsPrivacySafeEventsAndDisconnectCount() {
        val directory = tempDir()
        val secretQuestion = "SECRET_QUESTION_XYZ"
        val secretAnswer = "SECRET_ANSWER_XYZ"
        val secretPreview = "SECRET_PREVIEW_XYZ"
        val secretNotice = "SECRET_NOTICE_XYZ"
        val host = "192.168.1.77"
        val token = "abcdef01".repeat(8)
        val fingerprint = "10fedcba".repeat(8)
        val pairing = JomiPairing(host, 10001, token, fingerprint)
        val api = object : JomiApi {
            @Volatile
            var fetchHandler: (Long) -> JomiStateResult = { after ->
                JomiStateResult.Success(
                    JomiStateSnapshot(
                        packets = listOf(
                            JomiPacket(sequence = 42, kind = "question", text = secretQuestion),
                            JomiPacket(sequence = 43, kind = "preview", text = secretPreview),
                            JomiPacket(sequence = 44, kind = "answer", text = secretAnswer),
                            JomiPacket(sequence = 45, kind = "notice", text = secretNotice),
                        ).filter { it.sequence > after },
                        hostBoardOpen = true,
                    ),
                )
            }
            val sendCalls = CopyOnWriteArrayList<String>()
            override fun fetchState(afterSequence: Long): JomiStateResult = fetchHandler(afterSequence)
            override fun sendCommand(commandText: String): JomiSendResult {
                sendCalls += commandText
                return JomiSendResult.Success
            }
        }
        val clock = AtomicLong(1_700_000_000_000L)
        val log = JomiPairRollingLog(directory = directory, clock = { clock.getAndAdd(1_000L) })
        val controller = JomiPairController(
            apiFactory = { api },
            pollIntervalMs = 15,
            rollingLog = log,
        )
        try {
            controller.start(pairing)
            waitUntil("initial state received") {
                val state = controller.state.value
                state.connection == JomiConnectionState.CONNECTED && state.conversation.lastSequence == 45L
            }
            waitUntil("success logged") { readAllLogs(directory).contains("status=OK seq=45 disconnectCount=0 error=NONE") }

            api.fetchHandler = { JomiStateResult.Failure(JomiFailure.Network(JomiTransportErrorKind.TLS)) }
            waitUntil("TLS failure logged") {
                val state = controller.state.value
                state.connection == JomiConnectionState.RECONNECTING &&
                    readAllLogs(directory).contains("status=RECONNECTING seq=45 disconnectCount=1 error=TLS")
            }
            api.fetchHandler = { JomiStateResult.Failure(JomiFailure.Network(JomiTransportErrorKind.TIMEOUT)) }
            waitUntil("timeout failure logged") {
                readAllLogs(directory).contains("status=RECONNECTING seq=45 disconnectCount=1 error=TIMEOUT")
            }
            api.fetchHandler = { JomiStateResult.Success(JomiStateSnapshot(packets = emptyList(), hostBoardOpen = true)) }
            waitUntil("recovered") {
                controller.state.value.connection == JomiConnectionState.CONNECTED
            }
            waitUntil("recovery logged") {
                readAllLogs(directory).contains("status=OK seq=45 disconnectCount=1 error=NONE")
            }
            waitUntil("answer ready") { controller.state.value.canRequestLatestAnswer }
            controller.requestLatestAnswer()
            waitUntil("answer submitted") { controller.state.value.latestAnswerSubmitted }
            assertEquals(listOf("answer:latest"), api.sendCalls.toList())

            controller.disconnect()
            waitUntil("disconnect logged") {
                readAllLogs(directory).contains("status=DISCONNECTED seq=45 disconnectCount=1 error=NONE")
            }
            controller.close()

            val allLogs = readAllLogs(directory)
            assertTrue("log must be non-empty", allLogs.isNotBlank())
            assertTrue(allLogs.contains("status=OK"))
            assertTrue(allLogs.contains("disconnectCount=1"))
            assertTrue(allLogs.contains("error=TLS"))
            assertTrue(allLogs.contains("error=TIMEOUT"))
            assertFalse(allLogs.contains(token))
            assertFalse(allLogs.contains(fingerprint))
            assertFalse(allLogs.contains(host))
            assertFalse(allLogs.contains("192.168"))
            assertFalse(allLogs.contains("10001"))
            assertFalse(allLogs.contains("SECRET_"))
            assertFalse(allLogs.contains(secretQuestion))
            assertFalse(allLogs.contains(secretAnswer))
            assertFalse(allLogs.contains(secretPreview))
            assertFalse(allLogs.contains(secretNotice))
            assertFalse(allLogs.contains("answer:latest"))
            assertFalse(allLogs.contains("Authorization"))
            assertFalse(allLogs.contains("Bearer"))
            for (file in logFiles(directory)) {
                for (line in file.readLines()) {
                    assertTrue("non-whitelisted log line: $line", allowedLine.matches(line))
                }
            }
        } finally {
            controller.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun authRejectedAndCommandFailuresLogOnlyCoarseTypesAndLastSequence() {
        val directory = tempDir()
        val pairing = JomiPairing("10.0.0.9", 10001, "0123abcd".repeat(8), "fedcba98".repeat(8))
        val api = object : JomiApi {
            @Volatile
            var authRejected = false
            @Volatile
            var sendHandler: (String) -> JomiSendResult = { JomiSendResult.Success }
            override fun fetchState(afterSequence: Long): JomiStateResult {
                if (authRejected) return JomiStateResult.AuthRejected
                return JomiStateResult.Success(
                    JomiStateSnapshot(
                        packets = listOf(JomiPacket(sequence = 9, kind = "preview", text = "PRIVATE_PREVIEW_TEXT")),
                        hostBoardOpen = true,
                    ),
                )
            }
            override fun sendCommand(commandText: String): JomiSendResult = sendHandler(commandText)
        }
        val clock = AtomicLong(1_700_000_000_000L)
        val controller = JomiPairController(
            apiFactory = { api },
            pollIntervalMs = 15,
            rollingLog = JomiPairRollingLog(directory = directory, clock = { clock.getAndAdd(1_000L) }),
        )
        try {
            controller.start(pairing)
            waitUntil("preview ready") {
                controller.state.value.connection == JomiConnectionState.CONNECTED &&
                    controller.state.value.canRequestLatestAnswer
            }
            api.sendHandler = { JomiSendResult.Failure(JomiFailure.Network(JomiTransportErrorKind.IO)) }
            controller.requestLatestAnswer()
            waitUntil("command failure logged") {
                readAllLogs(directory).contains("status=COMMAND_FAILED seq=9 disconnectCount=0 error=IO")
            }
            api.sendHandler = { JomiSendResult.Success }
            controller.requestLatestAnswer()
            waitUntil("retry submitted") { controller.state.value.latestAnswerSubmitted }

            api.authRejected = true
            waitUntil("auth rejection logged") {
                readAllLogs(directory).contains("status=AUTH_REJECTED seq=9 disconnectCount=0 error=AUTH")
            }
            val allLogs = readAllLogs(directory)
            assertFalse(allLogs.contains("PRIVATE_PREVIEW_TEXT"))
            assertFalse(allLogs.contains("10.0.0.9"))
            assertFalse(allLogs.contains(pairing.token))
            assertFalse(allLogs.contains(pairing.fingerprintSha256))
        } finally {
            controller.close()
            directory.deleteRecursively()
        }
    }
}
