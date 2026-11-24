package com.dlam.work.service

import android.app.Notification
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.dlam.work.log.LogEntry
import com.dlam.work.log.LogRepository
import com.dlam.work.log.LogType
import com.dlam.work.live.LiveNotificationManager

/**
 * 通知监听服务（实况通知 / MyLog 的数据源之一）。
 *
 * 采集系统内其它应用的通知 → 写入 MyLog 日志，并以「瞬时实况」形式闪现灵动岛胶囊。
 * 需在系统「通知使用权」中开启本服务（[com.dlam.work.core.NotificationListenerHelper] 负责引导跳转）。
 * 未授权时本服务不会运行，绝不崩溃。
 */
class WorkboxNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == packageName) return // 忽略自身通知

        // 通知过滤（净广 / 通知净化）：黑名单包名静默丢弃，不落日志、不闪现
        if (com.dlam.work.core.NotifyFilterManager.shouldBlock(this, sbn.packageName)) return

        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return

        // 自动记账：支付类通知解析为本地账目（离线，不上传）
        runCatching {
            com.dlam.work.core.AutoLedger.tryParse(this, "", title, text)
        }
        val appName = runCatching {
            val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(sbn.packageName)

        LogRepository.add(
            LogEntry(
                type = LogType.NOTIFICATION,
                source = appName,
                title = title,
                detail = text,
                packageName = sbn.packageName,
            ),
        )

        LiveNotificationManager.publishTransient(
            title = appName,
            text = if (title.isNotBlank()) "$title · $text" else text,
            capsule = "通知",
            source = sbn.packageName,
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = Unit
}
