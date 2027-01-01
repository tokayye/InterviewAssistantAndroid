package com.interviewassistant.android

/**
 * Pure presentation policy for the native dual-phone screen. Kept free of Compose/Android
 * dependencies so scroll, translation and remote-control rules can be unit tested offline.
 */

internal enum class JomiRemoteUnavailableReason {
    CONNECTING,
    RECONNECTING,
    NOT_CONNECTED,
    SUBMITTING,
    GENERATING,
    COMMAND_IN_FLIGHT,
    NO_QUESTION,
    SUBMITTED,
}

/**
 * Explains why "answer latest" cannot be triggered right now. Returns null exactly when
 * [JomiPairUiState.canRequestLatestAnswer] is true.
 */
internal fun jomiAnswerUnavailableReason(state: JomiPairUiState): JomiRemoteUnavailableReason? {
    if (state.connection != JomiConnectionState.CONNECTED) {
        return when (state.connection) {
            JomiConnectionState.CONNECTING -> JomiRemoteUnavailableReason.CONNECTING
            JomiConnectionState.RECONNECTING -> JomiRemoteUnavailableReason.RECONNECTING
            else -> JomiRemoteUnavailableReason.NOT_CONNECTED
        }
    }
    if (state.answerSubmitting) return JomiRemoteUnavailableReason.SUBMITTING
    if (state.conversation.isThinking) return JomiRemoteUnavailableReason.GENERATING
    if (state.commandInFlight != null) return JomiRemoteUnavailableReason.COMMAND_IN_FLIGHT
    if (state.conversation.latestQuestionSequence <= 0L) return JomiRemoteUnavailableReason.NO_QUESTION
    if (state.answerSubmittedForSequence == state.conversation.latestQuestionSequence) {
        return JomiRemoteUnavailableReason.SUBMITTED
    }
    return null
}

/** Explains why the computer audio-source selector is disabled, or null when it is usable. */
internal fun jomiAudioUnavailableReason(state: JomiPairUiState): JomiRemoteUnavailableReason? {
    if (state.connection != JomiConnectionState.CONNECTED) {
        return when (state.connection) {
            JomiConnectionState.CONNECTING -> JomiRemoteUnavailableReason.CONNECTING
            JomiConnectionState.RECONNECTING -> JomiRemoteUnavailableReason.RECONNECTING
            else -> JomiRemoteUnavailableReason.NOT_CONNECTED
        }
    }
    if (state.commandInFlight != null) return JomiRemoteUnavailableReason.COMMAND_IN_FLIGHT
    return null
}

internal data class JomiTranslationDisplay(
    val visible: Boolean,
    val status: JomiTranslationStatus,
    val text: String,
)

private fun effectiveTranslationStatus(
    status: JomiTranslationStatus,
    text: String,
): JomiTranslationStatus = when {
    text.isNotBlank() -> JomiTranslationStatus.READY
    status == JomiTranslationStatus.READY -> JomiTranslationStatus.NONE
    else -> status
}

/**
 * Translation cards stay hidden when there is no translation and none was requested
 * ([JomiTranslationStatus.NONE]). Explicit loading/failed/disabled states stay visible so the
 * user can tell them apart instead of seeing a blank placeholder card.
 */
internal fun jomiQuestionTranslationDisplay(conversation: JomiConversationState): JomiTranslationDisplay {
    val text = conversation.questionTranslation
    val status = effectiveTranslationStatus(conversation.questionTranslationStatus, text)
    val visible = status != JomiTranslationStatus.NONE &&
        (text.isNotBlank() || conversation.question.isNotBlank())
    return JomiTranslationDisplay(visible = visible, status = status, text = text)
}

internal fun jomiAnswerTranslationDisplay(conversation: JomiConversationState): JomiTranslationDisplay {
    val text = conversation.answerTranslation
    val status = effectiveTranslationStatus(conversation.answerTranslationStatus, text)
    val hasAnchor = conversation.answer.isNotBlank() || conversation.isThinking
    val visible = status != JomiTranslationStatus.NONE && (text.isNotBlank() || hasAnchor)
    return JomiTranslationDisplay(visible = visible, status = status, text = text)
}

internal const val JOMI_SCROLL_NEAR_TOP_THRESHOLD_PX = 24

/**
 * A new question only auto-scrolls to the question top while the user is already at the top.
 * When the user has scrolled down to read older content, the screen keeps their position and
 * offers "Back to latest" instead of stealing the scroll.
 */
internal fun shouldAutoScrollToNewQuestion(
    scrollOffsetPx: Int,
    thresholdPx: Int = JOMI_SCROLL_NEAR_TOP_THRESHOLD_PX,
): Boolean = scrollOffsetPx <= thresholdPx

internal fun shouldShowJumpToLatest(
    hasUnseenNewQuestion: Boolean,
    scrollOffsetPx: Int,
    thresholdPx: Int = JOMI_SCROLL_NEAR_TOP_THRESHOLD_PX,
): Boolean = hasUnseenNewQuestion || scrollOffsetPx > thresholdPx

/** Stack remote-control rows at narrow widths or larger font scales (1.3x/1.5x). */
internal fun jomiStacksControlsFor(screenWidthDp: Int, fontScale: Float): Boolean =
    shouldStackCompactActionsFor(screenWidthDp, fontScale)

/** True only when the computer acknowledged the end command. */
internal fun jomiEndDeliveredToComputer(notice: JomiStatusNotice?): Boolean =
    notice == JomiStatusNotice.SESSION_ENDED
