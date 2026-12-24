package com.interviewassistant.android

internal object ShizukuCaptureReadiness {
    fun blocker(installed: Boolean, running: Boolean, authorized: Boolean): String? = when {
        !running && !installed -> "还没有安装备用收音服务。可在手机上安装并启动后重试；Android 11 及以上可通过无线调试启动。"
        !running -> "备用收音服务已安装但未运行。请打开并启动服务后返回重试。"
        !authorized -> "备用收音服务正在运行，但尚未授予助手使用收音。"
        else -> null
    }

    fun status(installed: Boolean, running: Boolean, authorized: Boolean): String =
        blocker(installed, running, authorized) ?: "备用收音服务已授权，助手会在手机上准备会议音频。"
}
