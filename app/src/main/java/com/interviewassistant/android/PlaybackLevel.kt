package com.interviewassistant.android

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal const val SILENCE_WARNING_THRESHOLD_MS = 3_000L
internal const val SILENCE_WARNING_MESSAGE =
    "未检测到对方语音信号（请确认对方正在发声或检查通话音频路由）"

internal data class PcmSignalStats(
    val peak: Int,
    val rms: Int,
    val nonzeroSamples: Int,
    val sampleCount: Int,
) {
    val peakPercent: Int get() = percent(peak)
    val rmsPercent: Int get() = percent(rms)
    val nonzeroPercent: Int
        get() = if (sampleCount <= 0) 0 else ((nonzeroSamples.toLong() * 100 + sampleCount / 2) / sampleCount).toInt()
    val allZero: Boolean get() = sampleCount > 0 && nonzeroSamples == 0
}

/** Computes peak, RMS and nonzero-sample count directly from the PCM chunk. */
internal fun pcmSignalStats(samples: ShortArray, count: Int): PcmSignalStats {
    if (count <= 0) return PcmSignalStats(0, 0, 0, 0)
    var peak = 0
    var nonzero = 0
    var sumSquares = 0.0
    for (index in 0 until count) {
        val value = samples[index].toInt()
        val magnitude = abs(value)
        if (magnitude > peak) peak = magnitude
        if (value != 0) nonzero++
        sumSquares += value.toDouble() * value.toDouble()
    }
    val rms = sqrt(sumSquares / count).roundToInt().coerceIn(0, 32768)
    return PcmSignalStats(peak = peak, rms = rms, nonzeroSamples = nonzero, sampleCount = count)
}

internal fun peakPercent(samples: ShortArray, count: Int): Int {
    var peak = 0
    for (index in 0 until count) {
        peak = maxOf(peak, abs(samples[index].toInt()))
    }
    return percent(peak)
}

internal data class PcmSilenceTracker(
    val continuousSilenceMs: Long = 0L,
    val warning: Boolean = false,
)

/**
 * Tracks continuous all-zero PCM. Any nonzero sample resets the counter; once the continuous
 * all-zero duration reaches [thresholdMs], [PcmSilenceTracker.warning] stays on until speech returns.
 */
internal fun updateSilenceTracker(
    previous: PcmSilenceTracker,
    stats: PcmSignalStats,
    chunkDurationMs: Long,
    thresholdMs: Long = SILENCE_WARNING_THRESHOLD_MS,
): PcmSilenceTracker {
    if (stats.sampleCount <= 0) return previous
    if (!stats.allZero) return PcmSilenceTracker(0L, false)
    val total = previous.continuousSilenceMs + chunkDurationMs.coerceAtLeast(0L)
    return PcmSilenceTracker(total, total >= thresholdMs)
}

private fun percent(value: Int): Int = (value.coerceIn(0, 32768) * 100 + 32767) / 32768
