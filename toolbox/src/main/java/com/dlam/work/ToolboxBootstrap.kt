package com.dlam.work

import android.content.Context
import com.dlam.work.core.AppPrefs
import com.dlam.work.core.NotificationListenerHelper
import com.dlam.work.core.PermissionBridge
import com.dlam.work.core.StatsReporter
import com.dlam.work.core.SystemEventReceiver
import com.dlam.work.core.ThemeState
import com.dlam.work.core.native.NativeBridge
import com.moyun.ui.core.log.MoyunLog

/**
 * 墨云工具箱并入 Eta Duo 后的宿主初始化入口。
 *
 * 原 WorkboxApp（Application 子类）不能再声明 AndroidManifest 的 android:name，
 * 改由宿主 EtaApp.onCreate 调用一次，保持原有的日志、偏好、提权、实况通知与
 * 原生后端降级行为不变。
 */
object ToolboxBootstrap {
    @Volatile
    var initialized: Boolean = false
        private set

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            val app = context.applicationContext

            runCatching { MoyunLog.init(app, "墨云工具箱") }
            runCatching { AppPrefs.attach(app) }
            runCatching { ThemeState.load(app) }
            runCatching { StatsReporter.reportIfNeeded(app) }
            // 实况通知统一走宿主 Eta Duo 的 IslandPush / 本地 LiveNotificationManager，
            // 工具箱不再重复初始化一套上岛通道。
            runCatching { PermissionBridge.init(app) }
            runCatching { NativeBridge.init() }
            runCatching { SystemEventReceiver.register(app) }
            MoyunLog.i("Toolbox", "工具箱模块随宿主启动完成")
            if (!NotificationListenerHelper.isEnabled(app)) {
                MoyunLog.w("Toolbox", "通知使用权未授予：实况通知采集将在授权后生效")
            }
        }
    }
}
