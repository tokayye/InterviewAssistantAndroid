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
 * Locks the bundled scrcpy 5.0.1 server patch for Android 13 shell-UID capture.
 *
 * Android 13's AudioService rejects LOOP_BACK_RENDER AudioPolicy registration from
 * uid 2000 when the matching rule contains USAGE_VOICE_COMMUNICATION unless the
 * caller holds CAPTURE_VOICE_COMMUNICATION_OUTPUT. The patch removes only that
 * usage from AudioPlaybackCapture.createAudioRecord()'s 13-entry rule while
 * preserving audio_dup=true, LOOP_BACK_RENDER, and every non-voice usage.
 */
class ScrcpyServerAssetTest {
    private val expectedAssetSha256 =
        "6f3dff381228de0607e910d306c7f8371fcadff11ce52b71fefad207aabe8e67"
    private val expectedDexSha256 =
        "d7905eade40c79e71dcabfccc09b7cd6c78dd5a4b89b04c4c91a0c620329a388"
    private val originalUsages = intArrayOf(4, 11, 12, 13, 16, 14, 1, 5, 10, 6, 0, 2, 3)
    private val patchedUsages = intArrayOf(4, 11, 12, 13, 16, 14, 1, 5, 10, 6, 0, 0, 3)

    @Test
    fun bundledServerDexExcludesVoiceCommunicationFromPlaybackCaptureRule() {
        val server = assetFile()
        val assetBytes = server.readBytes()
        assertEquals(expectedAssetSha256, sha256Hex(assetBytes))

        val dex = ZipFile(server).use { archive ->
            val entry = archive.getEntry("classes.dex")
            assertEquals(2_302_128L, entry.size)
            archive.getInputStream(entry).use { it.readBytes() }
        }
        assertEquals(expectedDexSha256, sha256Hex(dex))
        assertDexHeaderValid(dex)

        val inspector = DexInspector(dex)
        val usages = inspector.playbackCaptureUsages()
        assertTrue(usages.contentEquals(patchedUsages))
        assertFalse(usages.contains(USAGE_VOICE_COMMUNICATION))
        assertEquals(12, usages.distinct().size)
        assertEquals(2, usages.count { it == USAGE_UNKNOWN })
        // USAGE_MEDIA, USAGE_NOTIFICATION, USAGE_GAME and USAGE_ASSISTANT stay capturable.
        assertTrue(listOf(1, 5, 14, 16).all { usages.contains(it) })
        // The original rule must be gone, while both route-flag constants remain in the dex.
        assertFalse(dex.containsSequence(usageArrayPayload(originalUsages)))
        assertTrue(dex.containsSequence(usageArrayPayload(patchedUsages)))
        assertTrue(dex.containsAscii("ROUTE_FLAG_LOOP_BACK_RENDER"))
        assertTrue(dex.containsAscii("ROUTE_FLAG_LOOP_BACK"))
    }

    @Test
    fun activeCaptureCommandStillRequestsAudioDupAndLoopbackRenderCompatibility() {
        val command = MeetingCaptureCommand.arguments("0123456789abcdef0123456789abcdef")
        assertTrue(command.contains("audio_dup=true"))
        assertFalse(command.contains("audio_dup=false"))
        assertEquals("audio_dup=true", command[command.indexOf("audio_source=playback") + 1])
    }

    private fun assetFile(): File = listOf(
        File("src/main/assets/scrcpy-server"),
        File("app/src/main/assets/scrcpy-server"),
    ).firstOrNull { it.isFile } ?: error("Bundled scrcpy-server asset not found")

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun assertDexHeaderValid(dex: ByteArray) {
        assertEquals("dex\n035\u0000", String(dex, 0, 8, Charsets.US_ASCII))
        val inspector = DexInspector(dex)
        assertEquals(dex.size, inspector.u32(32))
        val adler = Adler32().apply { update(dex, 12, dex.size - 12) }.value
        assertEquals(adler, inspector.u32(8).toLong() and 0xffffffffL)
        val sha1 = MessageDigest.getInstance("SHA-1").digest(dex.copyOfRange(32, dex.size))
        assertTrue(sha1.contentEquals(dex.copyOfRange(12, 32)))
    }

    private fun usageArrayPayload(usages: IntArray): ByteArray {
        val payload = ByteArray(8 + usages.size * 4)
        payload[1] = 0x03 // array-data ident 0x0300 (little endian)
        payload[2] = 4 // element_width
        payload[4] = usages.size.toByte() // size (0x0d fits in one byte)
        usages.forEachIndexed { index, usage ->
            val offset = 8 + index * 4
            payload[offset] = usage.toByte()
            payload[offset + 1] = (usage shr 8).toByte()
            payload[offset + 2] = (usage shr 16).toByte()
            payload[offset + 3] = (usage shr 24).toByte()
        }
        return payload
    }

    private class DexInspector(private val data: ByteArray) {
        fun u32(offset: Int): Int =
            (data[offset].toInt() and 0xff) or
                ((data[offset + 1].toInt() and 0xff) shl 8) or
                ((data[offset + 2].toInt() and 0xff) shl 16) or
                ((data[offset + 3].toInt() and 0xff) shl 24)

        private fun u16(offset: Int): Int =
            (data[offset].toInt() and 0xff) or ((data[offset + 1].toInt() and 0xff) shl 8)

        private fun stringAt(index: Int): String {
            val stringIdsOff = u32(60)
            var cursor = u32(stringIdsOff + index * 4)
            // Skip uleb128 utf16_size.
            while ((data[cursor++].toInt() and 0x80) != 0) { /* continuation byte */ }
            val start = cursor
            while (data[cursor].toInt() != 0) cursor++
            return String(data, start, cursor - start, Charsets.UTF_8)
        }

        fun playbackCaptureUsages(): IntArray {
            val codeOff = methodCodeOffset(
                "Lcom/genymobile/scrcpy/audio/AudioPlaybackCapture;",
                "createAudioRecord",
            )
            val insnsSize = u32(codeOff + 12)
            val insnsBase = codeOff + 16
            for (pc in 0 until insnsSize - 2) {
                val unit = u16(insnsBase + pc * 2)
                if ((unit and 0xff) != 0x26) continue // fill-array-data
                val low = u16(insnsBase + (pc + 1) * 2)
                val high = u16(insnsBase + (pc + 2) * 2)
                val offset = low or (high shl 16)
                val target = pc + offset
                if (target < 0 || target + 4 > insnsSize) continue
                val payload = insnsBase + target * 2
                if (u16(payload) != 0x0300 || u16(payload + 2) != 4 || u32(payload + 4) != 13) continue
                return IntArray(13) { index -> u32(payload + 8 + index * 4) }
            }
            error("AudioPlaybackCapture usage array not found")
        }

        private fun methodCodeOffset(descriptor: String, methodName: String): Int {
            val typeIdsOff = u32(68)
            val methodIdsOff = u32(92)
            val classDefsSize = u32(96)
            val classDefsOff = u32(100)
            for (index in 0 until classDefsSize) {
                val classDef = classDefsOff + index * 32
                val descriptorIdx = u32(typeIdsOff + u32(classDef) * 4)
                if (stringAt(descriptorIdx) != descriptor) continue
                val classDataOff = u32(classDef + 24)
                var cursor = classDataOff
                fun nextUleb(): Int {
                    var result = 0
                    var shift = 0
                    while (true) {
                        val value = data[cursor++].toInt() and 0xff
                        result = result or ((value and 0x7f) shl shift)
                        if ((value and 0x80) == 0) return result
                        shift += 7
                    }
                }
                val staticFields = nextUleb()
                val instanceFields = nextUleb()
                val directMethods = nextUleb()
                val virtualMethods = nextUleb()
                repeat(staticFields + instanceFields) {
                    nextUleb()
                    nextUleb()
                }
                repeat(2) { listIndex ->
                    val count = if (listIndex == 0) directMethods else virtualMethods
                    var methodIdx = 0
                    repeat(count) {
                        methodIdx += nextUleb()
                        nextUleb()
                        val codeOff = nextUleb()
                        val nameIdx = u32(methodIdsOff + methodIdx * 8 + 4)
                        if (stringAt(nameIdx) == methodName) return codeOff
                    }
                }
            }
            error("Method $descriptor.$methodName not found")
        }
    }

    private companion object {
        const val USAGE_UNKNOWN = 0
        const val USAGE_VOICE_COMMUNICATION = 2
    }
}

private fun ByteArray.containsAscii(text: String): Boolean =
    String(this, Charsets.ISO_8859_1).contains(text)

private fun ByteArray.containsSequence(needle: ByteArray): Boolean {
    if (needle.isEmpty()) return true
    outer@ for (start in 0..size - needle.size) {
        for (index in needle.indices) {
            if (this[start + index] != needle[index]) continue@outer
        }
        return true
    }
    return false
}
