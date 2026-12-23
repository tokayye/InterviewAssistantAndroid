package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackLevelTest {
    @Test
    fun distinguishesSilenceFromCapturedSpeech() {
        assertEquals(0, peakPercent(shortArrayOf(0, 0), 2))
        assertEquals(1, peakPercent(shortArrayOf(1), 1))
        assertEquals(50, peakPercent(shortArrayOf(0, 16384), 2))
        assertEquals(100, peakPercent(shortArrayOf(Short.MIN_VALUE), 1))
    }

    @Test
    fun onlyMeasuresTheSamplesReturnedByTheRecorder() {
        assertEquals(0, peakPercent(shortArrayOf(0, Short.MAX_VALUE), 1))
        assertEquals(0, peakPercent(shortArrayOf(Short.MAX_VALUE), 0))
    }

    @Test
    fun computesPeakRmsAndNonzeroRatioFromThePcmChunk() {
        val samples = shortArrayOf(0, 16384, -16384, 0)

        val stats = pcmSignalStats(samples, samples.size)

        assertEquals(16384, stats.peak)
        assertEquals(50, stats.peakPercent)
        assertEquals(11585, stats.rms)
        assertEquals(2, stats.nonzeroSamples)
        assertEquals(4, stats.sampleCount)
        assertEquals(50, stats.nonzeroPercent)
        assertFalse(stats.allZero)
        assertEquals(0, pcmSignalStats(shortArrayOf(1, 2), 0).sampleCount)
    }

    @Test
    fun allZeroChunkIsReportedAsSilentWithZeroEnergy() {
        val stats = pcmSignalStats(shortArrayOf(0, 0, 0, 0), 4)

        assertEquals(0, stats.peak)
        assertEquals(0, stats.rms)
        assertEquals(0, stats.nonzeroPercent)
        assertTrue(stats.allZero)
    }

    @Test
    fun continuousAllZeroBeyondThresholdRaisesWarningAndNonzeroSampleResetsIt() {
        val zero = pcmSignalStats(shortArrayOf(0, 0, 0, 0), 4)
        val speech = pcmSignalStats(shortArrayOf(0, 16384), 2)
        var tracker = PcmSilenceTracker()

        repeat(29) { tracker = updateSilenceTracker(tracker, zero, 100L) }
        assertEquals(2900L, tracker.continuousSilenceMs)
        assertFalse(tracker.warning)

        tracker = updateSilenceTracker(tracker, zero, 100L)
        assertEquals(SILENCE_WARNING_THRESHOLD_MS, tracker.continuousSilenceMs)
        assertTrue(tracker.warning)

        tracker = updateSilenceTracker(tracker, speech, 100L)
        assertEquals(0L, tracker.continuousSilenceMs)
        assertFalse(tracker.warning)

        tracker = updateSilenceTracker(tracker, zero, 100L)
        assertEquals(100L, tracker.continuousSilenceMs)
        assertFalse(tracker.warning)
    }

    @Test
    fun emptyChunkDoesNotAdvanceSilenceTracker() {
        val tracker = PcmSilenceTracker(2500L, false)
        val empty = pcmSignalStats(shortArrayOf(), 0)

        assertEquals(tracker, updateSilenceTracker(tracker, empty, 100L))
    }
}
