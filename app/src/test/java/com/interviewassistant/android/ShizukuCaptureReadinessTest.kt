package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShizukuCaptureReadinessTest {
    @Test fun missingShizukuHasPhoneSetupInstructions() {
        assertEquals(
            "还没有安装备用收音服务。可在手机上安装并启动后重试；Android 11 及以上可通过无线调试启动。",
            ShizukuCaptureReadiness.blocker(installed = false, running = false, authorized = false),
        )
    }

    @Test fun inactiveAndUnauthorizedShizukuHaveSeparateRetryGuidance() {
        assertEquals(
            "备用收音服务已安装但未运行。请打开并启动服务后返回重试。",
            ShizukuCaptureReadiness.blocker(installed = true, running = false, authorized = false),
        )
        assertEquals(
            "备用收音服务正在运行，但尚未授予助手使用收音。",
            ShizukuCaptureReadiness.blocker(installed = true, running = true, authorized = false),
        )
    }

    @Test fun authorizedShizukuCanStartAndNeedsNoBlocker() {
        assertNull(ShizukuCaptureReadiness.blocker(installed = true, running = true, authorized = true))
        assertEquals(
            "备用收音服务已授权，助手会在手机上准备会议音频。",
            ShizukuCaptureReadiness.status(installed = true, running = true, authorized = true),
        )
    }

    @Test fun activeSuiBackendDoesNotRequireTheShizukuAppPackage() {
        assertNull(ShizukuCaptureReadiness.blocker(installed = false, running = true, authorized = true))
    }
}
