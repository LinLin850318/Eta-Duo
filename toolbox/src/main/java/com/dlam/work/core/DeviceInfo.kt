package com.dlam.work.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.StatFs
import java.io.File

/**
 * 设备诊断核心：采集机型、系统、存储、内存、电量等本地信息（不上传）。
 */
object DeviceInfo {

    data class DeviceProfile(
        val manufacturer: String,
        val model: String,
        val androidVersion: String,
        val sdk: Int,
        val abi: String,
        val totalStorage: String,
        val freeStorage: String,
        val totalMemory: String,
        val availMemory: String,
        val battery: String,
        val rootStatus: String,
    )

    fun collect(context: Context): DeviceProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)

        val dataDir = File(context.filesDir.absolutePath)
        val stat = StatFs(dataDir.absolutePath)
        val block = stat.blockSizeLong
        val total = stat.totalBytes
        val free = stat.availableBytes

        val bat = runCatching {
            val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra("level", -1) ?: -1
            val scale = i?.getIntExtra("scale", -1) ?: -1
            val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
            val plugged = i?.getIntExtra("plugged", 0) ?: 0
            val charging = plugged != 0
            "$pct%${if (charging) " · 充电中" else ""}"
        }.getOrDefault("未知")

        // 复用权限桥缓存的提权状态（避免采集时在主线程 spawn su 进程导致 ANR）
        val root = when (PermissionBridge.mode.value) {
            PermissionBridge.Mode.ROOT -> "已获取 Root"
            PermissionBridge.Mode.SHIZUKU, PermissionBridge.Mode.SHIZUKU_PENDING -> "无线调试提权可用"
            else -> "未提权"
        }

        return DeviceProfile(
            manufacturer = Build.MANUFACTURER.ifBlank { "未知" },
            model = Build.MODEL,
            androidVersion = Build.VERSION.RELEASE,
            sdk = Build.VERSION.SDK_INT,
            abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "未知",
            totalStorage = formatSize(total),
            freeStorage = formatSize(free),
            totalMemory = formatSize(mi.totalMem),
            availMemory = formatSize(mi.availMem),
            battery = bat,
            rootStatus = root,
        )
    }

    private fun formatSize(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1) "%.1f GB".format(gb) else "%.0f MB".format(bytes / (1024.0 * 1024.0))
    }
}
