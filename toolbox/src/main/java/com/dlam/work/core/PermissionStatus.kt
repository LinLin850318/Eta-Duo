package com.dlam.work.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * 运行时权限体检：聚合灵动岛 / 实况通知 / 浮窗类功能所依赖的系统授权状态，
 * 供 UI 逐项引导用户开启。所有检测均为本地只读，不发起任何网络请求。
 */
object PermissionStatus {

    /** 悬浮窗（TYPE_APPLICATION_OVERLAY）是否可用（Android M 以下默认允许）。 */
    fun canDrawOverlays(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx)

    /** 通知使用权（NotificationListenerService）是否已授权。 */
    fun notificationListenerEnabled(ctx: Context): Boolean =
        NotificationListenerHelper.isEnabled(ctx)

    /** 通知发送权限（Android 13+ 需动态申请）。 */
    fun postNotificationsGranted(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            ContextCompat.checkSelfPermission(
                ctx,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        else true

    /** 无障碍服务是否已开启。 */
    fun accessibilityEnabled(ctx: Context): Boolean {
        val expected = "com.dlam.work/com.dlam.work.accessibility.WorkboxAccessibilityService"
        val enabled = Settings.Secure.getString(
            ctx.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )
        return enabled?.contains(expected) == true
    }

    /** 跳转本应用的「悬浮窗」授权页。 */
    fun openOverlaySettings(ctx: Context) {
        runCatching {
            ctx.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${ctx.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** 跳转系统「通知使用权」设置页。 */
    fun openNotificationSettings(ctx: Context) =
        NotificationListenerHelper.openSettings(ctx)

    /** 跳转本应用的通知设置页（用于授予通知发送权限）。 */
    fun openPostNotificationSettings(ctx: Context) {
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** 跳转系统「无障碍」设置页。 */
    fun openAccessibilitySettings(ctx: Context) {
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** 四项关键权限是否全部就绪。 */
    fun allGranted(ctx: Context): Boolean =
        canDrawOverlays(ctx) &&
            notificationListenerEnabled(ctx) &&
            postNotificationsGranted(ctx)
}
