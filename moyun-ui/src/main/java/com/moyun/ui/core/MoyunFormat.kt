package com.moyun.ui.core

import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 通用格式化工具 */
object MoyunFormat {

    fun bytes(size: Long): String = when {
        size <= 0 -> "--"
        size < 1024 -> "$size B"
        size < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", size / 1024.0)
        size < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", size / 1024.0 / 1024.0)
        else -> String.format(Locale.US, "%.2f GB", size / 1024.0 / 1024.0 / 1024.0)
    }

    fun duration(millis: Long): String {
        val totalSec = millis / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun dateTime(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))

    fun date(millis: Long): String =
        SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(millis))
}

/** 设备摘要：设置页 / 诊断页统一展示口径 */
object MoyunDevice {

    fun summary(context: Context): List<Pair<String, String>> = listOf(
        "设备型号" to "${Build.MANUFACTURER} ${Build.MODEL}",
        "系统版本" to "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "系统指纹" to Build.FINGERPRINT.take(48),
        "应用包名" to context.packageName,
        "CPU 架构" to Build.SUPPORTED_ABIS.joinToString(", ")
    )
}
