package com.interviewassistant.android

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

internal enum class JomiConnectionState {
    IDLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    AUTH_EXPIRED,
}

internal enum class JomiStatusNotice {
    DISCONNECTED,
    SESSION_ENDED,
    SESSION_ENDED_OFFLINE,
    PAIRING_EXPIRED,
}

internal enum class JomiCommandError {
    NETWORK,
    HTTP,
    INVALID_RESPONSE,
    GENERIC,
}

internal data class JomiPairUiState(
    val connection: JomiConnectionState = JomiConnectionState.IDLE,
    val host: String = "",
    val port: Int = JOMI_PAIR_PORT,
    val conversation: JomiConversationState = JomiConversationState(),
    val answerSubmitting: Boolean = false,
    val answerSubmittedForSequence: Long = 0L,
    val commandInFlight: String? = null,
    val commandError: JomiCommandError? = null,
    val statusNotice: JomiStatusNotice? = null,
) {
    val isActive: Boolean
        get() = connection == JomiConnectionState.CONNECTING ||
            connection == JomiConnectionState.CONNECTED ||
            connection == JomiConnectionState.RECONNECTING

    val canRequestLatestAnswer: Boolean
        get() = connection == JomiConnectionState.CONNECTED &&
            conversation.latestQuestionSequence > 0L &&
            !conversation.isThinking &&
            !answerSubmitting &&
            answerSubmittedForSequence != conversation.latestQuestionSequence &&
            commandInFlight == null

    val latestAnswerSubmitted: Boolean
        get() = conversation.latestQuestionSequence > 0L &&
            answerSubmittedForSequence == conversation.latestQuestionSequence
}

/**
 * In-memory only session controller for the native Jomi LAN pairing screen.
 *
 * Pairing token, packets and answer content stay in memory for the active screen and are
 * dropped on disconnect/auth failure/finish. Polling uses the incremental `after=<sequence>`
 * cursor every 500 ms and transparently retries network failures; HTTP 403 stops retrying and
 * asks the user to scan a fresh QR code.
 */
internal class JomiPairController(
    private val apiFactory: (JomiPairing) -> JomiApi = { JomiPairClient(it) },
    private val pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val rollingLog: JomiPairRollingLog? = null,
) : AutoCloseable {
    private val lock = Any()
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + ioDispatcher)
    private val mutableState = MutableStateFlow(JomiPairUiState())
    val state: StateFlow<JomiPairUiState> = mutableState.asStateFlow()

    private var generation = 0L
    private var disconnectCount = 0
    private var activePairing: JomiPairing? = null
    private var activeApi: JomiApi? = null
    private var pollJob: Job? = null
    private var closed = false

    fun start(pairing: JomiPairing) {
        if (!isValidJomiPairing(pairing)) return
        val api: JomiApi
        val startGeneration: Long
        synchronized(lock) {
            if (closed) return
            stopActiveLocked()
            generation += 1
            startGeneration = generation
            disconnectCount = 0
            activePairing = pairing
            api = apiFactory(pairing)
            activeApi = api
            mutableState.value = JomiPairUiState(
                connection = JomiConnectionState.CONNECTING,
                host = pairing.host,
                port = pairing.port,
            )
            pollJob = scope.launch { pollLoop(startGeneration, api) }
        }
    }

    fun requestLatestAnswer() {
        val api: JomiApi
        val requestGeneration: Long
        val submittedForSequence: Long
        synchronized(lock) {
            if (closed) return
            val current = mutableState.value
            if (!current.canRequestLatestAnswer) return
            api = activeApi ?: return
            requestGeneration = generation
            submittedForSequence = current.conversation.latestQuestionSequence
            mutableState.value = current.copy(
                answerSubmitting = true,
                commandInFlight = COMMAND_ANSWER_LATEST,
                commandError = null,
                statusNotice = null,
            )
        }
        scope.launch {
            val result = runCommand(api, COMMAND_ANSWER_LATEST)
            handleCommandResult(requestGeneration, api, COMMAND_ANSWER_LATEST, result, submittedForSequence)
        }
    }

    fun selectAudioMode(mode: String) {
        if (mode !in AUDIO_MODES) return
        val command = "audio:$mode"
        val api: JomiApi
        val requestGeneration: Long
        synchronized(lock) {
            if (closed) return
            val current = mutableState.value
            if (current.connection != JomiConnectionState.CONNECTED || current.commandInFlight != null) return
            api = activeApi ?: return
            requestGeneration = generation
            mutableState.value = current.copy(
                commandInFlight = command,
                commandError = null,
                statusNotice = null,
            )
        }
        scope.launch {
            val result = runCommand(api, command)
            handleCommandResult(requestGeneration, api, command, result, null)
        }
    }

    /** User-confirmed session end: best-effort POST session:exit, then always disconnect locally. */
    fun endSession() {
        val api: JomiApi
        val endToken: Long
        synchronized(lock) {
            if (closed) return
            val current = mutableState.value
            api = activeApi ?: return
            if (current.connection == JomiConnectionState.IDLE ||
                current.connection == JomiConnectionState.AUTH_EXPIRED ||
                current.commandInFlight == COMMAND_SESSION_EXIT
            ) {
                return
            }
            generation += 1
            endToken = generation
            pollJob?.cancel()
            pollJob = null
            mutableState.value = current.copy(
                commandInFlight = COMMAND_SESSION_EXIT,
                answerSubmitting = false,
                commandError = null,
            )
        }
        scope.launch {
            val result = runCommand(api, COMMAND_SESSION_EXIT)
            synchronized(lock) {
                if (endToken != generation) return@launch
                generation += 1
                stopActiveLocked()
                val endError = when (result) {
                    JomiSendResult.Success -> JomiLogError.NONE
                    JomiSendResult.AuthRejected -> JomiLogError.AUTH
                    is JomiSendResult.Failure -> mapLogError(result.reason)
                }
                recordLogLocked(JomiLogStatus.DISCONNECTED, endError)
                mutableState.value = JomiPairUiState(
                    connection = JomiConnectionState.IDLE,
                    statusNotice = if (result is JomiSendResult.Success) {
                        JomiStatusNotice.SESSION_ENDED
                    } else {
                        JomiStatusNotice.SESSION_ENDED_OFFLINE
                    },
                )
            }
        }
    }

    /** User-initiated local disconnect without sending any network command. */
    fun disconnect() {
        synchronized(lock) {
            if (closed) return
            val current = mutableState.value
            if (activeApi == null && activePairing == null && current.connection == JomiConnectionState.IDLE) return
            generation += 1
            stopActiveLocked()
            recordLogLocked(JomiLogStatus.DISCONNECTED, JomiLogError.NONE)
            mutableState.value = JomiPairUiState(
                connection = JomiConnectionState.IDLE,
                statusNotice = JomiStatusNotice.DISCONNECTED,
            )
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            val wasActive = activeApi != null || activePairing != null || mutableState.value.isActive
            closed = true
            generation += 1
            stopActiveLocked()
            if (wasActive) recordLogLocked(JomiLogStatus.DISCONNECTED, JomiLogError.NONE)
            mutableState.value = JomiPairUiState(connection = JomiConnectionState.IDLE)
        }
        job.cancel()
        scope.cancel()
    }

    private suspend fun pollLoop(loopGeneration: Long, api: JomiApi) {
        while (currentCoroutineContext().isActive) {
            val after = synchronized(lock) {
                if (loopGeneration != generation || activeApi !== api) return
                mutableState.value.conversation.lastSequence
            }
            val result = try {
                api.fetchState(after)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                JomiStateResult.Failure(JomiFailure.Network(JomiTransportErrorKind.IO))
            }
            var stop = false
            synchronized(lock) {
                if (loopGeneration != generation || activeApi !== api) return
                when (result) {
                    is JomiStateResult.Success -> {
                        val current = mutableState.value
                        mutableState.value = current.copy(
                            connection = JomiConnectionState.CONNECTED,
                            conversation = reduceJomiConversation(current.conversation, result.snapshot),
                        )
                        recordLogLocked(JomiLogStatus.OK, JomiLogError.NONE)
                    }
                    JomiStateResult.AuthRejected -> {
                        expireAuthLocked(loopGeneration)
                        stop = true
                    }
                    is JomiStateResult.Failure -> {
                        val current = mutableState.value
                        if (current.connection == JomiConnectionState.CONNECTED) {
                            disconnectCount += 1
                        }
                        mutableState.value = current.copy(connection = JomiConnectionState.RECONNECTING)
                        recordLogLocked(JomiLogStatus.RECONNECTING, mapLogError(result.reason))
                    }
                }
            }
            if (stop) return
            delay(pollIntervalMs)
        }
    }

    private fun expireAuthLocked(ownerGeneration: Long) {
        if (ownerGeneration != generation) return
        val lastSequence = mutableState.value.conversation.lastSequence
        generation += 1
        stopActiveLocked()
        mutableState.value = JomiPairUiState(
            connection = JomiConnectionState.AUTH_EXPIRED,
            statusNotice = JomiStatusNotice.PAIRING_EXPIRED,
        )
        recordLogLocked(JomiLogStatus.AUTH_REJECTED, JomiLogError.AUTH, lastSequence)
    }

    private fun handleCommandResult(
        ownerGeneration: Long,
        api: JomiApi,
        command: String,
        result: JomiSendResult,
        submittedForSequence: Long?,
    ) {
        synchronized(lock) {
            if (ownerGeneration != generation || activeApi !== api) return
            val current = mutableState.value
            when (result) {
                JomiSendResult.Success -> {
                    var next = current.copy(
                        answerSubmitting = false,
                        commandInFlight = null,
                        commandError = null,
                    )
                    if (command == COMMAND_ANSWER_LATEST && submittedForSequence != null) {
                        next = next.copy(answerSubmittedForSequence = submittedForSequence)
                    }
                    mutableState.value = next
                }
                JomiSendResult.AuthRejected -> expireAuthLocked(ownerGeneration)
                is JomiSendResult.Failure -> {
                    mutableState.value = current.copy(
                        answerSubmitting = false,
                        commandInFlight = null,
                        commandError = mapCommandError(result.reason),
                    )
                    recordLogLocked(JomiLogStatus.COMMAND_FAILED, mapLogError(result.reason))
                }
            }
        }
    }

    private fun runCommand(api: JomiApi, command: String): JomiSendResult = try {
        api.sendCommand(command)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        JomiSendResult.Failure(JomiFailure.Network(JomiTransportErrorKind.IO))
    }

    private fun mapCommandError(reason: JomiFailure): JomiCommandError = when (reason) {
        is JomiFailure.Network, JomiFailure.InvalidEndpoint -> JomiCommandError.NETWORK
        is JomiFailure.Http -> JomiCommandError.HTTP
        JomiFailure.InvalidResponse -> JomiCommandError.INVALID_RESPONSE
        JomiFailure.InvalidCommand -> JomiCommandError.GENERIC
    }

    private fun mapLogError(reason: JomiFailure): JomiLogError = when (reason) {
        is JomiFailure.Network -> when (reason.kind) {
            JomiTransportErrorKind.TIMEOUT -> JomiLogError.TIMEOUT
            JomiTransportErrorKind.IO -> JomiLogError.IO
            JomiTransportErrorKind.TLS -> JomiLogError.TLS
            JomiTransportErrorKind.INVALID_ENDPOINT -> JomiLogError.INVALID_ENDPOINT
        }
        is JomiFailure.Http -> JomiLogError.HTTP
        JomiFailure.InvalidResponse -> JomiLogError.INVALID_RESPONSE
        JomiFailure.InvalidEndpoint -> JomiLogError.INVALID_ENDPOINT
        JomiFailure.InvalidCommand -> JomiLogError.INVALID_COMMAND
    }

    private fun recordLogLocked(
        status: JomiLogStatus,
        error: JomiLogError,
        sequence: Long = mutableState.value.conversation.lastSequence,
    ) {
        val log = rollingLog ?: return
        log.record(
            status = status,
            sequence = sequence,
            disconnectCount = disconnectCount,
            errorType = error,
        )
    }

    private fun stopActiveLocked() {
        pollJob?.cancel()
        pollJob = null
        activeApi?.let { api -> runCatching { api.close() } }
        activeApi = null
        activePairing = null
    }

    companion object {
        const val DEFAULT_POLL_INTERVAL_MS = 500L
        const val COMMAND_ANSWER_LATEST = "answer:latest"
        const val COMMAND_SESSION_EXIT = "session:exit"
        private val AUDIO_MODES = setOf("microphone", "system", "mute")
    }
}

internal class JomiPairViewModel(application: Application) : AndroidViewModel(application) {
    val controller = JomiPairController(
        rollingLog = JomiPairRollingLog(
            directory = File(application.noBackupFilesDir, "jomi_pair_logs"),
        ),
    )

    override fun onCleared() {
        controller.close()
    }
}
