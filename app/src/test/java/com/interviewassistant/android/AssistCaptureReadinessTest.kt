package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistCaptureReadinessTest {
    @Test fun silentOrdinaryMediaFramesDoNotSatisfyMeetingAudioReadiness() {
        val capture = CaptureState(running = true, frames = 1600, peak = 0, source = "MEDIA")

        assertNotNull(capture.assistAudioBlocker("BRIDGE"))
        assertTrue(capture.assistAudioStatus("BRIDGE").contains("手机会议收音服务未连接"))
        assertNull(capture.assistAudioBlocker("MEDIA"))
        assertTrue(capture.assistAudioStatus("MEDIA").contains("尚未检测到播放声音"))
        assertNull(capture.copy(signalDetected = true).assistAudioBlocker("MEDIA"))
    }

    @Test fun ordinaryMediaFramesAreShownAsDisconnectedFromMeetingBackend() {
        val capture = CaptureState(running = true, frames = 1600, peak = 0, source = "MEDIA")

        assertNotNull(capture.assistAudioBlocker("EMBEDDED_ADB"))
        assertTrue(capture.assistAudioStatus("EMBEDDED_ADB").contains("手机会议收音服务未连接"))
    }

    @Test fun connectedMeetingCaptureCanStartAssistBeforePlaybackIsAudible() {
        for (source in listOf("BRIDGE", "EMBEDDED_ADB")) {
            val connecting = CaptureState(running = true, source = source)
            val connected = connecting.copy(frames = 1600)
            val audible = connected.copy(signalDetected = true)

            assertNotNull(connecting.assistAudioBlocker(source))
            assertNull(connected.assistAudioBlocker(source))
            assertFalse(connected.hasAudibleSignalFrom(source))
            assertTrue(connected.assistAudioStatus(source).contains("尚未检测到播放声音"))
            assertTrue(audible.hasAudibleSignalFrom(source))
            assertNotNull(audible.copy(running = false).assistAudioBlocker(source))
        }
    }

    @Test fun disconnectedEmbeddedAdbCaptureReportsDisconnectedInsteadOfWaiting() {
        val capture = CaptureState(
            running = false,
            message = CAPTURE_DISCONNECTED_MESSAGE,
            frames = 3200,
            source = "EMBEDDED_ADB",
        )

        assertTrue(capture.captureDisconnected)
        assertEquals(CAPTURE_DISCONNECTED_MESSAGE, capture.assistAudioStatus("EMBEDDED_ADB"))
        assertFalse(capture.assistAudioStatus("EMBEDDED_ADB").contains("等待"))
        assertFalse(capture.assistAudioStatus("EMBEDDED_ADB").contains("普通媒体"))
    }

    @Test fun normalStoppedCaptureIsNotReportedAsUnexpectedDisconnect() {
        val capture = CaptureState(running = false, message = "已停止辅助", source = "EMBEDDED_ADB")

        assertFalse(capture.captureDisconnected)
    }

    @Test fun continuousAllZeroBeyondThresholdShowsNoPeerSignalWarning() {
        for (source in listOf("BRIDGE", "EMBEDDED_ADB")) {
            val silent = CaptureState(
                running = true,
                frames = 48_000,
                peak = 0,
                source = source,
                rms = 0,
                nonzeroPercent = 0,
                continuousSilenceMs = SILENCE_WARNING_THRESHOLD_MS,
                silenceWarning = true,
            )

            assertEquals(SILENCE_WARNING_MESSAGE, silent.assistAudioStatus(source))
            assertEquals("未检测到对方语音信号（请确认对方正在发声或检查通话音频路由）", silent.assistAudioStatus(source))
            assertFalse(silent.assistAudioStatus(source).contains("还在听"))
            assertFalse(silent.assistAudioStatus(source).contains("尚未检测到播放声音"))

            val recovered = silent.copy(
                silenceWarning = false,
                continuousSilenceMs = 0,
                signalDetected = true,
                peak = 40,
                rms = 12,
                nonzeroPercent = 80,
            )
            assertTrue(recovered.assistAudioStatus(source).contains("检测到播放声音"))
        }

        val media = CaptureState(running = true, frames = 48_000, source = "MEDIA", silenceWarning = true)
        assertTrue(media.assistAudioStatus("MEDIA").contains("尚未检测到播放声音"))
    }
}
