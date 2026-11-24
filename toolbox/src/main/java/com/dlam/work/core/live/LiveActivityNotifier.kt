package com.dlam.work.core.live

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.dlam.work.service.LiveActivityService

/**
 * 实况通知（实时活动）门面。
 *
 * ⚠️ 与「灵动岛悬浮窗」(TYPE_APPLICATION_OVERLAY / SYSTEM_ALERT_WINDOW) 完全解耦：
 * 仅依赖 **POST_NOTIFICATIONS** 通知权限，不申请也不依赖悬浮窗权限。
 * 没有悬浮窗权限的设备，实时活动通知依旧完整可用（安卓「实时活动」的原生形态）。
 *
 * 实际通知的构建 / 刷新由 [LiveActivityService] 承载（前台服务保证常驻通知不被系统回收）。
 */
object LiveActivityNotifier {

    private const val CHANNEL_ID = "moyun_live_activity"

    fun hasPermission(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            ContextCompat.checkSelfPermission(
                ctx,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        else true

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "实况通知（实时活动）",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "应用内任务与外部采集的实时活动通知"
                    setShowBadge(false)
                }
                mgr.createNotificationChannel(ch)
            }
        }
    }

    fun start(ctx: Context) {
        ensureChannel(ctx)
        LiveActivityService.start(ctx.applicationContext)
    }

    fun stop(ctx: Context) {
        LiveActivityService.stop(ctx.applicationContext)
    }
}
