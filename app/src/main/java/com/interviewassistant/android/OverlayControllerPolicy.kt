package com.interviewassistant.android

/**
 * Complete overlay render payload shared by every production render path (live updates,
 * history paging, locale refresh, frozen-turn restoration). Live rows (microphone state,
 * transcript and oral history) are always sourced from the current live state even when the
 * question/answer body comes from a frozen turn or a historical turn.
 */
internal data class OverlayContent(
    val question: String,
    val answer: String,
    val generating: Boolean,
    val status: String,
    val offlinePreview: Boolean,
    val questionTranslation: String,
    val answerChinese: String,
    val translationStatus: BilingualTranslationStatus,
    val questionTranslationStatus: BilingualTranslationStatus = BilingualTranslationStatus.IDLE,
    val answerTranslationError: String = "",
    val effectiveLanguage: String = "zh-CN",
    val oralStatus: OralQuestionStatus = OralQuestionStatus.LISTENING,
    val rawQuestion: String = "",
    val questionId: Long? = null,
    val oralHistory: List<OralHistoryItem> = emptyList(),
    val answerShort: String = answer,
    val answerShortChinese: String = "",
    val showFullAnswer: Boolean = false,
    val transcriptLine: String = "",
    val transcriptFinal: Boolean = false,
    val localMicConsent: Boolean = false,
    val localMicActive: Boolean = false,
    val localMicStatus: String = "",
    val revision: Int = 1,
    val retryDisabled: Boolean = false,
    val retryBlockedMessage: String = "",
    val historyTurnId: String? = null,
    /** Live turn identity/generation state kept visible while paging history (V3 new-question hint). */
    val liveQuestionId: Long? = null,
    val liveGenerating: Boolean = false,
    /** True when capture has produced only zero PCM beyond the silence threshold. */
    val captureSilenceWarning: Boolean = false,
    /** True when the phone capture service unexpectedly disconnected and stopped. */
    val captureDisconnected: Boolean = false,
    /** Localized-ready retry status while the live answer request is retrying; empty otherwise. */
    val answerRetryStatus: String = "",
    /** 2-3 short local-knowledge points shown before the first AI body token arrives. */
    val localAnswerHighlights: List<String> = emptyList(),
    /** True when no first token arrived after the early-warning delay (and no local points). */
    val answerEarlyWarning: Boolean = false,
)

internal enum class OverlayAnswerUpdatesAction { PAUSE, RESUME, RESUME_PENDING }

internal fun overlayAnswerUpdatesAction(paused: Boolean, pending: Boolean): OverlayAnswerUpdatesAction = when {
    !paused -> OverlayAnswerUpdatesAction.PAUSE
    pending -> OverlayAnswerUpdatesAction.RESUME_PENDING
    else -> OverlayAnswerUpdatesAction.RESUME
}

internal fun overlayStateContentKey(state: InterviewState, status: String = state.answerStatus): String =
    // Keep transcriptLine/transcriptFinal/localMic* unset (defaults) on purpose: live rows keep
    // updating independently while answer updates are paused, so capture-only changes for the
    // same turn must not make pending=true.
    overlayContentKey(
        question = state.activeQuestion,
        questionTranslation = state.activeQuestionTranslation,
        answer = state.answer,
        answerChinese = state.answerChinese,
        translationStatus = state.answerTranslationStatus.name,
        effectiveLanguage = state.activeAnswerEffectiveLanguage,
        generating = state.generating,
        status = status,
        offlinePreview = state.showingOfflinePreview,
        questionId = state.activeQuestionId,
        revision = state.activeQuestionRevision,
        oralStatus = state.oralStatus.name,
        rawQuestion = state.activeQuestionRaw,
        needsDetail = state.activeQuestionNeedsDetail,
        answerShort = state.answerShort,
        answerShortChinese = state.answerShortChinese,
        showFullAnswer = state.showFullAnswer,
        questionTranslationStatus = state.activeQuestionTranslationStatus.name,
        answerTranslationError = state.answerTranslationError,
        translationRetryMessage = state.translationRetryMessage,
        translationRetryBlocked = state.translationRetryBlocked,
        localAnswerHighlights = state.localAnswerHighlights.joinToString("|"),
        answerEarlyWarning = state.answerEarlyWarning,
    )

/** Builds overlay payloads so no production render path can silently drop live rows or history fields. */
internal object OverlayRenderPolicy {
    fun liveContent(
        state: InterviewState,
        status: String = state.answerStatus,
        retryDisabled: Boolean = false,
        retryBlockedMessage: String = "",
        liveRowsState: InterviewState = state,
    ): OverlayContent = OverlayContent(
        question = state.activeQuestion,
        answer = state.answer,
        generating = state.generating,
        status = status,
        offlinePreview = state.showingOfflinePreview,
        questionTranslation = state.activeQuestionTranslation,
        answerChinese = state.answerChinese,
        translationStatus = state.answerTranslationStatus,
        questionTranslationStatus = state.activeQuestionTranslationStatus,
        answerTranslationError = state.answerTranslationError,
        effectiveLanguage = state.activeAnswerEffectiveLanguage,
        oralStatus = state.oralStatus,
        rawQuestion = state.activeQuestionRaw,
        questionId = state.activeQuestionId,
        oralHistory = liveRowsState.oralHistory,
        answerShort = state.answerShort,
        answerShortChinese = state.answerShortChinese,
        showFullAnswer = state.showFullAnswer,
        transcriptLine = liveRowsState.latestTranscriptLine,
        transcriptFinal = liveRowsState.latestTranscriptFinal,
        localMicConsent = liveRowsState.localMicTriggerConsent,
        localMicActive = liveRowsState.localMicTriggerActive,
        localMicStatus = liveRowsState.localMicTriggerStatus,
        revision = state.activeQuestionRevision,
        retryDisabled = retryDisabled,
        retryBlockedMessage = retryBlockedMessage,
        historyTurnId = null,
        liveQuestionId = liveRowsState.activeQuestionId,
        liveGenerating = state.generating,
        answerRetryStatus = if (state.generating && state.answerRetryAttempt > 0) {
            answerRetryStatusLabel(state.answerRetryAttempt, state.answerRetryMax, state.answerRetryReason)
        } else {
            ""
        },
        localAnswerHighlights = if (state.generating && state.answerRetryAttempt == 0 &&
            state.answer.isBlank() && state.answerShort.isBlank()
        ) {
            state.localAnswerHighlights
        } else {
            emptyList()
        },
        answerEarlyWarning = state.generating && state.answerRetryAttempt == 0 &&
            state.answer.isBlank() && state.answerShort.isBlank() && state.answerEarlyWarning,
    )

    fun historyContent(
        liveState: InterviewState,
        turn: InterviewTurn,
        retryDisabled: Boolean = false,
        retryBlockedMessage: String = "",
    ): OverlayContent {
        val effectiveLanguage = turn.answerLanguage.ifBlank {
            liveState.activeAnswerEffectiveLanguage.ifBlank { "zh-CN" }
        }
        val hasChinese = turn.answerChinese.isNotBlank()
        return OverlayContent(
            question = turn.question,
            answer = turn.answer,
            generating = false,
            status = "",
            offlinePreview = false,
            questionTranslation = turn.questionTranslation,
            answerChinese = turn.answerChinese,
            translationStatus = if (hasChinese) BilingualTranslationStatus.READY else BilingualTranslationStatus.IDLE,
            questionTranslationStatus = if (turn.questionTranslation.isNotBlank()) {
                BilingualTranslationStatus.READY
            } else {
                BilingualTranslationStatus.IDLE
            },
            answerTranslationError = "",
            effectiveLanguage = effectiveLanguage,
            oralStatus = OralQuestionStatus.COMPLETED,
            rawQuestion = turn.rawQuestion,
            questionId = null,
            oralHistory = liveState.oralHistory,
            answerShort = turn.answer,
            answerShortChinese = turn.answerChinese,
            showFullAnswer = false,
            transcriptLine = liveState.latestTranscriptLine,
            transcriptFinal = liveState.latestTranscriptFinal,
            localMicConsent = liveState.localMicTriggerConsent,
            localMicActive = liveState.localMicTriggerActive,
            localMicStatus = liveState.localMicTriggerStatus,
            revision = 1,
            retryDisabled = retryDisabled,
            retryBlockedMessage = retryBlockedMessage,
            historyTurnId = OverlayHistoryNavigator.turnKey(turn),
            liveQuestionId = liveState.activeQuestionId,
            liveGenerating = liveState.generating,
        )
    }
}

/** Stable-ID history paging: evicting the oldest turn from the 30-turn window never drifts the cursor. */
internal object OverlayHistoryNavigator {
    fun turnKey(turn: InterviewTurn): String =
        turn.id.ifBlank { "fallback:${turn.question}\u0000${turn.answer}" }

    fun reconcile(selectedTurnId: String?, history: List<InterviewTurn>): String? {
        if (selectedTurnId == null) return null
        return selectedTurnId.takeIf { id -> history.any { turnKey(it) == id } }
    }

    fun selectedIndex(selectedTurnId: String?, history: List<InterviewTurn>): Int? {
        if (selectedTurnId == null || history.isEmpty()) return null
        val index = history.indexOfFirst { turnKey(it) == selectedTurnId }
        return index.takeIf { it >= 0 }
    }

    fun selectedTurn(selectedTurnId: String?, history: List<InterviewTurn>): InterviewTurn? {
        val index = selectedIndex(selectedTurnId, history) ?: return null
        return history[index]
    }

    fun stepPrevious(
        selectedTurnId: String?,
        history: List<InterviewTurn>,
        currentMatchesLastTurn: Boolean = false,
    ): String? {
        if (history.isEmpty()) return null
        val currentIndex = selectedIndex(selectedTurnId, history)
        if (selectedTurnId != null && currentIndex == null) {
            // Evicted selection: never drift to a neighboring index; caller returns to the live/frozen view.
            return null
        }
        if (selectedTurnId == null || currentIndex == null) {
            val target = if (currentMatchesLastTurn && history.size > 1) history.size - 2 else history.size - 1
            return turnKey(history[target.coerceAtLeast(0)])
        }
        return turnKey(history[(currentIndex - 1).coerceAtLeast(0)])
    }

    fun stepNext(selectedTurnId: String?, history: List<InterviewTurn>): String? {
        if (selectedTurnId == null || history.isEmpty()) return null
        val currentIndex = selectedIndex(selectedTurnId, history) ?: return null
        val next = currentIndex + 1
        return if (next >= history.size) null else turnKey(history[next])
    }
}

/**
 * Snapshot of pause/history navigation. Frozen state A and its live content key stay untouched
 * while paused; live state B only updates pending/gate, and selecting history never replaces A.
 */
internal data class OverlayViewState(
    val paused: Boolean = false,
    val selectedHistoryTurnId: String? = null,
    val frozenState: InterviewState? = null,
    val frozenContentKey: String? = null,
    val frozenStatus: String? = null,
    val pending: Boolean = false,
    /** Number of distinct new live answers/questions observed while paused (unread counter). */
    val pendingCount: Int = 0,
    /** Internal identities of distinct live turns observed while paused; never logged raw. */
    val pendingTurnIds: Set<String> = emptySet(),
)

/** Which always-visible banner the overlay should show above the question card. */
internal enum class OverlayBannerKind { NONE, PAUSED_IDLE, PAUSED_PENDING, HISTORY_REVIEW_NEW_QUESTION, HISTORY_REVIEW }

internal object OverlayBannerPolicy {
    fun resolve(
        paused: Boolean,
        pending: Boolean,
        pendingCount: Int,
        reviewing: Boolean,
        hasNewQuestion: Boolean,
    ): OverlayBannerKind = when {
        paused && pending -> OverlayBannerKind.PAUSED_PENDING
        paused -> OverlayBannerKind.PAUSED_IDLE
        reviewing && hasNewQuestion -> OverlayBannerKind.HISTORY_REVIEW_NEW_QUESTION
        reviewing -> OverlayBannerKind.HISTORY_REVIEW
        else -> OverlayBannerKind.NONE
    }
}

/** Privacy-safe overlay state log enums: only control/event names, flags, counts and short hashes. */
internal enum class OverlayLogEvent {
    APPLY_PLAN, TOGGLE_PAUSE, HISTORY_PREV, HISTORY_NEXT, HISTORY_LATEST,
    CLICK_PAUSE_CONTROL, CLICK_HISTORY_PREV, CLICK_HISTORY_NEXT, CLICK_HISTORY_LATEST, CLICK_NEW_QUESTION_BANNER,
}

internal data class OverlayLogState(
    val paused: Boolean,
    val pendingCount: Int,
    val hasNewQuestion: Boolean,
    val historyCount: Int,
    val historyIndex: Int? = null,
    val selectedHistoryTurnId: String? = null,
    val liveQuestionId: Long? = null,
) {
    fun toLogLine(event: OverlayLogEvent): String = buildString {
        append("event=").append(event.name)
        append(" paused=").append(paused)
        append(" pendingCount=").append(pendingCount)
        append(" hasNewQuestion=").append(hasNewQuestion)
        append(" historyCount=").append(historyCount)
        append(" historyIndex=").append(historyIndex?.toString() ?: "-")
        append(" historyKey=").append(shortHash(selectedHistoryTurnId))
        append(" liveQ=").append(liveQuestionId?.toString() ?: "-")
    }

    companion object {
        /** Never logs a raw turn id/question: only a stable 8-hex short hash or "-". */
        fun shortHash(value: String?): String =
            if (value.isNullOrBlank()) "-" else Integer.toHexString(value.hashCode()).padStart(8, '0')
    }
}

internal data class OverlayViewPlan(
    val viewState: OverlayViewState,
    val viewingHistory: Boolean,
    val historyTurn: InterviewTurn?,
    val historyIndex: Int?,
    val contentState: InterviewState,
    val contentStatus: String,
    val liveRowsState: InterviewState,
    val gateBaseState: InterviewState,
    val retryGate: OverlayPauseRetryGate,
)

/**
 * Retry is only allowed for the visible non-frozen live turn: historical turns are read-only and
 * a paused frozen turn A must never trigger a retry against a newer live turn B.
 */
internal val OverlayViewPlan.canRequestTranslationRetry: Boolean
    get() = !viewingHistory && retryGate.allowed

internal object OverlayViewPlanner {
    fun planUpdate(
        current: OverlayViewState,
        liveState: InterviewState,
        status: String = liveState.answerStatus,
    ): OverlayViewPlan {
        val liveKey = overlayStateContentKey(liveState, status)
        val reconciledSelection = OverlayHistoryNavigator.reconcile(current.selectedHistoryTurnId, liveState.history)
        val updated = if (current.paused) {
            pausedState(current, liveState, liveKey, status, reconciledSelection)
        } else {
            current.copy(
                selectedHistoryTurnId = reconciledSelection,
                frozenState = liveState,
                frozenContentKey = liveKey,
                frozenStatus = status,
                pending = false,
                pendingCount = 0,
                pendingTurnIds = emptySet(),
            )
        }
        return buildPlan(updated, liveState, status)
    }

    /**
     * Keeps the frozen turn untouched while counting distinct new live turns as unread answers.
     * Repeated updates to the same live turn (streaming tokens, transcript rows) never inflate the count.
     */
    private fun pausedState(
        current: OverlayViewState,
        liveState: InterviewState,
        liveKey: String,
        status: String,
        reconciledSelection: String?,
    ): OverlayViewState {
        val hadFrozen = current.frozenState != null
        val frozen = current.frozenState ?: liveState
        val frozenKey = if (hadFrozen) current.frozenContentKey ?: overlayStateContentKey(frozen) else liveKey
        val frozenStatus = if (hadFrozen) current.frozenStatus ?: frozen.answerStatus else status
        val pendingNow = liveKey != frozenKey
        val ids = if (pendingNow) current.pendingTurnIds + pendingTurnIdentity(liveState) else emptySet()
        return current.copy(
            selectedHistoryTurnId = reconciledSelection,
            frozenState = frozen,
            frozenContentKey = frozenKey,
            frozenStatus = frozenStatus,
            pending = pendingNow,
            pendingCount = if (pendingNow) ids.size else 0,
            pendingTurnIds = ids,
        )
    }

    private fun pendingTurnIdentity(state: InterviewState): String =
        state.activeQuestionId?.let { "q$it" }
            ?: "h${(state.activeQuestion + "\u0000" + state.activeQuestionRaw).hashCode()}"

    fun setPaused(
        current: OverlayViewState,
        paused: Boolean,
        liveState: InterviewState,
        status: String = liveState.answerStatus,
    ): OverlayViewPlan {
        val liveKey = overlayStateContentKey(liveState, status)
        val reconciledSelection = OverlayHistoryNavigator.reconcile(current.selectedHistoryTurnId, liveState.history)
        val updated = if (paused) {
            if (current.paused) {
                current.copy(selectedHistoryTurnId = reconciledSelection)
            } else {
                // Freeze the turn currently rendered (A), not a newer live state that may have arrived meanwhile.
                val frozen = current.frozenState ?: liveState
                val frozenKey = if (current.frozenState != null) {
                    current.frozenContentKey ?: overlayStateContentKey(frozen)
                } else {
                    liveKey
                }
                val frozenStatus = if (current.frozenState != null) {
                    current.frozenStatus ?: frozen.answerStatus
                } else {
                    status
                }
                val pendingNow = liveKey != frozenKey
                val ids = if (pendingNow) setOf(pendingTurnIdentity(liveState)) else emptySet()
                current.copy(
                    paused = true,
                    selectedHistoryTurnId = reconciledSelection,
                    frozenState = frozen,
                    frozenContentKey = frozenKey,
                    frozenStatus = frozenStatus,
                    pending = pendingNow,
                    pendingCount = ids.size,
                    pendingTurnIds = ids,
                )
            }
        } else {
            current.copy(
                paused = false,
                selectedHistoryTurnId = reconciledSelection,
                frozenState = liveState,
                frozenContentKey = liveKey,
                frozenStatus = status,
                pending = false,
                pendingCount = 0,
                pendingTurnIds = emptySet(),
            )
        }
        return buildPlan(updated, liveState, status)
    }

    /** Plans the currently selected view (return-to-live, history paging and locale refresh). */
    fun planCurrent(
        current: OverlayViewState,
        liveState: InterviewState,
        status: String = liveState.answerStatus,
    ): OverlayViewPlan {
        val liveKey = overlayStateContentKey(liveState, status)
        val reconciledSelection = OverlayHistoryNavigator.reconcile(current.selectedHistoryTurnId, liveState.history)
        val updated = if (current.paused) {
            pausedState(current, liveState, liveKey, status, reconciledSelection)
        } else {
            current.copy(
                selectedHistoryTurnId = reconciledSelection,
                frozenState = liveState,
                frozenContentKey = liveKey,
                frozenStatus = status,
                pending = false,
                pendingCount = 0,
                pendingTurnIds = emptySet(),
            )
        }
        return buildPlan(updated, liveState, status)
    }

    fun selectHistory(
        current: OverlayViewState,
        selectedTurnId: String?,
        liveState: InterviewState,
        status: String = liveState.answerStatus,
    ): OverlayViewPlan = planCurrent(
        current.copy(selectedHistoryTurnId = selectedTurnId),
        liveState,
        status,
    )

    private fun buildPlan(
        state: OverlayViewState,
        liveState: InterviewState,
        status: String,
    ): OverlayViewPlan {
        val historyTurn = OverlayHistoryNavigator.selectedTurn(state.selectedHistoryTurnId, liveState.history)
        val historyIndex = OverlayHistoryNavigator.selectedIndex(state.selectedHistoryTurnId, liveState.history)
        val useFrozen = state.paused && state.frozenState != null
        val gateBaseState = if (useFrozen) state.frozenState!! else liveState
        val renderedIdentity = if (state.paused) {
            state.frozenState?.toOverlayTurnIdentity()
        } else {
            liveState.toOverlayTurnIdentity()
        }
        val gate = OverlayPauseRetryPolicy.evaluate(
            paused = state.paused,
            rendered = renderedIdentity,
            live = liveState.toOverlayTurnIdentity(),
        )
        if (historyTurn != null) {
            return OverlayViewPlan(
                viewState = state,
                viewingHistory = true,
                historyTurn = historyTurn,
                historyIndex = historyIndex,
                contentState = gateBaseState,
                contentStatus = gateBaseState.answerStatus,
                liveRowsState = liveState,
                gateBaseState = gateBaseState,
                retryGate = gate,
            )
        }
        val contentState = gateBaseState
        val contentStatus = if (useFrozen) {
            state.frozenStatus ?: gateBaseState.answerStatus
        } else {
            status
        }
        return OverlayViewPlan(
            viewState = state,
            viewingHistory = false,
            historyTurn = null,
            historyIndex = null,
            contentState = contentState,
            contentStatus = contentStatus,
            liveRowsState = liveState,
            gateBaseState = gateBaseState,
            retryGate = gate,
        )
    }
}
