package com.interviewassistant.android

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Locale
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal enum class ConfigSyncPushStatus {
    SUCCESS,
    WRONG_CODE,
    EXPIRED_OR_CONSUMED,
    DECRYPT_FAILED,
    UNREACHABLE,
    INVALID_RESPONSE,
    HTTP_ERROR,
}

internal sealed interface ConfigSyncPushResult {
    data class Success(val url: String) : ConfigSyncPushResult
    data class Failure(
        val status: ConfigSyncPushStatus,
        val httpCode: Int? = null,
        val attempts: Int = 0,
    ) : ConfigSyncPushResult
}

/**
 * AI-141 LAN push client.
 *
 * The desktop receiver only exposes plain HTTP on a private LAN address. AI-112 keeps the app's
 * network security config denying general cleartext traffic, so this one-shot client talks to the
 * validated private `/sync` endpoint over a tightly scoped raw socket instead of relaxing the
 * app-wide policy. It never logs request bodies, pairing codes or keys, and never follows
 * redirects.
 */
internal class ConfigSyncLanClient(
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    fun push(
        plaintextJson: String,
        pairing: ConfigSyncLanPairing,
        nonce: ByteArray = ConfigSyncCrypto.randomBytes(CONFIG_SYNC_NONCE_BYTES),
    ): ConfigSyncPushResult {
        if (clockSeconds() >= pairing.expiresAtEpochSeconds) {
            return ConfigSyncPushResult.Failure(ConfigSyncPushStatus.EXPIRED_OR_CONSUMED)
        }
        if (pairing.key.size != CONFIG_SYNC_KEY_BYTES) {
            return ConfigSyncPushResult.Failure(ConfigSyncPushStatus.DECRYPT_FAILED)
        }
        val body = try {
            ConfigSyncCrypto.encryptLanBody(plaintextJson, pairing.key, pairing.code, nonce)
        } catch (_: Exception) {
            return ConfigSyncPushResult.Failure(ConfigSyncPushStatus.DECRYPT_FAILED)
        }
        if (body.toByteArray(Charsets.UTF_8).size > CONFIG_SYNC_MAX_REQUEST_BYTES) {
            return ConfigSyncPushResult.Failure(ConfigSyncPushStatus.INVALID_RESPONSE)
        }
        val urls = pairing.urls
            .filter { isValidConfigSyncUrl(it) }
            .distinct()
            .take(CONFIG_SYNC_MAX_LAN_URLS)
        if (urls.isEmpty()) return ConfigSyncPushResult.Failure(ConfigSyncPushStatus.UNREACHABLE)

        var attempts = 0
        for (url in urls) {
            attempts += 1
            val response = try {
                postJson(url, pairing.code, body)
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: IOException) {
                continue
            } catch (_: Exception) {
                continue
            }
            return when (response.status) {
                200 -> if (isOkResponse(response.body)) {
                    ConfigSyncPushResult.Success(url)
                } else {
                    ConfigSyncPushResult.Failure(ConfigSyncPushStatus.INVALID_RESPONSE, 200, attempts)
                }
                403 -> ConfigSyncPushResult.Failure(ConfigSyncPushStatus.WRONG_CODE, 403, attempts)
                410 -> ConfigSyncPushResult.Failure(ConfigSyncPushStatus.EXPIRED_OR_CONSUMED, 410, attempts)
                400 -> ConfigSyncPushResult.Failure(ConfigSyncPushStatus.DECRYPT_FAILED, 400, attempts)
                else -> ConfigSyncPushResult.Failure(ConfigSyncPushStatus.HTTP_ERROR, response.status, attempts)
            }
        }
        return ConfigSyncPushResult.Failure(ConfigSyncPushStatus.UNREACHABLE, attempts = attempts)
    }

    private data class RawResponse(val status: Int, val body: String)

    private fun postJson(rawUrl: String, code: String, body: String): RawResponse {
        val uri = URI(rawUrl.trim())
        val scheme = uri.scheme.lowercase(Locale.US)
        val host = uri.host
        val port = if (uri.port != -1) uri.port else if (scheme == "https") 443 else 80
        val path = uri.rawPath.takeIf { it.isNotBlank() } ?: "/sync"
        val hostHeader = if ((scheme == "http" && port == 80) || (scheme == "https" && port == 443)) {
            host
        } else {
            "$host:$port"
        }
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("POST ").append(path).append(" HTTP/1.1\r\n")
            append("Host: ").append(hostHeader).append("\r\n")
            append("Content-Type: application/json\r\n")
            append("X-Sync-Code: ").append(code).append("\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Accept: application/json\r\n")
            append("Connection: close\r\n\r\n")
        }
        val rawSocket = Socket()
        try {
            rawSocket.tcpNoDelay = true
            rawSocket.connect(InetSocketAddress(host, port), connectTimeoutMs)
            rawSocket.soTimeout = readTimeoutMs
            val socket: Socket = if (scheme == "https") {
                val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                    .createSocket(rawSocket, host, port, true) as SSLSocket
                ssl.sslParameters = ssl.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                ssl.soTimeout = readTimeoutMs
                ssl.startHandshake()
                ssl
            } else {
                rawSocket
            }
            try {
                val output = BufferedOutputStream(socket.getOutputStream())
                output.write(header.toByteArray(Charsets.US_ASCII))
                output.write(bodyBytes)
                output.flush()
                val input = BufferedInputStream(socket.getInputStream())
                val statusLine = readLine(input) ?: throw IOException("Empty sync response")
                val statusToken = statusLine.split(' ').getOrNull(1) ?: throw IOException("Invalid sync response")
                val status = statusToken.toIntOrNull() ?: throw IOException("Invalid sync status")
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val separator = line.indexOf(':')
                    if (separator > 0) {
                        headers[line.substring(0, separator).trim().lowercase(Locale.US)] =
                            line.substring(separator + 1).trim()
                    }
                }
                val responseBody = readBody(input, headers)
                return RawResponse(status, responseBody)
            } finally {
                runCatching { socket.close() }
                if (socket !== rawSocket) runCatching { rawSocket.close() }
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
                return if (bytes.isEmpty()) null else String(bytes.toByteArray(), Charsets.ISO_8859_1)
            }
            if (value == '\n'.code) {
                val arr = bytes.toByteArray()
                val length = if (arr.isNotEmpty() && arr.last() == '\r'.code.toByte()) arr.size - 1 else arr.size
                return String(arr, 0, length, Charsets.ISO_8859_1)
            }
            bytes.add(value.toByte())
            if (bytes.size > MAX_HEADER_LINE_BYTES) throw IOException("Sync response header too long")
        }
    }

    private fun readBody(input: InputStream, headers: Map<String, String>): String {
        val transferEncoding = headers["transfer-encoding"].orEmpty().lowercase(Locale.US)
        if (transferEncoding.contains("chunked")) {
            return readChunkedBody(input)
        }
        val contentLength = headers["content-length"]?.toLongOrNull()
        if (contentLength != null) {
            if (contentLength < 0 || contentLength > MAX_RESPONSE_BYTES) throw IOException("Sync response too large")
            val buffer = ByteArray(contentLength.toInt())
            var offset = 0
            while (offset < buffer.size) {
                val read = input.read(buffer, offset, buffer.size - offset)
                if (read == -1) break
                offset += read
            }
            return String(buffer, 0, offset, Charsets.UTF_8)
        }
        val output = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(4096)
        while (output.size() <= MAX_RESPONSE_BYTES) {
            val read = input.read(chunk)
            if (read == -1) break
            output.write(chunk, 0, read)
        }
        if (output.size() > MAX_RESPONSE_BYTES) throw IOException("Sync response too large")
        return output.toString(Charsets.UTF_8.name())
    }

    private fun readChunkedBody(input: InputStream): String {
        val output = java.io.ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input) ?: throw IOException("Truncated chunked response")
            val size = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: throw IOException("Invalid chunk size")
            if (size == 0) {
                // Consume trailers until the terminating blank line.
                while (true) {
                    val trailer = readLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                break
            }
            if (size < 0 || output.size() + size > MAX_RESPONSE_BYTES) throw IOException("Sync response too large")
            val chunk = ByteArray(size)
            var offset = 0
            while (offset < chunk.size) {
                val read = input.read(chunk, offset, chunk.size - offset)
                if (read == -1) throw IOException("Truncated chunked response")
                offset += read
            }
            output.write(chunk)
            readLine(input)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun isOkResponse(body: String): Boolean = try {
        JSONObject(body.trim()).optBoolean("ok", false)
    } catch (_: Exception) {
        false
    }

    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS = 3_000
        const val DEFAULT_READ_TIMEOUT_MS = 10_000
        private const val MAX_HEADER_LINE_BYTES = 8_192
        private const val MAX_RESPONSE_BYTES = 64 * 1024
    }
}
