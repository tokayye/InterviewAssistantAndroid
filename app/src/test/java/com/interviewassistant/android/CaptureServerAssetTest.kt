package com.interviewassistant.android

import java.io.File
import java.security.MessageDigest
import java.util.zip.Adler32
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Locks the bundled shell-UID soft-passthrough capture server asset.
 *
 * The server is built from tools/capture-server/.../SoftPassthroughServer.java by
 * tools/build_capture_server.py. It must register a voice-only LOOP_BACK mix (excluding
 * its own uid) plus a non-voice LOOP_BACK_RENDER mix, render voice playback in-process
 * with an AudioTrack, and keep watchdog/fail-safe cleanup paths without touching call
 * routing, focus, Bluetooth or the microphone.
 */
class CaptureServerAssetTest {
    private val expectedAssetSha256 =
        "f974a86662d2d3a49fe7dcce8f8b703646bae7205d8632b00cf2a6e37b9cfcf0"
    private val expectedDexSha256 =
        "882b11f8bc5cd509a6b585877a9ecb76ffc52b51a73ff5d5a89fdd0c31056efc"

    @Test
    fun bundledCaptureServerIsAValidSingleDexJarWithExpectedDigest() {
        val server = assetFile()
        val assetBytes = server.readBytes()
        assertEquals(expectedAssetSha256, sha256Hex(assetBytes))

        val dex = ZipFile(server).use { archive ->
            assertEquals(1, archive.size())
            val entry = archive.getEntry("classes.dex")
            archive.getInputStream(entry).use { it.readBytes() }
        }
        assertEquals(expectedDexSha256, sha256Hex(dex))
        assertDexHeaderValid(dex)
    }

    @Test
    fun captureServerDexContainsDualMixSoftPassthroughAndCleanupPaths() {
        val dex = assetDex()
        val required = listOf(
            "com/interviewassistant/capture/SoftPassthroughServer",
            "scrcpy_",
            "USAGE_VOICE_COMMUNICATION",
            "CONTENT_TYPE_SPEECH",
            "PERFORMANCE_MODE_LOW_LATENCY",
            "ROUTE_FLAG_LOOP_BACK",
            "ROUTE_FLAG_LOOP_BACK_RENDER",
            "MIX_ROLE_PLAYERS",
            "RULE_MATCH_UID",
            "RULE_MATCH_ATTRIBUTE_USAGE",
            "excludeMixRule",
            "registerAudioPolicyStatic",
            "unregisterAudioPolicyAsyncStatic",
            "mix1_voice_loop_back_exclude_uid",
            "mix2_media_loop_back_render_exclude_uid",
            "watchdog_mix1_read_stall_",
            "watchdog_mix2_read_stall_",
            "watchdog_playback_write_stall_",
            "watchdog_forward_write_stall_",
            "FAILSAFE_TRIGGERED",
            "POLICY_UNREGISTERED",
            "PLAYBACK_TRACK_RELEASED",
            "ROUTE_SETTLE_BEGIN",
            "PLAYBACK_TRACK_REBUILT",
            "PLAYBACK_TRACK_REBUILD_REQUESTED",
            "playback_track_rebuild_exhausted_",
            "STATS_FINAL",
            "trackRebuilds",
            "TEST_DEAD_TRACK_INJECTED",
            "getMode",
            "VOIP_MEETING",
            "RINGTONE_YIELD",
            "CELLULAR_CALL",
            "VOIP_DEBOUNCE",
            "VOICE_DOWNLINK",
            "VOICE_CALL",
            "ERROR_DEAD_OBJECT",
            "MODE_TRANSITION",
            "modeTransitions",
            "captureMode",
            "inputSource",
            "audioMode",
            "CELLULAR_CAPTURE_UNAVAILABLE",
            "RINGTONE_YIELD audioMode=",
            "VOIP_REACTIVATED",
        )
        for (text in required) {
            assertTrue("Missing dex string: $text", dex.containsAscii(text))
        }
    }

    @Test
    fun captureServerDexDoesNotTouchCallRoutingFocusBluetoothOrMicrophone() {
        val dex = assetDex()
        val forbidden = listOf(
            "com/genymobile/scrcpy/Server",
            "requestAudioFocus",
            "setMode",
            "setSpeakerphoneOn",
            "setCommunicationDevice",
            "startBluetoothSco",
            "setBluetoothScoOn",
            "AudioSource.MIC",
            "MediaRecorder.AudioSource.MIC",
        )
        for (text in forbidden) {
            assertFalse("Forbidden dex string: $text", dex.containsAscii(text))
        }
    }

    private fun assetDex(): ByteArray {
        val server = assetFile()
        return ZipFile(server).use { archive ->
            val entry = archive.getEntry("classes.dex")
            archive.getInputStream(entry).use { it.readBytes() }
        }
    }

    private fun assetFile(): File = listOf(
        File("src/main/assets/ia-capture-server.jar"),
        File("app/src/main/assets/ia-capture-server.jar"),
    ).firstOrNull { it.isFile } ?: error("Bundled ia-capture-server.jar asset not found")

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun assertDexHeaderValid(dex: ByteArray) {
        assertEquals("dex\n035\u0000", String(dex, 0, 8, Charsets.US_ASCII))
        val size = u32(dex, 32)
        assertEquals(dex.size, size)
        val adler = Adler32().apply { update(dex, 12, dex.size - 12) }.value
        assertEquals(adler, u32(dex, 8).toLong() and 0xffffffffL)
        val sha1 = MessageDigest.getInstance("SHA-1").digest(dex.copyOfRange(32, dex.size))
        assertTrue(sha1.contentEquals(dex.copyOfRange(12, 32)))
    }

    private fun u32(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xff) or
            ((data[offset + 1].toInt() and 0xff) shl 8) or
            ((data[offset + 2].toInt() and 0xff) shl 16) or
            ((data[offset + 3].toInt() and 0xff) shl 24)
}

private fun ByteArray.containsAscii(text: String): Boolean =
    String(this, Charsets.ISO_8859_1).contains(text)
