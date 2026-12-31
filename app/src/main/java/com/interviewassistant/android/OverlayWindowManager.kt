package com.interviewassistant.android

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.view.marginBottom
import androidx.core.view.marginTop

@SuppressLint("ClickableViewAccessibility")
class OverlayWindowManager(
    private var context: Context,
    private val onLocaleChanged: () -> Unit,
    private val onToggleFullAnswer: () -> Unit = {},
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var overlayView: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var isVisible = false
    private var isCollapsed = false
    private var localeTags = context.resources.configuration.locales.toLanguageTags()
    private val preferences = context.getSharedPreferences("overlay_customization", Context.MODE_PRIVATE)
    private var panelWidth = preferences.getInt("width", dp(380))
    private var panelHeight = preferences.getInt("height", dp(560))
    private var panelX = preferences.getInt("pos_x", dp(16))
    private var panelY = preferences.getInt("pos_y", dp(80))
    private var automaticHeight = preferences.getBoolean("automatic_height", true)
    private var renderedPanelHeight = panelHeight
    private var transparency = OverlayCustomization.clampTransparency(
        preferences.getFloat("transparency", 0.18f)
    )
    private var answerFontSizeSp = OverlayCustomization.resolveAnswerFontSizePreference(
        preferences.all[OverlayCustomization.FONT_SIZE_PREF_KEY],
        preferences.all[OverlayCustomization.LEGACY_FONT_SIZE_PREF_KEY],
    ).also { resolution ->
        if (resolution.migratedFromLegacy || resolution.legacyKeyPresent) {
            val editor = preferences.edit().putFloat(
                OverlayCustomization.FONT_SIZE_PREF_KEY,
                resolution.fontSizeSp,
            )
            if (resolution.legacyKeyPresent) {
                editor.remove(OverlayCustomization.LEGACY_FONT_SIZE_PREF_KEY)
            }
            editor.apply()
        }
    }.fontSizeSp
    private var securePrivacy = preferences.getBoolean("secure_privacy", false)
    private var answerUpdatesPaused = false
    private var answerUpdatesPending = false
    private var pendingAnswerCount = 0
    private var latestAnswerRetryStatus = ""
    private var hasNewQuestion = false
    private var chineseVisible = if (preferences.contains("chinese_collapsed")) {
        !preferences.getBoolean("chinese_collapsed", true)
    } else {
        preferences.getBoolean("chinese_visible", false)
    }
    private var moreMenuOpen = false
    private var lastContentEnglish = false
    private var lastHasChineseTranslation = false
    private var showRawQuestion = false
    private var questionExpanded = false
    private var questionCanExpand = false
    private var isMaximized = false
    private var normalBoundsSnapshot: OverlayWindowBounds? = null
    private var preCollapseBounds: OverlayWindowBounds? = null
    private var holdRestoredBounds = false
    private var immediateAnswerRequestPending = false
    private var immediateBusyRendered: Boolean? = null
    private var lastLiveQuestionId: Long? = null
    private var oralHistory: List<OralHistoryItem> = emptyList()
    private var latestQuestionId: Long? = null
    private var viewedQuestionId: Long? = null
    private var latestContent: OverlayContent? = null
    private var rawQuestionControl: TextView? = null
    private var reviewControl: TextView? = null
    private var retryTranslationControl: TextView? = null
    private var fullAnswerToggleControl: TextView? = null
    private var immediateAnswerControl: TextView? = null
    private var maximizeControl: TextView? = null
    private var transcriptControl: TextView? = null
    private var headerRow: LinearLayout? = null
    private var questionCardView: LinearLayout? = null
    private var questionHeaderLabel: TextView? = null
    private var questionCapHint: TextView? = null
    private var questionScrollView: CappedScrollView? = null
    private var transcriptExpanded = false
    private var moreMenu: LinearLayout? = null
    private var newQuestionBanner: LinearLayout? = null
    private var newQuestionBannerText: TextView? = null
    private var newQuestionBannerAction: TextView? = null
    private var bannerNormalBackground: GradientDrawable? = null
    private var bannerPausedBackground: GradientDrawable? = null
    private var answerViewportView: FrameLayout? = null

    /**
     * Question area lives inside a height-capped ScrollView so a long question plus its always
     * visible Chinese meaning can scroll within the card instead of squeezing the English answer
     * or the translation retry entry off a fixed 240x260dp narrow panel (AI-154: 48dp controls).
     */
    private class CappedScrollView(context: Context) : ScrollView(context) {
        var maxHeightPx: Int = Int.MAX_VALUE
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val cap = maxHeightPx
            if (cap == Int.MAX_VALUE) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            } else {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap.coerceAtLeast(1), MeasureSpec.AT_MOST))
            }
        }
    }

    private var historyIndex: Int? = null
    private var historyCount: Int = 0

    private var questionText: TextView? = null
    private var questionRawText: TextView? = null
    private var questionTranslationText: TextView? = null
    private var translationNoticeControl: TextView? = null
    private var answerText: TextView? = null
    private var answerCardView: LinearLayout? = null
    private var answerLabelText: TextView? = null
    private var chineseSectionContainer: LinearLayout? = null
    private var chineseToggleControl: TextView? = null
    private var chineseAnswerText: TextView? = null
    private var fullPanel: LinearLayout? = null
    private var compactLauncher: FrameLayout? = null
    private var panelBackground: GradientDrawable? = null
    private var adjustPanel: LinearLayout? = null
    private var heightLabel: TextView? = null
    private var autoHeightControl: TextView? = null
    private var privacyControl: TextView? = null
    private var historyBar: LinearLayout? = null
    private var historyPrevControl: TextView? = null
    private var historyIndicatorControl: TextView? = null
    private var historyNextControl: TextView? = null
    private var answerScrollView: ScrollView? = null
    private var answerHeightUpdatePending: Boolean = false
    private var pauseAnswerUpdatesControl: TextView? = null
    private val resizeForAnswer = Runnable { updateHeightForAnswer() }
    private val answerLayoutListener = ViewTreeObserver.OnGlobalLayoutListener {
        refreshQuestionHeader()
        refreshFullAnswerEdgeButton()
        scheduleAnswerHeightUpdate()
    }

    private val isNightMode: Boolean
        get() = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

    fun show() {
        if (isVisible) return
        isMaximized = false
        normalBoundsSnapshot = null
        preCollapseBounds = null
        holdRestoredBounds = false
        answerHeightUpdatePending = false
        moreMenuOpen = false
        immediateAnswerRequestPending = false
        immediateBusyRendered = null

        val rootView = FrameLayout(context).apply { setBackgroundColor(0x00000000) }
        compactLauncher = createCompactLauncher()
        rootView.addView(compactLauncher)
        fullPanel = createFullPanel()
        rootView.addView(fullPanel)
        overlayView = rootView
        updateCollapseState(false)

        params = WindowManager.LayoutParams().apply {
            type = if (Build.VERSION.SDK_INT >= 26) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            format = PixelFormat.TRANSLUCENT
            flags = OverlayCustomization.windowFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                securePrivacy,
                WindowManager.LayoutParams.FLAG_SECURE,
            )
            val bounds = availableBounds()
            panelWidth = normalizedWidth(panelWidth, bounds.first)
            panelHeight = normalizedHeight(panelHeight, bounds.second)
            renderedPanelHeight = initialRenderedHeight(bounds.second)
            width = panelWidth
            height = renderedPanelHeight
            val initial = OverlayCustomization.initialPosition(
                preferredX = panelX,
                preferredY = panelY,
                panelWidth = panelWidth,
                panelHeight = renderedPanelHeight,
                availableWidth = bounds.first,
                availableHeight = bounds.second,
            )
            x = initial.first
            y = initial.second
            gravity = Gravity.TOP or Gravity.START
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false
        applyCompactLayout()
        rootView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params?.x ?: 0
                    initialY = params?.y ?: 0
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val currentParams = params ?: return@setOnTouchListener false
                    val bounds = availableBounds()
                    currentParams.x = OverlayCustomization.clampPosition(
                        initialX + (event.rawX - initialTouchX).toInt(), currentParams.width, bounds.first
                    )
                    currentParams.y = OverlayCustomization.clampPosition(
                        initialY + (event.rawY - initialTouchY).toInt(), currentParams.height, bounds.second
                    )
                    panelX = currentParams.x
                    panelY = currentParams.y
                    moved = true
                    overlayView?.let { windowManager.updateViewLayout(it, currentParams) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        preferences.edit().putInt("pos_x", panelX).putInt("pos_y", panelY).apply()
                    }
                    moved = false
                    true
                }
                else -> false
            }
        }

        rootView.viewTreeObserver.addOnGlobalLayoutListener(answerLayoutListener)
        windowManager.addView(rootView, params)
        isVisible = true
        context.registerComponentCallbacks(configurationCallbacks)
    }

    private fun createCompactLauncher() = FrameLayout(context).apply {
        layoutParams = FrameLayout.LayoutParams(dp(64), dp(52))
        background = roundedBackground(0xE6121D30.toInt(), 0x267DD3FC, radiusDp = 22)
        val expandButton = control(context.getString(R.string.overlay_action_expand), 56) { updateCollapseState(false) }
        addView(expandButton, FrameLayout.LayoutParams(-1, -1))
    }

    private fun createFullPanel(): LinearLayout {
        val bounds = availableBounds()
        panelWidth = normalizedWidth(panelWidth, bounds.first)
        panelHeight = normalizedHeight(panelHeight, bounds.second)
        val primaryText = 0xFFF4F9FF.toInt()
        val secondaryText = 0xFFB9CBE0.toInt()
        val panelAlpha = (255 * (1f - transparency)).toInt().coerceIn(64, 255)
        val cardAlpha = (panelAlpha * 0.62f).toInt()
        val panelColor = (panelAlpha shl 24) or 0x00060B14
        val cardColor = (cardAlpha shl 24) or 0x00121D30
        val borderColor = 0x267DD3FC

        return LinearLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(14))
            panelBackground = roundedBackground(panelColor, borderColor)
            background = panelBackground
            elevation = dp(10).toFloat()

            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                immediateAnswerControl = TextView(context).apply {
                    text = context.getString(R.string.overlay_action_immediate_answer)
                    textSize = 12f
                    setAutoSizeTextTypeUniformWithConfiguration(8, 12, 1, TypedValue.COMPLEX_UNIT_SP)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    minHeight = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
                    minWidth = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
                    setPadding(dp(2), 0, dp(2), 0)
                    setTextColor(0xFFFFFFFF.toInt())
                    background = roundedGradientBackground(
                        listOf(0xFF2196FF.toInt(), 0xFF0A74FF.toInt()),
                        stroke = 0x40FFFFFF,
                        radiusDp = 14,
                    )
                    isClickable = true
                    isFocusable = true
                    contentDescription = context.getString(R.string.overlay_action_immediate_answer)
                    setOnClickListener { triggerImmediateAnswer() }
                }
                val touch = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
                addView(immediateAnswerControl, LinearLayout.LayoutParams(0, touch, 1f))
                maximizeControl = iconControl("⤢", R.string.overlay_action_maximize) { toggleMaximize() }
                addView(maximizeControl, LinearLayout.LayoutParams(touch, touch))
                addView(iconControl("—", R.string.overlay_action_collapse) { updateCollapseState(true) },
                    LinearLayout.LayoutParams(touch, touch))
                addView(iconControl("⋯", R.string.overlay_action_more) { toggleMoreMenu() },
                    LinearLayout.LayoutParams(touch, touch))
            }
            headerRow = header
            addView(header)
            moreMenu = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBackground(cardColor, borderColor)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                isVisible = false
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    pauseAnswerUpdatesControl = control(answerUpdatesLabel(), 0) { onPauseCallback?.invoke() }
                    addView(pauseAnswerUpdatesControl, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(control(context.getString(R.string.overlay_action_stop_generation), 0) {
                        onStopGenerationCallback?.invoke()
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                })
                addView(control(context.getString(R.string.overlay_action_stop_assist), 0) {
                    onStopAssistCallback?.invoke()
                }, LinearLayout.LayoutParams(-1, -2))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    reviewControl = control(context.getString(R.string.overlay_action_review_previous), 0) {
                        toggleReviewQuestion()
                    }.apply { minHeight = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP) }
                    addView(reviewControl, LinearLayout.LayoutParams(0, -2, 1f))
                    rawQuestionControl = control(context.getString(R.string.overlay_action_raw), 0) {
                        toggleRawQuestion()
                    }.apply { minHeight = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP) }
                    addView(rawQuestionControl, LinearLayout.LayoutParams(0, -2, 1f))
                })
                retryTranslationControl = control(context.getString(R.string.bil_action_retry_translation), 0) {
                    moreMenuOpen = false
                    moreMenu?.isVisible = false
                    adjustPanel?.isVisible = false
                    scheduleAnswerHeightUpdate()
                    onRetryTranslationCallback?.invoke()
                }.apply {
                    isVisible = false
                    contentDescription = context.getString(R.string.bil_action_retry_translation)
                }
                moreMenu?.addView(retryTranslationControl, LinearLayout.LayoutParams(-1, -2))
                addView(control(context.getString(R.string.overlay_action_adjust), 0) { toggleAdjustments() },
                    LinearLayout.LayoutParams(-1, -2))
            }
            addView(moreMenu)

            newQuestionBanner = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                bannerNormalBackground = roundedBackground(cardColor, borderColor)
                bannerPausedBackground = roundedBackground(0x40FF9800, 0xCCFFB300.toInt())
                background = bannerNormalBackground
                setPadding(dp(8), dp(2), dp(4), dp(2))
                isVisible = false
                isClickable = true
                setOnClickListener { onBannerClicked() }
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) }
                newQuestionBannerText = TextView(context).apply {
                    textSize = 11f
                    setTextColor(primaryText)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setOnClickListener { onBannerClicked() }
                }
                addView(newQuestionBannerText, LinearLayout.LayoutParams(0, -2, 1f))
                newQuestionBannerAction = control(context.getString(R.string.overlay_action_back_to_latest), 0) {
                    onBannerClicked()
                }.apply {
                    minHeight = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
                    textSize = 11f
                    setTypeface(typeface, Typeface.BOLD)
                }
                addView(newQuestionBannerAction, LinearLayout.LayoutParams(-2, -2))
            }
            addView(newQuestionBanner)

            historyBar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isVisible = historyCount > 0
                historyPrevControl = control(context.getString(R.string.overlay_history_prev), 0) {
                    onHistoryPreviousCallback?.invoke()
                }
                historyIndicatorControl = control(historyIndicatorLabel(), 0) {
                    onHistoryLatestCallback?.invoke()
                }
                historyNextControl = control(context.getString(R.string.overlay_history_next), 0) {
                    onHistoryNextCallback?.invoke()
                }
                addView(historyPrevControl, LinearLayout.LayoutParams(0, -2, 1f))
                addView(historyIndicatorControl, LinearLayout.LayoutParams(0, -2, 1.3f))
                addView(historyNextControl, LinearLayout.LayoutParams(0, -2, 1f))
            }
            moreMenu?.addView(historyBar, LinearLayout.LayoutParams(-1, -2))

            adjustPanel = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBackground(cardColor, borderColor)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                isVisible = false
                val widthLabel = context.getString(R.string.overlay_label_width)
                addView(sliderRow(widthLabel, panelWidth, bounds.first, ::resizeWidth) {
                    "$widthLabel ${panelWidth / context.resources.displayMetrics.density.toInt().coerceAtLeast(1)} dp"
                })
                heightLabel = TextView(context).apply {
                    text = heightValueLabel()
                    textSize = 11f
                    setTextColor(secondaryText)
                    minWidth = dp(78)
                }
                val heightRow = sliderRow(heightTitle(), panelHeight, bounds.second, ::resizeHeight) {
                    heightValueLabel()
                }
                heightRow.removeViewAt(0)
                heightRow.addView(heightLabel, 0)
                addView(heightRow)
                val transparencyLabel = context.getString(R.string.overlay_label_transparency)
                addView(sliderRow(transparencyLabel, (transparency * 100).toInt(), 75, ::setTransparency) {
                    "$transparencyLabel ${(transparency * 100).toInt()}%"
                })
                val fontSizeLabel = context.getString(R.string.overlay_label_font_size)
                val fontRange = (OverlayCustomization.MAX_FONT_SIZE_SP - OverlayCustomization.MIN_FONT_SIZE_SP).toInt()
                addView(sliderRow(
                    fontSizeLabel,
                    (answerFontSizeSp - OverlayCustomization.MIN_FONT_SIZE_SP).toInt(),
                    fontRange,
                    ::setFontSizeProgress,
                ) {
                    "$fontSizeLabel ${answerFontSizeSp.toInt()} sp"
                })
                autoHeightControl = control(autoHeightLabel(), 112) { toggleAutomaticHeight() }
                addView(autoHeightControl)
                privacyControl = control(privacyLabel(), 112) { toggleSecurePrivacy() }
                addView(privacyControl)
                addView(control(context.getString(R.string.overlay_action_reset), 96) { resetCustomization() })
            }
            moreMenu?.addView(adjustPanel, LinearLayout.LayoutParams(-1, -2))

            // Compact live transcript row: independent of question judgment and answer status,
            // shows interim (partial) or latest other-speaker final line; tap to expand/collapse.
            transcriptControl = TextView(context).apply {
                text = context.getString(R.string.overlay_transcript_label_idle) + " · " +
                    context.getString(R.string.overlay_transcript_placeholder)
                textSize = 11f
                setTextColor(primaryText)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                background = roundedBackground(cardColor, borderColor)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(4)
                }
                isClickable = true
                isFocusable = true
                contentDescription = context.getString(R.string.overlay_transcript_expand)
                setOnClickListener { toggleTranscriptExpanded() }
            }
            moreMenu?.addView(transcriptControl, LinearLayout.LayoutParams(-1, -2))
            moreMenu?.addView(control(context.getString(R.string.action_close), 0) {
                onCloseCallback?.invoke() ?: hide()
            }, LinearLayout.LayoutParams(-1, -2))

            val questionCard = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = roundedBackground(cardColor, borderColor)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(6)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { toggleQuestionExpanded() }
            }
            questionCardView = questionCard
            val questionHeader = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(-1, -2)
            }
            questionHeaderLabel = TextView(context).apply {
                text = context.getString(R.string.overlay_question_label_latest)
                textSize = 10f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(secondaryText)
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            questionHeader.addView(questionHeaderLabel)
            questionCapHint = TextView(context).apply {
                textSize = 10f
                setTextColor(0xFF5AC8FA.toInt())
                minHeight = dp(20)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), 0, 0, 0)
                isVisible = false
            }
            questionHeader.addView(questionCapHint)
            questionCard.addView(questionHeader)
            val questionScroll = CappedScrollView(context).apply {
                isFillViewport = false
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                isVerticalScrollBarEnabled = true
            }
            questionScrollView = questionScroll
            val questionContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = FrameLayout.LayoutParams(-1, -2)
            }
            questionText = TextView(context).apply {
                text = context.getString(R.string.overlay_waiting_question)
                textSize = OverlayCustomization.questionFontSizeSp(answerFontSizeSp)
                setTextColor(primaryText)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                setOnClickListener { toggleQuestionExpanded() }
            }
            questionContainer.addView(questionText)
            questionRawText = TextView(context).apply {
                textSize = 11f
                setTextColor(secondaryText)
                setPadding(0, dp(4), 0, 0)
                isVisible = false
                layoutParams = LinearLayout.LayoutParams(-1, -2)
            }
            questionContainer.addView(questionRawText)
            questionTranslationText = TextView(context).apply {
                textSize = 12.5f
                setTextColor(primaryText)
                setPadding(0, dp(4), 0, 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                isVisible = false
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                setOnClickListener { toggleQuestionExpanded() }
            }
            questionContainer.addView(questionTranslationText)
            questionScroll.addView(questionContainer)
            questionCard.addView(questionScroll)
            addView(questionCard)

            translationNoticeControl = TextView(context).apply {
                textSize = 11f
                setTextColor(primaryText)
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
                setPadding(dp(8), dp(5), dp(8), dp(5))
                background = roundedBackground(cardColor, borderColor)
                isClickable = true
                isFocusable = true
                isVisible = false
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(4)
                }
                setOnClickListener { onRetryTranslationCallback?.invoke() }
            }
            addView(translationNoticeControl)

            val answerCard = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBackground(cardColor, borderColor)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            }
            answerCardView = answerCard
            val answerHeader = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(-1, -2)
            }
            answerLabelText = TextView(context).apply {
                text = context.getString(R.string.overlay_label_spoken_suggestion)
                textSize = 11f
                setTextColor(secondaryText)
                setTypeface(typeface, Typeface.BOLD)
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            answerHeader.addView(answerLabelText)
            chineseToggleControl = control(chineseToggleLabel(), 48) { toggleChineseVisible() }.apply {
                minHeight = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
                minWidth = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(6), 0, dp(6), 0)
                setTextColor(0xFF5AC8FA.toInt())
                background = roundedBackground(
                    0x330A84FF,
                    0x665AC8FA,
                )
                contentDescription = context.getString(R.string.overlay_action_show_chinese)
                isVisible = false
            }
            answerHeader.addView(
                chineseToggleControl,
                LinearLayout.LayoutParams(-2, dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)),
            )
            answerCard.addView(answerHeader)
            val scrollView = ScrollView(context).apply {
                isFillViewport = false
                layoutParams = LinearLayout.LayoutParams(-1, -2)
            }
            answerScrollView = scrollView
            val answerContentContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = FrameLayout.LayoutParams(-1, -2)
            }
            val answerEdgeLayoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                refreshFullAnswerEdgeButton()
            }
            scrollView.addOnLayoutChangeListener(answerEdgeLayoutListener)
            answerContentContainer.addOnLayoutChangeListener(answerEdgeLayoutListener)
            answerText = TextView(context).apply {
                text = context.getString(R.string.overlay_waiting_answer)
                textSize = answerFontSizeSp
                setTextColor(primaryText)
                setLineSpacing(dp(2).toFloat(), 1.0f)
                setTextIsSelectable(false)
                layoutParams = LinearLayout.LayoutParams(-1, -2)
            }
            answerText?.addOnLayoutChangeListener(answerEdgeLayoutListener)
            answerContentContainer.addView(answerText)
            chineseSectionContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                isVisible = false
                setPadding(0, dp(8), 0, 0)
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                val chineseHeader = TextView(context).apply {
                    text = context.getString(R.string.bil_overlay_chinese_label)
                    textSize = 11f
                    setTextColor(secondaryText)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, 0, 0, dp(4))
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                }
                addView(chineseHeader)
                chineseAnswerText = TextView(context).apply {
                    textSize = OverlayCustomization.questionFontSizeSp(answerFontSizeSp)
                    setTextColor(secondaryText)
                    setLineSpacing(dp(2).toFloat(), 1.0f)
                    setTextIsSelectable(false)
                    isVisible = chineseVisible
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                }
                addView(chineseAnswerText)
            }
            answerContentContainer.addView(chineseSectionContainer)
            scrollView.addView(answerContentContainer)
            val answerViewport = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
                addView(scrollView, FrameLayout.LayoutParams(-1, -1))
                fullAnswerToggleControl = control(
                    context.getString(R.string.overlay_action_expand_full_text),
                    0,
                ) {
                    onToggleFullAnswer()
                }.apply {
                    textSize = 11f
                    minHeight = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
                    minWidth = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(12), 0, dp(12), 0)
                    contentDescription = context.getString(R.string.overlay_action_expand_full_text)
                    isVisible = false
                }
                addView(fullAnswerToggleControl, FrameLayout.LayoutParams(-2, -2).apply {
                    gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(2)
                })
            }
            answerViewportView = answerViewport
            answerCard.addView(answerViewport)
            addView(answerCard)
        }
    }

    private fun sliderRow(label: String, value: Int, maximum: Int, onChange: (Int) -> Unit, formatValue: () -> String) =
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            val valueText = TextView(context).apply {
                text = formatValue()
                textSize = 11f
                setTextColor(0xFFE2E8F0.toInt())
                minWidth = dp(78)
            }
            addView(valueText)
            addView(SeekBar(context).apply {
                progress = value.coerceIn(0, maximum)
                max = maximum
                contentDescription = label
                layoutParams = LinearLayout.LayoutParams(0, dp(OverlayCustomization.MIN_TOUCH_TARGET_DP), 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        onChange(progress)
                        valueText.text = formatValue()
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
                })
            })
        }

    private fun toggleMoreMenu() {
        holdRestoredBounds = false
        moreMenuOpen = !moreMenuOpen
        moreMenu?.isVisible = moreMenuOpen
        if (!moreMenuOpen) adjustPanel?.isVisible = false
        scheduleAnswerHeightUpdate()
    }

    private fun triggerImmediateAnswer() {
        if (!OverlayDisplayPolicy.immediateAnswerEnabled(isLiveGenerating(), immediateAnswerRequestPending)) return
        immediateAnswerRequestPending = true
        refreshImmediateAnswerControl()
        onImmediateAnswerCallback?.invoke()
        overlayView?.postDelayed({
            if (immediateAnswerRequestPending) {
                immediateAnswerRequestPending = false
                refreshImmediateAnswerControl()
            }
        }, 1500L)
    }

    private fun toggleAdjustments() {
        adjustPanel?.let {
            it.isVisible = !it.isVisible
            scheduleAnswerHeightUpdate()
        }
    }

    private fun toggleQuestionExpanded() {
        if (!questionExpanded && !questionCanExpand) return
        holdRestoredBounds = false
        questionExpanded = !questionExpanded
        applyQuestionCollapseState()
        scheduleAnswerHeightUpdate()
    }

    private fun applyQuestionCollapseState() {
        val expanded = questionExpanded
        questionText?.let { text ->
            val max = if (expanded) Int.MAX_VALUE else 2
            if (text.maxLines != max) text.maxLines = max
            text.ellipsize = if (expanded) null else TextUtils.TruncateAt.END
        }
        questionTranslationText?.let { text ->
            val max = if (expanded) Int.MAX_VALUE else 1
            if (text.maxLines != max) text.maxLines = max
            text.ellipsize = if (expanded) null else TextUtils.TruncateAt.END
        }
        refreshQuestionHeader()
        applyCompactLayout()
    }

    private fun refreshQuestionHeader() {
        questionHeaderLabel?.let { label ->
            val text = when {
                viewedQuestionId != null -> {
                    val index = oralHistory.indexOfFirst { it.id == viewedQuestionId }
                    if (index >= 0) {
                        context.getString(
                            R.string.overlay_question_label_history,
                            index + 1,
                            maxOf(oralHistory.size, index + 1),
                        )
                    } else {
                        context.getString(R.string.overlay_question_label_latest)
                    }
                }
                historyIndex != null && historyCount > 0 -> {
                    val index = historyIndex!!.coerceIn(0, historyCount - 1)
                    context.getString(R.string.overlay_question_label_history, index + 1, historyCount)
                }
                else -> context.getString(R.string.overlay_question_label_latest)
            }
            if (label.text.toString() != text) label.text = text
        }
        val canExpand = questionExpanded || questionNeedsExpandNow()
        questionCanExpand = canExpand
        questionCapHint?.let { hint ->
            hint.isVisible = questionExpanded || canExpand
            val text = context.getString(
                if (questionExpanded) R.string.overlay_question_expanded_hint
                else R.string.overlay_question_capped_hint,
            )
            if (hint.text.toString() != text) hint.text = text
        }
        answerLabelText?.let { label ->
            val base = context.getString(
                if (lastContentEnglish) R.string.bil_overlay_english_label
                else R.string.overlay_label_spoken_suggestion,
            )
            val historyPosition = when {
                viewedQuestionId != null -> oralHistory.indexOfFirst { it.id == viewedQuestionId }
                    .takeIf { it >= 0 }?.plus(1)
                historyIndex != null && historyCount > 0 -> (historyIndex!! + 1).coerceIn(1, historyCount)
                else -> null
            }
            val baseText = if (historyPosition != null) {
                context.getString(R.string.overlay_answer_label_history, base, historyPosition)
            } else {
                base
            }
            val retrySuffix = latestAnswerRetryStatus.takeIf { it.isNotBlank() && !isReviewingOld() }
            val text = if (retrySuffix != null) "$baseText · $retrySuffix" else baseText
            if (label.text.toString() != text) label.text = text
        }
    }

    private fun questionNeedsExpandNow(): Boolean {
        val compact = isCompactPanel()
        val body = plainInlineInfoText(questionText?.text?.toString().orEmpty())
        val translation = if (questionTranslationText?.isVisible == true) {
            plainInlineInfoText(questionTranslationText?.text?.toString().orEmpty())
        } else {
            ""
        }
        val heuristic = OverlayDisplayPolicy.questionNeedsExpand(body, translation, compact, answerFontSizeSp)
        val bodyOverflow = questionText?.layout?.let { layout ->
            layout.lineCount > 0 && layout.getEllipsisCount(layout.lineCount - 1) > 0
        } ?: false
        val translationOverflow = questionTranslationText?.layout?.let { layout ->
            layout.lineCount > 0 && layout.getEllipsisCount(layout.lineCount - 1) > 0
        } ?: false
        return heuristic || bodyOverflow || translationOverflow
    }

    private fun isLiveGenerating(): Boolean {
        val content = latestContent ?: return false
        return if (content.historyTurnId != null) content.liveGenerating else content.generating
    }

    private fun isReviewingOld(): Boolean =
        viewedQuestionId != null || historyIndex != null || latestContent?.historyTurnId != null

    private fun refreshImmediateAnswerControl() {
        val control = immediateAnswerControl ?: return
        val generating = isLiveGenerating()
        val mode = OverlayDisplayPolicy.immediateAnswerMode(
            generating = generating,
            requestPending = immediateAnswerRequestPending,
            reviewingHistory = isReviewingOld(),
        )
        val busy = mode != OverlayImmediateAnswerMode.READY
        val label = context.getString(
            when (mode) {
                OverlayImmediateAnswerMode.READY -> R.string.overlay_action_immediate_answer
                OverlayImmediateAnswerMode.GENERATING -> R.string.overlay_action_immediate_generating
                OverlayImmediateAnswerMode.NEW_QUESTION_GENERATING -> R.string.overlay_action_immediate_new_question
            },
        )
        if (control.text.toString() != label) control.text = label
        if (control.contentDescription?.toString() != label) control.contentDescription = label
        control.isEnabled = !busy
        control.isClickable = !busy
        control.alpha = if (busy) 0.9f else 1f
        if (immediateBusyRendered != busy) {
            immediateBusyRendered = busy
            control.background = if (busy) {
                roundedBackground(0x33121D30, 0x4D7DD3FC, radiusDp = 14)
            } else {
                roundedGradientBackground(
                    listOf(0xFF2196FF.toInt(), 0xFF0A74FF.toInt()),
                    stroke = 0x40FFFFFF,
                    radiusDp = 14,
                )
            }
            control.setTextColor(if (busy) 0xFFB9CBE0.toInt() else 0xFFFFFFFF.toInt())
        }
    }

    private fun onBannerClicked() {
        onOverlayLogEvent?.invoke(OverlayLogEvent.CLICK_NEW_QUESTION_BANNER)
        if (answerUpdatesPaused) {
            onPauseCallback?.invoke()
        } else {
            returnToLatestOrLive()
        }
    }

    private fun refreshNewQuestionBanner() {
        val banner = newQuestionBanner ?: return
        if (answerUpdatesPaused) {
            banner.isVisible = true
            banner.background = bannerPausedBackground
            newQuestionBannerText?.setTextColor(0xFFFFE0B2.toInt())
            newQuestionBannerText?.setTypeface(newQuestionBannerText?.typeface, Typeface.BOLD)
            newQuestionBannerText?.textSize = 12f
            newQuestionBannerAction?.setTextColor(0xFFFFD180.toInt())
            val count = pendingAnswerCount.coerceAtLeast(1)
            val text = if (answerUpdatesPending || pendingAnswerCount > 0) {
                context.getString(R.string.overlay_paused_pending_banner, count)
            } else {
                context.getString(R.string.overlay_paused_idle_banner)
            }
            if (newQuestionBannerText?.text?.toString() != text) {
                newQuestionBannerText?.text = text
            }
            newQuestionBannerText?.contentDescription = text
            val action = context.getString(R.string.overlay_action_resume_answer_updates)
            if (newQuestionBannerAction?.text?.toString() != action) {
                newQuestionBannerAction?.text = action
            }
            newQuestionBannerAction?.contentDescription = action
            return
        }
        banner.background = bannerNormalBackground
        newQuestionBannerText?.setTextColor(0xFFF4F9FF.toInt())
        newQuestionBannerText?.setTypeface(newQuestionBannerText?.typeface, Typeface.NORMAL)
        newQuestionBannerText?.textSize = 11f
        newQuestionBannerAction?.setTextColor(0xFFF4F9FF.toInt())
        val reviewing = isReviewingOld()
        val show = reviewing && hasNewQuestion
        banner.isVisible = show
        if (!show) return
        val action = context.getString(R.string.overlay_action_back_to_latest)
        if (newQuestionBannerAction?.text?.toString() != action) {
            newQuestionBannerAction?.text = action
        }
        newQuestionBannerAction?.contentDescription = action
        val (index, total) = when {
            viewedQuestionId != null -> {
                val position = oralHistory.indexOfFirst { it.id == viewedQuestionId }
                val currentTotal = oralHistory.size.coerceAtLeast(1)
                val shownIndex = (if (position >= 0) position + 1 else 1).coerceIn(1, currentTotal)
                shownIndex to currentTotal
            }
            historyIndex != null && historyCount > 0 -> {
                val currentIndex = (historyIndex!! + 1).coerceIn(1, historyCount)
                currentIndex to historyCount.coerceAtLeast(currentIndex)
            }
            else -> 1 to 1
        }
        val text = context.getString(
            if (isLiveGenerating()) R.string.overlay_new_question_banner_generating
            else R.string.overlay_new_question_banner,
            index,
            total,
        )
        if (newQuestionBannerText?.text?.toString() != text) {
            newQuestionBannerText?.text = text
        }
        newQuestionBannerText?.contentDescription = text
    }

    private fun refreshFullAnswerEdgeButton() {
        val control = fullAnswerToggleControl ?: return
        val label = context.getString(R.string.overlay_action_expand_full_text)
        if (control.text.toString() != label) control.text = label
        control.contentDescription = label

        val content = latestContent
        val full = content?.answer.orEmpty()
        val short = content?.answerShort.orEmpty()
        val showFull = content?.showFullAnswer == true
        // Terminal states hide immediately without waiting for a layout pass: collapsed,
        // history review, full answer already shown, or maximized (scrolls the full answer).
        val eligible = !isCollapsed && viewedQuestionId == null && content?.historyTurnId == null &&
            content != null && full.isNotBlank() && !showFull && !isMaximized &&
            OverlayDisplayPolicy.showFullAnswerEdgeButton(
                fullAnswer = full,
                shortAnswer = short,
                showFullAnswer = showFull,
                maximized = false,
                truncated = true,
            )
        if (!eligible) {
            if (control.isVisible) control.isVisible = false
            return
        }
        // Auto-height may still grow the viewport to fit this content. Keep the current state
        // while that resize is pending, then updateHeightForAnswer/layout recomputes once the
        // viewport settles, avoiding a show/hide flicker on every streaming token.
        if (answerHeightUpdatePending) return
        val scroll = answerScrollView ?: return
        val text = answerText ?: return
        val layout = text.layout ?: return
        val expectedText = OverlayMarkdown.parse(
            OverlayDisplayPolicy.displayAnswer(
                fullAnswer = full,
                shortAnswer = short,
                showFullAnswer = showFull || isMaximized,
            ),
        ).text
        // Wait for the layout that matches the newly set text/size instead of using stale
        // metrics (for example the maximized full answer during restore, or streaming growth);
        // layout listeners below and the root global-layout listener recompute.
        if (text.text.toString() != expectedText ||
            layout.text.toString() != expectedText ||
            text.isLayoutRequested || scroll.isLayoutRequested
        ) {
            return
        }
        val ellipsizedLines = (0 until layout.lineCount).count { line ->
            layout.getEllipsisCount(line) > 0
        }
        val contentHeight = scroll.getChildAt(0)?.height ?: 0
        val viewportHeight = (scroll.height - scroll.paddingTop - scroll.paddingBottom)
            .coerceAtLeast(0)
        val truncated = OverlayDisplayPolicy.answerBodyTruncated(
            layoutHeightPx = layout.height,
            layoutLineCount = layout.lineCount,
            ellipsizedLineCount = ellipsizedLines,
            textViewHeightPx = (text.height - text.paddingTop - text.paddingBottom)
                .coerceAtLeast(0),
            contentHeightPx = contentHeight,
            viewportHeightPx = viewportHeight,
        )
        val show = OverlayDisplayPolicy.showFullAnswerEdgeButton(
            fullAnswer = full,
            shortAnswer = short,
            showFullAnswer = showFull,
            maximized = isMaximized,
            truncated = truncated,
        )
        if (control.isVisible != show) control.isVisible = show
    }

    private fun refreshChineseToggleState() {
        val toggle = chineseToggleControl ?: return
        val shouldShow = OverlayDisplayPolicy.showChineseHeaderToggle(
            effectiveLanguage = lastContentEnglishAsLanguage(),
            hasChinese = lastHasChineseTranslation,
        )
        toggle.isVisible = shouldShow
        // A visible Chinese switch must always work; without a real answer translation there is no
        // disabled placeholder control at all.
        toggle.isEnabled = shouldShow
        toggle.isClickable = shouldShow
        toggle.isFocusable = shouldShow
        toggle.alpha = 1f
        val label = chineseToggleLabel()
        if (toggle.text.toString() != label) toggle.text = label
        toggle.contentDescription = context.getString(
            if (chineseVisible) R.string.overlay_action_hide_chinese
            else R.string.overlay_action_show_chinese,
        )
    }

    private fun lastContentEnglishAsLanguage(): String = if (lastContentEnglish) "en-US" else "zh-CN"

    private fun refreshAllV3Controls() {
        maximizeControl?.let { control ->
            val glyph = if (isMaximized) "⤡" else "⤢"
            if (control.text.toString() != glyph) control.text = glyph
            control.contentDescription = context.getString(
                if (isMaximized) R.string.overlay_action_restore else R.string.overlay_action_maximize,
            )
        }
        refreshImmediateAnswerControl()
        refreshQuestionHeader()
        refreshPauseAnswerUpdatesControl()
        refreshNewQuestionBanner()
        refreshFullAnswerEdgeButton()
        refreshChineseToggleState()
    }

    private fun currentDisplayedContent(): OverlayContent? =
        viewedQuestionId?.let { id ->
            oralHistory.firstOrNull { it.id == id }?.let(::contentForReview)
        } ?: latestContent

    private fun returnToLatestOrLive() {
        if (viewedQuestionId != null) {
            returnToLatest()
            return
        }
        if (historyIndex != null || latestContent?.historyTurnId != null) {
            hasNewQuestion = false
            onHistoryLatestCallback?.invoke()
            refreshNewQuestionBanner()
            refreshImmediateAnswerControl()
            refreshQuestionHeader()
            return
        }
        returnToLatest()
    }

    private fun resizeWidth(progress: Int) {
        holdRestoredBounds = false
        panelWidth = normalizedWidth(progress, availableBounds().first)
        persistCustomization()
        resizeWindow()
    }

    private fun resizeHeight(progress: Int) {
        holdRestoredBounds = false
        panelHeight = normalizedHeight(progress, availableBounds().second)
        renderedPanelHeight = initialRenderedHeight(availableBounds().second)
        heightLabel?.text = heightValueLabel()
        persistCustomization()
        resizeWindow()
    }

    private fun toggleAutomaticHeight() {
        holdRestoredBounds = false
        automaticHeight = !automaticHeight
        preferences.edit().putBoolean("automatic_height", automaticHeight).apply()
        autoHeightControl?.text = autoHeightLabel()
        heightLabel?.text = heightValueLabel()
        renderedPanelHeight = initialRenderedHeight(availableBounds().second)
        resizeWindow()
    }

    private fun autoHeightLabel() = context.getString(if (automaticHeight) R.string.overlay_auto_height_on else R.string.overlay_auto_height_off)

    private fun heightTitle() = context.getString(if (automaticHeight) R.string.overlay_label_min_height else R.string.overlay_label_height)

    private fun heightValueLabel() = "${heightTitle()} ${panelHeight / context.resources.displayMetrics.density.toInt().coerceAtLeast(1)} dp"

    private fun initialRenderedHeight(availableHeight: Int) =
        if (automaticHeight) panelHeight.coerceAtMost(OverlayCustomization.automaticHeightLimit(availableHeight)) else panelHeight

    private fun setTransparency(progress: Int) {
        transparency = OverlayCustomization.clampTransparency(progress / 100f)
        persistCustomization()
        refreshBackgrounds()
    }

    private fun setFontSizeProgress(progress: Int) {
        holdRestoredBounds = false
        answerFontSizeSp = OverlayCustomization.clampFontSizeSp(OverlayCustomization.MIN_FONT_SIZE_SP + progress)
        persistCustomization()
        answerText?.textSize = answerFontSizeSp
        questionText?.textSize = OverlayCustomization.questionFontSizeSp(answerFontSizeSp)
        chineseAnswerText?.textSize = OverlayCustomization.questionFontSizeSp(answerFontSizeSp)
        scheduleAnswerHeightUpdate()
    }

    private fun toggleSecurePrivacy() {
        securePrivacy = !securePrivacy
        preferences.edit().putBoolean("secure_privacy", securePrivacy).apply()
        privacyControl?.text = privacyLabel()
        val current = params ?: return
        current.flags = OverlayCustomization.windowFlags(
            current.flags,
            securePrivacy,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        overlayView?.let { windowManager.updateViewLayout(it, current) }
    }

    private fun privacyLabel() = context.getString(
        if (securePrivacy) R.string.overlay_privacy_on else R.string.overlay_privacy_off
    )

    private fun resetCustomization() {
        val bounds = availableBounds()
        panelWidth = normalizedWidth(dp(380), bounds.first)
        panelHeight = normalizedHeight(dp(560), bounds.second)
        panelX = dp(16)
        panelY = dp(80)
        automaticHeight = true
        renderedPanelHeight = initialRenderedHeight(bounds.second)
        transparency = 0.18f
        answerFontSizeSp = OverlayCustomization.DEFAULT_FONT_SIZE_SP
        chineseVisible = false
        securePrivacy = false
        preferences.edit()
            .putBoolean("automatic_height", true)
            .putBoolean("chinese_visible", false)
            .putBoolean("secure_privacy", false)
            .putInt("pos_x", panelX)
            .putInt("pos_y", panelY)
            .remove(OverlayCustomization.LEGACY_FONT_SIZE_PREF_KEY)
            .apply()
        persistCustomization()
        params?.let { current ->
            current.x = OverlayCustomization.clampPosition(panelX, panelWidth, bounds.first)
            current.y = OverlayCustomization.clampPosition(panelY, renderedPanelHeight, bounds.second)
            current.flags = OverlayCustomization.windowFlags(
                current.flags,
                securePrivacy,
                WindowManager.LayoutParams.FLAG_SECURE,
            )
        }
        resizeWindow()
        refreshBackgrounds()
        recreatePanel()
    }

    private fun persistCustomization() {
        preferences.edit().putInt("width", panelWidth).putInt("height", panelHeight)
            .putFloat("transparency", transparency)
            .putFloat(OverlayCustomization.FONT_SIZE_PREF_KEY, answerFontSizeSp)
            .remove(OverlayCustomization.LEGACY_FONT_SIZE_PREF_KEY)
            .apply()
    }

    private fun resizeWindow() {
        val current = params ?: return
        if (isMaximized) {
            applyMaximizedBounds()
            applyCompactLayout()
            refreshAllV3Controls()
            overlayView?.let { windowManager.updateViewLayout(it, current) }
            return
        }
        val bounds = availableBounds()
        panelWidth = normalizedWidth(panelWidth, bounds.first)
        panelHeight = normalizedHeight(panelHeight, bounds.second)
        val collapsedHeight = dp(52).coerceAtMost(bounds.second)
        current.width = normalizedWidth(panelWidth, bounds.first)
        current.height = if (isCollapsed) collapsedHeight else renderedPanelHeight.coerceAtMost(bounds.second)
        current.x = OverlayCustomization.clampPosition(current.x, current.width, bounds.first)
        current.y = OverlayCustomization.clampPosition(current.y, current.height, bounds.second)
        applyCompactLayout()
        refreshAllV3Controls()
        overlayView?.let { windowManager.updateViewLayout(it, current) }
    }

    private fun screenBounds(): OverlayWindowBounds {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val b = metrics.bounds
            return OverlayWindowBounds(b.left, b.top, b.width(), b.height())
        }
        val metrics = context.resources.displayMetrics
        return OverlayWindowBounds(0, 0, metrics.widthPixels, metrics.heightPixels)
    }

    /** Real system insets only: status/navigation bars, display cutout, mandatory gesture area. */
    private fun systemSafeInsets(): OverlayWindowInsets {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val types = WindowInsets.Type.systemBars() or
                WindowInsets.Type.displayCutout() or
                WindowInsets.Type.mandatorySystemGestures()
            val insets = metrics.windowInsets.getInsets(types)
            return OverlayWindowInsets(insets.left, insets.top, insets.right, insets.bottom)
        }
        val resources = context.resources
        val statusId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val navId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val top = if (statusId > 0) resources.getDimensionPixelSize(statusId) else dp(24)
        val bottom = if (navId > 0) resources.getDimensionPixelSize(navId) else dp(24)
        return OverlayWindowInsets(top = top, bottom = bottom)
    }

    private fun safeFrame(): OverlayWindowBounds = OverlayCustomization.maximizedWindowBounds(
        screen = screenBounds(),
        insets = systemSafeInsets(),
    )

    private fun applyMaximizedBounds() {
        val current = params ?: return
        val frame = safeFrame()
        current.x = frame.x
        current.y = frame.y
        current.width = frame.width
        current.height = frame.height
        renderedPanelHeight = frame.height
    }

    private fun toggleMaximize() {
        if (isCollapsed) {
            updateCollapseState(false)
            return
        }
        if (isMaximized) restoreFromMaximized() else maximizeWindow()
    }

    private fun maximizeWindow() {
        val current = params ?: return
        if (isMaximized) return
        normalBoundsSnapshot = OverlayWindowBounds(current.x, current.y, current.width, current.height)
        isMaximized = true
        moreMenuOpen = false
        moreMenu?.isVisible = false
        adjustPanel?.isVisible = false
        applyMaximizedBounds()
        applyCompactLayout()
        refreshAllV3Controls()
        overlayView?.let { windowManager.updateViewLayout(it, current) }
        val content = currentDisplayedContent() ?: latestContent
        if (content != null) {
            renderContent(content, preserveScroll = true)
            overlayView?.post { answerScrollView?.scrollTo(0, 0) }
        }
    }

    private fun restoreFromMaximized() {
        val current = params ?: return
        val saved = normalBoundsSnapshot
        isMaximized = false
        holdRestoredBounds = true
        if (saved != null) {
            val restored = OverlayCustomization.restoreWindowBounds(saved, safeFrame())
            current.x = restored.x
            current.y = restored.y
            current.width = restored.width
            current.height = restored.height
            panelX = restored.x
            panelY = restored.y
            renderedPanelHeight = restored.height
        } else {
            val bounds = availableBounds()
            current.width = normalizedWidth(panelWidth, bounds.first)
            renderedPanelHeight = initialRenderedHeight(bounds.second)
            current.height = renderedPanelHeight
            current.x = OverlayCustomization.clampPosition(current.x, current.width, bounds.first)
            current.y = OverlayCustomization.clampPosition(current.y, current.height, bounds.second)
        }
        normalBoundsSnapshot = null
        applyCompactLayout()
        refreshAllV3Controls()
        overlayView?.let { windowManager.updateViewLayout(it, current) }
        val content = currentDisplayedContent() ?: latestContent
        if (content != null) {
            renderContent(content, preserveScroll = true)
            overlayView?.post { answerScrollView?.scrollTo(0, 0) }
        }
    }

    private fun isCompactPanel(): Boolean {
        val bounds = availableBounds()
        val effectiveHeight = if (isMaximized) (params?.height ?: safeFrame().height) else panelHeight
        val effectiveWidth = if (isMaximized) (params?.width ?: safeFrame().width) else minOf(panelWidth, params?.width ?: panelWidth)
        return OverlayCustomization.isCompactOverlay(
            panelHeightPx = effectiveHeight,
            availableHeightPx = bounds.second,
            density = context.resources.displayMetrics.density,
            panelWidthPx = effectiveWidth,
        )
    }

    /**
     * V3 compact adaptation (default 380dp, 240dp narrow and maximized): stable 48dp icon
     * header, capped question card, no bottom bar/status row/local-mic row. The answer card
     * always reaches the panel bottom so its opener and streaming cursor stay visible.
     */
    private fun applyCompactLayout() {
        val compact = isCompactPanel()
        val density = context.resources.displayMetrics.density
        val panel = fullPanel ?: return
        val padL = dp(if (compact) 8 else 16)
        val padT = dp(if (compact) 4 else 12)
        val padR = dp(if (compact) 8 else 16)
        val padB = dp(if (compact) 4 else 14)
        if (panel.paddingLeft != padL || panel.paddingTop != padT ||
            panel.paddingRight != padR || panel.paddingBottom != padB
        ) {
            panel.setPadding(padL, padT, padR, padB)
        }
        headerRow?.let { row ->
            val target = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
            for (index in 0 until row.childCount) {
                val child = row.getChildAt(index)
                if (child.minimumHeight != target) child.minimumHeight = target
                val tv = child as? TextView
                if (tv != null && index != 0) {
                    val size = if (compact) 17f else 18f
                    if (tv.textSize != size) tv.textSize = size
                }
            }
        }
        answerLabelText?.let { label ->
            if (!label.isVisible) label.isVisible = true
            val size = if (compact) 10f else 11f
            if (label.textSize != size) label.textSize = size
        }
        chineseToggleControl?.let { toggle ->
            val size = if (compact) 10f else 11f
            if (toggle.textSize != size) toggle.textSize = size
        }
        questionCardView?.let { card ->
            val h = dp(if (compact) 6 else 10)
            val v = dp(if (compact) 3 else 6)
            if (card.paddingLeft != h || card.paddingTop != v || card.paddingRight != h || card.paddingBottom != v) {
                card.setPadding(h, v, h, v)
            }
            val lp = card.layoutParams as? LinearLayout.LayoutParams
            val margin = dp(if (compact) 4 else 6)
            if (lp != null && lp.topMargin != margin) {
                lp.topMargin = margin
                card.layoutParams = lp
            }
        }
        questionHeaderLabel?.let { label ->
            val size = if (compact) 9f else 10f
            if (label.textSize != size) label.textSize = size
        }
        questionCapHint?.let { hint ->
            val size = if (compact) 9f else 10f
            if (hint.textSize != size) hint.textSize = size
            val minH = dp(if (compact) 18 else 22)
            if (hint.minimumHeight != minH) hint.minimumHeight = minH
        }
        answerCardView?.let { card ->
            val h = dp(if (compact) 6 else 10)
            val v = dp(if (compact) 4 else 8)
            if (card.paddingLeft != h || card.paddingTop != v || card.paddingRight != h || card.paddingBottom != v) {
                card.setPadding(h, v, h, v)
            }
        }
        translationNoticeControl?.let { notice ->
            val hPad = dp(if (compact) 4 else 8)
            val vPad = dp(if (compact) 2 else 5)
            if (notice.paddingLeft != hPad || notice.paddingTop != vPad ||
                notice.paddingRight != hPad || notice.paddingBottom != vPad
            ) {
                notice.setPadding(hPad, vPad, hPad, vPad)
            }
            val size = if (compact) 10f else 11f
            if (notice.textSize != size) notice.textSize = size
            val maxLines = if (compact) 2 else Int.MAX_VALUE
            if (notice.maxLines != maxLines) notice.maxLines = maxLines
            notice.ellipsize = if (compact) TextUtils.TruncateAt.END else null
            val noticeMinH = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
            if (notice.minimumHeight != noticeMinH) notice.minimumHeight = noticeMinH
        }
        transcriptControl?.let { tv ->
            val size = if (compact) 10f else 11f
            if (tv.textSize != size) tv.textSize = size
        }
        newQuestionBannerText?.let { tv ->
            val size = if (compact) 10f else 11f
            if (tv.textSize != size) tv.textSize = size
        }
        fullAnswerToggleControl?.let { toggle ->
            val minH = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
            if (toggle.minimumHeight != minH) toggle.minimumHeight = minH
            val size = if (compact) 10f else 11f
            if (toggle.textSize != size) toggle.textSize = size
        }
        questionScrollView?.let { scroll ->
            val height = (params?.height ?: renderedPanelHeight).coerceAtLeast(1)
            val maxH = OverlayCustomization.questionScrollMaxHeight(
                panelHeightPx = height,
                density = density,
                compact = compact,
                expanded = questionExpanded,
                maximized = isMaximized,
                reserveNotice = translationNoticeControl?.isVisible == true,
            )
            if (scroll.maxHeightPx != maxH) {
                scroll.maxHeightPx = maxH
                scroll.requestLayout()
            }
        }
    }

    private fun refreshBackgrounds() {
        val alpha = (255 * (1f - transparency)).toInt().coerceIn(64, 255)
        panelBackground?.setColor((alpha shl 24) or 0x00060B14)
    }

    private fun recreatePanel() {
        holdRestoredBounds = false
        val root = overlayView as? FrameLayout ?: return
        fullPanel?.let(root::removeView)
        fullPanel = createFullPanel()
        root.addView(fullPanel)
        applyCompactLayout()
        updateCollapseState(isCollapsed)
        val reviewContent = viewedQuestionId?.let { id ->
            oralHistory.firstOrNull { it.id == id }?.let(::contentForReview)
        }
        (reviewContent ?: latestContent)?.let { renderContent(it, preserveScroll = true) }
        refreshReviewControl()
        updateHistoryNavigation(historyIndex, historyCount)
    }

    private fun availableBounds(): Pair<Int, Int> {
        val safe = safeFrame()
        return (safe.width - dp(16)).coerceAtLeast(1) to safe.height.coerceAtLeast(1)
    }

    private fun normalizedWidth(value: Int, available: Int) =
        OverlayCustomization.clampDimension(
            value,
            dp(OverlayCustomization.COMPACT_MIN_WIDTH_DP).coerceAtMost(available),
            available,
        )

    private fun normalizedHeight(value: Int, available: Int) =
        OverlayCustomization.clampDimension(
            value,
            dp(OverlayCustomization.COMPACT_MIN_HEIGHT_DP).coerceAtMost(available),
            available,
        )

    private fun control(label: String, widthDp: Int, onClick: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        minHeight = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
        minWidth = dp(widthDp)
        setPadding(dp(3), 0, dp(3), 0)
        setTextColor(0xFFF4F9FF.toInt())
        background = roundedBackground(0x14FFFFFF, 0x267DD3FC, radiusDp = 12)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun iconControl(glyph: String, contentDescRes: Int, onClick: () -> Unit) = TextView(context).apply {
        text = glyph
        textSize = 18f
        gravity = Gravity.CENTER
        minHeight = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
        minWidth = dp(OverlayCustomization.MIN_TOUCH_TARGET_DP)
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(0xFFF4F9FF.toInt())
        background = roundedBackground(0x14FFFFFF, 0x267DD3FC, radiusDp = 12)
        contentDescription = context.getString(contentDescRes)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun roundedBackground(color: Int, stroke: Int = 0x00000000, radiusDp: Int = 20) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        if (stroke ushr 24 != 0) setStroke(dp(1), stroke)
    }

    private fun roundedGradientBackground(colors: List<Int>, stroke: Int = 0x00000000, radiusDp: Int = 20) =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors.toIntArray()).apply {
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke ushr 24 != 0) setStroke(dp(1), stroke)
        }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    private fun updateCollapseState(collapsed: Boolean) {
        val current = params
        if (collapsed && !isCollapsed && current != null) {
            preCollapseBounds = OverlayWindowBounds(current.x, current.y, current.width, current.height)
        }
        isCollapsed = collapsed
        compactLauncher?.isVisible = collapsed
        fullPanel?.isVisible = !collapsed
        if (current != null && isVisible) {
            if (collapsed) {
                val frame = safeFrame()
                val launcherWidth = dp(64).coerceAtMost(frame.width)
                val launcherHeight = dp(52).coerceAtMost(frame.height)
                current.width = launcherWidth
                current.height = launcherHeight
                renderedPanelHeight = launcherHeight
                current.x = current.x.coerceIn(frame.x, (frame.right - launcherWidth).coerceAtLeast(frame.x))
                current.y = current.y.coerceIn(frame.y, (frame.bottom - launcherHeight).coerceAtLeast(frame.y))
            } else if (isMaximized) {
                applyMaximizedBounds()
                applyCompactLayout()
                refreshAllV3Controls()
            } else {
                val fallback = preCollapseBounds
                if (fallback != null) {
                    val restored = OverlayCustomization.restoreWindowBounds(fallback, safeFrame())
                    current.width = restored.width
                    current.height = restored.height
                    current.x = restored.x
                    current.y = restored.y
                    panelX = restored.x
                    panelY = restored.y
                    renderedPanelHeight = restored.height
                    preCollapseBounds = null
                    holdRestoredBounds = true
                } else {
                    val bounds = availableBounds()
                    current.width = normalizedWidth(panelWidth, bounds.first)
                    renderedPanelHeight = initialRenderedHeight(bounds.second)
                    current.height = renderedPanelHeight
                    current.x = OverlayCustomization.clampPosition(current.x, current.width, bounds.first)
                    current.y = OverlayCustomization.clampPosition(current.y, current.height, bounds.second)
                }
                applyCompactLayout()
                refreshAllV3Controls()
            }
            overlayView?.let { windowManager.updateViewLayout(it, current) }
        }
    }

    internal fun updateContent(
        question: String,
        answer: String,
        generating: Boolean,
        status: String,
        offlinePreview: Boolean = false,
        questionTranslation: String = "",
        answerChinese: String = "",
        translationStatus: BilingualTranslationStatus = BilingualTranslationStatus.IDLE,
        questionTranslationStatus: BilingualTranslationStatus = BilingualTranslationStatus.IDLE,
        answerTranslationError: String = "",
        effectiveLanguage: String = "zh-CN",
        oralStatus: OralQuestionStatus = OralQuestionStatus.LISTENING,
        rawQuestion: String = "",
        questionId: Long? = null,
        oralHistory: List<OralHistoryItem> = emptyList(),
        answerShort: String = answer,
        answerShortChinese: String = "",
        showFullAnswer: Boolean = false,
        transcriptLine: String = "",
        transcriptFinal: Boolean = false,
        localMicConsent: Boolean = false,
        localMicActive: Boolean = false,
        localMicStatus: String = "",
        revision: Int = 1,
        retryDisabled: Boolean = false,
        retryBlockedMessage: String = "",
    ) {
        val content = OverlayContent(
            question = question,
            answer = answer,
            generating = generating,
            status = status,
            offlinePreview = offlinePreview,
            questionTranslation = questionTranslation,
            answerChinese = answerChinese,
            translationStatus = translationStatus,
            questionTranslationStatus = questionTranslationStatus,
            answerTranslationError = answerTranslationError,
            effectiveLanguage = effectiveLanguage,
            oralStatus = oralStatus,
            rawQuestion = rawQuestion,
            questionId = questionId,
            oralHistory = oralHistory,
            answerShort = answerShort,
            answerShortChinese = answerShortChinese,
            showFullAnswer = showFullAnswer,
            transcriptLine = transcriptLine,
            transcriptFinal = transcriptFinal,
            localMicConsent = localMicConsent,
            localMicActive = localMicActive,
            localMicStatus = localMicStatus,
            revision = revision,
            retryDisabled = retryDisabled,
            retryBlockedMessage = retryBlockedMessage,
        )
        updateContent(content)
    }

    /** Single full-payload entry used by OverlayService for live updates, history paging and locale refresh. */
    internal fun updateContent(content: OverlayContent) {
        val previous = latestContent
        val contentChanged = previous == null ||
            previous.question != content.question ||
            previous.answer != content.answer ||
            previous.answerShort != content.answerShort ||
            previous.questionTranslation != content.questionTranslation ||
            previous.answerChinese != content.answerChinese ||
            previous.answerShortChinese != content.answerShortChinese ||
            previous.showFullAnswer != content.showFullAnswer ||
            previous.generating != content.generating ||
            previous.oralStatus != content.oralStatus ||
            previous.captureSilenceWarning != content.captureSilenceWarning ||
            previous.captureDisconnected != content.captureDisconnected ||
            previous.effectiveLanguage != content.effectiveLanguage ||
            previous.historyTurnId != content.historyTurnId ||
            previous.questionId != content.questionId ||
            previous.translationStatus != content.translationStatus ||
            previous.questionTranslationStatus != content.questionTranslationStatus ||
            previous.answerRetryStatus != content.answerRetryStatus ||
            previous.localAnswerHighlights != content.localAnswerHighlights ||
            previous.answerEarlyWarning != content.answerEarlyWarning
        if (contentChanged) holdRestoredBounds = false
        latestContent = content
        oralHistory = content.oralHistory
        val questionId = content.questionId
        val incomingLiveId = content.liveQuestionId ?: if (content.historyTurnId == null) questionId else null
        val newLiveQuestion = incomingLiveId != null &&
            lastLiveQuestionId != null &&
            incomingLiveId != lastLiveQuestionId
        if (incomingLiveId != null) lastLiveQuestionId = incomingLiveId
        val newQuestion = questionId != null && latestQuestionId != null && questionId != latestQuestionId
        if (questionId != null) latestQuestionId = questionId
        if (viewedQuestionId != null && oralHistory.none { it.id == viewedQuestionId }) {
            viewedQuestionId = null
        }
        if (content.historyTurnId != null && viewedQuestionId != null) {
            // Explicit history paging always wins over an older oral-history review selection.
            viewedQuestionId = null
            hasNewQuestion = false
        }
        val reviewing = viewedQuestionId != null || content.historyTurnId != null
        if (reviewing && (newQuestion || newLiveQuestion)) {
            // V3: never force-jump while reviewing an older question; surface the gentle banner only.
            hasNewQuestion = true
        }
        if (viewedQuestionId != null) {
            // Manual review: never force-scroll or replace the viewed question; only flag the new one.
            renderLiveRows(content)
            refreshAllV3Controls()
            refreshReviewControl()
            return
        }
        if (!reviewing) {
            hasNewQuestion = false
        }
        renderContent(content)
        refreshReviewControl()
    }

    private fun renderLiveRows(content: OverlayContent) {
        val transcript = content.transcriptLine.trim()
        val transcriptLabel = context.getString(
            when {
                transcript.isBlank() -> R.string.overlay_transcript_label_idle
                content.transcriptFinal -> R.string.overlay_transcript_label_final
                else -> R.string.overlay_transcript_label_partial
            },
        )
        val body = transcript.ifBlank { context.getString(R.string.overlay_transcript_placeholder) }
        transcriptControl?.text = "$transcriptLabel · $body"
        transcriptControl?.maxLines = if (transcriptExpanded) 6 else 1
        transcriptControl?.ellipsize = if (transcriptExpanded) null else TextUtils.TruncateAt.END
        transcriptControl?.contentDescription = context.getString(
            if (transcriptExpanded) R.string.overlay_transcript_collapse
            else R.string.overlay_transcript_expand,
        )
    }

    private fun toggleTranscriptExpanded() {
        transcriptExpanded = !transcriptExpanded
        latestContent?.let { renderLiveRows(it) }
        scheduleAnswerHeightUpdate()
    }

    private fun phaseLabel(status: OralQuestionStatus, captureSilenceWarning: Boolean = false): String = context.getString(
        when (status) {
            OralQuestionStatus.LISTENING -> if (captureSilenceWarning) R.string.runtime_capture_no_peer_signal else R.string.overlay_phase_listening
            OralQuestionStatus.NEEDS_DETAIL -> R.string.overlay_phase_needs_detail
            OralQuestionStatus.ANSWERING -> R.string.overlay_phase_answering
            OralQuestionStatus.COMPLETED -> R.string.overlay_phase_completed
            OralQuestionStatus.FAILED -> R.string.overlay_phase_failed
            OralQuestionStatus.SUPERSEDED -> R.string.overlay_phase_completed
            OralQuestionStatus.SKIPPED -> R.string.overlay_phase_skipped
        },
    )

    private fun renderContent(content: OverlayContent, preserveScroll: Boolean = false) {
        applyCompactLayout()
        latestAnswerRetryStatus = if (content.historyTurnId == null) {
            UiMessageLocalizer.render(context, content.answerRetryStatus).trim()
        } else {
            ""
        }
        val retryStatusText = latestAnswerRetryStatus
        val cleanQuestion = content.question.substringAfterLast("\nQuestion: ").trim()
        val questionLabel = if (content.offlinePreview) context.getString(R.string.offline_preview_question) else cleanQuestion
        val questionPresentation = OverlayDisplayPolicy.questionPresentation(
            questionLabel = questionLabel,
            rawQuestion = content.rawQuestion,
            showRawQuestion = showRawQuestion,
            questionTranslation = content.questionTranslation,
        )
        val baseQuestion = if (questionLabel.isNotBlank()) context.getString(R.string.overlay_question_prefix, questionLabel)
            else if (content.captureDisconnected) context.getString(R.string.runtime_capture_service_disconnected)
            else context.getString(R.string.overlay_waiting_question)
        val isReviewing = viewedQuestionId != null || content.historyTurnId != null
        val questionFailedInfo = OverlayDisplayPolicy.questionMeaningFailed(
            questionTranslation = content.questionTranslation,
            questionTranslationStatus = content.questionTranslationStatus,
            isReviewing = isReviewing,
        )
        val displayedQuestion = OverlayDisplayPolicy.questionDisplayText(
            questionText = baseQuestion,
            showFailedInfoGlyph = questionFailedInfo,
        )
        val rawText = if (questionPresentation.rawTranscriptLine.isNotBlank()) {
            context.getString(R.string.asr_raw_transcript_inline, questionPresentation.rawTranscriptLine)
        } else ""
        val translationText = if (questionPresentation.translationLine.isNotBlank()) {
            context.getString(R.string.asr_bilingual_translation_inline, questionPresentation.translationLine)
        } else ""
        // Compare the real question body so adding/removing the passive inline glyph never looks
        // like a new question (no expansion reset or scroll jump when retry status changes).
        val questionChanged = plainInlineInfoText(questionText?.text?.toString().orEmpty()) != baseQuestion
        if (questionChanged) {
            questionExpanded = false
            if (!isReviewingOld()) hasNewQuestion = false
        }
        val oldAnswer = answerText?.text?.toString().orEmpty()
        val showFullNow = content.showFullAnswer || isMaximized
        val preAnswerPlaceholder = when {
            content.localAnswerHighlights.isNotEmpty() &&
                (content.generating || content.oralStatus == OralQuestionStatus.ANSWERING) -> {
                buildString {
                    append(context.getString(R.string.overlay_local_points_preview_title))
                    content.localAnswerHighlights.forEach { point ->
                        append('\n').append("• ").append(point)
                    }
                    if (retryStatusText.isNotBlank()) {
                        append('\n').append(retryStatusText)
                    }
                }
            }
            content.answerEarlyWarning &&
                (content.generating || content.oralStatus == OralQuestionStatus.ANSWERING) ->
                context.getString(R.string.overlay_answer_early_warning)
            else -> ""
        }
        val displayAnswer = OverlayDisplayPolicy.displayAnswer(
            fullAnswer = content.answer,
            shortAnswer = content.answerShort,
            showFullAnswer = showFullNow,
        ).ifBlank {
            if (content.captureDisconnected) {
                context.getString(R.string.runtime_capture_service_disconnected)
            } else if (retryStatusText.isNotBlank() &&
                (content.generating || content.oralStatus == OralQuestionStatus.ANSWERING)
            ) {
                if (preAnswerPlaceholder.isNotBlank()) preAnswerPlaceholder else retryStatusText
            } else if (preAnswerPlaceholder.isNotBlank()) {
                preAnswerPlaceholder
            } else when (content.oralStatus) {
                OralQuestionStatus.LISTENING -> context.getString(
                    if (content.captureSilenceWarning) R.string.runtime_capture_no_peer_signal
                    else R.string.overlay_phase_listening,
                )
                OralQuestionStatus.NEEDS_DETAIL -> context.getString(R.string.overlay_phase_needs_detail)
                OralQuestionStatus.ANSWERING -> context.getString(R.string.overlay_generating_answer)
                OralQuestionStatus.FAILED -> context.getString(R.string.overlay_phase_failed)
                OralQuestionStatus.SKIPPED -> context.getString(R.string.overlay_phase_skipped)
                else -> context.getString(if (content.generating) R.string.overlay_generating_answer else R.string.overlay_waiting_answer)
            }
        }
        val showingShortChinese = !showFullNow && content.answerShortChinese.isNotBlank()
        val baseChinese = if (showingShortChinese) content.answerShortChinese else content.answerChinese
        val displayChinese = OverlayDisplayPolicy.answerChineseDisplayText(
            answerChinese = content.answerChinese,
            answerShortChinese = content.answerShortChinese,
            showFullAnswer = showFullNow,
            translationStatus = content.translationStatus,
            streamingMessage = context.getString(R.string.bil_translation_streaming),
        )
        val showBilingual = (content.effectiveLanguage == "en-US" || baseChinese.isNotBlank()) &&
            (content.answer.isNotBlank() || content.generating || baseChinese.isNotBlank() ||
                content.translationStatus == BilingualTranslationStatus.STREAMING)
        val oldChinese = chineseAnswerText?.text?.toString().orEmpty()
        val answerChanged = OverlayDisplayPolicy.answerContentChanged(
            previousAnswerText = oldAnswer,
            previousChineseText = oldChinese,
            nextAnswerMarkdown = displayAnswer,
            nextChineseMarkdown = displayChinese,
        )
        val wasAtTop = (answerScrollView?.scrollY ?: 0) <= dp(4)
        renderLiveRows(content)
        questionText?.text = styledInlineInfoGlyph(displayedQuestion)
        questionText?.contentDescription = if (questionFailedInfo) {
            context.getString(R.string.overlay_question_translation_failed_info_a11y, baseQuestion)
        } else {
            null
        }
        questionRawText?.text = rawText
        questionRawText?.isVisible = rawText.isNotBlank()
        val showQuestionMeaningInfo = OverlayDisplayPolicy.showQuestionMeaningInfoIcon(
            questionTranslation = content.questionTranslation,
            answerChinese = content.answerChinese,
            answerShortChinese = content.answerShortChinese,
            answerTranslationStatus = content.translationStatus,
            isReviewing = isReviewing,
        )
        val displayedTranslation = OverlayDisplayPolicy.questionTranslationDisplayText(
            translationLine = translationText,
            showInfoIcon = showQuestionMeaningInfo,
        )
        questionTranslationText?.text = styledInlineInfoGlyph(displayedTranslation)
        questionTranslationText?.contentDescription = if (showQuestionMeaningInfo) {
            context.getString(
                R.string.overlay_question_translation_info_a11y,
                questionPresentation.translationLine,
            )
        } else {
            null
        }
        questionTranslationText?.isVisible = displayedTranslation.isNotBlank()
        val notice = OverlayDisplayPolicy.translationNotice(
            questionTranslation = content.questionTranslation,
            questionTranslationStatus = content.questionTranslationStatus,
            answerTranslationStatus = content.translationStatus,
            hasAnswer = content.answer.isNotBlank() || content.answerShort.isNotBlank() || content.generating,
            isReviewing = isReviewing,
            retryDisabled = content.retryDisabled,
            retryBlockedMessage = content.retryBlockedMessage,
        )
        val noticeText = if (notice.visible) {
            UiMessageLocalizer.render(context, notice.blockedMessage).trim()
        } else {
            ""
        }
        translationNoticeControl?.text = noticeText
        translationNoticeControl?.contentDescription = noticeText
        translationNoticeControl?.isVisible = notice.visible && noticeText.isNotBlank()
        translationNoticeControl?.isEnabled = false
        translationNoticeControl?.isClickable = false
        translationNoticeControl?.isFocusable = false
        translationNoticeControl?.alpha = 0.6f
        val retryEntry = OverlayDisplayPolicy.questionRetryEntry(
            questionTranslation = content.questionTranslation,
            questionTranslationStatus = content.questionTranslationStatus,
            isReviewing = isReviewing,
            retryDisabled = content.retryDisabled,
        )
        retryTranslationControl?.let { control ->
            val label = context.getString(R.string.bil_action_retry_translation)
            control.isVisible = retryEntry.visible
            control.isEnabled = retryEntry.enabled
            control.isClickable = retryEntry.enabled
            control.isFocusable = retryEntry.enabled
            control.alpha = if (retryEntry.enabled) 1f else 0.55f
            if (control.text.toString() != label) control.text = label
            val blocked = UiMessageLocalizer.render(context, content.retryBlockedMessage).trim()
            control.contentDescription = if (retryEntry.enabled || blocked.isBlank()) {
                label
            } else {
                "$label · $blocked"
            }
        }
        applyQuestionCollapseState()
        if (!preserveScroll) {
            if (questionChanged) {
                answerScrollView?.post { answerScrollView?.scrollTo(0, 0) }
                questionScrollView?.post { questionScrollView?.scrollTo(0, 0) }
            } else if (answerChanged) {
                // V3 opener-first streaming: keep the answer/streaming opener visible. Never yank
                // the user to the bottom; if they manually scrolled down, leave their position alone.
                if (wasAtTop) {
                    answerScrollView?.post { answerScrollView?.scrollTo(0, 0) }
                }
            }
        }
        answerText?.textSize = answerFontSizeSp
        answerText?.text = styledAnswer(displayAnswer)
        val hasChineseTranslation = baseChinese.isNotBlank()
        lastContentEnglish = content.effectiveLanguage == "en-US"
        lastHasChineseTranslation = hasChineseTranslation
        val showChineseNow = OverlayDisplayPolicy.revealChinese(content.effectiveLanguage, chineseVisible)
        chineseSectionContainer?.isVisible = OverlayDisplayPolicy.showChineseSection(
            effectiveLanguage = content.effectiveLanguage,
            hasChinese = showBilingual && displayChinese.isNotBlank(),
            chineseVisible = chineseVisible,
        )
        chineseAnswerText?.textSize = OverlayCustomization.questionFontSizeSp(answerFontSizeSp)
        chineseAnswerText?.text = styledAnswer(displayChinese)
        chineseAnswerText?.isVisible = showChineseNow && displayChinese.isNotBlank()
        rawQuestionControl?.text = context.getString(
            if (showRawQuestion) R.string.overlay_action_raw_hide else R.string.overlay_action_raw,
        )
        refreshAllV3Controls()
        applyCompactLayout()
        scheduleAnswerHeightUpdate()
    }

    private fun contentForReview(item: OralHistoryItem): OverlayContent = OverlayContent(
        question = item.question,
        answer = item.answer,
        generating = item.status == OralQuestionStatus.ANSWERING,
        status = item.needsDetail.ifBlank { "" },
        offlinePreview = false,
        questionTranslation = item.questionTranslation,
        answerChinese = item.answerChinese,
        translationStatus = if (item.answerChinese.isNotBlank()) BilingualTranslationStatus.READY else BilingualTranslationStatus.IDLE,
        questionTranslationStatus = if (item.questionTranslation.isNotBlank()) BilingualTranslationStatus.READY else BilingualTranslationStatus.IDLE,
        effectiveLanguage = latestContent?.effectiveLanguage ?: "zh-CN",
        oralStatus = item.status,
        rawQuestion = item.rawText,
        answerShort = item.answer,
        answerShortChinese = item.answerChinese,
        showFullAnswer = true,
        transcriptLine = latestContent?.transcriptLine.orEmpty(),
        transcriptFinal = latestContent?.transcriptFinal ?: false,
        localMicConsent = latestContent?.localMicConsent ?: false,
        localMicActive = latestContent?.localMicActive ?: false,
        localMicStatus = latestContent?.localMicStatus.orEmpty(),
        revision = latestContent?.revision ?: 1,
    )

    private fun toggleRawQuestion() {
        showRawQuestion = !showRawQuestion
        val viewed = viewedQuestionId?.let { id -> oralHistory.firstOrNull { it.id == id } }
        val content = if (viewed != null) contentForReview(viewed) else latestContent
        if (content != null) renderContent(content, preserveScroll = true)
        rawQuestionControl?.text = context.getString(
            if (showRawQuestion) R.string.overlay_action_raw_hide else R.string.overlay_action_raw,
        )
    }

    private fun toggleReviewQuestion() {
        if (viewedQuestionId != null) {
            returnToLatest()
            return
        }
        val previous = oralHistory.lastOrNull { it.id != latestQuestionId } ?: return
        viewedQuestionId = previous.id
        hasNewQuestion = false
        renderContent(contentForReview(previous), preserveScroll = true)
        refreshReviewControl()
    }

    private fun returnToLatest() {
        val wasReviewing = viewedQuestionId != null
        viewedQuestionId = null
        hasNewQuestion = false
        if (wasReviewing) {
            latestContent?.let { renderContent(it) }
            overlayView?.post { answerScrollView?.scrollTo(0, 0) }
        } else {
            scrollToAnswerStart()
            refreshAllV3Controls()
        }
        refreshReviewControl()
    }

    private fun refreshReviewControl() {
        val control = reviewControl ?: return
        val hasPrevious = oralHistory.any { it.id != latestQuestionId }
        control.isVisible = viewedQuestionId != null || hasPrevious
        control.text = context.getString(
            if (viewedQuestionId != null) R.string.overlay_action_return_latest
            else R.string.overlay_action_review_previous,
        )
    }

    internal fun toggleChineseCollapsed() = toggleChineseVisible()

    internal fun toggleChineseVisible() {
        holdRestoredBounds = false
        chineseVisible = !chineseVisible
        preferences.edit().putBoolean("chinese_visible", chineseVisible)
            .putBoolean("chinese_collapsed", !chineseVisible).apply()
        refreshChineseToggleState()
        val showChineseNow = OverlayDisplayPolicy.revealChinese(
            if (lastContentEnglish) "en-US" else "zh-CN",
            chineseVisible,
        )
        val hasChinese = lastHasChineseTranslation && !chineseAnswerText?.text.isNullOrBlank()
        chineseSectionContainer?.isVisible = hasChinese && showChineseNow
        chineseAnswerText?.isVisible = hasChinese && showChineseNow
        refreshFullAnswerEdgeButton()
        scheduleAnswerHeightUpdate()
    }

    internal fun isChineseCollapsed(): Boolean = !chineseVisible

    private fun chineseToggleLabel(): String = context.getString(
        if (chineseVisible) R.string.bil_overlay_collapse_chinese
        else R.string.bil_overlay_expand_chinese,
    )

    fun setAnswerUpdatesPaused(paused: Boolean, pending: Boolean, pendingCount: Int = 0) {
        answerUpdatesPaused = paused
        answerUpdatesPending = pending
        pendingAnswerCount = if (paused) pendingCount.coerceAtLeast(if (pending) 1 else 0) else 0
        refreshPauseAnswerUpdatesControl()
        refreshNewQuestionBanner()
    }

    private fun refreshPauseAnswerUpdatesControl() {
        val label = answerUpdatesLabel()
        if (pauseAnswerUpdatesControl?.text?.toString() != label) {
            pauseAnswerUpdatesControl?.text = label
        }
        pauseAnswerUpdatesControl?.contentDescription = label
    }

    internal fun hasNewQuestionForLog(): Boolean = hasNewQuestion

    fun updateHistoryNavigation(index: Int?, total: Int) {
        historyIndex = OverlayCustomization.clampHistoryCursor(index, total)
        historyCount = total.coerceAtLeast(0)
        historyBar?.isVisible = historyCount > 0
        historyIndicatorControl?.text = historyIndicatorLabel()
        val canStepPrev = historyCount > 0 && (historyIndex == null || historyIndex!! > 0)
        val canStepNext = historyIndex != null
        historyPrevControl?.isEnabled = canStepPrev
        historyPrevControl?.alpha = if (canStepPrev) 1f else 0.4f
        historyNextControl?.isEnabled = canStepNext
        historyNextControl?.alpha = if (canStepNext) 1f else 0.4f
        refreshAllV3Controls()
    }

    private fun historyIndicatorLabel(): String {
        val index = historyIndex
        return if (index == null || historyCount <= 0) {
            context.getString(R.string.overlay_history_live)
        } else {
            context.getString(R.string.overlay_history_indicator, index + 1, historyCount)
        }
    }

    /**
     * Pause-isolation gate: when overlay updates are paused showing turn A while live state moved
     * to turn B, disable and explain the retry entry without issuing any request against B.
     */
    internal fun setTranslationRetryBlocked(blocked: Boolean, message: String) {
        val content = latestContent ?: return
        if (content.retryDisabled == blocked && content.retryBlockedMessage == message) return
        val updated = content.copy(retryDisabled = blocked, retryBlockedMessage = message)
        latestContent = updated
        if (viewedQuestionId == null) renderContent(updated, preserveScroll = true)
    }

    internal fun refreshLocale(newContext: Context, content: OverlayContent) {
        if (!isVisible) {
            context = newContext
            localeTags = newContext.resources.configuration.locales.toLanguageTags()
            return
        }

        val oldParams = params
        val wasCollapsed = isCollapsed
        val wasMaximized = isMaximized
        val savedNormalBounds = normalBoundsSnapshot
        hide()
        context = newContext
        localeTags = newContext.resources.configuration.locales.toLanguageTags()
        show()
        if (wasMaximized && oldParams != null) {
            isMaximized = true
            normalBoundsSnapshot = savedNormalBounds
            params?.let { current ->
                applyMaximizedBounds()
                applyCompactLayout()
                overlayView?.let { windowManager.updateViewLayout(it, current) }
            }
        } else if (oldParams != null) {
            params?.let { current ->
                current.x = oldParams.x
                current.y = oldParams.y
                overlayView?.let { windowManager.updateViewLayout(it, current) }
            }
        }
        updateCollapseState(wasCollapsed)
        updateContent(content)
        updateHistoryNavigation(historyIndex, historyCount)
    }

    internal fun refreshLocale(
        newContext: Context,
        question: String,
        answer: String,
        generating: Boolean,
        status: String,
        offlinePreview: Boolean,
        questionTranslation: String = "",
        answerChinese: String = "",
        translationStatus: BilingualTranslationStatus = BilingualTranslationStatus.IDLE,
        questionTranslationStatus: BilingualTranslationStatus = BilingualTranslationStatus.IDLE,
        answerTranslationError: String = "",
        effectiveLanguage: String = "zh-CN",
        oralStatus: OralQuestionStatus = OralQuestionStatus.LISTENING,
        rawQuestion: String = "",
        questionId: Long? = null,
        oralHistory: List<OralHistoryItem> = emptyList(),
        answerShort: String = answer,
        answerShortChinese: String = "",
        showFullAnswer: Boolean = false,
        transcriptLine: String = "",
        transcriptFinal: Boolean = false,
        localMicConsent: Boolean = false,
        localMicActive: Boolean = false,
        localMicStatus: String = "",
        revision: Int = 1,
        retryDisabled: Boolean = false,
        retryBlockedMessage: String = "",
    ) {
        refreshLocale(
            newContext = newContext,
            content = OverlayContent(
                question = question,
                answer = answer,
                generating = generating,
                status = status,
                offlinePreview = offlinePreview,
                questionTranslation = questionTranslation,
                answerChinese = answerChinese,
                translationStatus = translationStatus,
                questionTranslationStatus = questionTranslationStatus,
                answerTranslationError = answerTranslationError,
                effectiveLanguage = effectiveLanguage,
                oralStatus = oralStatus,
                rawQuestion = rawQuestion,
                questionId = questionId,
                oralHistory = oralHistory,
                answerShort = answerShort,
                answerShortChinese = answerShortChinese,
                showFullAnswer = showFullAnswer,
                transcriptLine = transcriptLine,
                transcriptFinal = transcriptFinal,
                localMicConsent = localMicConsent,
                localMicActive = localMicActive,
                localMicStatus = localMicStatus,
                revision = revision,
                retryDisabled = retryDisabled,
                retryBlockedMessage = retryBlockedMessage,
            ),
        )
    }

    private fun scheduleAnswerHeightUpdate() {
        if (!automaticHeight || isCollapsed || isMaximized || holdRestoredBounds || !isVisible) return
        val view = overlayView ?: return
        view.removeCallbacks(resizeForAnswer)
        answerHeightUpdatePending = true
        view.postOnAnimation(resizeForAnswer)
    }

    private fun updateHeightForAnswer() {
        answerHeightUpdatePending = false
        if (!automaticHeight || isCollapsed || isMaximized || holdRestoredBounds || !isVisible) {
            refreshFullAnswerEdgeButton()
            return
        }
        val root = overlayView ?: return
        val panel = fullPanel ?: return
        val text = answerText ?: return
        val scroll = answerScrollView ?: return
        val card = scroll.parent.parent as LinearLayout
        val current = params ?: return
        if (root.isLayoutRequested || text.width <= 0) return

        // The viewport's top includes the laid-out chrome above it, even at zero height.
        val viewport = scroll.parent as FrameLayout
        val viewportTop = panel.top + card.top + viewport.top + scroll.top
        // Fixed chrome excludes the removed bottom bar/local-mic/immediate rows; it only reserves
        // the real header, question card, notice and answer card chrome above/below the viewport.
        val fixedHeight = OverlayCustomization.fixedChromeHeight(
            panelHeight = panel.height,
            scrollHeight = scroll.height,
            fallbackChromeHeight = viewportTop + scroll.marginBottom + card.paddingBottom +
                card.marginBottom + panel.paddingBottom + panel.marginBottom + root.paddingBottom +
                scroll.paddingTop + scroll.paddingBottom,
        )
        // ScrollView lays out the content container at its full wrapped height independently of the viewport.
        val contentChild = scroll.getChildAt(0) ?: text
        val answerHeight = contentChild.height + contentChild.marginTop + contentChild.marginBottom
        val minimumHeight = maxOf(panelHeight, fixedHeight)
        val bounds = availableBounds()
        val horizontalChrome = panel.paddingLeft + panel.paddingRight + card.paddingLeft + card.paddingRight +
            scroll.paddingLeft + scroll.paddingRight + dp(16)
        val longestLine = text.text.toString().split('\n').maxOfOrNull { line ->
            runCatching { text.paint.measureText(line) }.getOrDefault(0f)
        } ?: 0f
        val desiredWidth = (longestLine + horizontalChrome).toInt().coerceAtLeast(panelWidth)
        val targetWidth = OverlayCustomization.automaticWidth(
            baselineWidth = panelWidth,
            desiredContentWidth = desiredWidth,
            availableWidth = bounds.first,
            minimumWidth = dp(240).coerceAtMost(bounds.first),
        )
        val widthChanged = current.width != targetWidth
        if (widthChanged) current.width = targetWidth
        val desired = OverlayCustomization.automaticHeight(
            baselineHeight = minimumHeight,
            renderedAnswerHeight = answerHeight,
            baselineAnswerHeight = minimumHeight - fixedHeight,
            availableHeight = bounds.second,
        )
        if (desired == renderedPanelHeight && !widthChanged) {
            refreshFullAnswerEdgeButton()
            return
        }
        renderedPanelHeight = desired
        current.height = desired
        applyCompactLayout()
        current.x = OverlayCustomization.clampPosition(current.x, current.width, bounds.first)
        current.y = OverlayCustomization.clampPosition(current.y, current.height, bounds.second)
        windowManager.updateViewLayout(root, current)
        if (widthChanged) root.post { scheduleAnswerHeightUpdate() }
    }

    private val configurationCallbacks = object : android.content.ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            holdRestoredBounds = false
            val newLocaleTags = newConfig.locales.toLanguageTags()
            if (newLocaleTags != localeTags) {
                localeTags = newLocaleTags
                onLocaleChanged()
            }
            val bounds = availableBounds()
            panelWidth = normalizedWidth(preferences.getInt("width", panelWidth), bounds.first)
            panelHeight = normalizedHeight(preferences.getInt("height", panelHeight), bounds.second)
            renderedPanelHeight = initialRenderedHeight(bounds.second)
            resizeWindow()
            scheduleAnswerHeightUpdate()
        }

        override fun onLowMemory() = Unit
    }

    private fun scrollToAnswerStart() {
        answerScrollView?.post { answerScrollView?.scrollTo(0, 0) }
    }

    private fun styledInlineInfoGlyph(raw: String): CharSequence {
        val iconStart = raw.lastIndexOf(OVERLAY_TRANSLATION_INFO_ICON)
        if (iconStart < 0) return raw
        val styled = SpannableString(raw)
        styled.setSpan(
            RelativeSizeSpan(0.78f),
            iconStart,
            raw.length,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        return styled
    }

    private fun plainInlineInfoText(raw: String): String =
        raw.removeSuffix(" $OVERLAY_TRANSLATION_INFO_ICON")

    private fun styledAnswer(answer: String): CharSequence {
        val parsed = OverlayMarkdown.parse(answer)
        val styled = SpannableString(parsed.text)
        val codeBg = 0xFF1B2A44.toInt()
        for (span in parsed.spans) {
            when (span.kind) {
                OverlayTextSpanKind.BOLD -> {
                    styled.setSpan(StyleSpan(Typeface.BOLD), span.start, span.end, 0)
                }
                OverlayTextSpanKind.INLINE_CODE, OverlayTextSpanKind.CODE_BLOCK -> {
                    styled.setSpan(TypefaceSpan("monospace"), span.start, span.end, 0)
                    styled.setSpan(BackgroundColorSpan(codeBg), span.start, span.end, 0)
                    styled.setSpan(StyleSpan(Typeface.NORMAL), span.start, span.end, 0)
                }
            }
        }
        return styled
    }

    fun hide() {
        if (!isVisible) return
        context.unregisterComponentCallbacks(configurationCallbacks)
        overlayView?.let {
            it.viewTreeObserver.removeOnGlobalLayoutListener(answerLayoutListener)
            it.removeCallbacks(resizeForAnswer)
            windowManager.removeView(it)
        }
        answerHeightUpdatePending = false
        overlayView = null
        isVisible = false
    }

    fun remove() {
        hide()
        onCloseCallback?.invoke()
    }

    var onCloseCallback: (() -> Unit)? = null
    var onPauseCallback: (() -> Unit)? = null
    var onStopGenerationCallback: (() -> Unit)? = null
    var onStopAssistCallback: (() -> Unit)? = null
    var onImmediateAnswerCallback: (() -> Unit)? = null
    var onToggleLocalMicCallback: (() -> Unit)? = null
    var onRetryTranslationCallback: (() -> Unit)? = null

    internal fun createPanelForTest(): View = createFullPanel().also { fullPanel = it }

    internal fun immediateAnswerVisibleForTest(): Boolean =
        immediateAnswerControl?.isVisible == true && immediateAnswerControl?.parent === fullPanel

    internal fun immediateAnswerInsideMoreMenuForTest(): Boolean =
        moreMenu?.let { menu -> immediateAnswerControl?.let { control -> isDescendantOf(menu, control) } } == true

    internal fun transcriptRowIsDirectChildForTest(): Boolean =
        transcriptControl?.let { control -> control.parent === fullPanel } == true

    internal fun micRowIsDirectChildForTest(): Boolean = false

    private fun isDescendantOf(parent: View, child: View): Boolean {
        var current: android.view.ViewParent? = child.parent
        while (current != null) {
            if (current === parent) return true
            current = current.parent
        }
        return false
    }

    internal fun chineseAnswerVisibleForTest(): Boolean =
        chineseSectionContainer?.isVisible == true && chineseAnswerText?.isVisible == true

    internal fun chineseSectionVisibleForTest(): Boolean =
        chineseSectionContainer?.isVisible == true

    internal fun questionTranslationVisibleForTest(): Boolean =
        questionTranslationText?.isVisible == true && !questionTranslationText?.text.isNullOrBlank()

    internal fun translationNoticeVisibleForTest(): Boolean =
        translationNoticeControl?.isVisible == true && !translationNoticeControl?.text.isNullOrBlank()

    var onHistoryPreviousCallback: (() -> Unit)? = null
    var onHistoryNextCallback: (() -> Unit)? = null
    var onHistoryLatestCallback: (() -> Unit)? = null
    internal var onOverlayLogEvent: ((OverlayLogEvent) -> Unit)? = null

    private fun answerUpdatesLabel() = when (overlayAnswerUpdatesAction(answerUpdatesPaused, answerUpdatesPending || pendingAnswerCount > 0)) {
        OverlayAnswerUpdatesAction.PAUSE -> context.getString(R.string.overlay_action_pause_answer_updates)
        OverlayAnswerUpdatesAction.RESUME -> context.getString(R.string.overlay_action_resume_answer_updates)
        OverlayAnswerUpdatesAction.RESUME_PENDING -> context.getString(
            R.string.overlay_action_paused_pending_answer_updates,
            pendingAnswerCount.coerceAtLeast(1),
        )
    }
}
