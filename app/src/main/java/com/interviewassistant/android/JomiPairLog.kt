package com.interviewassistant.android

import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Receive/connection outcome recorded in the local diagnostic log. */
internal enum class JomiLogStatus {
    OK,
    RECONNECTING,
    AUTH_REJECTED,
    DISCONNECTED,
    COMMAND_FAILED,
}

/** Coarse error classification; raw exception messages and server details are never logged. */
internal enum class JomiLogError {
    NONE,
    TIMEOUT,
    IO,
    TLS,
    HTTP,
    INVALID_RESPONSE,
    INVALID_ENDPOINT,
    INVALID_COMMAND,
    AUTH,
}

/**
 * Local, app-private, bounded rolling diagnostic log for the Jomi pairing session.
 *
 * Privacy boundary: each line is built exclusively from a timestamp, a fixed status enum, a
 * non-negative sequence number, a non-negative disconnect counter and a fixed error enum.
 * Question/answer/notice content, host/address/port, token, certificate fingerprint, headers,
 * command payloads and raw exception text are structurally impossible to record.
 *
 * Retention is bounded by both age ([retentionMs]) and size ([maxFileBytes] x [maxFiles]).
 * Write failures are swallowed so diagnostics can never break pairing or polling.
 */
internal class JomiPairRollingLog(
    private val directory: File,
    private val maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
    private val maxFiles: Int = DEFAULT_MAX_FILES,
    private val retentionMs: Long = DEFAULT_RETENTION_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()

    fun record(
        status: JomiLogStatus,
        sequence: Long,
        disconnectCount: Int,
        errorType: JomiLogError,
    ) {
        val now = clock().coerceAtLeast(0L)
        val safeSequence = sequence.coerceAtLeast(0L)
        val safeDisconnectCount = disconnectCount.coerceAtLeast(0)
        val line = "ts=${TIMESTAMP_FORMAT.format(Instant.ofEpochMilli(now))} " +
            "status=${status.name} seq=$safeSequence " +
            "disconnectCount=$safeDisconnectCount error=${errorType.name}\n"
        val bytes = line.toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            try {
                if (!directory.exists()) directory.mkdirs()
                pruneExpiredLocked(now)
                val current = File(directory, CURRENT_FILE_NAME)
                if (current.exists() && current.length() + bytes.size > maxFileBytes.coerceAtLeast(1L)) {
                    rotateLocked(current)
                }
                val target = File(directory, CURRENT_FILE_NAME)
                FileOutputStream(target, true).use { output ->
                    output.write(bytes)
                    output.flush()
                }
                target.setLastModified(now)
            } catch (_: Exception) {
                // Diagnostics are best-effort and must never affect pairing or polling.
            }
        }
    }

    private fun pruneExpiredLocked(now: Long) {
        val cutoff = now - retentionMs.coerceAtLeast(1L)
        val files = directory.listFiles { file ->
            file.isFile && (file.name == CURRENT_FILE_NAME || ROTATED_NAME_PATTERN.matches(file.name))
        } ?: return
        for (file in files) {
            val modified = file.lastModified()
            if (modified > 0L && modified < cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    private fun rotateLocked(current: File) {
        val keep = maxFiles.coerceAtLeast(1)
        if (keep <= 1) {
            runCatching { current.delete() }
            return
        }
        val oldest = rotatedFile(keep - 1)
        runCatching { if (oldest.exists()) oldest.delete() }
        for (index in keep - 2 downTo 1) {
            val source = rotatedFile(index)
            if (source.exists()) {
                val target = rotatedFile(index + 1)
                runCatching { if (target.exists()) target.delete() }
                moveOrCopy(source, target)
            }
        }
        val first = rotatedFile(1)
        runCatching { if (first.exists()) first.delete() }
        moveOrCopy(current, first)
    }

    private fun moveOrCopy(source: File, target: File) {
        if (source.renameTo(target)) return
        runCatching {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
    }

    private fun rotatedFile(index: Int): File = File(directory, "jomi-pair.$index.log")

    companion object {
        const val CURRENT_FILE_NAME = "jomi-pair.log"
        const val DEFAULT_MAX_FILE_BYTES = 64L * 1024L
        const val DEFAULT_MAX_FILES = 3
        const val DEFAULT_RETENTION_MS = 7L * 24L * 60L * 60L * 1000L
        private val ROTATED_NAME_PATTERN = Regex("^jomi-pair\\.[0-9]+\\.log$")
        private val TIMESTAMP_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    }
}
