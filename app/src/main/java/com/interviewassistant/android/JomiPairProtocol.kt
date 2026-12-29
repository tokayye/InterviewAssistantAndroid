package com.interviewassistant.android

import org.json.JSONObject

internal const val JOMI_PAIR_PORT = 10001
internal const val JOMI_PAIR_TOKEN_LENGTH = 64
internal const val JOMI_PAIR_FINGERPRINT_LENGTH = 64
internal const val JOMI_STATE_PATH = "/api/state"
internal const val JOMI_SEND_PATH = "/api/send"

internal val JOMI_ALLOWED_COMMANDS = setOf(
    "answer:latest",
    "audio:microphone",
    "audio:system",
    "audio:mute",
    "session:exit",
)

internal data class JomiPairing(
    val host: String,
    val port: Int,
    val token: String,
    /** Lowercase hex SHA-256 of the desktop session's self-signed leaf certificate DER bytes. */
    val fingerprintSha256: String,
) {
    val fp: String get() = fingerprintSha256
    val fingerprint: String get() = fingerprintSha256

    override fun toString(): String =
        "JomiPairing(host=$host, port=$port, token=[REDACTED], fp=[REDACTED])"
}

internal enum class JomiPairingError {
    INVALID_FORMAT,
    INVALID_HOST,
    INVALID_PORT,
    INVALID_TOKEN,
    INVALID_FINGERPRINT,
}

internal sealed interface JomiPairingResult {
    data class Success(val pairing: JomiPairing) : JomiPairingResult
    data class Failure(val reason: JomiPairingError) : JomiPairingResult
}

/**
 * Parses the desktop pairing QR payload:
 * `jomi://pair?host=192.168.1.2&port=10001&token=<64 lowercase hex>&fp=<64 lowercase hex>`.
 *
 * Only RFC1918 private IPv4 literals, port 10001, a 64-char lowercase hex bearer token and the
 * 64-char lowercase hex SHA-256 fingerprint of the desktop session's leaf certificate DER are
 * accepted. Legacy QR codes without `fp`, hostnames, loopback, link-local, public addresses,
 * IPv6, non-canonical octets, extra/duplicate keys and encoded fragments are rejected. Nothing is
 * logged or persisted.
 */
internal fun parseJomiPairing(raw: String): JomiPairingResult {
    val trimmed = raw.trim()
    if (trimmed.length <= JOMI_PAIR_PREFIX.length || !trimmed.startsWith(JOMI_PAIR_PREFIX)) {
        return JomiPairingResult.Failure(JomiPairingError.INVALID_FORMAT)
    }
    if (trimmed.any { it.code < 0x21 || it.code > 0x7E }) {
        return JomiPairingResult.Failure(JomiPairingError.INVALID_FORMAT)
    }
    val query = trimmed.substring(JOMI_PAIR_PREFIX.length)
    if (query.isEmpty()) return JomiPairingResult.Failure(JomiPairingError.INVALID_FORMAT)

    val values = HashMap<String, String>()
    for (part in query.split('&')) {
        if (part.isEmpty()) return JomiPairingResult.Failure(JomiPairingError.INVALID_FORMAT)
        val separator = part.indexOf('=')
        if (separator <= 0 || separator == part.length - 1) {
            return JomiPairingResult.Failure(JomiPairingError.INVALID_FORMAT)
        }
        val key = part.substring(0, separator)
        val value = part.substring(separator + 1)
        if (key !in JOMI_PAIR_KEYS || values.containsKey(key)) {
            return JomiPairingResult.Failure(JomiPairingError.INVALID_FORMAT)
        }
        values[key] = value
    }
    if (values.size != JOMI_PAIR_KEYS.size) {
        return JomiPairingResult.Failure(JomiPairingError.INVALID_FORMAT)
    }

    val host = values["host"].orEmpty()
    if (!isPrivateIpv4Literal(host)) {
        return JomiPairingResult.Failure(JomiPairingError.INVALID_HOST)
    }
    if (values["port"] != JOMI_PAIR_PORT.toString()) {
        return JomiPairingResult.Failure(JomiPairingError.INVALID_PORT)
    }
    val token = values["token"].orEmpty()
    if (!isValidJomiToken(token)) {
        return JomiPairingResult.Failure(JomiPairingError.INVALID_TOKEN)
    }
    val fingerprint = values[JOMI_PAIR_FINGERPRINT_KEY].orEmpty()
    if (!isValidJomiFingerprint(fingerprint)) {
        return JomiPairingResult.Failure(JomiPairingError.INVALID_FINGERPRINT)
    }
    return JomiPairingResult.Success(
        JomiPairing(
            host = host,
            port = JOMI_PAIR_PORT,
            token = token,
            fingerprintSha256 = fingerprint,
        ),
    )
}

private const val JOMI_PAIR_PREFIX = "jomi://pair?"
private const val JOMI_PAIR_FINGERPRINT_KEY = "fp"
private val JOMI_PAIR_KEYS = setOf("host", "port", "token", JOMI_PAIR_FINGERPRINT_KEY)
private val JOMI_TOKEN_PATTERN = Regex("^[0-9a-f]{$JOMI_PAIR_TOKEN_LENGTH}$")
private val JOMI_FINGERPRINT_PATTERN = Regex("^[0-9a-f]{$JOMI_PAIR_FINGERPRINT_LENGTH}$")

internal fun isValidJomiToken(token: String): Boolean = JOMI_TOKEN_PATTERN.matches(token)

internal fun isValidJomiFingerprint(fingerprint: String): Boolean = JOMI_FINGERPRINT_PATTERN.matches(fingerprint)

/** Strict dotted-decimal IPv4 literal parser. Returns null for hostnames, shorthand and leading zeros. */
internal fun parseStrictIpv4Literal(host: String): ByteArray? {
    val parts = host.split('.')
    if (parts.size != 4) return null
    val bytes = ByteArray(4)
    for ((index, part) in parts.withIndex()) {
        if (part.isEmpty() || part.length > 3) return null
        if (!part.all { it in '0'..'9' }) return null
        if (part.length > 1 && part[0] == '0') return null
        val value = part.toIntOrNull() ?: return null
        if (value !in 0..255) return null
        bytes[index] = value.toByte()
    }
    return bytes
}

internal fun isPrivateIpv4Literal(host: String): Boolean {
    val bytes = parseStrictIpv4Literal(host) ?: return false
    val first = bytes[0].toInt() and 0xFF
    val second = bytes[1].toInt() and 0xFF
    return first == 10 ||
        (first == 172 && second in 16..31) ||
        (first == 192 && second == 168)
}

internal fun isValidJomiPairing(pairing: JomiPairing): Boolean =
    pairing.port == JOMI_PAIR_PORT &&
        isPrivateIpv4Literal(pairing.host) &&
        isValidJomiToken(pairing.token) &&
        isValidJomiFingerprint(pairing.fingerprintSha256)

internal fun isAllowedJomiCommand(command: String): Boolean = command in JOMI_ALLOWED_COMMANDS

internal enum class JomiTranslationStatus {
    NONE,
    LOADING,
    READY,
    FAILED,
    DISABLED,
}

private fun parseJomiTranslationStatus(raw: String?): JomiTranslationStatus? =
    when (raw?.trim()?.lowercase()) {
        null, "" -> null
        "none", "idle" -> JomiTranslationStatus.NONE
        "loading", "pending", "translating" -> JomiTranslationStatus.LOADING
        "ready", "done" -> JomiTranslationStatus.READY
        "failed", "error" -> JomiTranslationStatus.FAILED
        "disabled", "closed", "off" -> JomiTranslationStatus.DISABLED
        else -> null
    }

internal data class JomiPacket(
    val sequence: Long,
    val kind: String,
    val text: String = "",
    val question: String = "",
    val questionTranslation: String = "",
    val isThinking: Boolean? = null,
    val audioMode: String? = null,
    val questionTranslationState: String? = null,
    val answerTranslationState: String? = null,
    val translationState: String? = null,
    val translationEnabled: Boolean? = null,
) {
    override fun toString(): String =
        "JomiPacket(sequence=$sequence, kind=$kind, text=[REDACTED], question=[REDACTED], " +
            "questionTranslation=[REDACTED], isThinking=$isThinking, audioMode=$audioMode, " +
            "questionTranslationState=$questionTranslationState, " +
            "answerTranslationState=$answerTranslationState, translationState=$translationState, " +
            "translationEnabled=$translationEnabled)"
}

internal data class JomiStateSnapshot(
    val packets: List<JomiPacket>,
    val hostBoardOpen: Boolean,
) {
    override fun toString(): String =
        "JomiStateSnapshot(packets=[${packets.size} redacted], hostBoardOpen=$hostBoardOpen)"
}

internal fun parseJomiStateSnapshot(body: String): JomiStateSnapshot? {
    return try {
        val root = JSONObject(body)
        val array = root.optJSONArray("packets") ?: return null
        val packets = ArrayList<JomiPacket>(array.length())
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: return null
            val sequenceValue = obj.opt("sequence") as? Number ?: return null
            val sequence = sequenceValue.toLong()
            if (sequence < 0L) return null
            val kind = readOptionalString(obj, "kind")
            if (kind.isBlank()) return null
            val isThinking = readOptionalBoolean(obj, "isThinking")
            val audioMode = readOptionalString(obj, "audioMode")
            packets += JomiPacket(
                sequence = sequence,
                kind = kind,
                text = readOptionalString(obj, "text"),
                question = readOptionalString(obj, "question"),
                questionTranslation = readOptionalString(obj, "questionTranslation"),
                isThinking = isThinking,
                audioMode = audioMode.takeIf { it.isNotEmpty() },
                questionTranslationState = readOptionalString(obj, "questionTranslationState").takeIf { it.isNotEmpty() },
                answerTranslationState = readOptionalString(obj, "answerTranslationState").takeIf { it.isNotEmpty() },
                translationState = readOptionalString(obj, "translationState").takeIf { it.isNotEmpty() },
                translationEnabled = readOptionalBoolean(obj, "translationEnabled"),
            )
        }
        val hostBoardOpen = readOptionalBoolean(root, "hostBoardOpen") ?: false
        JomiStateSnapshot(packets = packets, hostBoardOpen = hostBoardOpen)
    } catch (_: Exception) {
        null
    }
}

private class InvalidJomiField : Exception()

private fun readOptionalString(obj: JSONObject, name: String): String {
    if (!obj.has(name) || obj.isNull(name)) return ""
    return obj.opt(name) as? String ?: throw InvalidJomiField()
}

private fun readOptionalBoolean(obj: JSONObject, name: String): Boolean? {
    if (!obj.has(name) || obj.isNull(name)) return null
    return obj.opt(name) as? Boolean ?: throw InvalidJomiField()
}

internal data class JomiConversationState(
    val hostBoardOpen: Boolean = false,
    val preview: String = "",
    val question: String = "",
    val questionTranslation: String = "",
    val questionTranslationStatus: JomiTranslationStatus = JomiTranslationStatus.NONE,
    val answer: String = "",
    val answerTranslation: String = "",
    val answerTranslationStatus: JomiTranslationStatus = JomiTranslationStatus.NONE,
    val audioMode: String = "",
    val isThinking: Boolean = false,
    val notice: String = "",
    val lastSequence: Long = 0L,
    val latestQuestionSequence: Long = 0L,
) {
    override fun toString(): String =
        "JomiConversationState(hostBoardOpen=$hostBoardOpen, preview=[REDACTED], question=[REDACTED], " +
            "questionTranslation=[REDACTED], questionTranslationStatus=$questionTranslationStatus, " +
            "answer=[REDACTED], answerTranslation=[REDACTED], answerTranslationStatus=$answerTranslationStatus, " +
            "audioMode=$audioMode, isThinking=$isThinking, notice=[REDACTED], " +
            "lastSequence=$lastSequence, latestQuestionSequence=$latestQuestionSequence)"
}

private fun resolveJomiTranslationStatus(
    explicit: String?,
    text: String,
    translationEnabled: Boolean?,
    defaultWhenEnabled: JomiTranslationStatus = JomiTranslationStatus.LOADING,
): JomiTranslationStatus {
    if (text.isNotBlank()) return JomiTranslationStatus.READY
    parseJomiTranslationStatus(explicit)?.let { return it }
    return when (translationEnabled) {
        false -> JomiTranslationStatus.DISABLED
        true -> defaultWhenEnabled
        null -> JomiTranslationStatus.NONE
    }
}

/**
 * Pure incremental reducer for GET /api/state responses. Packets are applied in ascending
 * sequence order and already-seen sequences are ignored, so repeating `after=<last>` is safe.
 */
internal fun reduceJomiConversation(
    previous: JomiConversationState,
    snapshot: JomiStateSnapshot,
): JomiConversationState {
    var state = previous.copy(hostBoardOpen = snapshot.hostBoardOpen)
    for (packet in snapshot.packets.sortedBy { it.sequence }) {
        if (packet.sequence <= state.lastSequence) continue
        var next = state.copy(lastSequence = packet.sequence)
        if (packet.isThinking != null) next = next.copy(isThinking = packet.isThinking)
        if (packet.audioMode != null) next = next.copy(audioMode = packet.audioMode)
        next = when (packet.kind) {
            "question" -> {
                val question = packet.text.ifBlank { packet.question }
                val questionTranslationStatus = resolveJomiTranslationStatus(
                    explicit = packet.questionTranslationState ?: packet.translationState,
                    text = packet.questionTranslation,
                    translationEnabled = packet.translationEnabled,
                )
                next.copy(
                    question = question,
                    questionTranslation = packet.questionTranslation,
                    questionTranslationStatus = if (question.isBlank()) {
                        JomiTranslationStatus.NONE
                    } else {
                        questionTranslationStatus
                    },
                    answer = "",
                    answerTranslation = "",
                    answerTranslationStatus = JomiTranslationStatus.NONE,
                    latestQuestionSequence = packet.sequence,
                )
            }
            "answer" -> {
                val answer = packet.text
                val answerTranslationStatus = resolveJomiTranslationStatus(
                    explicit = packet.answerTranslationState ?: packet.translationState,
                    text = next.answerTranslation,
                    translationEnabled = packet.translationEnabled,
                    defaultWhenEnabled = JomiTranslationStatus.LOADING,
                )
                next.copy(
                    answer = answer,
                    answerTranslationStatus = if (answer.isBlank()) {
                        JomiTranslationStatus.NONE
                    } else {
                        answerTranslationStatus
                    },
                )
            }
            "translation" -> {
                val text = packet.questionTranslation.ifBlank { packet.text }
                val status = resolveJomiTranslationStatus(
                    explicit = packet.questionTranslationState ?: packet.translationState,
                    text = text,
                    translationEnabled = packet.translationEnabled,
                    defaultWhenEnabled = JomiTranslationStatus.LOADING,
                )
                next.copy(
                    questionTranslation = text,
                    questionTranslationStatus = if (next.question.isBlank() && text.isBlank()) {
                        JomiTranslationStatus.NONE
                    } else {
                        status
                    },
                )
            }
            "answerTranslation" -> {
                val text = packet.text
                val status = resolveJomiTranslationStatus(
                    explicit = packet.answerTranslationState ?: packet.translationState,
                    text = text,
                    translationEnabled = packet.translationEnabled,
                    defaultWhenEnabled = JomiTranslationStatus.LOADING,
                )
                next.copy(
                    answerTranslation = text,
                    answerTranslationStatus = if (next.answer.isBlank() && text.isBlank()) {
                        JomiTranslationStatus.NONE
                    } else {
                        status
                    },
                )
            }
            "preview" -> next.copy(
                preview = packet.text,
                latestQuestionSequence = packet.sequence,
            )
            "notice" -> next.copy(notice = packet.text)
            "state" -> {
                var updated = next
                val questionExplicit = packet.questionTranslationState ?: packet.translationState
                if (questionExplicit != null) {
                    parseJomiTranslationStatus(questionExplicit)?.let { status ->
                        updated = updated.copy(
                            questionTranslationStatus = if (updated.questionTranslation.isNotBlank()) {
                                JomiTranslationStatus.READY
                            } else if (updated.question.isBlank()) {
                                JomiTranslationStatus.NONE
                            } else {
                                status
                            },
                        )
                    }
                }
                val answerExplicit = packet.answerTranslationState ?: packet.translationState
                if (answerExplicit != null) {
                    parseJomiTranslationStatus(answerExplicit)?.let { status ->
                        updated = updated.copy(
                            answerTranslationStatus = if (updated.answerTranslation.isNotBlank()) {
                                JomiTranslationStatus.READY
                            } else if (updated.answer.isBlank()) {
                                JomiTranslationStatus.NONE
                            } else {
                                status
                            },
                        )
                    }
                }
                if (packet.translationEnabled == false) {
                    updated = updated.copy(
                        questionTranslationStatus = if (updated.questionTranslation.isNotBlank()) {
                            JomiTranslationStatus.READY
                        } else if (updated.question.isBlank()) {
                            JomiTranslationStatus.NONE
                        } else {
                            JomiTranslationStatus.DISABLED
                        },
                        answerTranslationStatus = if (updated.answerTranslation.isNotBlank()) {
                            JomiTranslationStatus.READY
                        } else if (updated.answer.isBlank()) {
                            JomiTranslationStatus.NONE
                        } else {
                            JomiTranslationStatus.DISABLED
                        },
                    )
                } else if (packet.translationEnabled == true) {
                    if (updated.questionTranslationStatus == JomiTranslationStatus.DISABLED) {
                        updated = updated.copy(
                            questionTranslationStatus = if (updated.question.isBlank()) {
                                JomiTranslationStatus.NONE
                            } else {
                                JomiTranslationStatus.LOADING
                            },
                        )
                    }
                    if (updated.answerTranslationStatus == JomiTranslationStatus.DISABLED) {
                        updated = updated.copy(
                            answerTranslationStatus = if (updated.answer.isBlank()) {
                                JomiTranslationStatus.NONE
                            } else {
                                JomiTranslationStatus.LOADING
                            },
                        )
                    }
                }
                updated
            }
            else -> next
        }
        state = next
    }
    return state
}
