package com.interviewassistant.android

import org.json.JSONObject
import java.net.URI
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AI-141: cross-device configuration sync protocol `ia-sync-v1`.
 *
 * This file is intentionally free of Android framework dependencies so every rule in
 * `config-sync-protocol-v1.md` can be exercised by plain JVM unit tests and shared with the
 * desktop receiver. Never include secrets in exception messages or [toString] output.
 */
internal const val CONFIG_SYNC_SCHEMA_VERSION = 1
internal const val CONFIG_SYNC_PROTOCOL_TAG = "ia-sync-v1"
internal const val CONFIG_SYNC_TEXT_PREFIX = "IASYNC1:"
internal const val CONFIG_SYNC_KDF = "pbkdf2-sha256"
internal const val CONFIG_SYNC_PBKDF2_ITERATIONS = 100_000
internal const val CONFIG_SYNC_PASSPHRASE_MIN_LENGTH = 4
internal const val CONFIG_SYNC_PASSPHRASE_AAD = "ia-sync-v1:passphrase"
internal const val CONFIG_SYNC_LAN_AAD_PREFIX = "ia-sync-v1:lan:"
internal const val CONFIG_SYNC_SALT_BYTES = 16
internal const val CONFIG_SYNC_KEY_BYTES = 32
internal const val CONFIG_SYNC_NONCE_BYTES = 12
internal const val CONFIG_SYNC_TAG_BYTES = 16
internal const val CONFIG_SYNC_SOURCE_PLATFORM = "android"
internal const val CONFIG_SYNC_MAX_LAN_URLS = 16
internal const val CONFIG_SYNC_MAX_REQUEST_BYTES = 2 * 1024 * 1024

internal enum class ConfigSyncErrorCode {
    INVALID_PAYLOAD,
    UNSUPPORTED_VERSION,
    WEAK_PASSPHRASE,
    INVALID_ENVELOPE,
    DECRYPT_FAILED,
    INVALID_PAIRING,
    EXPIRED_PAIRING,
}

/** All messages are fixed, secret-free constants so callers can never surface user data. */
internal class ConfigSyncException(
    val code: ConfigSyncErrorCode,
    message: String,
) : Exception(message)

private fun syncFail(code: ConfigSyncErrorCode, message: String): Nothing =
    throw ConfigSyncException(code, message)

internal data class ConfigSyncSections(
    val llm: Boolean = true,
    val speech: Boolean = true,
    val interviewPrep: Boolean = true,
) {
    val anySelected: Boolean get() = llm || speech || interviewPrep
}

internal data class ConfigSyncProvider(
    val providerId: String = "",
    val displayName: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("providerId", providerId)
        .put("displayName", displayName)
        .put("baseUrl", baseUrl)
        .put("model", model)
        .put("apiKey", apiKey)

    override fun toString(): String =
        "ConfigSyncProvider(providerId=$providerId, displayName=$displayName, baseUrl=$baseUrl, model=$model, apiKey=[REDACTED])"
}

internal data class ConfigSyncLlm(
    val activeProvider: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    val providers: List<ConfigSyncProvider> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("activeProvider", activeProvider)
        .put("baseUrl", baseUrl)
        .put("model", model)
        .put("apiKey", apiKey)
        .put("providers", org.json.JSONArray().also { array -> providers.forEach { array.put(it.toJson()) } })

    override fun toString(): String =
        "ConfigSyncLlm(activeProvider=$activeProvider, baseUrl=$baseUrl, model=$model, apiKey=[REDACTED], providers=${providers.size})"
}

internal data class ConfigSyncSpeech(
    val engine: String = "",
    val doubaoAppId: String = "",
    val doubaoAccessToken: String = "",
    val doubaoResourceId: String = "",
    val doubaoCluster: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("engine", engine)
        .put("doubaoAppId", doubaoAppId)
        .put("doubaoAccessToken", doubaoAccessToken)
        .put("doubaoResourceId", doubaoResourceId)
        .put("doubaoCluster", doubaoCluster)

    override fun toString(): String =
        "ConfigSyncSpeech(engine=$engine, doubaoAppId=[REDACTED], doubaoAccessToken=[REDACTED], doubaoResourceId=$doubaoResourceId, doubaoCluster=$doubaoCluster)"
}

internal data class ConfigSyncInterviewPrep(
    val targetRole: String = "",
    val jobDescription: String = "",
    val companyName: String = "",
    val companyInfo: String = "",
    val resumeText: String = "",
    val customContext: String = "",
    val language: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("targetRole", targetRole)
        .put("jobDescription", jobDescription)
        .put("companyName", companyName)
        .put("companyInfo", companyInfo)
        .put("resumeText", resumeText)
        .put("customContext", customContext)
        .put("language", language)

    override fun toString(): String =
        "ConfigSyncInterviewPrep(targetRole=[REDACTED:${targetRole.length} chars], jobDescription=[REDACTED], companyName=[REDACTED:${companyName.length} chars], companyInfo=[REDACTED], resumeText=[REDACTED:${resumeText.length} chars], customContext=[REDACTED], language=$language)"
}

internal data class ConfigSyncPayload(
    val schemaVersion: Int = CONFIG_SYNC_SCHEMA_VERSION,
    val exportedAt: String = "",
    val sourcePlatform: String = CONFIG_SYNC_SOURCE_PLATFORM,
    val sections: ConfigSyncSections = ConfigSyncSections(),
    val llm: ConfigSyncLlm = ConfigSyncLlm(),
    val speech: ConfigSyncSpeech = ConfigSyncSpeech(),
    val interviewPrep: ConfigSyncInterviewPrep = ConfigSyncInterviewPrep(),
) {
    /**
     * Serializes the plaintext payload. Unchecked groups are emitted as empty objects so the
     * desktop importer skips them regardless of any leftover field values.
     */
    fun toJson(): JSONObject = JSONObject()
        .put("schemaVersion", schemaVersion)
        .put("exportedAt", exportedAt)
        .put("sourcePlatform", sourcePlatform)
        .put("sections", JSONObject()
            .put("llm", sections.llm)
            .put("speech", sections.speech)
            .put("interviewPrep", sections.interviewPrep))
        .put("llm", if (sections.llm) llm.toJson() else JSONObject())
        .put("speech", if (sections.speech) speech.toJson() else JSONObject())
        .put("interviewPrep", if (sections.interviewPrep) interviewPrep.toJson() else JSONObject())

    fun toJsonString(): String = toJson().toString()

    fun redactedJson(): JSONObject {
        val root = toJson()
        if (sections.llm) {
            val llmJson = root.getJSONObject("llm")
            llmJson.put("apiKey", redactSecret(llmJson.optString("apiKey")))
            val providers = llmJson.optJSONArray("providers")
            if (providers != null) {
                for (index in 0 until providers.length()) {
                    val item = providers.optJSONObject(index) ?: continue
                    item.put("apiKey", redactSecret(item.optString("apiKey")))
                }
            }
        }
        if (sections.speech) {
            val speechJson = root.getJSONObject("speech")
            speechJson.put("doubaoAppId", redactSecret(speechJson.optString("doubaoAppId")))
            speechJson.put("doubaoAccessToken", redactSecret(speechJson.optString("doubaoAccessToken")))
        }
        if (sections.interviewPrep) {
            val prep = root.getJSONObject("interviewPrep")
            prep.put("jobDescription", redactText(prep.optString("jobDescription")))
            prep.put("companyInfo", redactText(prep.optString("companyInfo")))
            prep.put("resumeText", redactText(prep.optString("resumeText")))
            prep.put("customContext", redactText(prep.optString("customContext")))
        }
        return root
    }

    override fun toString(): String =
        "ConfigSyncPayload(schemaVersion=$schemaVersion, exportedAt=$exportedAt, sourcePlatform=$sourcePlatform, sections=$sections, providers=${llm.providers.size})"
}

private fun redactSecret(value: String): String = if (value.isEmpty()) "" else "[REDACTED]"

private fun redactText(value: String): String = if (value.isEmpty()) "" else "[REDACTED:${value.length} chars]"

/**
 * Redacted confirmation summary mirroring the desktop preview rules: group flags, provider
 * names/models, presence of credentials, role name and resume length only.
 */
internal data class ConfigSyncPreview(
    val llmIncluded: Boolean,
    val activeProvider: String,
    val activeModel: String,
    val providerNames: List<String>,
    val includesLlmApiKey: Boolean,
    val speechIncluded: Boolean,
    val speechEngine: String,
    val includesDoubaoCredentials: Boolean,
    val interviewPrepIncluded: Boolean,
    val targetRole: String,
    val resumeChars: Int,
    val includesJobDescription: Boolean,
    val includesCustomContext: Boolean,
) {
    companion object {
        fun from(payload: ConfigSyncPayload): ConfigSyncPreview {
            val llmOn = payload.sections.llm
            val speechOn = payload.sections.speech
            val prepOn = payload.sections.interviewPrep
            val hasLlmKey = llmOn && (payload.llm.apiKey.isNotBlank() || payload.llm.providers.any { it.apiKey.isNotBlank() })
            val hasDoubao = speechOn && (payload.speech.doubaoAppId.isNotBlank() || payload.speech.doubaoAccessToken.isNotBlank())
            return ConfigSyncPreview(
                llmIncluded = llmOn,
                activeProvider = if (llmOn) payload.llm.activeProvider else "",
                activeModel = if (llmOn) payload.llm.model else "",
                providerNames = if (llmOn) payload.llm.providers.map { it.displayName.ifBlank { it.providerId } } else emptyList(),
                includesLlmApiKey = hasLlmKey,
                speechIncluded = speechOn,
                speechEngine = if (speechOn) payload.speech.engine else "",
                includesDoubaoCredentials = hasDoubao,
                interviewPrepIncluded = prepOn,
                targetRole = if (prepOn) payload.interviewPrep.targetRole else "",
                resumeChars = if (prepOn) payload.interviewPrep.resumeText.length else 0,
                includesJobDescription = prepOn && payload.interviewPrep.jobDescription.isNotBlank(),
                includesCustomContext = prepOn && payload.interviewPrep.customContext.isNotBlank(),
            )
        }
    }
}

internal data class ConfigSyncPassphraseEnvelope(
    val v: Int = 1,
    val mode: String = "passphrase",
    val kdf: String = CONFIG_SYNC_KDF,
    val iter: Int = CONFIG_SYNC_PBKDF2_ITERATIONS,
    val salt: String,
    val nonce: String,
    val ct: String,
    val tag: String,
) {
    /** Canonical field order with base64-only values, identical bytes on Android and JVM. */
    fun toJsonString(): String =
        "{\"v\":$v,\"mode\":\"$mode\",\"kdf\":\"$kdf\",\"iter\":$iter,\"salt\":\"$salt\",\"nonce\":\"$nonce\",\"ct\":\"$ct\",\"tag\":\"$tag\"}"

    override fun toString(): String =
        "ConfigSyncPassphraseEnvelope(v=$v, mode=$mode, kdf=$kdf, iter=$iter, ctChars=${ct.length})"
}

internal data class ConfigSyncLanEnvelope(
    val v: Int = 1,
    val mode: String = "lan",
    val nonce: String,
    val ct: String,
    val tag: String,
) {
    fun toJsonString(): String =
        "{\"v\":$v,\"mode\":\"$mode\",\"nonce\":\"$nonce\",\"ct\":\"$ct\",\"tag\":\"$tag\"}"

    override fun toString(): String =
        "ConfigSyncLanEnvelope(v=$v, mode=$mode, ctChars=${ct.length})"
}

internal object ConfigSyncCrypto {
    private val secureRandom = SecureRandom()
    private val base64Encoder: Base64.Encoder = Base64.getEncoder()
    private val base64Decoder: Base64.Decoder = Base64.getDecoder()

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also { secureRandom.nextBytes(it) }

    fun encodeBase64(bytes: ByteArray): String = base64Encoder.encodeToString(bytes)

    fun decodeBase64(value: String): ByteArray = try {
        base64Decoder.decode(value)
    } catch (_: IllegalArgumentException) {
        syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid base64 encoding")
    }

    /** PBKDF2-HMAC-SHA256 over the UTF-8 passphrase bytes, implemented directly for exact interop. */
    fun pbkdf2Sha256(password: ByteArray, salt: ByteArray, iterations: Int, keyLengthBytes: Int): ByteArray {
        require(iterations > 0 && keyLengthBytes > 0 && salt.isNotEmpty()) { "Invalid PBKDF2 parameters" }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val hLen = 32
        val blocks = (keyLengthBytes + hLen - 1) / hLen
        val out = ByteArray(blocks * hLen)
        for (block in 1..blocks) {
            mac.reset()
            mac.update(salt)
            mac.update(byteArrayOf(
                (block ushr 24).toByte(),
                (block ushr 16).toByte(),
                (block ushr 8).toByte(),
                block.toByte(),
            ))
            var u = mac.doFinal()
            val t = u.copyOf()
            for (round in 2..iterations) {
                u = mac.doFinal(u)
                for (index in t.indices) {
                    t[index] = (t[index].toInt() xor u[index].toInt()).toByte()
                }
            }
            System.arraycopy(t, 0, out, (block - 1) * hLen, hLen)
        }
        return out.copyOf(keyLengthBytes)
    }

    fun derivePassphraseKey(
        passphrase: String,
        salt: ByteArray,
        iterations: Int = CONFIG_SYNC_PBKDF2_ITERATIONS,
    ): ByteArray {
        requirePassphrase(passphrase)
        if (salt.size != CONFIG_SYNC_SALT_BYTES) {
            syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid salt length")
        }
        if (iterations != CONFIG_SYNC_PBKDF2_ITERATIONS) {
            syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Unsupported key derivation iterations")
        }
        return pbkdf2Sha256(passphrase.toByteArray(Charsets.UTF_8), salt, iterations, CONFIG_SYNC_KEY_BYTES)
    }

    private fun requirePassphrase(passphrase: String) {
        if (passphrase.length < CONFIG_SYNC_PASSPHRASE_MIN_LENGTH) {
            syncFail(ConfigSyncErrorCode.WEAK_PASSPHRASE, "Passphrase must be at least 4 characters")
        }
    }

    fun encryptPassphrase(
        plaintextJson: String,
        passphrase: String,
        salt: ByteArray = randomBytes(CONFIG_SYNC_SALT_BYTES),
        nonce: ByteArray = randomBytes(CONFIG_SYNC_NONCE_BYTES),
        iterations: Int = CONFIG_SYNC_PBKDF2_ITERATIONS,
    ): String {
        requirePassphrase(passphrase)
        if (salt.size != CONFIG_SYNC_SALT_BYTES) syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid salt length")
        if (nonce.size != CONFIG_SYNC_NONCE_BYTES) syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid nonce length")
        if (iterations != CONFIG_SYNC_PBKDF2_ITERATIONS) {
            syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Unsupported key derivation iterations")
        }
        val key = pbkdf2Sha256(passphrase.toByteArray(Charsets.UTF_8), salt, iterations, CONFIG_SYNC_KEY_BYTES)
        val (ct, tag) = aesGcmEncrypt(
            key = key,
            nonce = nonce,
            aad = CONFIG_SYNC_PASSPHRASE_AAD.toByteArray(Charsets.UTF_8),
            plaintext = plaintextJson.toByteArray(Charsets.UTF_8),
        )
        val envelope = ConfigSyncPassphraseEnvelope(
            iter = iterations,
            salt = encodeBase64(salt),
            nonce = encodeBase64(nonce),
            ct = encodeBase64(ct),
            tag = encodeBase64(tag),
        )
        return CONFIG_SYNC_TEXT_PREFIX + encodeBase64(envelope.toJsonString().toByteArray(Charsets.UTF_8))
    }

    fun decryptPassphrase(text: String, passphrase: String): String {
        requirePassphrase(passphrase)
        val trimmed = text.trim()
        if (!trimmed.startsWith(CONFIG_SYNC_TEXT_PREFIX)) {
            syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid sync text prefix")
        }
        val encoded = trimmed.removePrefix(CONFIG_SYNC_TEXT_PREFIX).filterNot { it.isWhitespace() }
        if (encoded.isEmpty()) syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Empty sync text")
        val envelopeJson = try {
            String(decodeBase64(encoded), Charsets.UTF_8)
        } catch (_: ConfigSyncException) {
            syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid sync text encoding")
        }
        val json = try {
            JSONObject(envelopeJson)
        } catch (_: Exception) {
            syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid sync envelope")
        }
        if (json.optInt("v", -1) != 1) syncFail(ConfigSyncErrorCode.UNSUPPORTED_VERSION, "Unsupported envelope version")
        if (json.optString("mode") != "passphrase") syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid envelope mode")
        if (json.optString("kdf") != CONFIG_SYNC_KDF) syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Unsupported key derivation")
        val iterations = json.optInt("iter", -1)
        if (iterations != CONFIG_SYNC_PBKDF2_ITERATIONS) {
            syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Unsupported key derivation iterations")
        }
        val salt = decodeEnvelopeField(json, "salt", CONFIG_SYNC_SALT_BYTES)
        val nonce = decodeEnvelopeField(json, "nonce", CONFIG_SYNC_NONCE_BYTES)
        val ct = decodeEnvelopeField(json, "ct", -1)
        val tag = decodeEnvelopeField(json, "tag", CONFIG_SYNC_TAG_BYTES)
        val key = pbkdf2Sha256(passphrase.toByteArray(Charsets.UTF_8), salt, iterations, CONFIG_SYNC_KEY_BYTES)
        val plaintext = aesGcmDecrypt(
            key = key,
            nonce = nonce,
            aad = CONFIG_SYNC_PASSPHRASE_AAD.toByteArray(Charsets.UTF_8),
            ct = ct,
            tag = tag,
        )
        return String(plaintext, Charsets.UTF_8)
    }

    fun encryptLanBody(
        plaintextJson: String,
        key: ByteArray,
        code: String,
        nonce: ByteArray = randomBytes(CONFIG_SYNC_NONCE_BYTES),
    ): String {
        if (key.size != CONFIG_SYNC_KEY_BYTES) syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid key length")
        if (nonce.size != CONFIG_SYNC_NONCE_BYTES) syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid nonce length")
        val (ct, tag) = aesGcmEncrypt(
            key = key,
            nonce = nonce,
            aad = lanAad(code),
            plaintext = plaintextJson.toByteArray(Charsets.UTF_8),
        )
        return ConfigSyncLanEnvelope(
            nonce = encodeBase64(nonce),
            ct = encodeBase64(ct),
            tag = encodeBase64(tag),
        ).toJsonString()
    }

    fun decryptLanBody(bodyJson: String, key: ByteArray, code: String): String {
        if (key.size != CONFIG_SYNC_KEY_BYTES) syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid key length")
        val json = try {
            JSONObject(bodyJson)
        } catch (_: Exception) {
            syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid LAN envelope")
        }
        if (json.optInt("v", -1) != 1) syncFail(ConfigSyncErrorCode.UNSUPPORTED_VERSION, "Unsupported envelope version")
        if (json.optString("mode") != "lan") syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid envelope mode")
        val nonce = decodeEnvelopeField(json, "nonce", CONFIG_SYNC_NONCE_BYTES)
        val ct = decodeEnvelopeField(json, "ct", -1)
        val tag = decodeEnvelopeField(json, "tag", CONFIG_SYNC_TAG_BYTES)
        val plaintext = aesGcmDecrypt(
            key = key,
            nonce = nonce,
            aad = lanAad(code),
            ct = ct,
            tag = tag,
        )
        return String(plaintext, Charsets.UTF_8)
    }

    private fun lanAad(code: String): ByteArray = (CONFIG_SYNC_LAN_AAD_PREFIX + code).toByteArray(Charsets.UTF_8)

    private fun decodeEnvelopeField(json: JSONObject, name: String, expectedSize: Int): ByteArray {
        val raw = json.optString(name)
        if (raw.isBlank()) syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Missing envelope field")
        val bytes = try {
            base64Decoder.decode(raw)
        } catch (_: IllegalArgumentException) {
            syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid envelope field encoding")
        }
        if (expectedSize >= 0 && bytes.size != expectedSize) {
            syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid envelope field length")
        }
        if (expectedSize < 0 && bytes.isEmpty()) {
            syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Invalid envelope field length")
        }
        return bytes
    }

    private fun aesGcmEncrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, plaintext: ByteArray): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        val combined = cipher.doFinal(plaintext)
        if (combined.size < CONFIG_SYNC_TAG_BYTES) syncFail(ConfigSyncErrorCode.INVALID_ENVELOPE, "Encryption failed")
        val ct = combined.copyOfRange(0, combined.size - CONFIG_SYNC_TAG_BYTES)
        val tag = combined.copyOfRange(combined.size - CONFIG_SYNC_TAG_BYTES, combined.size)
        return ct to tag
    }

    private fun aesGcmDecrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, ct: ByteArray, tag: ByteArray): ByteArray {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad)
            cipher.doFinal(ct + tag)
        } catch (_: Exception) {
            syncFail(ConfigSyncErrorCode.DECRYPT_FAILED, "Unable to decrypt sync data")
        }
    }
}

internal data class ConfigSyncLanPairing(
    val urls: List<String>,
    val key: ByteArray,
    val code: String,
    val expiresAtEpochSeconds: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ConfigSyncLanPairing) return false
        return urls == other.urls && key.contentEquals(other.key) && code == other.code &&
            expiresAtEpochSeconds == other.expiresAtEpochSeconds
    }

    override fun hashCode(): Int {
        var result = urls.hashCode()
        result = 31 * result + key.contentHashCode()
        result = 31 * result + code.hashCode()
        result = 31 * result + expiresAtEpochSeconds.hashCode()
        return result
    }

    override fun toString(): String =
        "ConfigSyncLanPairing(urls=$urls, key=[REDACTED], code=[REDACTED], expiresAtEpochSeconds=$expiresAtEpochSeconds)"
}

internal enum class ConfigSyncPairingError {
    INVALID_FORMAT,
    UNSUPPORTED_VERSION,
    INVALID_KEY,
    INVALID_CODE,
    INVALID_URL,
    EXPIRED,
}

internal sealed interface ConfigSyncPairingResult {
    data class Success(val pairing: ConfigSyncLanPairing) : ConfigSyncPairingResult
    data class Failure(val error: ConfigSyncPairingError) : ConfigSyncPairingResult
}

/** Parses the desktop QR payload, accepting raw JSON or text with JSON embedded (paste fallback). */
internal fun parseConfigSyncPairing(raw: String, nowEpochSeconds: Long): ConfigSyncPairingResult {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ConfigSyncPairingResult.Failure(ConfigSyncPairingError.INVALID_FORMAT)
    val start = trimmed.indexOf('{')
    val end = trimmed.lastIndexOf('}')
    if (start < 0 || end <= start) return ConfigSyncPairingResult.Failure(ConfigSyncPairingError.INVALID_FORMAT)
    val json = try {
        JSONObject(trimmed.substring(start, end + 1))
    } catch (_: Exception) {
        return ConfigSyncPairingResult.Failure(ConfigSyncPairingError.INVALID_FORMAT)
    }
    val type = json.optString("t")
    if (type.isBlank()) return ConfigSyncPairingResult.Failure(ConfigSyncPairingError.INVALID_FORMAT)
    if (type != CONFIG_SYNC_PROTOCOL_TAG) return ConfigSyncPairingResult.Failure(ConfigSyncPairingError.UNSUPPORTED_VERSION)

    val urls = mutableListOf<String>()
    val urlArray = json.optJSONArray("urls")
    if (urlArray != null) {
        for (index in 0 until minOf(urlArray.length(), CONFIG_SYNC_MAX_LAN_URLS * 2)) {
            val candidate = urlArray.optString(index).trim()
            if (candidate.isNotEmpty() && isValidConfigSyncUrl(candidate)) {
                urls += candidate
                if (urls.size >= CONFIG_SYNC_MAX_LAN_URLS) break
            }
        }
    }
    if (urls.isEmpty()) return ConfigSyncPairingResult.Failure(ConfigSyncPairingError.INVALID_URL)

    val keyRaw = json.optString("k").trim()
    if (keyRaw.isEmpty()) return ConfigSyncPairingResult.Failure(ConfigSyncPairingError.INVALID_KEY)
    val key = try {
        Base64.getUrlDecoder().decode(keyRaw)
    } catch (_: IllegalArgumentException) {
        return ConfigSyncPairingResult.Failure(ConfigSyncPairingError.INVALID_KEY)
    }
    if (key.size != CONFIG_SYNC_KEY_BYTES) return ConfigSyncPairingResult.Failure(ConfigSyncPairingError.INVALID_KEY)

    val code = json.optString("code").trim()
    if (!Regex("^[0-9]{6}$").matches(code)) return ConfigSyncPairingResult.Failure(ConfigSyncPairingError.INVALID_CODE)

    val expiresAt = json.optLong("exp", -1L)
    if (expiresAt <= 0L) return ConfigSyncPairingResult.Failure(ConfigSyncPairingError.INVALID_FORMAT)
    if (nowEpochSeconds >= expiresAt) return ConfigSyncPairingResult.Failure(ConfigSyncPairingError.EXPIRED)

    return ConfigSyncPairingResult.Success(
        ConfigSyncLanPairing(
            urls = urls,
            key = key,
            code = code,
            expiresAtEpochSeconds = expiresAt,
        ),
    )
}

internal fun isValidConfigSyncUrl(raw: String): Boolean {
    val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
    if (scheme != "http" && scheme != "https") return false
    if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return false
    val host = uri.host?.lowercase(Locale.US) ?: return false
    if (!isAllowedConfigSyncHost(host)) return false
    val path = uri.path.orEmpty()
    if (!path.endsWith("/sync")) return false
    val port = uri.port
    if (port != -1 && port !in 1..65535) return false
    return true
}

internal fun isAllowedConfigSyncHost(host: String): Boolean {
    val normalized = host.trim().trim('[', ']').lowercase(Locale.US)
    if (normalized == "localhost") return true
    if (!normalized.contains('.')) return false
    if (!normalized.all { it.isDigit() || it == '.' }) return false
    val parts = normalized.split('.')
    if (parts.size != 4) return false
    val octets = parts.map { it.toIntOrNull() ?: return false }
    if (octets.any { it !in 0..255 }) return false
    return when (octets[0]) {
        10 -> true
        172 -> octets[1] in 16..31
        192 -> octets[1] == 168
        127 -> true
        else -> false
    }
}
