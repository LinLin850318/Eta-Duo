package com.dlam.work.core

import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * 通知使用权（NotificationListenerService）检测与引导。
 */
object NotificationListenerHelper {
    private const val FULL_NAME = "com.dlam.work/com.dlam.work.service.WorkboxNotificationListener"

    /** 本应用的通知监听服务是否已获授权。 */
    fun isEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners",
        ) ?: return false
        return enabled.split(":").any { it.equals(FULL_NAME, ignoreCase = true) }
    }

    /** 跳转系统「通知使用权」设置页。 */
    fun openSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
