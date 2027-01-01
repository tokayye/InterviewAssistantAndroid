package com.interviewassistant.android

internal enum class OverlayTextSpanKind {
    BOLD,
    INLINE_CODE,
    CODE_BLOCK,
}

internal data class OverlayTextSpan(
    val start: Int,
    val end: Int,
    val kind: OverlayTextSpanKind,
)

internal data class OverlayFormattedText(
    val text: String,
    val spans: List<OverlayTextSpan>,
)

/** Absolute window bounds in screen coordinates. */
internal data class OverlayWindowBounds(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height
}

/** Insets occupied by real system bars, display cutout and mandatory gesture areas. */
internal data class OverlayWindowInsets(
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
)

internal enum class OverlayImmediateAnswerMode {
    READY,
    GENERATING,
    NEW_QUESTION_GENERATING,
}

internal object OverlayCustomization {
    /** LIVE-20: adaptive overlay may grow up to 82% of available height (>75% answer focus). */
    private const val AUTOMATIC_HEIGHT_RATIO = 0.82f

    internal data class OralOverlayLayout(
        val answerViewportBottom: Int,
        val buttonRowHeight: Int,
        val buttonWidth: Int,
        val backgroundOverlayAlpha: Int,
    )

    /**
     * LIVE-10: the action row (latest/raw/return) is reserved below the answer viewport so buttons
     * never cover answer text, and the panel background stays opaque enough to keep text readable.
     */
    fun oralOverlayLayout(
        panelHeight: Int,
        reservedActionRowPx: Int,
        buttonCount: Int,
        answerTextPx: Int,
    ): OralOverlayLayout {
        val row = reservedActionRowPx.coerceAtLeast(48).coerceAtMost(panelHeight.coerceAtLeast(1))
        val viewportBottom = (panelHeight - row).coerceAtLeast(0)
        val width = if (buttonCount <= 0) 0 else ((panelHeight.coerceAtLeast(320) - 64) / buttonCount).coerceAtLeast(64)
        val alpha = 232.coerceAtMost(255)
        return OralOverlayLayout(viewportBottom, row, width, alpha)
    }
    const val DEFAULT_FONT_SIZE_SP = 15f
    const val MIN_FONT_SIZE_SP = 12f
    const val MAX_FONT_SIZE_SP = 22f
    const val FONT_SIZE_PREF_KEY = "font_size_sp"
    const val LEGACY_FONT_SIZE_PREF_KEY = "answer_font_size"
    /** AI-154: every key overlay control keeps at least a 48dp touch target. */
    const val MIN_TOUCH_TARGET_DP = 48
    const val COMPACT_MIN_WIDTH_DP = 240
    const val COMPACT_MIN_HEIGHT_DP = 260
    /** Readable answer floor (not a touch target) kept at two lines in the compact panel. */
    const val COMPACT_ANSWER_MIN_HEIGHT_DP = 44

    data class FontSizePreferenceResolution(
        val fontSizeSp: Float,
        val migratedFromLegacy: Boolean,
        val legacyKeyPresent: Boolean,
    )

    private fun preferenceFloat(value: Any?): Float? = when (value) {
        is Number -> value.toFloat()
        is String -> value.trim().toFloatOrNull()
        else -> null
    }?.takeIf { it.isFinite() }

    /** Migrates the pre-merge answer_font_size preference into font_size_sp without losing the user's choice. */
    fun resolveAnswerFontSizePreference(newValue: Any?, legacyValue: Any?): FontSizePreferenceResolution {
        val newSize = preferenceFloat(newValue)?.let(::clampFontSizeSp)
        val legacySize = preferenceFloat(legacyValue)?.let(::clampFontSizeSp)
        return when {
            newSize != null -> FontSizePreferenceResolution(newSize, migratedFromLegacy = false, legacyKeyPresent = legacyValue != null)
            legacySize != null -> FontSizePreferenceResolution(legacySize, migratedFromLegacy = true, legacyKeyPresent = true)
            else -> FontSizePreferenceResolution(DEFAULT_FONT_SIZE_SP, migratedFromLegacy = false, legacyKeyPresent = legacyValue != null)
        }
    }
    fun automaticHeightLimit(availableHeight: Int): Int =
        (availableHeight * AUTOMATIC_HEIGHT_RATIO).toInt().coerceAtLeast(1)

    /** LIVE-20: widens beyond the manual baseline only when content requires it, clamped to bounds. */
    fun automaticWidth(
        baselineWidth: Int,
        desiredContentWidth: Int,
        availableWidth: Int,
        minimumWidth: Int = 0,
    ): Int {
        val max = availableWidth.coerceAtLeast(1)
        val min = minimumWidth.coerceIn(0, max)
        return maxOf(baselineWidth, desiredContentWidth).coerceIn(min, max)
    }

    fun automaticHeight(
        baselineHeight: Int,
        renderedAnswerHeight: Int,
        baselineAnswerHeight: Int,
        availableHeight: Int,
        enabled: Boolean = true,
        collapsed: Boolean = false,
        collapsedHeight: Int = 0,
    ): Int {
        if (collapsed) return collapsedHeight.coerceAtMost(availableHeight)
        if (!enabled) return baselineHeight.coerceAtMost(availableHeight)
        val heightLimit = automaticHeightLimit(availableHeight)
        val cappedBaseline = baselineHeight.coerceAtMost(heightLimit)
        val growth = (renderedAnswerHeight - baselineAnswerHeight).coerceAtLeast(0)
        return (cappedBaseline + growth).coerceAtMost(heightLimit)
    }

    fun clampDimension(value: Int, minimum: Int, maximum: Int): Int =
        value.coerceIn(minimum.coerceAtMost(maximum), maximum)

    /**
     * Fixed overlay chrome (header/actions plus the persistent immediate-answer row) that must stay
     * reserved below the answer viewport. When laid out, the real non-scroll height wins; otherwise
     * the computed fallback (which includes the persistent row) is used.
     */
    fun fixedChromeHeight(panelHeight: Int, scrollHeight: Int, fallbackChromeHeight: Int): Int =
        if (panelHeight > 0 && scrollHeight > 0) {
            (panelHeight - scrollHeight).coerceAtLeast(0)
        } else {
            fallbackChromeHeight.coerceAtLeast(0)
        }

    fun clampPosition(value: Int, panelSize: Int, availableSize: Int): Int =
        value.coerceIn(0, (availableSize - panelSize).coerceAtLeast(0))

    /**
     * V3 maximize frame: uses only real system insets supplied by WindowMetrics/WindowInsets
     * (status/navigation bars, cutout, mandatory gesture area). Meeting controls get no extra
     * reserved band; the user can collapse with one tap when they need those controls.
     */
    fun maximizedWindowBounds(
        screen: OverlayWindowBounds,
        insets: OverlayWindowInsets,
    ): OverlayWindowBounds {
        val left = insets.left.coerceAtLeast(0)
        val top = insets.top.coerceAtLeast(0)
        val right = insets.right.coerceAtLeast(0)
        val bottom = insets.bottom.coerceAtLeast(0)
        return OverlayWindowBounds(
            x = screen.x + left,
            y = screen.y + top,
            width = (screen.width - left - right).coerceAtLeast(1),
            height = (screen.height - top - bottom).coerceAtLeast(1),
        )
    }

    /** Clamps a window so all four edges stay inside the safe frame. */
    fun clampBoundsToSafeArea(bounds: OverlayWindowBounds, safe: OverlayWindowBounds): OverlayWindowBounds {
        val width = bounds.width.coerceIn(1, safe.width.coerceAtLeast(1))
        val height = bounds.height.coerceIn(1, safe.height.coerceAtLeast(1))
        val maxX = (safe.right - width).coerceAtLeast(safe.x)
        val maxY = (safe.bottom - height).coerceAtLeast(safe.y)
        return OverlayWindowBounds(
            x = bounds.x.coerceIn(safe.x, maxX),
            y = bounds.y.coerceIn(safe.y, maxY),
            width = width,
            height = height,
        )
    }

    /**
     * Restoring after maximize returns the exact snapshot when it still fits (same orientation,
     * unchanged safe area). After rotation, it only clamps when the old position/size cannot fit.
     */
    fun restoreWindowBounds(saved: OverlayWindowBounds, safe: OverlayWindowBounds): OverlayWindowBounds =
        clampBoundsToSafeArea(saved, safe)

    /** Initial placement stays fully visible on small screens and after rotation. */
    fun initialPosition(
        preferredX: Int,
        preferredY: Int,
        panelWidth: Int,
        panelHeight: Int,
        availableWidth: Int,
        availableHeight: Int,
    ): Pair<Int, Int> = clampPosition(preferredX, panelWidth, availableWidth) to
        clampPosition(preferredY, panelHeight, availableHeight)

    fun clampTransparency(value: Float): Float = value.coerceIn(0f, 0.75f)

    /**
     * P1 fixed narrow window (240x220dp floor): when the panel baseline/available height is
     * constrained, reserve space for the question area, retry notice and readable English answer,
     * and hide secondary chrome rows instead of letting the question card squeeze the answer to 0.
     */
    fun isCompactOverlay(
        panelHeightPx: Int,
        availableHeightPx: Int,
        density: Float,
        panelWidthPx: Int = Int.MAX_VALUE,
    ): Boolean {
        val scale = density.coerceAtLeast(0.5f)
        val heightThreshold = (340f * scale).toInt().coerceAtLeast(1)
        val widthThreshold = (300f * scale).toInt().coerceAtLeast(1)
        return minOf(panelHeightPx, availableHeightPx).coerceAtLeast(0) < heightThreshold ||
            panelWidthPx in 0 until widthThreshold
    }

    /**
     * V3 icon header (AI-154): every header action keeps a full 48dp touch target in default,
     * compact 240dp narrow and maximized panels. The immediate-answer button shares this row.
     */
    fun compactHeaderHeight(density: Float): Int =
        (MIN_TOUCH_TARGET_DP.toFloat() * density.coerceAtLeast(0.5f)).toInt().coerceAtLeast(1)

    fun compactImmediateHeight(density: Float): Int =
        (MIN_TOUCH_TARGET_DP.toFloat() * density.coerceAtLeast(0.5f)).toInt().coerceAtLeast(1)

    /** Readable English answer floor: about two lines at the default compact font size. */
    fun compactAnswerMinHeight(density: Float): Int =
        (COMPACT_ANSWER_MIN_HEIGHT_DP.toFloat() * density.coerceAtLeast(0.5f)).toInt().coerceAtLeast(1)

    /** One compact translation-retry notice (a 48dp touch target) plus its top margin. */
    fun compactNoticeReservedHeight(density: Float): Int =
        (MIN_TOUCH_TARGET_DP.toFloat() * density.coerceAtLeast(0.5f)).toInt().coerceAtLeast(1)

    /** Answer card header holding the spoken-suggestion label and 48dp Chinese switch. */
    fun answerHeaderHeight(density: Float, compact: Boolean): Int =
        (MIN_TOUCH_TARGET_DP.toFloat() * density.coerceAtLeast(0.5f)).toInt().coerceAtLeast(1)

    /** Question card header row holding the latest/history tag and cap hint. */
    fun questionHeaderHeight(density: Float, compact: Boolean): Int =
        ((if (compact) 18f else 22f) * density.coerceAtLeast(0.5f)).toInt().coerceAtLeast(1)

    /** Legacy accessor retained for callers/tests; V3 has no bottom control bar. */
    fun compactBottomControlsHeight(density: Float): Int = 0

    /**
     * Question card total height cap (card height excluding its top margin). Long bilingual
     * questions stay capped so the answer opener/streaming opener is visible without scrolling;
     * tapping expands the question within a still-capped scrollable card.
     */
    fun questionAreaMaxHeight(
        panelHeightPx: Int,
        density: Float,
        compact: Boolean,
        expanded: Boolean = false,
        maximized: Boolean = false,
        reserveNotice: Boolean = true,
    ): Int {
        val scale = density.coerceAtLeast(0.5f)
        fun dp(value: Int): Int = (value * scale).toInt().coerceAtLeast(1)
        val panel = panelHeightPx.coerceAtLeast(1)
        val panelVerticalPadding = if (compact) dp(8) else dp(26)
        val questionTopMargin = dp(if (compact) 4 else 6)
        val answerHeader = answerHeaderHeight(scale, compact)
        val answerFloor = if (compact && expanded) {
            (compactAnswerMinHeight(scale) / 2).coerceAtLeast(dp(24))
        } else {
            compactAnswerMinHeight(scale)
        }
        val answerCardPadding = if (compact) dp(8) else dp(16)
        val noticeReserve = if (reserveNotice && !maximized) {
            compactNoticeReservedHeight(scale) + dp(4)
        } else {
            0
        }
        val available = (
            panel - panelVerticalPadding - compactHeaderHeight(scale) - questionTopMargin -
                answerHeader - answerFloor - answerCardPadding - noticeReserve
            ).coerceAtLeast(dp(24))
        return if (compact) {
            val collapsedCap = dp(72)
            val expandedCap = dp(112)
            minOf(available, if (expanded) expandedCap else collapsedCap).coerceAtLeast(dp(24))
        } else {
            val collapsedCap = (panel * 0.27f).toInt().coerceIn(dp(64), dp(140))
            val expandedCap = (panel * 0.42f).toInt().coerceIn(dp(80), dp(240))
            minOf(available, if (expanded) expandedCap else collapsedCap).coerceAtLeast(dp(48))
        }
    }

    /** Scroll viewport cap inside the question card (card padding and header row excluded). */
    fun questionScrollMaxHeight(
        panelHeightPx: Int,
        density: Float,
        compact: Boolean,
        expanded: Boolean = false,
        maximized: Boolean = false,
        reserveNotice: Boolean = true,
    ): Int {
        val scale = density.coerceAtLeast(0.5f)
        val verticalCardChrome = ((if (compact) 6f else 12f) +
            (if (compact) 18f else 22f)) * scale
        val questionArea = questionAreaMaxHeight(
            panelHeightPx = panelHeightPx,
            density = density,
            compact = compact,
            expanded = expanded,
            maximized = maximized,
            reserveNotice = reserveNotice,
        )
        return (questionArea - verticalCardChrome.toInt()).coerceAtLeast(1)
    }
    fun clampFontSizeSp(value: Float): Float = value.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)

    fun questionFontSizeSp(answerFontSizeSp: Float): Float =
        (clampFontSizeSp(answerFontSizeSp) - 1f).coerceAtLeast(11f)

    fun windowFlags(baseFlags: Int, securePrivacy: Boolean, secureFlag: Int): Int =
        if (securePrivacy) baseFlags or secureFlag else baseFlags and secureFlag.inv()

    fun clampHistoryCursor(cursor: Int?, historySize: Int): Int? =
        if (cursor == null || historySize <= 0) null else cursor.coerceIn(0, historySize - 1)

    fun stepHistoryPrevious(
        currentCursor: Int?,
        historySize: Int,
        currentMatchesLastTurn: Boolean = false,
    ): Int? {
        if (historySize <= 0) return null
        if (currentCursor == null) {
            val target = if (currentMatchesLastTurn && historySize > 1) historySize - 2 else historySize - 1
            return target.coerceAtLeast(0)
        }
        return (currentCursor - 1).coerceAtLeast(0)
    }

    fun stepHistoryNext(currentCursor: Int?, historySize: Int): Int? {
        if (currentCursor == null || historySize <= 0) return null
        val next = currentCursor + 1
        return if (next >= historySize) null else next
    }
}

/** Identity of the rendered/live turn used to gate retry while overlay updates are paused. */
internal data class OverlayTurnIdentity(
    val questionId: Long? = null,
    val revision: Int = 1,
    val question: String = "",
)

internal fun InterviewState.toOverlayTurnIdentity(): OverlayTurnIdentity = OverlayTurnIdentity(
    questionId = activeQuestionId,
    revision = activeQuestionRevision,
    question = activeQuestion,
)

internal data class OverlayPauseRetryGate(
    val allowed: Boolean = true,
    val stale: Boolean = false,
)

internal object OverlayPauseRetryPolicy {
    fun sameTurn(rendered: OverlayTurnIdentity?, live: OverlayTurnIdentity?): Boolean {
        if (rendered == null || live == null) return false
        if (rendered.questionId != live.questionId) return false
        if (rendered.revision != live.revision) return false
        return rendered.question.trim().isNotEmpty() &&
            rendered.question.trim() == live.question.trim()
    }

    /**
     * When updates are paused while showing turn A and live state advances to turn B, retry must
     * never fire against B; the overlay entry is disabled and explained as stale instead.
     */
    fun evaluate(
        paused: Boolean,
        rendered: OverlayTurnIdentity?,
        live: OverlayTurnIdentity?,
    ): OverlayPauseRetryGate {
        if (!paused) return OverlayPauseRetryGate(allowed = true, stale = false)
        return if (sameTurn(rendered, live)) {
            OverlayPauseRetryGate(allowed = true, stale = false)
        } else {
            OverlayPauseRetryGate(allowed = false, stale = true)
        }
    }
}

/** LIVE-20 pure display policy: brief spoken English by default, Chinese reference opt-in, Chinese interviews unchanged. */
internal data class OverlayQuestionPresentation(
    val questionBody: String,
    val rawTranscriptLine: String,
    val translationLine: String,
)

internal data class OverlayTranslationNotice(
    val retryDisabled: Boolean = false,
    val blockedMessage: String = "",
) {
    val visible: Boolean get() = retryDisabled && blockedMessage.isNotBlank()
}

internal data class OverlayQuestionRetryEntry(
    val visible: Boolean = false,
    val enabled: Boolean = false,
)

/** Passive inline info glyph shown after the Chinese meaning/question when a translation failed. */
internal const val OVERLAY_TRANSLATION_INFO_ICON = "🛈"

internal object OverlayDisplayPolicy {
    fun normalizedShortAnswer(fullAnswer: String, shortAnswer: String): String =
        shortAnswer.ifBlank { fullAnswer }

    /**
     * Question meaning is rendered in its own field so long wrapped English questions can never
     * clip the Chinese translation behind a line-limited question TextView.
     */
    fun questionPresentation(
        questionLabel: String,
        rawQuestion: String,
        showRawQuestion: Boolean,
        questionTranslation: String,
    ): OverlayQuestionPresentation {
        val label = questionLabel.trim()
        val raw = rawQuestion.trim()
        val translation = questionTranslation.trim()
        return OverlayQuestionPresentation(
            questionBody = label,
            rawTranscriptLine = if (showRawQuestion && label.isNotBlank() && raw.isNotBlank() && raw != label) raw else "",
            translationLine = if (label.isNotBlank() && translation.isNotBlank()) translation else "",
        )
    }

    /**
     * Active-turn question meaning failed with no usable Chinese text. The overlay shows only a
     * small passive inline glyph at the end of the question and never a main-panel notice row.
     */
    fun questionMeaningFailed(
        questionTranslation: String,
        questionTranslationStatus: BilingualTranslationStatus,
        isReviewing: Boolean = false,
    ): Boolean = !isReviewing &&
        questionTranslation.isBlank() &&
        questionTranslationStatus == BilingualTranslationStatus.FAILED

    /** Appends the small info glyph inline at the question end without changing the question body. */
    fun questionDisplayText(questionText: String, showFailedInfoGlyph: Boolean): String =
        if (showFailedInfoGlyph && questionText.isNotBlank()) {
            "$questionText $OVERLAY_TRANSLATION_INFO_ICON"
        } else {
            questionText
        }

    /**
     * Retry for a failed question meaning moves into the existing More menu, keeping the original
     * question-only translation retry (never answer regeneration) without a visible notice row.
     */
    fun questionRetryEntry(
        questionTranslation: String,
        questionTranslationStatus: BilingualTranslationStatus,
        isReviewing: Boolean = false,
        retryDisabled: Boolean = false,
    ): OverlayQuestionRetryEntry {
        val failed = questionMeaningFailed(
            questionTranslation = questionTranslation,
            questionTranslationStatus = questionTranslationStatus,
            isReviewing = isReviewing,
        )
        return if (!failed) {
            OverlayQuestionRetryEntry()
        } else {
            OverlayQuestionRetryEntry(visible = true, enabled = !retryDisabled)
        }
    }

    /**
     * Main-panel notice row stays empty for question or answer translation failure: those states
     * use only passive inline glyphs plus the More-menu retry entry. Non-failure retry blocks keep
     * their explicit disabled feedback.
     */
    fun translationNotice(
        questionTranslation: String,
        questionTranslationStatus: BilingualTranslationStatus,
        answerTranslationStatus: BilingualTranslationStatus,
        hasAnswer: Boolean,
        isReviewing: Boolean = false,
        retryDisabled: Boolean = false,
        retryBlockedMessage: String = "",
    ): OverlayTranslationNotice {
        if (isReviewing) return OverlayTranslationNotice()
        val questionFailed = questionMeaningFailed(
            questionTranslation = questionTranslation,
            questionTranslationStatus = questionTranslationStatus,
        )
        val answerFailed = hasAnswer &&
            answerTranslationStatus == BilingualTranslationStatus.FAILED
        if (questionFailed || answerFailed) return OverlayTranslationNotice()
        val blocked = retryBlockedMessage.trim()
        return OverlayTranslationNotice(
            retryDisabled = retryDisabled,
            blockedMessage = if (retryDisabled) blocked else "",
        )
    }

    /**
     * Passive info icon follows the Chinese explanation only when the answer has no switchable
     * Chinese translation and translation actually failed. Real answer translations stay normal.
     */
    fun showQuestionMeaningInfoIcon(
        questionTranslation: String,
        answerChinese: String,
        answerShortChinese: String,
        answerTranslationStatus: BilingualTranslationStatus,
        isReviewing: Boolean = false,
    ): Boolean = !isReviewing &&
        questionTranslation.isNotBlank() &&
        answerChinese.isBlank() &&
        answerShortChinese.isBlank() &&
        answerTranslationStatus == BilingualTranslationStatus.FAILED

    /** Keeps the question Chinese explanation text verbatim and only appends an inline glyph. */
    fun questionTranslationDisplayText(translationLine: String, showInfoIcon: Boolean): String =
        if (showInfoIcon && translationLine.isNotBlank()) {
            "$translationLine $OVERLAY_TRANSLATION_INFO_ICON"
        } else {
            translationLine
        }

    /**
     * V3 answer Chinese body: real translations only. Streaming keeps its progress placeholder;
     * a failure never injects "unavailable" copy into the Chinese section or toggle state.
     */
    fun answerChineseDisplayText(
        answerChinese: String,
        answerShortChinese: String,
        showFullAnswer: Boolean,
        translationStatus: BilingualTranslationStatus,
        streamingMessage: String,
    ): String {
        val showingShortChinese = !showFullAnswer && answerShortChinese.isNotBlank()
        val baseChinese = if (showingShortChinese) answerShortChinese else answerChinese
        return when {
            baseChinese.isBlank() ->
                if (translationStatus == BilingualTranslationStatus.STREAMING) streamingMessage else ""
            showingShortChinese -> baseChinese
            translationStatus == BilingualTranslationStatus.STREAMING -> "$baseChinese\n$streamingMessage"
            else -> baseChinese
        }
    }

    fun displayAnswer(fullAnswer: String, shortAnswer: String, showFullAnswer: Boolean): String {
        val short = normalizedShortAnswer(fullAnswer, shortAnswer)
        return if (showFullAnswer) fullAnswer.ifBlank { short } else short
    }

    /**
     * Compares rendered plain text, not raw Markdown, so redrawing identical Markdown never
     * reports new answer content just because styling markers were stripped on the first render.
     */
    fun answerContentChanged(
        previousAnswerText: String,
        previousChineseText: String,
        nextAnswerMarkdown: String,
        nextChineseMarkdown: String,
    ): Boolean = previousAnswerText != OverlayMarkdown.parse(nextAnswerMarkdown).text ||
        previousChineseText != OverlayMarkdown.parse(nextChineseMarkdown).text

    fun revealChinese(effectiveLanguage: String, chineseVisible: Boolean): Boolean =
        effectiveLanguage != "en-US" || chineseVisible

    fun showChineseSection(
        effectiveLanguage: String,
        hasChinese: Boolean,
        chineseVisible: Boolean,
    ): Boolean = hasChinese && revealChinese(effectiveLanguage, chineseVisible)

    fun showChineseToggle(effectiveLanguage: String, hasChinese: Boolean, isReviewing: Boolean): Boolean =
        hasChinese && !isReviewing && effectiveLanguage == "en-US"

    /** V3: the answer-title Chinese switch appears only when this English answer has a translation. */
    fun showChineseHeaderToggle(effectiveLanguage: String, hasChinese: Boolean): Boolean =
        hasChinese && effectiveLanguage == "en-US"

    /**
     * V3: "Expand full answer" sits at the answer truncation edge only. Maximized mode removes
     * the button and lets the full answer scroll directly instead.
     */
    fun showFullAnswerEdgeButton(
        fullAnswer: String,
        shortAnswer: String,
        showFullAnswer: Boolean,
        maximized: Boolean,
        truncated: Boolean,
    ): Boolean {
        if (maximized || showFullAnswer || !truncated) return false
        val short = normalizedShortAnswer(fullAnswer, shortAnswer)
        return fullAnswer.isNotBlank() && short != fullAnswer
    }

    /**
     * V3: real truncation check for the currently displayed answer body. A short answer that is
     * fully visible must not show "Expand full text" just because a longer full answer exists.
     * Truncated means the laid-out TextView is ellipsized or clipped by its bounds, or the
     * answer content (English + optional Chinese reference) exceeds the scroll viewport.
     */
    fun answerBodyTruncated(
        layoutHeightPx: Int,
        layoutLineCount: Int,
        ellipsizedLineCount: Int,
        textViewHeightPx: Int,
        contentHeightPx: Int,
        viewportHeightPx: Int,
    ): Boolean {
        if (layoutHeightPx <= 0 || layoutLineCount <= 0 || viewportHeightPx <= 0) return false
        if (ellipsizedLineCount > 0) return true
        if (textViewHeightPx > 0 && layoutHeightPx > textViewHeightPx) return true
        return contentHeightPx > viewportHeightPx
    }

    /** V3: immediate-answer button mode/label; generating never allows a duplicate trigger. */
    fun immediateAnswerMode(
        generating: Boolean,
        requestPending: Boolean,
        reviewingHistory: Boolean,
    ): OverlayImmediateAnswerMode = when {
        !(generating || requestPending) -> OverlayImmediateAnswerMode.READY
        reviewingHistory -> OverlayImmediateAnswerMode.NEW_QUESTION_GENERATING
        else -> OverlayImmediateAnswerMode.GENERATING
    }

    fun immediateAnswerEnabled(generating: Boolean, requestPending: Boolean): Boolean =
        !(generating || requestPending)

    fun showFullAnswerToggle(fullAnswer: String, shortAnswer: String, showFullAnswer: Boolean): Boolean {
        val short = normalizedShortAnswer(fullAnswer, shortAnswer)
        return fullAnswer.isNotBlank() && (fullAnswer != short || showFullAnswer)
    }

    /**
     * Fast heuristic used before Android has laid out the two question TextViews. Live layout
     * additionally checks ellipsis/line count for exact overflow feedback.
     */
    fun questionNeedsExpand(
        questionBody: String,
        translationLine: String,
        compact: Boolean,
        answerFontSizeSp: Float = 15f,
    ): Boolean {
        val body = questionBody.trim()
        val translation = translationLine.trim()
        if (body.isEmpty() && translation.isEmpty()) return false
        val compactFactor = if (compact) 0.68f else 1f
        val fontFactor = when {
            answerFontSizeSp >= 20f -> 0.72f
            answerFontSizeSp >= 17f -> 0.86f
            else -> 1f
        }
        val scale = compactFactor * fontFactor
        val bodyLimit = 86f * scale
        val translationLimit = 34f * scale
        val bodyLong = body.length > bodyLimit || body.count { it == '\n' } >= 2
        val translationLong = translation.length > translationLimit
        return bodyLong || translationLong
    }
}
internal object OverlayMarkdown {
    private val blockRegex = Regex("```[^\\n]*\\r?\\n([\\s\\S]*?)```")
    private val inlineRegex = Regex("`([^`\\n]+)`|\\*\\*([^\\n*]+?)\\*\\*")
    private val headingRegex = Regex("^#{1,3}\\s+(.+)$")

    fun parse(raw: String): OverlayFormattedText {
        if (raw.isEmpty()) return OverlayFormattedText("", emptyList())
        val output = StringBuilder(raw.length)
        val spans = mutableListOf<OverlayTextSpan>()
        var cursor = 0
        for (match in blockRegex.findAll(raw)) {
            if (match.range.first > cursor) {
                appendProse(raw.substring(cursor, match.range.first), output, spans)
            }
            val code = match.groupValues[1].trimEnd('\r', '\n')
            val start = output.length
            output.append(code)
            val end = output.length
            if (end > start) {
                spans.add(OverlayTextSpan(start, end, OverlayTextSpanKind.CODE_BLOCK))
            }
            cursor = match.range.last + 1
        }
        if (cursor < raw.length) {
            appendProse(raw.substring(cursor), output, spans)
        }
        return OverlayFormattedText(output.toString(), spans)
    }

    private fun appendProse(
        text: String,
        output: StringBuilder,
        spans: MutableList<OverlayTextSpan>,
    ) {
        val lines = text.split('\n')
        lines.forEachIndexed { lineIndex, rawLine ->
            val heading = headingRegex.matchEntire(rawLine.trimEnd('\r'))
            if (heading != null) {
                val start = output.length
                appendInline(heading.groupValues[1], output, spans)
                val end = output.length
                if (end > start) {
                    spans.add(OverlayTextSpan(start, end, OverlayTextSpanKind.BOLD))
                }
            } else {
                appendInline(rawLine, output, spans)
            }
            if (lineIndex < lines.lastIndex) output.append('\n')
        }
    }

    private fun appendInline(
        line: String,
        output: StringBuilder,
        spans: MutableList<OverlayTextSpan>,
    ) {
        var cursor = 0
        for (match in inlineRegex.findAll(line)) {
            if (match.range.first > cursor) {
                output.append(line, cursor, match.range.first)
            }
            val code = match.groups[1]?.value
            val bold = match.groups[2]?.value
            val start = output.length
            if (code != null) {
                output.append(code)
                if (output.length > start) {
                    spans.add(OverlayTextSpan(start, output.length, OverlayTextSpanKind.INLINE_CODE))
                }
            } else if (bold != null) {
                output.append(bold)
                if (output.length > start) {
                    spans.add(OverlayTextSpan(start, output.length, OverlayTextSpanKind.BOLD))
                }
            }
            cursor = match.range.last + 1
        }
        if (cursor < line.length) {
            output.append(line, cursor, line.length)
        }
    }
}
