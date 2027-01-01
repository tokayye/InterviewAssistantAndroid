package com.interviewassistant.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class OverlayState(
    val enabled: Boolean = false,
    val collapsed: Boolean = false,
    val error: String? = null,
    val answerUpdatesPaused: Boolean = false,
    val hasPendingAnswer: Boolean = false,
    /** Unread new-answer count accumulated while answer updates are paused. */
    val pendingAnswerCount: Int = 0,
)

internal data class OverlayActionCallbacks(
    val show: () -> Unit = {},
    val hide: () -> Unit = {},
    val stop: () -> Unit = {},
    val stopGeneration: () -> Unit = {},
    val stopAssist: () -> Unit = {},
    val immediateAnswer: () -> Unit = {},
    val toggleLocalMic: () -> Unit = {},
    val refreshLocale: () -> Unit = {},
)

/** Pure production action routing shared by OverlayService and JVM wiring tests. */
internal object OverlayActionRouter {
    fun dispatch(action: String?, callbacks: OverlayActionCallbacks): Boolean = when (action) {
        OverlayService.ACTION_SHOW -> { callbacks.show(); true }
        OverlayService.ACTION_HIDE -> { callbacks.hide(); true }
        OverlayService.ACTION_STOP -> { callbacks.stop(); true }
        OverlayService.ACTION_STOP_GENERATION -> { callbacks.stopGeneration(); true }
        OverlayService.ACTION_STOP_ASSIST -> { callbacks.stopAssist(); true }
        OverlayService.ACTION_IMMEDIATE_ANSWER -> { callbacks.immediateAnswer(); true }
        OverlayService.ACTION_TOGGLE_LOCAL_MIC -> { callbacks.toggleLocalMic(); true }
        OverlayService.ACTION_REFRESH_LOCALE -> { callbacks.refreshLocale(); true }
        else -> false
    }
}

/** Content-free change key so live-transcript and mic-status updates reach the overlay panel. */
internal fun overlayContentKey(
    question: String,
    questionTranslation: String,
    answer: String,
    answerChinese: String,
    translationStatus: String,
    effectiveLanguage: String,
    generating: Boolean,
    status: String,
    offlinePreview: Boolean,
    questionId: Long? = null,
    revision: Int = 1,
    oralStatus: String = "",
    rawQuestion: String = "",
    needsDetail: String = "",
    answerShort: String = "",
    answerShortChinese: String = "",
    showFullAnswer: Boolean = false,
    transcriptLine: String = "",
    transcriptFinal: Boolean = false,
    localMicConsent: Boolean = false,
    localMicActive: Boolean = false,
    localMicStatus: String = "",
    questionTranslationStatus: String = "",
    answerTranslationError: String = "",
    translationRetryMessage: String = "",
    translationRetryBlocked: Boolean = false,
    localAnswerHighlights: String = "",
    answerEarlyWarning: Boolean = false,
): String = listOf(
    question,
    questionTranslation,
    answer,
    answerChinese,
    translationStatus,
    effectiveLanguage,
    generating,
    status,
    offlinePreview,
    questionId,
    revision,
    oralStatus,
    rawQuestion,
    needsDetail,
    answerShort,
    answerShortChinese,
    showFullAnswer,
    transcriptLine,
    transcriptFinal,
    localMicConsent,
    localMicActive,
    localMicStatus,
    questionTranslationStatus,
    answerTranslationError,
    translationRetryMessage,
    translationRetryBlocked,
    localAnswerHighlights,
    answerEarlyWarning,
).joinToString("\u0000")

class OverlayService : Service() {
    private var overlayWindow: OverlayWindowManager? = null
    private val scope = MainScope()
    private var viewState = OverlayViewState()
    private var latestPlan: OverlayViewPlan? = null
    private var captureSilenceWarning = false
    private var captureDisconnected = false
    private val answerUpdatesPaused: Boolean get() = viewState.paused
    private val hasPendingAnswer: Boolean get() = viewState.pending
    private val pendingAnswerCount: Int get() = viewState.pendingCount
    private var latestState: InterviewState? = null

    private fun logOverlayEvent(event: OverlayLogEvent, plan: OverlayViewPlan? = latestPlan) {
        if (!BuildConfig.DEBUG) return
        val state = plan?.viewState ?: viewState
        val snapshot = OverlayLogState(
            paused = state.paused,
            pendingCount = state.pendingCount,
            hasNewQuestion = overlayWindow?.hasNewQuestionForLog() == true,
            historyCount = plan?.liveRowsState?.history?.size ?: 0,
            historyIndex = plan?.historyIndex,
            selectedHistoryTurnId = state.selectedHistoryTurnId,
            liveQuestionId = plan?.liveRowsState?.activeQuestionId,
        )
        android.util.Log.d("InterviewOverlay", snapshot.toLogLine(event))
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        scope.launch { interviewSession.state.collect(::updateContent) }
        scope.launch {
            PlaybackCaptureService.state.collect { capture ->
                val warning = capture.running && capture.silenceWarning
                val disconnected = capture.captureDisconnected
                if (warning != captureSilenceWarning || disconnected != captureDisconnected) {
                    captureSilenceWarning = warning
                    captureDisconnected = disconnected
                    latestPlan?.let { plan ->
                        overlayWindow?.updateContent(withCaptureStatus(contentForPlan(plan)))
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val handled = OverlayActionRouter.dispatch(
            action,
            OverlayActionCallbacks(
                show = ::showOverlay,
                hide = ::hideOverlay,
                stop = { stopOverlay() },
                stopGeneration = ::stopAnswerGeneration,
                stopAssist = ::stopAssist,
                immediateAnswer = ::triggerImmediateAnswer,
                toggleLocalMic = ::toggleLocalMic,
                refreshLocale = ::refreshLocale,
            ),
        )
        if (!handled) {
            when (action) {
                ACTION_UPDATE -> {
                    val updatedAnswer = intent.getStringExtra("answer").orEmpty()
                    updateContent(interviewSession.state.value.copy(
                        activeQuestion = intent.getStringExtra("question").orEmpty(),
                        answer = updatedAnswer,
                        answerShort = updatedAnswer,
                        showFullAnswer = false,
                        generating = intent.getBooleanExtra("generating", false),
                    ), intent.getStringExtra("status").orEmpty())
                }
                else -> stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun showOverlay() {
        runCatching {
            startForeground(OVERLAY_NOTIFICATION_ID, overlayNotification())
            val window = overlayWindow ?: OverlayWindowManager(this, ::refreshLocale, ::toggleFullAnswer).apply {
                onCloseCallback = { stopOverlay() }
                onPauseCallback = {
                    logOverlayEvent(OverlayLogEvent.CLICK_PAUSE_CONTROL)
                    toggleAnswerUpdates()
                }
                onStopGenerationCallback = ::stopAnswerGeneration
                onStopAssistCallback = ::stopAssist
                onImmediateAnswerCallback = ::triggerImmediateAnswer
                onToggleLocalMicCallback = ::toggleLocalMic
                onRetryTranslationCallback = ::retryTranslation
                onHistoryPreviousCallback = {
                    logOverlayEvent(OverlayLogEvent.CLICK_HISTORY_PREV)
                    showPreviousHistoryTurn()
                }
                onHistoryNextCallback = {
                    logOverlayEvent(OverlayLogEvent.CLICK_HISTORY_NEXT)
                    showNextHistoryTurn()
                }
                onHistoryLatestCallback = {
                    logOverlayEvent(OverlayLogEvent.CLICK_HISTORY_LATEST)
                    showLiveTurn()
                }
                onOverlayLogEvent = { event -> logOverlayEvent(event) }
            }
            window.show()
            overlayWindow = window
            window.setAnswerUpdatesPaused(answerUpdatesPaused, hasPendingAnswer, pendingAnswerCount)
            overlayState.value = OverlayState(enabled = true)
            updateContent(interviewSession.state.value)
        }.onFailure {
            stopOverlay(getString(R.string.overlay_error_show_failed))
        }
    }

    private fun updateContent(state: InterviewState, status: String = state.answerStatus) {
        latestState = state
        applyPlan(OverlayViewPlanner.planUpdate(viewState, state, status))
        publishOverlayState()
    }

    private fun retryBlockForPlan(plan: OverlayViewPlan): Pair<Boolean, String> {
        if (plan.historyTurn != null) {
            return if (!plan.retryGate.allowed) {
                true to getString(R.string.bil_translation_retry_stale_paused)
            } else {
                false to ""
            }
        }
        if (!plan.retryGate.allowed) return true to getString(R.string.bil_translation_retry_stale_paused)
        return translationRetryBlock(plan.gateBaseState)
    }

    private fun contentForPlan(plan: OverlayViewPlan): OverlayContent {
        val retryBlock = retryBlockForPlan(plan)
        val historyTurn = plan.historyTurn
        return if (historyTurn != null) {
            OverlayRenderPolicy.historyContent(
                liveState = plan.liveRowsState,
                turn = historyTurn,
                retryDisabled = retryBlock.first,
                retryBlockedMessage = retryBlock.second,
            )
        } else {
            OverlayRenderPolicy.liveContent(
                state = plan.contentState,
                status = plan.contentStatus,
                retryDisabled = retryBlock.first,
                retryBlockedMessage = retryBlock.second,
                liveRowsState = plan.liveRowsState,
            )
        }
    }

    private fun withCaptureStatus(content: OverlayContent): OverlayContent =
        if (content.captureSilenceWarning == captureSilenceWarning &&
            content.captureDisconnected == captureDisconnected
        ) {
            content
        } else {
            content.copy(
                captureSilenceWarning = captureSilenceWarning,
                captureDisconnected = captureDisconnected,
            )
        }

    private fun applyPlan(plan: OverlayViewPlan) {
        latestPlan = plan
        viewState = plan.viewState
        overlayWindow?.updateHistoryNavigation(plan.historyIndex, plan.liveRowsState.history.size)
        overlayWindow?.updateContent(withCaptureStatus(contentForPlan(plan)))
        logOverlayEvent(OverlayLogEvent.APPLY_PLAN, plan)
    }

    private fun currentLiveState(): InterviewState = latestState ?: interviewSession.state.value

    private fun displayedLiveState(live: InterviewState): InterviewState =
        if (viewState.paused) viewState.frozenState ?: live else live

    /** True when the retry entry must be disabled with an explicit, non-silent reason. */
    private fun translationRetryBlock(state: InterviewState): Pair<Boolean, String> {
        if (state.translationRetryBlocked && state.translationRetryMessage.isNotBlank()) {
            return true to state.translationRetryMessage
        }
        if (state.hasFailedTranslation()) {
            if (state.generating) {
                return true to getString(R.string.runtime_translation_retry_generating)
            }
            if (state.answerError.isNotBlank()) {
                return true to getString(R.string.runtime_translation_retry_primary_failed)
            }
        }
        return false to ""
    }

    private fun showPreviousHistoryTurn() {
        val live = currentLiveState()
        val displayed = displayedLiveState(live)
        val lastTurn = live.history.lastOrNull()
        val matchesLast = lastTurn != null && !displayed.generating &&
            displayed.activeQuestion == lastTurn.question && displayed.answer == lastTurn.answer
        val nextId = OverlayHistoryNavigator.stepPrevious(
            viewState.selectedHistoryTurnId,
            live.history,
            currentMatchesLastTurn = matchesLast,
        )
        if (nextId == null) {
            if (viewState.selectedHistoryTurnId != null) {
                // Selected turn was evicted: fall back to the frozen/live view instead of drifting.
                applyPlan(OverlayViewPlanner.selectHistory(viewState, null, live))
                publishOverlayState()
            }
            logOverlayEvent(OverlayLogEvent.HISTORY_PREV)
            return
        }
        applyPlan(OverlayViewPlanner.selectHistory(viewState, nextId, live))
        publishOverlayState()
        logOverlayEvent(OverlayLogEvent.HISTORY_PREV)
    }

    private fun showNextHistoryTurn() {
        if (viewState.selectedHistoryTurnId == null) {
            logOverlayEvent(OverlayLogEvent.HISTORY_NEXT)
            return
        }
        val live = currentLiveState()
        val nextId = OverlayHistoryNavigator.stepNext(viewState.selectedHistoryTurnId, live.history)
        // Stepping past the newest turn returns to the frozen/live view by stable ID (never by stale index).
        applyPlan(OverlayViewPlanner.selectHistory(viewState, nextId, live))
        publishOverlayState()
        logOverlayEvent(OverlayLogEvent.HISTORY_NEXT)
    }

    private fun showLiveTurn() {
        if (viewState.selectedHistoryTurnId == null) {
            logOverlayEvent(OverlayLogEvent.HISTORY_LATEST)
            return
        }
        val live = currentLiveState()
        applyPlan(OverlayViewPlanner.selectHistory(viewState, null, live))
        publishOverlayState()
        logOverlayEvent(OverlayLogEvent.HISTORY_LATEST)
    }

    private fun refreshLocale() {
        val window = overlayWindow ?: return
        val live = interviewSession.state.value
        latestState = live
        val plan = OverlayViewPlanner.planCurrent(viewState, live)
        val content = contentForPlan(plan)
        viewState = plan.viewState
        runCatching {
            window.refreshLocale(AppLocale.wrap(applicationContext), content)
            window.updateHistoryNavigation(plan.historyIndex, live.history.size)
            startForeground(OVERLAY_NOTIFICATION_ID, overlayNotification())
            publishOverlayState()
        }.onFailure {
            stopOverlay(getString(R.string.overlay_error_show_failed))
        }
    }

    private fun hideOverlay() {
        stopOverlay()
    }

    private fun stopOverlay(error: String? = null) {
        if (runCatching { overlayWindow?.hide() }.isFailure) {
            overlayState.value = overlayState.value.copy(error = getString(R.string.overlay_error_hide_failed))
            return
        }
        overlayWindow = null
        latestState = null
        viewState = OverlayViewState()
        overlayState.value = OverlayState(error = error)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun toggleAnswerUpdates() {
        val live = currentLiveState()
        val resuming = viewState.paused
        // One-tap resume always returns to the latest answer (clears any pinned history selection).
        val baseState = if (resuming) viewState.copy(selectedHistoryTurnId = null) else viewState
        applyPlan(OverlayViewPlanner.setPaused(baseState, !resuming, live))
        publishOverlayState()
        logOverlayEvent(OverlayLogEvent.TOGGLE_PAUSE)
    }

    private fun stopAnswerGeneration() {
        interviewSession.stopAnswerGeneration()
    }

    /** Independent stop-assist entry from the overlay; hides the overlay after ending the session. */
    private fun stopAssist() {
        interviewSession.stopAssist()
        stopOverlay()
    }

    private fun triggerImmediateAnswer() {
        interviewSession.triggerImmediateAnswer()
    }

    private fun toggleLocalMic() {
        interviewSession.setLocalMicTriggerEnabled(!interviewSession.state.value.localMicTriggerConsent)
    }

    private fun toggleFullAnswer() {
        interviewSession.toggleFullAnswer()
    }

    private fun retryTranslation() {
        val live = interviewSession.state.value
        val plan = OverlayViewPlanner.planCurrent(viewState, live)
        viewState = plan.viewState
        if (!plan.canRequestTranslationRetry) {
            // Historical turns are read-only; paused A while live moved to B never requests B from A's entry.
            overlayWindow?.setTranslationRetryBlocked(
                true,
                getString(R.string.bil_translation_retry_stale_paused),
            )
            return
        }
        val rendered = plan.gateBaseState
        interviewSession.retryTranslation()
        if (viewState.paused) {
            val after = interviewSession.state.value
            val gateAfter = OverlayPauseRetryPolicy.evaluate(
                paused = true,
                rendered = rendered.toOverlayTurnIdentity(),
                live = after.toOverlayTurnIdentity(),
            )
            if (gateAfter.stale) {
                overlayWindow?.setTranslationRetryBlocked(
                    true,
                    getString(R.string.bil_translation_retry_stale_paused),
                )
            } else {
                val block = translationRetryBlock(after)
                overlayWindow?.setTranslationRetryBlocked(block.first, block.second)
            }
        }
    }

    private fun publishOverlayState() {
        overlayWindow?.setAnswerUpdatesPaused(answerUpdatesPaused, hasPendingAnswer, pendingAnswerCount)
        overlayState.value = overlayState.value.copy(
            answerUpdatesPaused = answerUpdatesPaused,
            hasPendingAnswer = hasPendingAnswer,
            pendingAnswerCount = pendingAnswerCount,
        )
    }

    // F-03: minimal foreground notification so the overlay service survives backgrounding
    private fun overlayNotification(): Notification {
        val localized = AppLocale.wrap(applicationContext)
        val channel = NotificationChannel(OVERLAY_CHANNEL, localized.getString(R.string.overlay_channel_name), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val pendingFlags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), pendingFlags
        )
        return Notification.Builder(this, OVERLAY_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(localized.getString(R.string.overlay_notif_title))
            .setContentText(localized.getString(R.string.overlay_notif_text))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        // F-01: never call remove() here — the close-button path may have already removed
        // the view via stopOverlay()'s handler task. hide() is idempotent and cannot
        // double-remove or re-enter onCloseCallback.
        runCatching { overlayWindow?.hide() }
        overlayWindow = null
        viewState = OverlayViewState()
        latestState = null
        overlayState.value = overlayState.value.copy(
            enabled = false,
            answerUpdatesPaused = false,
            hasPendingAnswer = false,
            pendingAnswerCount = 0,
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        const val ACTION_SHOW = "show_overlay"
        const val ACTION_HIDE = "hide_overlay"
        const val ACTION_STOP = "stop_overlay"
        const val ACTION_UPDATE = "update_overlay"
        const val ACTION_STOP_GENERATION = "stop_generation"
        const val ACTION_STOP_ASSIST = "stop_assist"
        const val ACTION_IMMEDIATE_ANSWER = "immediate_answer"
        const val ACTION_TOGGLE_LOCAL_MIC = "toggle_local_mic"
        const val ACTION_REFRESH_LOCALE = "refresh_overlay_locale"

        private const val OVERLAY_CHANNEL = "interview_overlay"
        private const val OVERLAY_NOTIFICATION_ID = 102

        private val overlayState = MutableStateFlow(OverlayState())
        val state = overlayState.asStateFlow()
    }
}
