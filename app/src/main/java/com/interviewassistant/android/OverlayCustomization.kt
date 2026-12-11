package com.interviewassistant.android

internal object OverlayCustomization {
    private const val AUTOMATIC_HEIGHT_RATIO = 0.55f

    fun automaticHeightLimit(availableHeight: Int): Int =
        (availableHeight * AUTOMATIC_HEIGHT_RATIO).toInt().coerceAtLeast(1)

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

    fun clampPosition(value: Int, panelSize: Int, availableSize: Int): Int =
        value.coerceIn(0, (availableSize - panelSize).coerceAtLeast(0))

    fun clampTransparency(value: Float): Float = value.coerceIn(0f, 0.75f)
}
