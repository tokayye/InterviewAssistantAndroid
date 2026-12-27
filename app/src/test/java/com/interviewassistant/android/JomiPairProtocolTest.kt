package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JomiPairProtocolTest {
    private val token = "0123abcd".repeat(8)
    private val fingerprint = "fedcba98".repeat(8)

    private fun raw(
        host: String = "192.168.1.2",
        port: String = "10001",
        tokenValue: String = token,
        fp: String = fingerprint,
        extra: String = "",
    ): String = "jomi://pair?host=$host&port=$port&token=$tokenValue&fp=$fp$extra"

    @Test
    fun parseAcceptsPrivateIpv4Port10001TokenAndFingerprint() {
        val hosts = listOf("192.168.1.2", "10.0.0.5", "172.16.0.1", "172.31.255.254")
        for (host in hosts) {
            val result = parseJomiPairing(raw(host = host))
            assertTrue("expected success for $host", result is JomiPairingResult.Success)
            val pairing = (result as JomiPairingResult.Success).pairing
            assertEquals(host, pairing.host)
            assertEquals(10001, pairing.port)
            assertEquals(token, pairing.token)
            assertEquals(fingerprint, pairing.fingerprintSha256)
            assertEquals(fingerprint, pairing.fp)
            assertEquals(fingerprint, pairing.fingerprint)
            assertTrue(isValidJomiPairing(pairing))
        }
        // Key order is not significant as long as the exact key set is present once each.
        val reordered = parseJomiPairing("jomi://pair?fp=$fingerprint&token=$token&port=10001&host=10.0.0.5")
        assertTrue(reordered is JomiPairingResult.Success)
        assertEquals("10.0.0.5", (reordered as JomiPairingResult.Success).pairing.host)
        assertEquals(fingerprint, reordered.pairing.fingerprintSha256)
    }

    @Test
    fun parseRejectsNonPrivateOrNonCanonicalHosts() {
        val rejected = listOf(
            "8.8.8.8", "1.1.1.1", "127.0.0.1", "127.1.2.3", "169.254.1.1", "0.0.0.0",
            "172.15.0.1", "172.32.0.1", "192.169.1.1", "192.168.01.2", "192.168.1",
            "192.168.1.2.3", "192.168.1.256", "192.168.1.-1", "localhost", "example.com",
            "::1", "[::1]", "192.168.1.2 ", "192.168.1.2\n",
        )
        for (host in rejected) {
            val result = parseJomiPairing("jomi://pair?host=$host&port=10001&token=$token&fp=$fingerprint")
            assertTrue("expected failure for host=$host, got $result", result is JomiPairingResult.Failure)
        }
        assertFalse(isPrivateIpv4Literal("172.15.255.255"))
        assertFalse(isPrivateIpv4Literal("172.32.0.1"))
        assertFalse(isPrivateIpv4Literal("8.8.8.8"))
        assertNotNull(parseStrictIpv4Literal("192.168.1.2"))
        assertNull(parseStrictIpv4Literal("192.168.01.2"))
    }

    @Test
    fun parseRejectsWrongPortTokenSchemeAndMalformedQueries() {
        val badPayloads = listOf(
            raw(port = "10002"),
            raw(port = "80"),
            raw(port = "010001"),
            raw(tokenValue = token.uppercase()),
            raw(tokenValue = token.dropLast(1)),
            raw(tokenValue = token + "0"),
            raw(tokenValue = "g" + token.drop(1)),
            raw(fp = fingerprint.uppercase()),
            raw(fp = fingerprint.dropLast(1)),
            raw(fp = fingerprint + "0"),
            raw(fp = "g" + fingerprint.drop(1)),
            raw(fp = ""),
            raw(extra = "&fp=$fingerprint"),
            raw(extra = "&extra=1"),
            "http://192.168.1.2:10001/?token=$token&fp=$fingerprint",
            "JOMI://pair?host=192.168.1.2&port=10001&token=$token&fp=$fingerprint",
            "jomi://pair?host=192.168.1.2&port=10001&token=$token",
            "jomi://pair?host=192.168.1.2&port=10001&fp=$fingerprint",
            "jomi://pair?host=192.168.1.2&port=10001",
            "jomi://pair?host=192.168.1.2&port=10001&token=$token&fp=",
            "jomi://pair?host=192.168.1.2&port=10001&token=$token&fp=$fingerprint&extra=1",
            "jomi://pair?host=192.168.1.2&host=192.168.1.3&port=10001&token=$token&fp=$fingerprint",
            "jomi://pair?host=192.168.1.2&port=10001&token=$token&fp=$fingerprint#fragment",
            "jomi://pair?host=192.168.1.2&port=10001&token=$token%20&fp=$fingerprint",
            "jomi://pair?host=192.168.1.2&port=10001&token=$token&fp=$fingerprint%20",
            "jomi://pair?host=192.168.1.2&port=10001&token=&fp=$fingerprint",
            "",
        )
        for (payload in badPayloads) {
            assertTrue(
                "expected failure for payload=$payload",
                parseJomiPairing(payload) is JomiPairingResult.Failure,
            )
        }
    }

    @Test
    fun legacyQrWithoutFingerprintIsRejectedWithExplicitFormatError() {
        val legacy = "jomi://pair?host=192.168.1.2&port=10001&token=$token"
        val result = parseJomiPairing(legacy)
        assertTrue(result is JomiPairingResult.Failure)
        assertEquals(
            JomiPairingError.INVALID_FORMAT,
            (result as JomiPairingResult.Failure).reason,
        )
        val badFingerprint = parseJomiPairing(raw(fp = "0".repeat(63)))
        assertEquals(
            JomiPairingError.INVALID_FINGERPRINT,
            (badFingerprint as JomiPairingResult.Failure).reason,
        )
    }

    @Test
    fun pairingAndPacketToStringNeverExposeTokenFingerprintOrContent() {
        val pairing = (parseJomiPairing(raw()) as JomiPairingResult.Success).pairing
        assertFalse(pairing.toString().contains(token))
        assertFalse(pairing.toString().contains(fingerprint))
        assertTrue(pairing.toString().contains("REDACTED"))
        assertFalse(isValidJomiPairing(pairing.copy(fingerprintSha256 = "")))
        assertFalse(isValidJomiPairing(pairing.copy(fingerprintSha256 = fingerprint.uppercase())))
        assertFalse(isValidJomiPairing(pairing.copy(fingerprintSha256 = "0".repeat(63))))

        val packet = JomiPacket(
            sequence = 3,
            kind = "question",
            text = "secret question",
            question = "secret question 2",
            questionTranslation = "secret translation",
            isThinking = true,
            audioMode = "microphone",
        )
        val text = packet.toString()
        assertFalse(text.contains("secret"))
        assertTrue(text.contains("REDACTED"))
        assertTrue(text.contains("sequence=3"))
    }

    @Test
    fun parseStateReadsCamelCasePacketsAndBooleanFields() {
        val body = """
            {
              "packets": [
                {"sequence": 1, "kind": "question", "text": "What is JVM?", "questionTranslation": "什么是JVM", "isThinking": true, "audioMode": "microphone"},
                {"sequence": 2, "kind": "answer", "text": "Full answer snapshot"},
                {"sequence": 3, "kind": "translation", "questionTranslation": "题译内容"},
                {"sequence": 4, "kind": "answerTranslation", "text": "答译内容"},
                {"sequence": 5, "kind": "state", "audioMode": "system", "isThinking": false},
                {"sequence": 6, "kind": "preview", "text": "待答题内容"},
                {"sequence": 7, "kind": "notice", "text": "已复制"}
              ],
              "hostBoardOpen": true
            }
        """.trimIndent()
        val snapshot = parseJomiStateSnapshot(body)
        assertNotNull(snapshot)
        snapshot!!
        assertTrue(snapshot.hostBoardOpen)
        assertEquals(7, snapshot.packets.size)
        assertEquals(1L, snapshot.packets[0].sequence)
        assertEquals("question", snapshot.packets[0].kind)
        assertEquals("What is JVM?", snapshot.packets[0].text)
        assertEquals("什么是JVM", snapshot.packets[0].questionTranslation)
        assertEquals(true, snapshot.packets[0].isThinking)
        assertEquals("microphone", snapshot.packets[0].audioMode)
        assertEquals("Full answer snapshot", snapshot.packets[1].text)
        assertEquals("题译内容", snapshot.packets[2].questionTranslation)
        assertEquals("答译内容", snapshot.packets[3].text)
        assertEquals("system", snapshot.packets[4].audioMode)
        assertEquals(false, snapshot.packets[4].isThinking)
        assertEquals("待答题内容", snapshot.packets[5].text)
        assertEquals("已复制", snapshot.packets[6].text)
    }

    @Test
    fun parseStateRejectsMalformedPayloads() {
        val bad = listOf(
            "",
            "not json",
            "{}",
            """{"packets":"no"}""",
            """{"packets":[{"kind":"question"}]}""",
            """{"packets":[{"sequence":-1,"kind":"question"}]}""",
            """{"packets":[{"sequence":1}]}""",
            """{"packets":[{"sequence":1,"kind":"question","text":123}]}""",
            """{"packets":[{"sequence":1,"kind":"question","isThinking":"yes"}]}""",
            """{"packets":[{"sequence":1,"kind":"question","audioMode":5}]}""",
            """{"packets":[],"hostBoardOpen":"yes"}""",
        )
        for (body in bad) {
            assertNull("expected null for $body", parseJomiStateSnapshot(body))
        }
    }

    @Test
    fun reducerAppliesPacketsInSequenceOrderAndIgnoresDuplicates() {
        val initial = JomiConversationState()
        val first = JomiStateSnapshot(
            packets = listOf(
                JomiPacket(sequence = 2, kind = "answer", text = "old answer snapshot"),
                JomiPacket(sequence = 1, kind = "question", text = "第一题", isThinking = true, audioMode = "microphone"),
            ),
            hostBoardOpen = true,
        )
        val afterFirst = reduceJomiConversation(initial, first)
        assertEquals(1L, afterFirst.question.let { 1L })
        assertEquals("第一题", afterFirst.question)
        assertEquals("old answer snapshot", afterFirst.answer)
        assertEquals(true, afterFirst.isThinking)
        assertEquals("microphone", afterFirst.audioMode)
        assertEquals(2L, afterFirst.lastSequence)
        assertEquals(1L, afterFirst.latestQuestionSequence)
        assertTrue(afterFirst.hostBoardOpen)

        // Re-applying the same snapshot (or an older packet) must not rewind or duplicate state.
        val duplicate = JomiStateSnapshot(
            packets = listOf(
                JomiPacket(sequence = 1, kind = "question", text = "STALE"),
                JomiPacket(sequence = 2, kind = "answer", text = "STALE ANSWER"),
            ),
            hostBoardOpen = false,
        )
        val afterDuplicate = reduceJomiConversation(afterFirst, duplicate)
        assertEquals("第一题", afterDuplicate.question)
        assertEquals("old answer snapshot", afterDuplicate.answer)
        assertEquals(2L, afterDuplicate.lastSequence)
        assertFalse(afterDuplicate.hostBoardOpen)
    }

    @Test
    fun reducerHandlesAllProtocolKinds() {
        var state = JomiConversationState()
        state = reduceJomiConversation(
            state,
            JomiStateSnapshot(
                packets = listOf(
                    JomiPacket(sequence = 1, kind = "question", text = "Q1"),
                    JomiPacket(sequence = 2, kind = "translation", questionTranslation = "题译1"),
                    JomiPacket(sequence = 3, kind = "answer", text = "完整回答1"),
                    JomiPacket(sequence = 4, kind = "answerTranslation", text = "答译1"),
                    JomiPacket(sequence = 5, kind = "state", audioMode = "system", isThinking = false),
                    JomiPacket(sequence = 6, kind = "preview", text = "待答Q2"),
                    JomiPacket(sequence = 7, kind = "notice", text = "已处理"),
                ),
                hostBoardOpen = true,
            ),
        )
        assertEquals("Q1", state.question)
        assertEquals("题译1", state.questionTranslation)
        assertEquals("完整回答1", state.answer)
        assertEquals("答译1", state.answerTranslation)
        assertEquals("system", state.audioMode)
        assertFalse(state.isThinking)
        assertEquals("待答Q2", state.preview)
        assertEquals("已处理", state.notice)
        assertEquals(6L, state.latestQuestionSequence)
        assertEquals(7L, state.lastSequence)

        // A full answer snapshot replaces the previous answer; a new question clears stale answer.
        state = reduceJomiConversation(
            state,
            JomiStateSnapshot(
                packets = listOf(
                    JomiPacket(sequence = 8, kind = "answer", text = "更新的完整回答1"),
                ),
                hostBoardOpen = true,
            ),
        )
        assertEquals("更新的完整回答1", state.answer)
        assertEquals("答译1", state.answerTranslation)

        state = reduceJomiConversation(
            state,
            JomiStateSnapshot(
                packets = listOf(
                    JomiPacket(sequence = 9, kind = "question", text = "Q2", questionTranslation = "题译2"),
                ),
                hostBoardOpen = true,
            ),
        )
        assertEquals("Q2", state.question)
        assertEquals("题译2", state.questionTranslation)
        assertEquals("", state.answer)
        assertEquals("", state.answerTranslation)
        assertEquals(9L, state.latestQuestionSequence)
    }
}
