package com.dlam.work.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

/**
 * 电池与充电诊断：读取电量、充电状态、温度、健康度（实时快照）。
 * 实时刷新由调用方通过监听 [Intent.ACTION_BATTERY_CHANGED] 广播后调用 [fromIntent] 完成。
 */
object BatteryHelper {

    data class BatteryState(
        val level: Int,        // 0-100，-1 表示未知
        val charging: Boolean,
        val plugged: String,   // 充电方式
        val temperatureC: Float,
        val health: String,
    )

    /** 读取一次电池快照（通过粘性广播）。 */
    fun snapshot(context: Context): BatteryState = runCatching {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        fromIntent(i)
    }.getOrDefault(BatteryState(-1, false, "未知", 0f, "未知"))

    /** 从电池广播 [Intent] 解析状态。 */
    fun fromIntent(i: Intent?): BatteryState {
        if (i == null) return BatteryState(-1, false, "未知", 0f, "未知")
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
        val pluggedRaw = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val charging = pluggedRaw != 0
        val plugged = when (pluggedRaw) {
            BatteryManager.BATTERY_PLUGGED_AC -> "交流电"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "无线充电"
            else -> "未充电"
        }
        val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
        val health = when (i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "良好"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "过热"
            BatteryManager.BATTERY_HEALTH_DEAD -> "已损坏"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "电压过高"
            BatteryManager.BATTERY_HEALTH_COLD -> "过冷"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "故障"
            else -> "未知"
        }
        return BatteryState(pct, charging, plugged, temp, health)
    }
}
