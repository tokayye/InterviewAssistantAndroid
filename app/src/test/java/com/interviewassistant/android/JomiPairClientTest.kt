package com.interviewassistant.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.interfaces.ECPublicKey
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

class JomiPairClientTest {
    private val token = "0123abcd".repeat(8)
    private val validIdentity = JomiTestTlsIdentity.load("jomi-test-valid.p12")
    private val fingerprint = validIdentity.fingerprint
    private val pairing = JomiPairing(
        host = "192.168.1.2",
        port = 10001,
        token = token,
        fingerprintSha256 = fingerprint,
    )

    private class CapturedRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private class FakeTransport(
        private val handler: (String, String, String?) -> JomiTransportResult,
    ) : JomiPairTransport {
        val requests = CopyOnWriteArrayList<CapturedRequest>()
        var closed = false

        override fun request(method: String, pathAndQuery: String, body: String?): JomiTransportResult {
            requests += CapturedRequest(method, pathAndQuery, emptyMap(), body.orEmpty())
            return handler(method, pathAndQuery, body)
        }

        override fun close() {
            closed = true
        }
    }

    private fun fakeClient(
        responder: (String, String, String?) -> JomiTransportResult,
    ): Pair<JomiPairClient, FakeTransport> {
        val fake = FakeTransport(responder)
        return JomiPairClient(pairing, fake) to fake
    }

    @Test
    fun fetchStateSendsIncrementalCompactQueryAndParsesPackets() {
        val (client, fake) = fakeClient { _, _, _ ->
            JomiTransportResult.Response(
                200,
                """{"packets":[{"sequence":5,"kind":"question","text":"Q5","questionTranslation":"题译5","isThinking":false,"audioMode":"microphone"}],"hostBoardOpen":true}""",
            )
        }
        val result = client.fetchState(5L)
        assertTrue(result is JomiStateResult.Success)
        val snapshot = (result as JomiStateResult.Success).snapshot
        assertTrue(snapshot.hostBoardOpen)
        assertEquals(1, snapshot.packets.size)
        assertEquals(5L, snapshot.packets[0].sequence)
        assertEquals("Q5", snapshot.packets[0].text)
        assertEquals("/api/state?after=5&compact=1", fake.requests.single().path)
        assertEquals("GET", fake.requests.single().method)
        assertTrue(fake.requests.single().body.isEmpty())
    }

    @Test
    fun fetchStateClampsNegativeCursorToZero() {
        val (client, fake) = fakeClient { _, _, _ ->
            JomiTransportResult.Response(200, """{"packets":[],"hostBoardOpen":false}""")
        }
        client.fetchState(-12L)
        assertEquals("/api/state?after=0&compact=1", fake.requests.single().path)
    }

    @Test
    fun fetchStateMaps403ToAuthRejectedAndOtherErrorsToFailures() {
        val (forbidden, _) = fakeClient { _, _, _ -> JomiTransportResult.Response(403, "{}") }
        assertEquals(JomiStateResult.AuthRejected, forbidden.fetchState(0L))

        val (redirect, redirectTransport) = fakeClient { _, _, _ ->
            JomiTransportResult.Response(302, "")
        }
        val redirectResult = redirect.fetchState(0L)
        assertTrue(redirectResult is JomiStateResult.Failure)
        assertEquals(JomiFailure.Http(302), (redirectResult as JomiStateResult.Failure).reason)
        assertEquals(1, redirectTransport.requests.size)

        val (httpError, _) = fakeClient { _, _, _ -> JomiTransportResult.Response(500, "{}") }
        assertEquals(
            JomiFailure.Http(500),
            (httpError.fetchState(0L) as JomiStateResult.Failure).reason,
        )

        val (invalid, _) = fakeClient { _, _, _ -> JomiTransportResult.Response(200, "not json") }
        assertEquals(
            JomiFailure.InvalidResponse,
            (invalid.fetchState(0L) as JomiStateResult.Failure).reason,
        )

        val (timeout, _) = fakeClient { _, _, _ ->
            JomiTransportResult.Error(JomiTransportErrorKind.TIMEOUT)
        }
        assertEquals(
            JomiFailure.Network(JomiTransportErrorKind.TIMEOUT),
            (timeout.fetchState(0L) as JomiStateResult.Failure).reason,
        )
    }

    @Test
    fun fetchStateRejectsUnsafePairingBeforeTouchingTransport() {
        val publicPairing = pairing.copy(host = "8.8.8.8")
        val fake = FakeTransport { _, _, _ -> JomiTransportResult.Response(200, """{"packets":[]}""") }
        val client = JomiPairClient(publicPairing, fake)
        val result = client.fetchState(0L)
        assertEquals(JomiFailure.InvalidEndpoint, (result as JomiStateResult.Failure).reason)
        assertTrue(fake.requests.isEmpty())

        val wrongPort = JomiPairClient(pairing.copy(port = 10002), fake)
        assertTrue(wrongPort.fetchState(0L) is JomiStateResult.Failure)
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun sendCommandPostsJsonProtocolCommand() {
        val (client, fake) = fakeClient { _, _, _ -> JomiTransportResult.Response(200, """{"ok":true}""") }
        assertEquals(JomiSendResult.Success, client.sendCommand("answer:latest"))
        val request = fake.requests.single()
        assertEquals("POST", request.method)
        assertEquals("/api/send", request.path)
        val json = JSONObject(request.body)
        assertEquals("command", json.getString("kind"))
        assertEquals("answer:latest", json.getString("text"))
        assertEquals(2, json.length())
        assertFalse(request.body.contains(token))
    }

    @Test
    fun sendCommandAllowsOnlyWhitelistedProtocolCommands() {
        for (command in listOf(
            "audio:microphone",
            "audio:system",
            "audio:mute",
            "session:exit",
        )) {
            val (client, fake) = fakeClient { _, _, _ -> JomiTransportResult.Response(200, """{"ok":true}""") }
            assertEquals(JomiSendResult.Success, client.sendCommand(command))
            assertEquals(command, JSONObject(fake.requests.single().body).getString("text"))
        }
        val (client, fake) = fakeClient { _, _, _ -> JomiTransportResult.Response(200, """{"ok":true}""") }
        assertEquals(
            JomiSendResult.Failure(JomiFailure.InvalidCommand),
            client.sendCommand("session:shutdown"),
        )
        assertEquals(
            JomiSendResult.Failure(JomiFailure.InvalidCommand),
            client.sendCommand("answer:latest\n"),
        )
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun sendCommandMaps403AndInvalidOkResponses() {
        val (forbidden, _) = fakeClient { _, _, _ -> JomiTransportResult.Response(403, "{}") }
        assertEquals(JomiSendResult.AuthRejected, forbidden.sendCommand("session:exit"))

        val invalidOkBodies = listOf(
            """{"ok":false}""",
            """{"ok":"true"}""",
            """{"ok":1}""",
            """{"ok":true""",
            "",
            "ok",
        )
        for (body in invalidOkBodies) {
            val (invalidOk, _) = fakeClient { _, _, _ -> JomiTransportResult.Response(200, body) }
            assertEquals(
                "expected invalid response for body=$body",
                JomiSendResult.Failure(JomiFailure.InvalidResponse),
                invalidOk.sendCommand("audio:mute"),
            )
        }

        val (serverError, _) = fakeClient { _, _, _ -> JomiTransportResult.Response(500, "{}") }
        assertEquals(
            JomiSendResult.Failure(JomiFailure.Http(500)),
            serverError.sendCommand("audio:mute"),
        )

        val (io, _) = fakeClient { _, _, _ -> JomiTransportResult.Error(JomiTransportErrorKind.IO) }
        assertEquals(
            JomiSendResult.Failure(JomiFailure.Network(JomiTransportErrorKind.IO)),
            io.sendCommand("audio:mute"),
        )

        val (timeout, _) = fakeClient { _, _, _ ->
            JomiTransportResult.Error(JomiTransportErrorKind.TIMEOUT)
        }
        assertEquals(
            JomiSendResult.Failure(JomiFailure.Network(JomiTransportErrorKind.TIMEOUT)),
            timeout.sendCommand("audio:mute"),
        )
    }

    @Test
    fun clientToStringAndPairingNeverPrintToken() {
        val (client, _) = fakeClient { _, _, _ -> JomiTransportResult.Response(200, "{}") }
        assertFalse(client.toString().contains(token))
        assertTrue(client.toString().contains("REDACTED"))
        assertFalse(pairing.toString().contains(token))
        assertEquals(64, pairing.token.length)
    }

    // --- Raw-socket HTTP transport tests against a loopback test peer ---

    private inner class RawTestServer(
        private val identity: JomiTestTlsIdentity = validIdentity,
        allowedProtocols: Array<String>? = null,
        private val responder: (CapturedRequest) -> String,
    ) : AutoCloseable {
        private val serverSocket = (identity.newServerContext().serverSocketFactory.createServerSocket() as SSLServerSocket).apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 50)
            if (allowedProtocols != null) this.enabledProtocols = allowedProtocols
        }
        val port: Int = serverSocket.localPort
        val fingerprint: String get() = identity.fingerprint
        val requests = CopyOnWriteArrayList<CapturedRequest>()
        @Volatile
        var lastProtocol: String? = null
        val handshakeFailures = AtomicInteger(0)
        private val thread = Thread({ serve() }, "jomi-tls-test-server").apply {
            isDaemon = true
            start()
        }

        private fun serve() {
            while (!serverSocket.isClosed) {
                try {
                    val socket = serverSocket.accept() as SSLSocket
                    try {
                        socket.soTimeout = 3_000
                        socket.startHandshake()
                        lastProtocol = socket.session.protocol
                        val input = BufferedInputStream(socket.inputStream)
                        val requestLine = readLine(input) ?: continue
                        val parts = requestLine.split(' ')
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
                        val request = CapturedRequest(
                            method = parts.getOrElse(0) { "" },
                            path = parts.getOrElse(1) { "" },
                            headers = headers,
                            body = String(bodyBytes, 0, offset, Charsets.UTF_8),
                        )
                        requests += request
                        val rawResponse = responder(request)
                        socket.outputStream.apply {
                            write(rawResponse.toByteArray(Charsets.UTF_8))
                            flush()
                        }
                    } catch (_: Exception) {
                        handshakeFailures.incrementAndGet()
                    } finally {
                        runCatching { socket.close() }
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
                if (value == -1) {
                    return if (bytes.isEmpty()) null else String(bytes.toByteArray(), Charsets.ISO_8859_1)
                }
                if (value == '\n'.code) {
                    val array = bytes.toByteArray()
                    val length = if (array.isNotEmpty() && array.last() == '\r'.code.toByte()) {
                        array.size - 1
                    } else {
                        array.size
                    }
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

    private fun asciiResponse(status: Int, reason: String, body: String): String {
        val bytes = body.toByteArray(Charsets.UTF_8)
        return "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n" +
            body
    }

    @Test
    fun rawTransportSendsBearerGetAndReadsContentLengthResponse() {
        RawTestServer { request ->
            asciiResponse(200, "OK", """{"packets":[],"hostBoardOpen":true}""")
        }.use { server ->
            val transport = JomiRawHttpTransport(host = "127.0.0.1", port = server.port, token = token, fingerprintSha256 = server.fingerprint, allowLoopbackForTests = true)
            val result = transport.request("GET", "/api/state?after=0&compact=1", null)
            assertTrue(result is JomiTransportResult.Response)
            val response = result as JomiTransportResult.Response
            assertEquals(200, response.status)
            assertTrue(response.body.contains("\"hostBoardOpen\":true"))
            val request = server.requests.single()
            assertEquals("GET", request.method)
            assertEquals("/api/state?after=0&compact=1", request.path)
            assertEquals("Bearer $token", request.headers["authorization"])
            assertEquals("127.0.0.1:${server.port}", request.headers["host"])
            assertEquals("close", request.headers["connection"])
            assertFalse(request.headers.containsKey("content-length"))
            assertFalse(request.headers.containsKey("content-type"))
        }
    }

    @Test
    fun rawTransportSendsJsonPostWithContentLengthAndAuthorization() {
        RawTestServer { asciiResponse(200, "OK", """{"ok":true}""") }.use { server ->
            val transport = JomiRawHttpTransport(host = "127.0.0.1", port = server.port, token = token, fingerprintSha256 = server.fingerprint, allowLoopbackForTests = true)
            val body = """{"kind":"command","text":"answer:latest"}"""
            val result = transport.request("POST", "/api/send", body)
            assertEquals(
                JomiTransportResult.Response(200, """{"ok":true}"""),
                result,
            )
            val request = server.requests.single()
            assertEquals("POST", request.method)
            assertEquals("/api/send", request.path)
            assertEquals("Bearer $token", request.headers["authorization"])
            assertEquals("application/json", request.headers["content-type"])
            assertEquals(body.toByteArray(Charsets.UTF_8).size.toString(), request.headers["content-length"])
            assertEquals(body, request.body)
        }
    }

    private fun chunkedResponse(body: String): String {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val first = bytes.copyOfRange(0, 7).toString(Charsets.UTF_8)
        val second = bytes.copyOfRange(7, 18).toString(Charsets.UTF_8)
        val third = bytes.copyOfRange(18, bytes.size).toString(Charsets.UTF_8)
        return "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/json\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "Connection: close\r\n\r\n" +
            "${first.toByteArray(Charsets.UTF_8).size.toString(16)}\r\n$first\r\n" +
            "${second.toByteArray(Charsets.UTF_8).size.toString(16)}\r\n$second\r\n" +
            "${third.toByteArray(Charsets.UTF_8).size.toString(16)}\r\n$third\r\n" +
            "0\r\n\r\n"
    }

    @Test
    fun rawTransportReadsChunkedResponses() {
        RawTestServer { chunkedResponse("""{"packets":[],"hostBoardOpen":true}""") }.use { server ->
            val transport = JomiRawHttpTransport(host = "127.0.0.1", port = server.port, token = token, fingerprintSha256 = server.fingerprint, allowLoopbackForTests = true)
            val result = transport.request("GET", "/api/state?after=0&compact=1", null)
            assertTrue(result is JomiTransportResult.Response)
            val response = result as JomiTransportResult.Response
            assertEquals(200, response.status)
            assertNotNull(parseJomiStateSnapshot(response.body))
            assertTrue(parseJomiStateSnapshot(response.body)!!.hostBoardOpen)
        }
    }

    @Test
    fun rawTransportDoesNotFollowRedirects() {
        RawTestServer {
            "HTTP/1.1 302 Found\r\n" +
                "Location: http://192.168.1.9:10001/api/state\r\n" +
                "Content-Length: 0\r\n" +
                "Connection: close\r\n\r\n"
        }.use { server ->
            val transport = JomiRawHttpTransport(host = "127.0.0.1", port = server.port, token = token, fingerprintSha256 = server.fingerprint, allowLoopbackForTests = true)
            val result = transport.request("GET", "/api/state?after=0&compact=1", null)
            assertEquals(JomiTransportResult.Response(302, ""), result)
            assertEquals(1, server.requests.size)
        }
    }

    @Test
    fun rawTransportMapsTimeoutAndMalformedResponsesToErrors() {
        RawTestServer {
            Thread.sleep(1_000)
            asciiResponse(200, "OK", "{}")
        }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                readTimeoutMs = 150,
                allowLoopbackForTests = true,
            )
            assertEquals(
                JomiTransportResult.Error(JomiTransportErrorKind.TIMEOUT),
                transport.request("GET", "/api/state?after=0&compact=1", null),
            )
        }

        RawTestServer { "not an http response\n\n" }.use { server ->
            val transport = JomiRawHttpTransport(host = "127.0.0.1", port = server.port, token = token, fingerprintSha256 = server.fingerprint, allowLoopbackForTests = true)
            assertEquals(
                JomiTransportResult.Error(JomiTransportErrorKind.IO),
                transport.request("GET", "/api/state?after=0&compact=1", null),
            )
        }

        RawTestServer {
            "HTTP/1.1 200 OK\r\nContent-Length: ${JOMI_MAX_RESPONSE_BYTES + 1}\r\n\r\n"
        }.use { server ->
            val transport = JomiRawHttpTransport(host = "127.0.0.1", port = server.port, token = token, fingerprintSha256 = server.fingerprint, allowLoopbackForTests = true)
            assertEquals(
                JomiTransportResult.Error(JomiTransportErrorKind.IO),
                transport.request("GET", "/api/state?after=0&compact=1", null),
            )
        }
    }

    @Test
    fun fixedContentLengthTruncatedBodyFailsInsteadOfReturningPartialJson() {
        RawTestServer {
            "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: 80\r\n" +
                "Connection: close\r\n\r\n" +
                """{"ok":true}"""
        }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                allowLoopbackForTests = true,
            )
            assertEquals(
                JomiTransportResult.Error(JomiTransportErrorKind.IO),
                transport.request("POST", "/api/send", "{}"),
            )
            assertEquals(1, server.requests.size)
        }

        RawTestServer {
            "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: 24\r\n" +
                "Connection: close\r\n\r\n"
        }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                allowLoopbackForTests = true,
            )
            assertEquals(
                JomiTransportResult.Error(JomiTransportErrorKind.IO),
                transport.request("GET", "/api/state?after=0&compact=1", null),
            )
        }
    }

    @Test
    fun fixedContentLengthTruncationNeverMarksCommandSuccessThroughClient() {
        RawTestServer {
            "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: 64\r\n" +
                "Connection: close\r\n\r\n" +
                """{"ok":true}"""
        }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                allowLoopbackForTests = true,
            )
            val client = JomiPairClient(pairing, transport)
            assertEquals(
                JomiStateResult.Failure(JomiFailure.Network(JomiTransportErrorKind.IO)),
                client.fetchState(0L),
            )
            assertEquals(
                JomiSendResult.Failure(JomiFailure.Network(JomiTransportErrorKind.IO)),
                client.sendCommand("answer:latest"),
            )
            assertEquals(listOf("GET", "POST"), server.requests.map { it.method })
        }
    }

    @Test
    fun emptyContentLengthZeroResponseNeverMarksCommandSuccessThroughClient() {
        RawTestServer { asciiResponse(200, "OK", "") }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                allowLoopbackForTests = true,
            )
            val client = JomiPairClient(pairing, transport)
            assertEquals(
                JomiSendResult.Failure(JomiFailure.InvalidResponse),
                client.sendCommand("answer:latest"),
            )
            assertEquals(
                JomiStateResult.Failure(JomiFailure.InvalidResponse),
                client.fetchState(0L),
            )
            assertEquals(listOf("POST", "GET"), server.requests.map { it.method })
        }
    }

    @Test
    fun rawTransportRejectsTruncatedChunkedBodyAndHeaders() {
        RawTestServer {
            "HTTP/1.1 200 OK\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "Connection: close\r\n\r\n" +
                "4\r\n{\"ok"
        }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                allowLoopbackForTests = true,
            )
            assertEquals(
                JomiTransportResult.Error(JomiTransportErrorKind.IO),
                transport.request("POST", "/api/send", "{}"),
            )
        }

        RawTestServer {
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
        }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                allowLoopbackForTests = true,
            )
            assertEquals(
                JomiTransportResult.Error(JomiTransportErrorKind.IO),
                transport.request("GET", "/api/state?after=0&compact=1", null),
            )
        }
    }

    @Test
    fun rawTransportRejectsFramingHeaderSmugglingAndInvalidTransferEncoding() {
        val rejected = listOf(
            "duplicate content-length" to (
                "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}"
            ),
            "conflicting content-length" to (
                "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nContent-Length: 3\r\nConnection: close\r\n\r\n{}"
            ),
            "comma content-length" to (
                "HTTP/1.1 200 OK\r\nContent-Length: 2, 2\r\nConnection: close\r\n\r\n{}"
            ),
            "signed content-length" to (
                "HTTP/1.1 200 OK\r\nContent-Length: +2\r\nConnection: close\r\n\r\n{}"
            ),
            "transfer-encoding with content-length" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nContent-Length: 2\r\n" +
                    "Connection: close\r\n\r\n2\r\n{}\r\n0\r\n\r\n"
            ),
            "unsupported transfer-encoding" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: gzip\r\nConnection: close\r\n\r\n{}"
            ),
            "stacked transfer-encoding" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked, chunked\r\nConnection: close\r\n\r\n2\r\n{}\r\n0\r\n\r\n"
            ),
            "partial transfer-encoding token" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: xchunked\r\nConnection: close\r\n\r\n2\r\n{}\r\n0\r\n\r\n"
            ),
            "duplicate transfer-encoding" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nTransfer-Encoding: chunked\r\n" +
                    "Connection: close\r\n\r\n2\r\n{}\r\n0\r\n\r\n"
            ),
        )
        for ((label, rawResponse) in rejected) {
            RawTestServer { rawResponse }.use { server ->
                val transport = JomiRawHttpTransport(
                    host = "127.0.0.1",
                    port = server.port,
                    token = token,
                    fingerprintSha256 = server.fingerprint,
                    allowLoopbackForTests = true,
                )
                assertEquals(
                    "expected IO error for $label",
                    JomiTransportResult.Error(JomiTransportErrorKind.IO),
                    transport.request("GET", "/api/state?after=0&compact=1", null),
                )
            }
        }
    }

    @Test
    fun rawTransportRejectsWrongChunkTerminatorAndIllegalOrTruncatedTrailers() {
        val rejected = listOf(
            "non-empty terminator" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n2\r\n{}XX\r\n0\r\n\r\n"
            ),
            "missing terminator bytes" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n2\r\n{}0\r\n\r\n"
            ),
            "lf-only terminator" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n2\r\n{}\n0\r\n\r\n"
            ),
            "truncated trailer" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n2\r\n{}\r\n0\r\nX-Trailer: abc"
            ),
            "malformed trailer" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n2\r\n{}\r\n0\r\nnot-a-header\r\n\r\n"
            ),
            "folded trailer" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n2\r\n{}\r\n0\r\n X-Fold: 1\r\n\r\n"
            ),
            "framing trailer" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n2\r\n{}\r\n0\r\nContent-Length: 2\r\n\r\n"
            ),
            "missing final chunk line" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n2\r\n{}\r\n0\r\n"
            ),
            "invalid chunk size" to (
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n+2\r\n{}\r\n0\r\n\r\n"
            ),
        )
        for ((label, rawResponse) in rejected) {
            RawTestServer { rawResponse }.use { server ->
                val transport = JomiRawHttpTransport(
                    host = "127.0.0.1",
                    port = server.port,
                    token = token,
                    fingerprintSha256 = server.fingerprint,
                    allowLoopbackForTests = true,
                )
                assertEquals(
                    "expected IO error for $label",
                    JomiTransportResult.Error(JomiTransportErrorKind.IO),
                    transport.request("GET", "/api/state?after=0&compact=1", null),
                )
            }
        }
    }

    @Test
    fun rawTransportAcceptsLegalFixedAndChunkedResponses() {
        val fixedBody = """{"ok":true}"""
        RawTestServer { asciiResponse(200, "OK", fixedBody) }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                allowLoopbackForTests = true,
            )
            assertEquals(
                JomiTransportResult.Response(200, fixedBody),
                transport.request("POST", "/api/send", "{}"),
            )
        }

        val chunkBody = """{"packets":[],"hostBoardOpen":true}"""
        RawTestServer {
            val bytes = chunkBody.toByteArray(Charsets.UTF_8)
            val first = bytes.copyOfRange(0, 10)
            val second = bytes.copyOfRange(10, bytes.size)
            "HTTP/1.1 200 OK\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "Connection: close\r\n\r\n" +
                "${first.size.toString(16)};ext=1\r\n${String(first, Charsets.UTF_8)}\r\n" +
                "${second.size.toString(16)}\r\n${String(second, Charsets.UTF_8)}\r\n" +
                "0\r\nX-Trailer: ok\r\n\r\n"
        }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                allowLoopbackForTests = true,
            )
            assertEquals(
                JomiTransportResult.Response(200, chunkBody),
                transport.request("GET", "/api/state?after=0&compact=1", null),
            )
        }
    }

    @Test
    fun rawTransportRejectsDeclaredFourBytesSentAsThreeAndAllowsRetry() {
        val goodBody = """{"ok":true}"""
        val attempts = AtomicInteger(0)
        RawTestServer {
            if (attempts.incrementAndGet() == 1) {
                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                    "Content-Length: 4\r\nConnection: close\r\n\r\nabc"
            } else {
                asciiResponse(200, "OK", goodBody)
            }
        }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                allowLoopbackForTests = true,
            )
            assertEquals(
                JomiTransportResult.Error(JomiTransportErrorKind.IO),
                transport.request("POST", "/api/send", "{}"),
            )
            assertEquals(
                JomiTransportResult.Response(200, goodBody),
                transport.request("POST", "/api/send", "{}"),
            )
            assertEquals(2, server.requests.size)
        }
    }

    private fun waitUntil(message: String, timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting for: $message")
            Thread.sleep(10)
        }
    }

    @Test
    fun malformedFramedResponsesReleaseSubmissionAndAllowRetryThroughController() {
        val stateBody = """{"packets":[{"sequence":1,"kind":"preview","text":"待答题","questionTranslation":"","isThinking":false,"audioMode":""}],"hostBoardOpen":true}"""
        val postAttempts = AtomicInteger(0)
        RawTestServer { request ->
            if (request.method == "GET") {
                asciiResponse(200, "OK", stateBody)
            } else {
                when (postAttempts.incrementAndGet()) {
                    1 -> "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                        "Content-Length: 11\r\nContent-Length: 12\r\nConnection: close\r\n\r\n{\"ok\":true}"
                    2 -> "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                        "Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n" +
                        "b\r\n{\"ok\":true}\r\nXX\r\n0\r\n\r\n"
                    3 -> "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                        "Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n" +
                        "b\r\n{\"ok\":true}\r\n0\r\nX-Trailer: abc"
                    else -> asciiResponse(200, "OK", """{"ok":true}""")
                }
            }
        }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                allowLoopbackForTests = true,
            )
            val controller = JomiPairController(
                apiFactory = { JomiPairClient(pairing, transport) },
                pollIntervalMs = 15,
            )
            try {
                controller.start(pairing)
                waitUntil("preview ready through raw socket") {
                    val state = controller.state.value
                    state.connection == JomiConnectionState.CONNECTED &&
                        state.conversation.preview == "待答题" &&
                        state.canRequestLatestAnswer
                }

                repeat(3) { index ->
                    controller.requestLatestAnswer()
                    waitUntil("malformed submission $index handled") {
                        val state = controller.state.value
                        !state.answerSubmitting &&
                            state.commandInFlight == null &&
                            state.commandError == JomiCommandError.NETWORK
                    }
                    val state = controller.state.value
                    assertFalse("attempt $index must not mark submitted", state.latestAnswerSubmitted)
                    assertTrue("attempt $index must allow retry", state.canRequestLatestAnswer)
                    assertEquals("待答题", state.conversation.preview)
                    assertEquals(0L, state.answerSubmittedForSequence)
                }

                controller.requestLatestAnswer()
                waitUntil("valid retry accepted") {
                    val state = controller.state.value
                    state.latestAnswerSubmitted &&
                        !state.answerSubmitting &&
                        state.commandInFlight == null
                }
                assertEquals(1L, controller.state.value.answerSubmittedForSequence)
                assertEquals(4, postAttempts.get())

                controller.requestLatestAnswer()
                Thread.sleep(50)
                assertEquals("duplicate click after success must not send", 4, postAttempts.get())
            } finally {
                controller.close()
            }
        }
    }

    @Test
    fun rawTransportRejectsUnsafeEndpointsAndMethodsWithoutConnecting() {
        val invalid = JomiTransportResult.Error(JomiTransportErrorKind.INVALID_ENDPOINT)
        fun transport(
            host: String = "127.0.0.1",
            port: Int = 10001,
            token: String = this.token,
            fingerprint: String = this.fingerprint,
            allowLoopbackForTests: Boolean = true,
        ) = JomiRawHttpTransport(
            host = host,
            port = port,
            token = token,
            fingerprintSha256 = fingerprint,
            allowLoopbackForTests = allowLoopbackForTests,
        )

        assertEquals(invalid, transport(host = "example.com").request("GET", "/api/state?after=0&compact=1", null))
        assertEquals(invalid, transport(host = "8.8.8.8").request("GET", "/api/state?after=0&compact=1", null))
        assertEquals(
            invalid,
            transport(host = "127.0.0.1", allowLoopbackForTests = false)
                .request("GET", "/api/state?after=0&compact=1", null),
        )
        assertEquals(
            invalid,
            transport(host = "192.168.1.2", port = 10002, allowLoopbackForTests = false)
                .request("GET", "/api/state?after=0&compact=1", null),
        )
        assertEquals(invalid, transport().request("PUT", "/api/send", "{}"))
        assertEquals(invalid, transport().request("GET", "/api/state?after=0&compact=1\r\nX-Evil: 1", null))
        assertEquals(invalid, transport().request("GET", "api/state", null))
        assertEquals(invalid, transport().request("GET", " /api/state", null))
        assertEquals(invalid, transport(token = "").request("GET", "/api/state?after=0&compact=1", null))
        assertEquals(
            invalid,
            transport(token = this.token.uppercase()).request("GET", "/api/state?after=0&compact=1", null),
        )
        assertEquals(
            invalid,
            transport(token = this.token.dropLast(1)).request("GET", "/api/state?after=0&compact=1", null),
        )
        assertEquals(
            invalid,
            transport(fingerprint = "").request("GET", "/api/state?after=0&compact=1", null),
        )
        assertEquals(
            invalid,
            transport(fingerprint = this.fingerprint.uppercase()).request("GET", "/api/state?after=0&compact=1", null),
        )
        assertEquals(
            invalid,
            transport(fingerprint = "0".repeat(63)).request("GET", "/api/state?after=0&compact=1", null),
        )
    }

    // --- Real TLS 1.2+ handshake, pinning, validity and IP SAN tests ---

    @Test
    fun tlsHandshakeSucceedsWithPinnedSelfSignedCertAndMatchingIpSan() {
        RawTestServer { asciiResponse(200, "OK", """{"ok":true}""") }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                allowLoopbackForTests = true,
            )
            assertEquals(
                JomiTransportResult.Response(200, """{"ok":true}"""),
                transport.request("POST", "/api/send", """{"kind":"command","text":"answer:latest"}"""),
            )
            val request = server.requests.single()
            assertEquals("Bearer $token", request.headers["authorization"])
            assertTrue(
                "unexpected negotiated protocol ${server.lastProtocol}",
                server.lastProtocol in JOMI_TLS_PROTOCOLS,
            )
        }
    }

    @Test
    fun tls12OnlyServerConnectsAndOldProtocolsAreNeverSelected() {
        RawTestServer(allowedProtocols = arrayOf("TLSv1.2")) {
            asciiResponse(200, "OK", """{"packets":[],"hostBoardOpen":true}""")
        }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = server.fingerprint,
                allowLoopbackForTests = true,
            )
            val result = transport.request("GET", "/api/state?after=0&compact=1", null)
            assertTrue(result is JomiTransportResult.Response)
            assertEquals("TLSv1.2", server.lastProtocol)
            assertEquals(1, server.requests.size)
        }

        assertEquals(emptyList<String>(), selectJomiTlsProtocols(listOf("SSLv3", "TLSv1", "TLSv1.1")))
        assertEquals(
            listOf("TLSv1.3", "TLSv1.2"),
            selectJomiTlsProtocols(listOf("TLSv1.1", "TLSv1.2", "TLSv1.3")),
        )
    }

    @Test
    fun tlsRejectsWrongFingerprintWithoutSendingHttpRequest() {
        RawTestServer { asciiResponse(200, "OK", """{"ok":true}""") }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = "0".repeat(64),
                allowLoopbackForTests = true,
            )
            val result = transport.request("POST", "/api/send", """{"kind":"command","text":"answer:latest"}""")
            assertEquals(JomiTransportResult.Error(JomiTransportErrorKind.TLS), result)
            assertTrue("no HTTP request may be processed before pin verification", server.requests.isEmpty())
        }
    }

    @Test
    fun tlsRejectsCertificateWithWrongIpSanEvenWhenFingerprintMatches() {
        val wrongIpIdentity = JomiTestTlsIdentity.load("jomi-test-wrong-ip.p12")
        RawTestServer(identity = wrongIpIdentity) {
            asciiResponse(200, "OK", """{"packets":[]}""")
        }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = wrongIpIdentity.fingerprint,
                allowLoopbackForTests = true,
            )
            assertEquals(
                JomiTransportResult.Error(JomiTransportErrorKind.TLS),
                transport.request("GET", "/api/state?after=0&compact=1", null),
            )
            assertTrue(server.requests.isEmpty())
        }
    }

    @Test
    fun tlsRejectsDnsOnlySanWhenHostIsIpLiteral() {
        val dnsSanIdentity = JomiTestTlsIdentity.load("jomi-test-dns-san.p12")
        RawTestServer(identity = dnsSanIdentity) {
            asciiResponse(200, "OK", """{"packets":[]}""")
        }.use { server ->
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.port,
                token = token,
                fingerprintSha256 = dnsSanIdentity.fingerprint,
                allowLoopbackForTests = true,
            )
            assertEquals(
                JomiTransportResult.Error(JomiTransportErrorKind.TLS),
                transport.request("GET", "/api/state?after=0&compact=1", null),
            )
            assertTrue(server.requests.isEmpty())
        }
    }

    @Test
    fun tlsRejectsExpiredAndNotYetValidCertificatesEvenWhenPinned() {
        val cases = listOf(
            "expired" to JomiTestTlsIdentity.load("jomi-test-expired.p12"),
            "not-yet-valid" to JomiTestTlsIdentity.load("jomi-test-notyet.p12"),
        )
        for ((label, identity) in cases) {
            RawTestServer(identity = identity) {
                asciiResponse(200, "OK", """{"packets":[]}""")
            }.use { server ->
                val transport = JomiRawHttpTransport(
                    host = "127.0.0.1",
                    port = server.port,
                    token = token,
                    fingerprintSha256 = identity.fingerprint,
                    allowLoopbackForTests = true,
                )
                assertEquals(
                    "expected TLS rejection for $label certificate",
                    JomiTransportResult.Error(JomiTransportErrorKind.TLS),
                    transport.request("GET", "/api/state?after=0&compact=1", null),
                )
                assertTrue(server.requests.isEmpty())
            }
        }
    }

    @Test
    fun tlsNeverFallsBackToCleartextWhenPeerSpeaksPlainHttp() {
        val received = ByteArrayOutputStream()
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val trap = Thread({
            runCatching {
                server.accept().use { socket ->
                    socket.soTimeout = 2_000
                    val buffer = ByteArray(4096)
                    val read = socket.getInputStream().read(buffer)
                    if (read > 0) received.write(buffer, 0, read)
                    runCatching {
                        socket.getOutputStream().apply {
                            write(asciiResponse(200, "OK", """{"ok":true}""").toByteArray(Charsets.UTF_8))
                            flush()
                        }
                    }
                }
            }
        }, "jomi-plaintext-trap").apply {
            isDaemon = true
            start()
        }
        try {
            val transport = JomiRawHttpTransport(
                host = "127.0.0.1",
                port = server.localPort,
                token = token,
                fingerprintSha256 = fingerprint,
                allowLoopbackForTests = true,
            )
            val result = transport.request("POST", "/api/send", """{"kind":"command","text":"answer:latest"}""")
            assertTrue("cleartext response must never be accepted: $result", result is JomiTransportResult.Error)
            assertTrue(
                "expected TLS failure kind, got $result",
                (result as JomiTransportResult.Error).kind == JomiTransportErrorKind.TLS ||
                    result.kind == JomiTransportErrorKind.IO,
            )
            trap.join(2_000)
            val bytes = received.toByteArray()
            assertTrue("client must send a TLS ClientHello", bytes.isNotEmpty() && (bytes[0].toInt() and 0xFF) == 0x16)
            val plaintext = String(bytes, Charsets.ISO_8859_1)
            assertFalse(plaintext.contains("POST "))
            assertFalse(plaintext.contains("Authorization"))
            assertFalse(plaintext.contains(token))
            assertFalse(plaintext.contains("Bearer"))
        } finally {
            runCatching { server.close() }
            trap.join(500)
        }
    }

    @Test
    fun windowsStyleDynamicEcdsaP256IdentityCompletesTlsHandshakeFromScannedQr() {
        // Matches the Windows 1.5.1 host identity shape (ECDSA P-256, SHA256withECDSA, IP SAN,
        // serverAuth EKU, CA=false, DigitalSignature, 5-minute backdate / 1-day validity). The
        // loopback SAN is added only so the same certificate can be served from a local test peer.
        val identity = JomiTestTlsIdentity.generateWindowsStyle(
            ipAddresses = listOf("192.168.1.2", "127.0.0.1"),
        )
        val certificate = identity.certificate
        val publicKey = certificate.publicKey as ECPublicKey
        assertEquals(256, publicKey.params.curve.field.fieldSize)
        assertEquals("1.2.840.10045.4.3.2", certificate.sigAlgOID)
        assertTrue(
            "expected SHA256withECDSA signature, got ${certificate.sigAlgName}",
            certificate.sigAlgName.equals("SHA256withECDSA", ignoreCase = true),
        )
        assertEquals(64, identity.fingerprint.length)
        assertEquals(identity.fingerprint, jomiCertificateSha256Hex(certificate))
        assertTrue(
            "certificate must cover the scanned private IP SAN",
            certificateHasIpSan(certificate, "192.168.1.2"),
        )
        assertTrue(
            "certificate must cover the loopback test peer IP SAN",
            certificateHasIpSan(certificate, "127.0.0.1"),
        )
        val sanTypes = certificate.subjectAlternativeNames.orEmpty().mapNotNull { entry ->
            (entry.getOrNull(0) as? Number)?.toInt()
        }
        assertTrue(
            "Windows-style identity must expose IP SAN entries only, got $sanTypes",
            sanTypes.isNotEmpty() && sanTypes.all { it == 7 },
        )
        assertTrue(certificate.extendedKeyUsage.contains("1.3.6.1.5.5.7.3.1"))
        assertTrue(certificate.keyUsage?.contains(true) == true)
        assertEquals(-1, certificate.basicConstraints)
        val now = System.currentTimeMillis()
        assertTrue(certificate.notBefore.time <= now)
        assertTrue(certificate.notAfter.time > now)
        assertTrue(certificate.notBefore.time >= now - 10 * 60_000L)
        assertTrue(certificate.notAfter.time <= now + 2 * 24 * 60 * 60_000L)

        val qr = "jomi://pair?host=192.168.1.2&port=10001&token=$token&fp=${identity.fingerprint}"
        val parsed = parseJomiPairing(qr)
        assertTrue("scanned QR must parse: $parsed", parsed is JomiPairingResult.Success)
        val scanned = (parsed as JomiPairingResult.Success).pairing
        assertEquals("192.168.1.2", scanned.host)
        assertEquals(10001, scanned.port)
        assertEquals(token, scanned.token)
        assertEquals(identity.fingerprint, scanned.fingerprintSha256)
        assertTrue(isValidJomiPairing(scanned))

        RawTestServer(identity = identity) { request ->
            when (request.path) {
                "/api/send" -> asciiResponse(200, "OK", """{"ok":true}""")
                else -> asciiResponse(200, "OK", """{"packets":[],"hostBoardOpen":true}""")
            }
        }.use { server ->
            // The scanned pairing stays the validated production pairing; only the transport is
            // redirected to the local TLS peer via the existing loopback test switch.
            val transport = JomiHttpsTransport(
                host = "127.0.0.1",
                port = server.port,
                token = scanned.token,
                fingerprintSha256 = scanned.fingerprintSha256,
                allowLoopbackForTests = true,
            )
            val client = JomiPairClient(scanned, transport)
            try {
                val state = client.fetchState(0L)
                assertTrue("TLS state request must succeed: $state", state is JomiStateResult.Success)
                assertEquals(JomiSendResult.Success, client.sendCommand("answer:latest"))
            } finally {
                client.close()
            }
            assertEquals(2, server.requests.size)
            val stateRequest = server.requests.first { it.method == "GET" }
            val sendRequest = server.requests.first { it.method == "POST" }
            assertEquals("/api/state?after=0&compact=1", stateRequest.path)
            assertEquals("/api/send", sendRequest.path)
            assertEquals("Bearer $token", stateRequest.headers["authorization"])
            assertEquals("Bearer $token", sendRequest.headers["authorization"])
            assertTrue(
                "unexpected negotiated protocol ${server.lastProtocol}",
                server.lastProtocol in JOMI_TLS_PROTOCOLS,
            )
        }
    }

    @Test
    fun pinnedTrustManagerRejectsSystemCaAndDirectlyChecksValidityWindow() {
        val expired = JomiTestTlsIdentity.load("jomi-test-expired.p12")
        val trust = JomiPinnedTrustManager(
            expectedHost = "127.0.0.1",
            expectedFingerprintSha256 = expired.fingerprint,
            // 2020-01-01T12:00:00Z, inside the expired certificate's original validity window.
            nowMillis = { 1_577_880_000_000L },
        )
        // The same certificate was valid at the injected time; the current-time check must reject it.
        trust.checkServerTrusted(arrayOf(expired.certificate), "RSA")
        val actualNow = JomiPinnedTrustManager(
            expectedHost = "127.0.0.1",
            expectedFingerprintSha256 = expired.fingerprint,
        )
        try {
            actualNow.checkServerTrusted(arrayOf(expired.certificate), "RSA")
            fail("expired certificate must be rejected at current time")
        } catch (_: java.security.cert.CertificateException) {
            // expected
        }
    }
}
