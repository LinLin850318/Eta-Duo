package com.dlam.work.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Build
import com.dlam.work.log.LogEntry
import com.dlam.work.log.LogRepository
import com.dlam.work.log.LogType

/**
 * 系统事件采集（MyLog 数据源之二）：屏幕亮灭、电量告警、应用安装/卸载/更新、网络变化。
 * 在 [com.dlam.work.WorkboxApp] 中注册（进程内接收器，不导出）。
 */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        context ?: return
        when (intent?.action) {
            Intent.ACTION_SCREEN_ON -> log(LogType.SYSTEM, "屏幕点亮", "设备亮屏")
            Intent.ACTION_SCREEN_OFF -> log(LogType.SYSTEM, "屏幕熄灭", "设备息屏")
            Intent.ACTION_BATTERY_LOW -> log(LogType.BATTERY, "电量低", "电池电量低于阈值")
            Intent.ACTION_BATTERY_OKAY -> log(LogType.BATTERY, "电量恢复", "电池电量恢复正常")
            Intent.ACTION_PACKAGE_ADDED -> {
                val pkg = intent.data?.schemeSpecificPart ?: return
                if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                log(LogType.APP, "应用安装", pkg)
            }
            Intent.ACTION_PACKAGE_REMOVED -> {
                val pkg = intent.data?.schemeSpecificPart ?: return
                if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                log(LogType.APP, "应用卸载", pkg)
            }
            Intent.ACTION_PACKAGE_REPLACED -> {
                val pkg = intent.data?.schemeSpecificPart ?: return
                log(LogType.APP, "应用更新", pkg)
            }
            "android.net.conn.CONNECTIVITY_CHANGE" -> {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val info = runCatching { cm?.activeNetworkInfo }.getOrNull()
                val detail = when {
                    info == null -> "无网络"
                    info.type == ConnectivityManager.TYPE_WIFI -> "已连接 Wi-Fi"
                    info.type == ConnectivityManager.TYPE_MOBILE -> "已连接移动数据"
                    else -> "网络状态变化"
                }
                log(LogType.NETWORK, "网络变化", detail)
            }
        }
    }

    private fun log(type: LogType, title: String, detail: String) {
        LogRepository.add(LogEntry(type = type, source = "system", title = title, detail = detail))
    }

    companion object {
        fun register(context: Context) {
            val base = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_BATTERY_LOW)
                addAction(Intent.ACTION_BATTERY_OKAY)
                addAction("android.net.conn.CONNECTIVITY_CHANGE")
            }
            val pkgFilter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            val receiver = SystemEventReceiver()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, base, Context.RECEIVER_NOT_EXPORTED)
                context.registerReceiver(receiver, pkgFilter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(receiver, base)
                context.registerReceiver(receiver, pkgFilter)
            }
        }
    }
}
