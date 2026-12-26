package com.interviewassistant.android

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Locale

internal enum class JomiTransportErrorKind {
    TIMEOUT,
    IO,
    INVALID_ENDPOINT,
}

internal sealed interface JomiTransportResult {
    data class Response(val status: Int, val body: String) : JomiTransportResult
    data class Error(val kind: JomiTransportErrorKind) : JomiTransportResult
}

internal interface JomiPairTransport : AutoCloseable {
    fun request(method: String, pathAndQuery: String, body: String?): JomiTransportResult
    override fun close() {}
}

internal sealed interface JomiFailure {
    data object InvalidEndpoint : JomiFailure
    data object InvalidCommand : JomiFailure
    data object InvalidResponse : JomiFailure
    data class Http(val status: Int) : JomiFailure
    data class Network(val kind: JomiTransportErrorKind) : JomiFailure
}

internal sealed interface JomiStateResult {
    data class Success(val snapshot: JomiStateSnapshot) : JomiStateResult
    data object AuthRejected : JomiStateResult
    data class Failure(val reason: JomiFailure) : JomiStateResult
}

internal sealed interface JomiSendResult {
    data object Success : JomiSendResult
    data object AuthRejected : JomiSendResult
    data class Failure(val reason: JomiFailure) : JomiSendResult
}

internal interface JomiApi : AutoCloseable {
    fun fetchState(afterSequence: Long): JomiStateResult
    fun sendCommand(commandText: String): JomiSendResult
    override fun close() {}
}

/**
 * Tightly scoped raw-socket HTTP/1.1 transport for the Jomi LAN pairing protocol.
 *
 * The app-wide network security policy keeps denying general cleartext traffic, so this
 * transport talks only to the validated private IPv4 literal from the pairing QR over a raw
 * socket (never DNS, never a proxy, never redirects). It sends the bearer token only in the
 * Authorization header and never logs requests, responses or credentials.
 */
internal class JomiRawHttpTransport(
    private val host: String,
    private val port: Int,
    private val token: String,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    /**
     * Unit tests bind a loopback HTTP peer on an ephemeral port. Production code always uses
     * the default (`false`), which requires the RFC1918 literal and port 10001 from the QR.
     */
    private val allowLoopbackForTests: Boolean = false,
) : JomiPairTransport {
    override fun request(method: String, pathAndQuery: String, body: String?): JomiTransportResult {
        if (method != "GET" && method != "POST") return JomiTransportResult.Error(JomiTransportErrorKind.INVALID_ENDPOINT)
        if (!pathAndQuery.startsWith("/") || pathAndQuery.any { it == '\r' || it == '\n' || it == ' ' || it.code < 0x21 }) {
            return JomiTransportResult.Error(JomiTransportErrorKind.INVALID_ENDPOINT)
        }
        if (!isValidJomiToken(token)) {
            return JomiTransportResult.Error(JomiTransportErrorKind.INVALID_ENDPOINT)
        }
        val addressBytes = parseStrictIpv4Literal(host)
            ?: return JomiTransportResult.Error(JomiTransportErrorKind.INVALID_ENDPOINT)
        val loopbackTestPeer = allowLoopbackForTests && host == "127.0.0.1" && port in 1..65535
        if (!loopbackTestPeer && (!isPrivateIpv4Literal(host) || port != JOMI_PAIR_PORT)) {
            return JomiTransportResult.Error(JomiTransportErrorKind.INVALID_ENDPOINT)
        }

        return try {
            val response = execute(method, pathAndQuery, body, addressBytes)
            JomiTransportResult.Response(response.status, response.body)
        } catch (_: SocketTimeoutException) {
            JomiTransportResult.Error(JomiTransportErrorKind.TIMEOUT)
        } catch (_: IOException) {
            JomiTransportResult.Error(JomiTransportErrorKind.IO)
        } catch (_: Exception) {
            JomiTransportResult.Error(JomiTransportErrorKind.IO)
        }
    }

    private data class RawResponse(val status: Int, val body: String)

    private fun execute(
        method: String,
        pathAndQuery: String,
        body: String?,
        addressBytes: ByteArray,
    ): RawResponse {
        val bodyBytes = body?.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append(method).append(' ').append(pathAndQuery).append(" HTTP/1.1\r\n")
            append("Host: ").append(host).append(':').append(port).append("\r\n")
            append("Authorization: Bearer ").append(token).append("\r\n")
            append("Accept: application/json\r\n")
            if (bodyBytes != null) {
                append("Content-Type: application/json\r\n")
                append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        val address = InetAddress.getByAddress(host, addressBytes)
        val rawSocket = Socket()
        try {
            rawSocket.tcpNoDelay = true
            rawSocket.connect(InetSocketAddress(address, port), connectTimeoutMs)
            rawSocket.soTimeout = readTimeoutMs
            try {
                val output = BufferedOutputStream(rawSocket.getOutputStream())
                output.write(header.toByteArray(Charsets.US_ASCII))
                if (bodyBytes != null) output.write(bodyBytes)
                output.flush()
                val input = BufferedInputStream(rawSocket.getInputStream())
                val statusLine = readLine(input) ?: throw IOException("Empty jomi response")
                val statusToken = statusLine.split(' ').getOrNull(1) ?: throw IOException("Invalid jomi status line")
                val status = statusToken.toIntOrNull() ?: throw IOException("Invalid jomi status")
                if (status !in 100..599) throw IOException("Invalid jomi status code")
                val headers = HashMap<String, String>()
                var headerCount = 0
                while (true) {
                    val line = readLine(input) ?: throw IOException("Truncated jomi headers")
                    if (line.isEmpty()) break
                    headerCount += 1
                    if (headerCount > MAX_HEADER_COUNT) throw IOException("Too many jomi headers")
                    val separator = line.indexOf(':')
                    if (separator <= 0) throw IOException("Malformed jomi header")
                    val name = line.substring(0, separator).lowercase(Locale.US)
                    if (!isValidHeaderName(name)) throw IOException("Malformed jomi header name")
                    if ((name == "content-length" || name == "transfer-encoding") && headers.containsKey(name)) {
                        throw IOException("Duplicate jomi $name header")
                    }
                    val value = line.substring(separator + 1).trim()
                    if (!isValidHeaderValue(value)) throw IOException("Malformed jomi header value")
                    headers[name] = value
                }
                val responseBody = readBody(input, headers)
                return RawResponse(status, responseBody)
            } finally {
                runCatching { rawSocket.close() }
            }
        } catch (failure: Exception) {
            runCatching { rawSocket.close() }
            throw failure
        }
    }

    private fun readLine(input: InputStream): String? {
        val bytes = ArrayList<Byte>(64)
        while (true) {
            val value = input.read()
            if (value == -1) {
                if (bytes.isEmpty()) return null
                throw IOException("Truncated jomi response line")
            }
            if (value == '\n'.code) {
                if (bytes.isEmpty() || bytes.last() != '\r'.code.toByte()) {
                    throw IOException("Invalid jomi line ending")
                }
                bytes.removeAt(bytes.size - 1)
                return String(bytes.toByteArray(), Charsets.ISO_8859_1)
            }
            bytes.add(value.toByte())
            if (bytes.size > MAX_HEADER_LINE_BYTES) throw IOException("Jomi response line too long")
        }
    }

    private fun readBody(input: InputStream, headers: Map<String, String>): String {
        val rawTransferEncoding = headers["transfer-encoding"]
        val rawContentLength = headers["content-length"]
        if (rawTransferEncoding != null && rawContentLength != null) {
            throw IOException("Conflicting jomi transfer encoding and content length")
        }
        if (rawTransferEncoding != null) {
            if (rawTransferEncoding.trim().lowercase(Locale.US) != "chunked") {
                throw IOException("Unsupported jomi transfer encoding")
            }
            return readChunkedBody(input)
        }
        if (rawContentLength != null) {
            val trimmed = rawContentLength.trim()
            if (trimmed.isEmpty() || trimmed.any { it !in '0'..'9' }) {
                throw IOException("Invalid jomi content length")
            }
            val contentLength = trimmed.toLongOrNull()
                ?: throw IOException("Invalid jomi content length")
            if (contentLength > JOMI_MAX_RESPONSE_BYTES) {
                throw IOException("Jomi response too large")
            }
            val buffer = ByteArray(contentLength.toInt())
            readFully(input, buffer, "Truncated jomi response body")
            return String(buffer, Charsets.UTF_8)
        }
        val output = ByteArrayOutputStream()
        val chunk = ByteArray(4096)
        while (true) {
            val read = input.read(chunk)
            if (read == -1) break
            if (output.size() + read > JOMI_MAX_RESPONSE_BYTES) throw IOException("Jomi response too large")
            output.write(chunk, 0, read)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun readFully(input: InputStream, buffer: ByteArray, truncatedMessage: String) {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read == -1) throw IOException(truncatedMessage)
            if (read == 0) continue
            offset += read
        }
    }

    private fun readChunkedBody(input: InputStream): String {
        val output = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input)
                ?: throw IOException("Truncated jomi chunked response")
            val sizeToken = sizeLine.substringBefore(';').trim()
            if (sizeToken.isEmpty() || sizeToken.any { !isHexDigit(it) }) {
                throw IOException("Invalid jomi chunk size")
            }
            val extension = sizeLine.substringAfter(';', "")
            if (extension.any { (it.code < 0x20 && it != '\t') || it.code == 0x7f }) {
                throw IOException("Invalid jomi chunk extension")
            }
            val size = sizeToken.toLongOrNull(16)
                ?: throw IOException("Invalid jomi chunk size")
            if (size == 0L) {
                readChunkedTrailers(input)
                break
            }
            if (size > JOMI_MAX_RESPONSE_BYTES || output.size().toLong() + size > JOMI_MAX_RESPONSE_BYTES) {
                throw IOException("Jomi response too large")
            }
            val chunk = ByteArray(size.toInt())
            readFully(input, chunk, "Truncated jomi chunked response")
            output.write(chunk)
            val terminator = readLine(input)
                ?: throw IOException("Truncated jomi chunked response")
            if (terminator.isNotEmpty()) throw IOException("Invalid jomi chunk terminator")
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun readChunkedTrailers(input: InputStream) {
        var trailerCount = 0
        while (true) {
            val trailer = readLine(input)
                ?: throw IOException("Truncated jomi chunked trailers")
            if (trailer.isEmpty()) return
            trailerCount += 1
            if (trailerCount > MAX_HEADER_COUNT) throw IOException("Too many jomi chunk trailers")
            val separator = trailer.indexOf(':')
            if (separator <= 0) throw IOException("Invalid jomi chunk trailer")
            val name = trailer.substring(0, separator).lowercase(Locale.US)
            if (!isValidHeaderName(name)) throw IOException("Invalid jomi chunk trailer name")
            if (name == "content-length" || name == "transfer-encoding") {
                throw IOException("Forbidden jomi chunk trailer")
            }
            val value = trailer.substring(separator + 1).trim()
            if (!isValidHeaderValue(value)) throw IOException("Invalid jomi chunk trailer value")
        }
    }

    private fun isHexDigit(value: Char): Boolean =
        value in '0'..'9' || value in 'a'..'f' || value in 'A'..'F'

    private fun isValidHeaderName(name: String): Boolean {
        if (name.isEmpty()) return false
        return name.all { value ->
            value in 'a'..'z' || value in 'A'..'Z' || value in '0'..'9' ||
                value in "!#$%&'*+-.^_`|~"
        }
    }

    private fun isValidHeaderValue(value: String): Boolean =
        value.none { it.code < 0x20 && it != '\t' || it.code == 0x7f }

    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS = 2_500
        const val DEFAULT_READ_TIMEOUT_MS = 2_500
        private const val MAX_HEADER_LINE_BYTES = 16_384
        private const val MAX_HEADER_COUNT = 128
    }
}

internal const val JOMI_MAX_RESPONSE_BYTES = 2 * 1024 * 1024

internal class JomiPairClient(
    private val pairing: JomiPairing,
    private val transport: JomiPairTransport = JomiRawHttpTransport(
        host = pairing.host,
        port = pairing.port,
        token = pairing.token,
    ),
) : JomiApi {
    override fun fetchState(afterSequence: Long): JomiStateResult {
        if (!isValidJomiPairing(pairing)) return JomiStateResult.Failure(JomiFailure.InvalidEndpoint)
        val after = afterSequence.coerceAtLeast(0L)
        val response = when (val result = transport.request("GET", "$JOMI_STATE_PATH?after=$after&compact=1", null)) {
            is JomiTransportResult.Response -> result
            is JomiTransportResult.Error -> return JomiStateResult.Failure(JomiFailure.Network(result.kind))
        }
        return when (response.status) {
            200 -> {
                val snapshot = parseJomiStateSnapshot(response.body)
                if (snapshot == null) {
                    JomiStateResult.Failure(JomiFailure.InvalidResponse)
                } else {
                    JomiStateResult.Success(snapshot)
                }
            }
            403 -> JomiStateResult.AuthRejected
            else -> JomiStateResult.Failure(JomiFailure.Http(response.status))
        }
    }

    override fun sendCommand(commandText: String): JomiSendResult {
        if (!isValidJomiPairing(pairing)) return JomiSendResult.Failure(JomiFailure.InvalidEndpoint)
        if (!isAllowedJomiCommand(commandText)) return JomiSendResult.Failure(JomiFailure.InvalidCommand)
        val requestBody = JSONObject()
            .put("kind", "command")
            .put("text", commandText)
            .toString()
        val response = when (val result = transport.request("POST", JOMI_SEND_PATH, requestBody)) {
            is JomiTransportResult.Response -> result
            is JomiTransportResult.Error -> return JomiSendResult.Failure(JomiFailure.Network(result.kind))
        }
        return when (response.status) {
            200 -> {
                val ok = try {
                    JSONObject(response.body.trim()).opt("ok") == true
                } catch (_: Exception) {
                    false
                }
                if (ok) JomiSendResult.Success else JomiSendResult.Failure(JomiFailure.InvalidResponse)
            }
            403 -> JomiSendResult.AuthRejected
            else -> JomiSendResult.Failure(JomiFailure.Http(response.status))
        }
    }

    override fun close() {
        transport.close()
    }

    override fun toString(): String = "JomiPairClient(host=${pairing.host}, port=${pairing.port}, token=[REDACTED])"
}
