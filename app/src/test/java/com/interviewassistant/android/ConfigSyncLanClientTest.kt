package com.interviewassistant.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.Base64

class ConfigSyncLanClientTest {
    private val fixedNow = 1_798_185_000L
    private val key = ByteArray(32) { index -> (0x20 + index).toByte() }
    private val code = "123456"
    private val plaintext = """{"schemaVersion":1,"sourcePlatform":"android","interviewPrep":{"resumeText":"vector-resume-placeholder"}}"""

    private fun pairing(
        urls: List<String>,
        expiresAt: Long = fixedNow + 120,
        key: ByteArray = this.key,
        code: String = this.code,
    ) = ConfigSyncLanPairing(urls = urls, key = key, code = code, expiresAtEpochSeconds = expiresAt)

    private fun closedPort(): Int = ServerSocket(0).use { it.localPort }

    /** Minimal loopback HTTP/1.1 test peer, compatible with Android's unit-test compile classpath. */
    private class TestHttpServer(
        private val status: Int,
        private val body: String,
        private val delayMs: Long = 0,
        private val onRequest: (String, String, String) -> Unit = { _, _, _ -> },
    ) : AutoCloseable {
        private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int = serverSocket.localPort
        private val thread = Thread({ serve() }, "config-sync-test-server").apply {
            isDaemon = true
            start()
        }

        private fun serve() {
            while (!serverSocket.isClosed) {
                try {
                    serverSocket.accept().use { socket ->
                        socket.soTimeout = 3_000
                        val input = BufferedInputStream(socket.getInputStream())
                        readLine(input) ?: return@use
                        val headers = mutableMapOf<String, String>()
                        while (true) {
                            val line = readLine(input) ?: break
                            if (line.isEmpty()) break
                            val separator = line.indexOf(':')
                            if (separator > 0) {
                                headers[line.substring(0, separator).trim().lowercase()] =
                                    line.substring(separator + 1).trim()
                            }
                        }
                        val length = headers["content-length"]?.toIntOrNull() ?: 0
                        val bodyBytes = ByteArray(length)
                        var offset = 0
                        while (offset < length) {
                            val read = input.read(bodyBytes, offset, length - offset)
                            if (read == -1) break
                            offset += read
                        }
                        val requestBody = String(bodyBytes, 0, offset, Charsets.UTF_8)
                        onRequest(requestBody, headers["x-sync-code"].orEmpty(), headers["content-type"].orEmpty())
                        if (delayMs > 0) Thread.sleep(delayMs)
                        val responseBody = body.toByteArray(Charsets.UTF_8)
                        val reason = if (status == 200) "OK" else "Error"
                        val head = "HTTP/1.1 $status $reason\r\n" +
                            "Content-Type: application/json\r\n" +
                            "Content-Length: ${responseBody.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        val output = socket.getOutputStream()
                        output.write(head.toByteArray(Charsets.US_ASCII))
                        output.write(responseBody)
                        output.flush()
                    }
                } catch (_: SocketTimeoutException) {
                    // keep serving
                } catch (_: Exception) {
                    // listener closed or peer disconnected
                }
            }
        }

        private fun readLine(input: InputStream): String? {
            val bytes = ArrayList<Byte>(64)
            while (true) {
                val value = input.read()
                if (value == -1) return if (bytes.isEmpty()) null else String(bytes.toByteArray(), Charsets.ISO_8859_1)
                if (value == '\n'.code) {
                    val array = bytes.toByteArray()
                    val length = if (array.isNotEmpty() && array.last() == '\r'.code.toByte()) array.size - 1 else array.size
                    return String(array, 0, length, Charsets.ISO_8859_1)
                }
                bytes.add(value.toByte())
            }
        }

        override fun close() {
            runCatching { serverSocket.close() }
            thread.join(500)
        }
    }

    private fun withServer(
        status: Int,
        body: String,
        delayMs: Long = 0,
        handler: (String, String, String) -> Unit = { _, _, _ -> },
        block: (String) -> Unit,
    ) {
        TestHttpServer(status, body, delayMs, handler).use { server ->
            block("http://127.0.0.1:${server.port}/sync")
        }
    }

    @Test
    fun pushSuccessSendsProtocolHeadersAndDecryptableLanEnvelope() {
        var capturedBody = ""
        var capturedCode = ""
        var capturedContentType = ""
        withServer(
            status = 200,
            body = """{"ok":true}""",
            handler = { body, syncCode, contentType ->
                capturedBody = body
                capturedCode = syncCode
                capturedContentType = contentType
            },
        ) { url ->
            val result = ConfigSyncLanClient(clockSeconds = { fixedNow }).push(plaintext, pairing(listOf(url)))
            assertTrue(result is ConfigSyncPushResult.Success)
            assertEquals(url, (result as ConfigSyncPushResult.Success).url)
        }
        assertEquals("123456", capturedCode)
        assertTrue(capturedContentType.startsWith("application/json"))
        val bodyJson = JSONObject(capturedBody)
        assertEquals(1, bodyJson.getInt("v"))
        assertEquals("lan", bodyJson.getString("mode"))
        assertEquals(12, Base64.getDecoder().decode(bodyJson.getString("nonce")).size)
        assertEquals(16, Base64.getDecoder().decode(bodyJson.getString("tag")).size)
        assertFalse(capturedBody.contains("vector-resume-placeholder"))
        assertFalse(capturedBody.contains("123456"))
        assertEquals(plaintext, ConfigSyncCrypto.decryptLanBody(capturedBody, key, code))
    }

    @Test
    fun pushMaps403ToWrongCode() {
        withServer(403, """{"ok":false}""") { url ->
            val result = ConfigSyncLanClient(clockSeconds = { fixedNow }).push(plaintext, pairing(listOf(url)))
            assertTrue(result is ConfigSyncPushResult.Failure)
            val failure = result as ConfigSyncPushResult.Failure
            assertEquals(ConfigSyncPushStatus.WRONG_CODE, failure.status)
            assertEquals(403, failure.httpCode)
            assertEquals(1, failure.attempts)
        }
    }

    @Test
    fun pushMaps410ToExpiredOrConsumed() {
        withServer(410, """{"ok":false}""") { url ->
            val result = ConfigSyncLanClient(clockSeconds = { fixedNow }).push(plaintext, pairing(listOf(url)))
            assertTrue(result is ConfigSyncPushResult.Failure)
            val failure = result as ConfigSyncPushResult.Failure
            assertEquals(ConfigSyncPushStatus.EXPIRED_OR_CONSUMED, failure.status)
            assertEquals(410, failure.httpCode)
        }
    }

    @Test
    fun pushMaps400ToDecryptFailed() {
        withServer(400, """{"ok":false}""") { url ->
            val result = ConfigSyncLanClient(clockSeconds = { fixedNow }).push(plaintext, pairing(listOf(url)))
            assertTrue(result is ConfigSyncPushResult.Failure)
            val failure = result as ConfigSyncPushResult.Failure
            assertEquals(ConfigSyncPushStatus.DECRYPT_FAILED, failure.status)
            assertEquals(400, failure.httpCode)
        }
    }

    @Test
    fun pushMapsUnexpectedStatusAndInvalidOkBody() {
        withServer(500, "server error") { url ->
            val result = ConfigSyncLanClient(clockSeconds = { fixedNow }).push(plaintext, pairing(listOf(url)))
            assertTrue(result is ConfigSyncPushResult.Failure)
            val failure = result as ConfigSyncPushResult.Failure
            assertEquals(ConfigSyncPushStatus.HTTP_ERROR, failure.status)
            assertEquals(500, failure.httpCode)
        }
        withServer(200, """{"ok":false}""") { url ->
            val result = ConfigSyncLanClient(clockSeconds = { fixedNow }).push(plaintext, pairing(listOf(url)))
            assertTrue(result is ConfigSyncPushResult.Failure)
            assertEquals(ConfigSyncPushStatus.INVALID_RESPONSE, (result as ConfigSyncPushResult.Failure).status)
        }
        withServer(200, "not json") { url ->
            val result = ConfigSyncLanClient(clockSeconds = { fixedNow }).push(plaintext, pairing(listOf(url)))
            assertTrue(result is ConfigSyncPushResult.Failure)
            assertEquals(ConfigSyncPushStatus.INVALID_RESPONSE, (result as ConfigSyncPushResult.Failure).status)
        }
    }

    @Test
    fun pushTimeoutAndUnreachableMapToUnreachable() {
        withServer(200, """{"ok":true}""", delayMs = 1_500) { url ->
            val client = ConfigSyncLanClient(
                connectTimeoutMs = 500,
                readTimeoutMs = 200,
                clockSeconds = { fixedNow },
            )
            val result = client.push(plaintext, pairing(listOf(url)))
            assertTrue(result is ConfigSyncPushResult.Failure)
            val failure = result as ConfigSyncPushResult.Failure
            assertEquals(ConfigSyncPushStatus.UNREACHABLE, failure.status)
            assertEquals(1, failure.attempts)
        }
        val dead = closedPort()
        val result = ConfigSyncLanClient(clockSeconds = { fixedNow }).push(
            plaintext,
            pairing(listOf("http://127.0.0.1:$dead/sync", "http://127.0.0.1:$dead/sync")),
        )
        assertTrue(result is ConfigSyncPushResult.Failure)
        val failure = result as ConfigSyncPushResult.Failure
        assertEquals(ConfigSyncPushStatus.UNREACHABLE, failure.status)
        assertEquals(1, failure.attempts) // duplicate URLs are de-duplicated before retrying
    }

    @Test
    fun pushTriesNextUrlAfterConnectionFailure() {
        val dead = closedPort()
        withServer(200, """{"ok":true}""") { url ->
            val result = ConfigSyncLanClient(clockSeconds = { fixedNow }).push(
                plaintext,
                pairing(listOf("http://127.0.0.1:$dead/sync", url)),
            )
            assertTrue(result is ConfigSyncPushResult.Success)
            assertEquals(url, (result as ConfigSyncPushResult.Success).url)
        }
    }

    @Test
    fun pushRejectsExpiredPairingBeforeOpeningSocket() {
        val dead = closedPort()
        val result = ConfigSyncLanClient(clockSeconds = { fixedNow }).push(
            plaintext,
            pairing(listOf("http://127.0.0.1:$dead/sync"), expiresAt = fixedNow),
        )
        assertTrue(result is ConfigSyncPushResult.Failure)
        val failure = result as ConfigSyncPushResult.Failure
        assertEquals(ConfigSyncPushStatus.EXPIRED_OR_CONSUMED, failure.status)
        assertEquals(0, failure.attempts)
    }
}
