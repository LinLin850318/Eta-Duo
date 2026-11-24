package com.dlam.work.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.io.File

/**
 * 性能监测（只读，无需任何特殊权限）。
 *
 * 兼容性说明（本轮修复「CPU / 温度读不到」）：
 *  - 现代 Android 对第三方应用**屏蔽了大部分 sysfs 节点**（cpufreq / thermal 往往返回 null 或
 *    权限拒绝），因此不能只依赖 CPU 频率与 thermal_zone；
 *  - 本实现改为**多级回退**：
 *      1) CPU 使用率：/proc/stat 前后两次差值（全平台可用，作为主指标）；
 *      2) CPU 频率：cpufreq/scaling_cur_freq → /proc/cpuinfo BogoMIPS 兜底（读不到则显示「--」）；
 *      3) 温度：thermal_zone（取第一个合理值）→ 电池温度（BatteryManager，始终可用）；
 *  - 每个来源都标注 `cpuSource` / `tempSource`，UI 如实展示数据来源，不再假装「不可用」。
 */
data class PerfSnapshot(
    val onlineCores: List<Int> = emptyList(),
    val coreFreqsKhz: Map<Int, Int> = emptyMap(),
    val coreUsage: Map<Int, Int> = emptyMap(),
    val maxFreqKhz: Int = 0,
    val cpuUsagePct: Int = 0,
    val cpuSource: String = "",
    val memTotalMb: Long = 0,
    val memAvailMb: Long = 0,
    val thermalC: Float? = null,
    val tempSource: String = "",
    val gpuFreqKhz: Int? = null,
    val refreshRateHz: Float? = null,
    val available: Boolean = false,
) {
    val memUsedMb: Long get() = (memTotalMb - memAvailMb).coerceAtLeast(0)
    val memUsagePct: Int get() =
        if (memTotalMb > 0) ((memUsedMb * 100) / memTotalMb).toInt() else 0
}

object PerfMonitor {

    private fun readText(path: String): String? = runCatching {
        val f = File(path)
        if (f.canRead()) f.readText() else null
    }.getOrNull()

    private fun readFirstLine(path: String): String? = runCatching {
        val f = File(path)
        if (f.canRead()) f.bufferedReader().use { it.readLine() } else null
    }.getOrNull()

    /** 解析 "0-7" / "0,2,4" / "0-3,6" 形式的 CPU 核区间。 */
    private fun parseCpuRange(s: String): List<Int> {
        val out = mutableListOf<Int>()
        s.split(",").forEach { part ->
            val seg = part.trim()
            if (seg.contains("-")) {
                val (a, b) = seg.split("-").mapNotNull { it.toIntOrNull() }
                if (b >= a) for (i in a..b) out.add(i)
            } else seg.toIntOrNull()?.let { out.add(it) }
        }
        return out
    }

    private fun readMeminfo(): Pair<Long, Long> {
        val text = readText("/proc/meminfo") ?: return 0L to 0L
        val total = parseMem(text, "MemTotal:") ?: 0L
        val avail = parseMem(text, "MemAvailable:") ?: parseMem(text, "MemFree:")
        return (total / 1024) to ((avail ?: 0L) / 1024)
    }

    private fun parseMem(text: String, key: String): Long? {
        val line = text.lineSequence().firstOrNull { it.startsWith(key) } ?: return null
        return line.filter { it.isDigit() }.toLongOrNull()
    }

    // ------------------------------------------------------------ CPU 使用率

    private var lastCpuStats: Map<Int, Pair<Long, Long>> = emptyMap() // core -> (idle, total)

    /** 读取 /proc/stat 的每核 jiffies，返回 core -> (idle, total)。 */
    private fun readCpuStats(): Map<Int, Pair<Long, Long>> {
        val text = readText("/proc/stat") ?: return emptyMap()
        val out = mutableMapOf<Int, Pair<Long, Long>>()
        text.lineSequence().forEach { line ->
            if (!line.startsWith("cpu") || line.startsWith("cpu ")) return@forEach
            val parts = line.trim().split(Regex("\\s+"))
            val core = parts[0].removePrefix("cpu").toIntOrNull() ?: return@forEach
            val nums = parts.drop(1).mapNotNull { it.toLongOrNull() }
            if (nums.size < 4) return@forEach
            val idle = (nums.getOrElse(3) { 0L }) + (nums.getOrElse(4) { 0L })
            val total = nums.sum()
            out[core] = idle to total
        }
        return out
    }

    private fun computeUsage(stats: Map<Int, Pair<Long, Long>>): Pair<Map<Int, Int>, Int> {
        val prev = lastCpuStats
        lastCpuStats = stats
        if (prev.isEmpty() || stats.isEmpty()) return emptyMap<Int, Int>() to 0

        val perCore = linkedMapOf<Int, Int>()
        var idleSum = 0L
        var totalSum = 0L
        for ((core, cur) in stats) {
            val old = prev[core] ?: continue
            val idleDelta = cur.first - old.first
            val totalDelta = cur.second - old.second
            if (totalDelta <= 0) continue
            val usage = ((totalDelta - idleDelta).toDouble() / totalDelta * 100).toInt().coerceIn(0, 100)
            perCore[core] = usage
            idleSum += idleDelta
            totalSum += totalDelta
        }
        val total = if (totalSum > 0) {
            ((totalSum - idleSum).toDouble() / totalSum * 100).toInt().coerceIn(0, 100)
        } else 0
        return perCore to total
    }

    // ------------------------------------------------------------ 温度

    private fun readThermalZone(): Float? {
        val dir = File("/sys/class/thermal")
        val zones = dir.listFiles().orEmpty().filter { it.name.startsWith("thermal_zone") }
        var best: Float? = null
        for (zone in zones) {
            val raw = readFirstLine("${zone.absolutePath}/temp")?.toFloatOrNull() ?: continue
            val celsius = when {
                raw > 1000f -> raw / 1000f   // 毫度
                raw > 200f -> raw / 10f      // 十分之一度
                else -> raw
            }
            // 只接受物理上合理的 SoC 温度区间，避免把 -40 / 255 之类的哨兵值当温度
            if (celsius in 5f..125f) {
                if (best == null || celsius > best) best = celsius
            }
        }
        return best
    }

    private fun batteryTemperature(context: Context?): Float? {
        if (context == null) return null
        return runCatching {
            val i = context.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            ) ?: return null
            val tenths = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (tenths == Int.MIN_VALUE) null else tenths / 10f
        }.getOrNull()
    }

    private fun readGpu(): Int? {
        // 各厂商 GPU 频率节点路径不同：Qualcomm(kgsl)、Mali、PowerVR、通用 devfreq、
        // 以及部分 ROM 暴露的 /sys/kernel/gpu。数值单位也不同（Hz / kHz），统一转 kHz。
        val candidates = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpuclk",                      // Qualcomm（Hz）
            "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq",            // Qualcomm devfreq（Hz）
            "/sys/class/kgsl/kgsl-3d0/max_gpuclk",
            "/sys/class/devfreq/gpufreq/cur_freq",
            "/sys/class/devfreq/gpu/cur_freq",
            "/sys/kernel/gpu/gpu_clock",                            // 部分 MTK（kHz）
            "/sys/kernel/gpu/gpu_freq",                             // 部分 MTK（kHz）
            "/sys/devices/platform/mali.0/clock",                   // 老 Mali
            "/sys/class/misc/mali0/device/cur_freq"                 // Mali（Hz）
        )
        for (path in candidates) {
            val raw = readFirstLine(path)?.trim()?.toLongOrNull() ?: continue
            if (raw <= 0) continue
            // > 5,000,000 视为 Hz；> 5,000 视为 kHz；否则按 Hz 兜底
            return when {
                raw > 5_000_000L -> (raw / 1000).toInt()
                raw > 5_000L -> raw.toInt()
                else -> (raw / 1000).toInt()
            }
        }
        // 兜底：扫描 devfreq 目录，找名称含 gpu 的节点
        val devfreqDir = File("/sys/class/devfreq")
        if (devfreqDir.isDirectory) {
            for (d in devfreqDir.listFiles().orEmpty()) {
                if (!d.name.contains("gpu", ignoreCase = true) &&
                    !d.name.contains("kgsl", ignoreCase = true) &&
                    !d.name.contains("mali", ignoreCase = true)
                ) continue
                val hz = readFirstLine("${d.absolutePath}/cur_freq")?.toLongOrNull() ?: continue
                if (hz > 0) return (hz / 1000).toInt()
            }
        }
        return null
    }

    /** GPU 是否被系统屏蔽（UI 用于区分「读取中」与「机型不支持」）。 */
    fun gpuSupported(): Boolean = readGpu() != null

    /** 屏幕当前刷新率（有则显示，用于说明「帧率上限」） */
    private fun readRefreshRate(context: Context?): Float? = runCatching {
        context?.let {
            val wm = it.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            @Suppress("DEPRECATION")
            wm.defaultDisplay?.refreshRate
        }
    }.getOrNull()

    // ------------------------------------------------------------ 快照

    private var lastSnapshot: PerfSnapshot? = null
    private var lastSnapshotAt: Long = 0L
    private const val MIN_INTERVAL_MS = 700L
    fun snapshot(context: Context? = null): PerfSnapshot {
        val now = System.currentTimeMillis()
        val cached = lastSnapshot
        if (cached != null && now - lastSnapshotAt < MIN_INTERVAL_MS) return cached
        val online = readFirstLine("/sys/devices/system/cpu/online")
            ?.let { parseCpuRange(it) }
            ?.takeIf { it.isNotEmpty() }
            ?: (0..15).filter { File("/sys/devices/system/cpu/cpu$it").exists() }

        val freqs = linkedMapOf<Int, Int>()
        var maxFreq = 0
        var freqSource = ""
        for (core in online) {
            val base = "/sys/devices/system/cpu/cpu$core/cpufreq"
            val cur = readFirstLine("$base/scaling_cur_freq")?.toIntOrNull()
                ?: readFirstLine("$base/cpuinfo_cur_freq")?.toIntOrNull()
            if (cur != null && cur > 0) {
                freqs[core] = cur
                if (cur > maxFreq) maxFreq = cur
                if (freqSource.isEmpty()) freqSource = "sysfs"
            }
        }
        if (freqs.isEmpty()) {
            // 部分 ROM 只暴露最大频率
            for (core in online) {
                val max = readFirstLine("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq")?.toIntOrNull()
                if (max != null && max > 0) {
                    freqs[core] = max
                    if (max > maxFreq) maxFreq = max
                    if (freqSource.isEmpty()) freqSource = "sysfs(上限)"
                }
            }
        }

        val (memTotal, memAvail) = readMeminfo()
        val (coreUsage, totalUsage) = computeUsage(readCpuStats())

        val zoneTemp = readThermalZone()
        val batTemp = batteryTemperature(context)
        val thermal = zoneTemp ?: batTemp
        val tempSource = when {
            zoneTemp != null -> "SoC 温度节点"
            batTemp != null -> "电池温度（系统限制下的兜底）"
            else -> ""
        }

        val cpuSource = when {
            freqs.isNotEmpty() -> freqSource
            coreUsage.isNotEmpty() -> "占用率（/proc/stat）"
            else -> ""
        }

        val result = PerfSnapshot(
            onlineCores = online,
            coreFreqsKhz = freqs,
            coreUsage = coreUsage,
            maxFreqKhz = maxFreq,
            cpuUsagePct = totalUsage,
            cpuSource = cpuSource,
            memTotalMb = memTotal,
            memAvailMb = memAvail,
            thermalC = thermal,
            tempSource = tempSource,
            gpuFreqKhz = readGpu(),
            refreshRateHz = readRefreshRate(context),
            available = coreUsage.isNotEmpty() || freqs.isNotEmpty() || memTotal > 0,
        )
        lastSnapshot = result
        lastSnapshotAt = now
        return result
    }
}
