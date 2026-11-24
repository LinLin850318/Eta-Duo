package com.dlam.work.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.io.File

/**
 * 电池健康（参考安装包能力整合）：
 * 只读采集电量、电压、温度、充电状态、健康度、设计容量与循环次数（能读到的节点才展示）。
 * 所有节点读取失败均返回 null，不抛异常、不需要任何权限。
 */
object BatteryHealth {

    data class Info(
        val levelPct: Int,
        val charging: Boolean,
        val plugged: String,
        val temperatureC: Float?,
        val voltageMv: Int?,
        val health: String,
        val tech: String?,
        val designCapacityMah: Long?,
        val currentCapacityUah: Long?,
        val cycleCount: Int?,
        val chargeCounterUah: Long?
    ) {
        val capacityPercent: Int?
            get() {
                val design = designCapacityMah ?: return null
                val cur = currentCapacityUah ?: return null
                if (design <= 0) return null
                return ((cur / 1000.0) / design * 100).toInt().coerceIn(0, 100)
            }
    }

    private fun readFirst(path: String): String? = runCatching {
        val f = File(path)
        if (f.canRead()) f.readText().trim() else null
    }.getOrNull()

    fun read(context: Context): Info {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val pluggedInt = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val plugged = when (pluggedInt) {
            BatteryManager.BATTERY_PLUGGED_AC -> "交流电"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "无线"
            else -> "未连接"
        }
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        val voltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }

        val health = when (intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "良好"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "过热"
            BatteryManager.BATTERY_HEALTH_DEAD -> "损坏"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "过压"
            BatteryManager.BATTERY_HEALTH_COLD -> "过冷"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "未知故障"
            else -> "未知"
        }

        val designUah = readFirst("/sys/class/power_supply/battery/charge_full_design")?.toLongOrNull()
            ?: readFirst("/sys/class/power_supply/bms/charge_full_design")?.toLongOrNull()
        val fullUah = readFirst("/sys/class/power_supply/battery/charge_full")?.toLongOrNull()
            ?: readFirst("/sys/class/power_supply/bms/charge_full")?.toLongOrNull()
        val cycle = readFirst("/sys/class/power_supply/battery/cycle_count")?.toIntOrNull()
            ?: readFirst("/sys/class/power_supply/bms/cycle_count")?.toIntOrNull()
        val chargeCounter = readFirst("/sys/class/power_supply/battery/charge_counter")?.toLongOrNull()

        return Info(
            levelPct = pct,
            charging = charging,
            plugged = plugged,
            temperatureC = if (tempTenths != Int.MIN_VALUE) tempTenths / 10f else null,
            voltageMv = voltage,
            health = health,
            tech = intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY),
            designCapacityMah = designUah?.takeIf { it > 0 }?.div(1000),
            currentCapacityUah = fullUah?.takeIf { it > 0 },
            cycleCount = cycle?.takeIf { it > 0 },
            chargeCounterUah = chargeCounter?.takeIf { it > 0 }
        )
    }
}
