package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeetingCaptureCommandTest {
    @Test fun commandStartsBundledSoftPassthroughServerWithOnlyScid() {
        val command = MeetingCaptureCommand.arguments("0123456789abcdef0123456789abcdef")

        assertEquals(
            listOf(
                "/system/bin/app_process", "/", "com.interviewassistant.capture.SoftPassthroughServer",
                "scid=01234567",
            ),
            command,
        )
    }

    @Test fun commandCarriesNoLegacyScrcpyOptionsOrUserData() {
        val command = MeetingCaptureCommand.arguments("0123456789abcdef0123456789abcdef")

        assertTrue(command.none { it.startsWith("audio_dup=") })
        assertTrue(command.none { it.startsWith("audio_source=") })
        assertTrue(command.none { it.contains("scrcpy", ignoreCase = true) })
        assertEquals(1, command.count { it.startsWith("scid=") })
        assertFalse(command.any { it.contains("0123456789abcdef0123456789abcdef") })
    }

    @Test fun invalidOrUserSuppliedCommandDataIsRejected() {
        assertFalse(MeetingCaptureCommand.isValidSessionId("../../data/local/tmp"))
        assertFalse(MeetingCaptureCommand.isValidSessionId("0123456789abcdef0123456789abcde;id"))
        assertTrue(MeetingCaptureCommand.isValidSessionId("0123456789abcdef0123456789abcdef"))
    }

    @Test fun scidIsAlwaysA31BitValueAndSocketNameUsesTheSameCanonicalId() {
        val highPrefix = "ffffffff0123456789abcdef01234567"
        val lowPrefix = "0123456789abcdef0123456789abcdef"

        assertEquals("7fffffff", MeetingCaptureCommand.scidHex(highPrefix))
        assertEquals("scrcpy_7fffffff", MeetingCaptureCommand.socketName(highPrefix))
        assertTrue(MeetingCaptureCommand.arguments(highPrefix).contains("scid=7fffffff"))
        assertEquals("01234567", MeetingCaptureCommand.scidHex(lowPrefix))
        assertEquals("scrcpy_01234567", MeetingCaptureCommand.socketName(lowPrefix))
        assertTrue(MeetingCaptureCommand.scidHex(highPrefix).toLong(16) <= Int.MAX_VALUE)
    }

    @Test fun relayAuthenticationRequiresExactSessionSecretWithinBoundedHeader() {
        val secret = "a".repeat(32)

        assertTrue(CaptureRelayProtocol.isValidHeader("$secret\n".toByteArray(), secret))
        assertFalse(CaptureRelayProtocol.isValidHeader("wrong".toByteArray(), secret))
        assertFalse(CaptureRelayProtocol.isValidHeader(ByteArray(65), secret))
        assertTrue(CaptureRelayProtocol.readHeader("$secret\nPCM".byteInputStream(), secret))
        assertFalse(CaptureRelayProtocol.readHeader("wrong\n".byteInputStream(), secret))
        assertFalse(CaptureRelayProtocol.readHeader(ByteArray(128).inputStream(), secret))
    }
}
