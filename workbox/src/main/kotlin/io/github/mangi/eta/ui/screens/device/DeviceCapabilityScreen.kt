package io.github.mangi.eta.ui.screens.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.device.RootAccessStatus
import io.github.mangi.eta.agent.device.ShizukuAccess
import io.github.mangi.eta.agent.device.ShizukuAccessStatus
import io.github.mangi.eta.agent.device.ShizukuCommandExecutor
import io.github.mangi.eta.ui.components.EtaPreferenceDivider
import io.github.mangi.eta.ui.components.EtaPreferenceGroup
import io.github.mangi.eta.ui.components.EtaPreferenceGroupTitle
import io.github.mangi.eta.ui.components.EtaPreferenceRow
import io.github.mangi.eta.ui.components.MiuixScaffoldPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设备信息与提权能力面板。
 *
 * - 只读展示设备硬件/系统/ABI/内存/屏幕等信息；
 * - 汇总 Root 与 Shizuku（无线调试 shell）两条提权通道状态；
 * - 经既有提权执行器跑一条只读探测命令（`id` + 系统版本属性），验证厂商私有接口所依赖的
 *   adb/root shell 通道是否可用；私有接口本身仍由 RootShellDeviceController / ShizukuCommandExecutor
 *   在各业务链路中按权限调用。
 */
@Composable
fun DeviceCapabilityScreen(onBack: () -> Unit, onOpenSystemLab: (() -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var shizukuStatus by remember { mutableStateOf(ShizukuAccess.state.value.status) }
    var rootStatus by remember { mutableStateOf(RootAccess.state.value.status) }
    var running by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        launch {
            ShizukuAccess.state.collect { shizukuStatus = it.status }
        }
        launch {
            RootAccess.state.collect { rootStatus = it.status }
        }
    }

    MiuixScaffoldPage(title = "设备与提权", onBack = onBack) {
        item(key = "device_title") { EtaPreferenceGroupTitle("设备信息") }
        item(key = "device_group") {
            EtaPreferenceGroup {
                val info = remember { deviceInfo(context) }
                info.forEachIndexed { index, row ->
                    if (index > 0) EtaPreferenceDivider(hasLeading = false)
                    EtaPreferenceRow(title = row.first, summary = row.second)
                }
            }
        }

        item(key = "elev_title") { EtaPreferenceGroupTitle("提权通道（无线调试 / Shizuku / Root）") }
        item(key = "elev_group") {
            EtaPreferenceGroup {
                EtaPreferenceRow(
                    title = "Shizuku（adb shell，uid 2000）",
                    summary = shizukuLabel(shizukuStatus),
                )
                EtaPreferenceDivider(hasLeading = false)
                EtaPreferenceRow(
                    title = "Root（su，uid 0）",
                    summary = rootLabel(rootStatus),
                )
                EtaPreferenceDivider(hasLeading = false)
                EtaPreferenceRow(
                    title = "可用通道",
                    summary = when {
                        rootStatus == RootAccessStatus.GRANTED -> "Root"
                        shizukuStatus == ShizukuAccessStatus.GRANTED -> "Shizuku"
                        else -> "无（厂商私有接口与设备控制不可用）"
                    },
                )
            }
        }

        item(key = "lab") {
            EtaPreferenceGroup {
                EtaPreferenceRow(
                    title = "系统实验室",
                    summary = "工具箱功能页 + FreeShift 能力目录（需 Shizuku）",
                    interaction = if (onOpenSystemLab != null) Modifier.clickable(onClick = onOpenSystemLab) else Modifier,
                )
            }
        }
        item(key = "actions") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        ShizukuAccess.request(context)
                    }, modifier = Modifier.weight(1f)) {
                        Text("请求 Shizuku 授权")
                    }
                    Button(onClick = { ShizukuAccess.openManager(context) }, modifier = Modifier.weight(1f)) {
                        Text("打开管理器")
                    }
                }
                Button(
                    onClick = {
                        scope.launch {
                            running = true
                            output = withContext(Dispatchers.IO) { runProbeCommand() }
                            running = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (running) {
                        CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp), strokeWidth = 2.dp)
                    }
                    Text("执行只读探测命令")
                }
                output?.let {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text(
                        text = it,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                }
            }
        }

        item(key = "note") {
            EtaPreferenceGroup {
                EtaPreferenceRow(
                    title = "厂商私有接口",
                    summary = "设备厂商私有服务/系统属性经提权 shell 调用；未授权时仅展示公开的 Build 信息，不触发任何私有 API。",
                )
            }
        }
    }
}

private fun deviceInfo(context: Context): List<Pair<String, String>> {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val mem = am?.let {
                val mi = ActivityManager.MemoryInfo()
                it.getMemoryInfo(mi)
                mi.totalMem
            } ?: 0L
    val screen = context.resources.displayMetrics
    val abi = Build.SUPPORTED_ABIS?.joinToString(", ") ?: Build.UNKNOWN
    return buildList {
        add("品牌" to Build.BRAND)
        add("厂商" to Build.MANUFACTURER)
        add("型号" to Build.MODEL)
        add("设备名" to Build.DEVICE)
        add("产品名" to Build.PRODUCT)
        add("硬件" to Build.HARDWARE)
        add("主板" to Build.BOARD)
        add("Android 版本" to Build.VERSION.RELEASE)
        add("SDK 级别" to Build.VERSION.SDK_INT.toString())
        add("ABI" to abi)
        add("总内存" to formatBytes(mem))
        add("屏幕" to "${screen.widthPixels} × ${screen.heightPixels}")
        add("构建指纹" to Build.FINGERPRINT)
        add("应用版本" to runCatching {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            "${pi.versionName} (${pi.longVersionCode})"
        }.getOrDefault("未知"))
    }
}

private fun shizukuLabel(status: ShizukuAccessStatus): String = when (status) {
    ShizukuAccessStatus.UNKNOWN -> "探测中…"
    ShizukuAccessStatus.UNAVAILABLE -> "服务不可达（未安装或未运行）"
    ShizukuAccessStatus.NOT_GRANTED -> "服务可达，未授权"
    ShizukuAccessStatus.GRANTED -> "已授权（adb shell）"
    ShizukuAccessStatus.DENIED -> "授权被拒绝"
}

private fun rootLabel(status: RootAccessStatus): String = when (status) {
    RootAccessStatus.UNKNOWN -> "探测中…"
    RootAccessStatus.UNAVAILABLE -> "无 su 二进制"
    RootAccessStatus.NOT_GRANTED -> "su 存在，未授权"
    RootAccessStatus.GRANTED -> "已授权（root）"
    RootAccessStatus.DENIED -> "授权被拒绝"
    RootAccessStatus.TIMED_OUT -> "探测超时"
}

private fun runProbeCommand(): String {
    val cmd = "id; getprop ro.build.version.release; getprop ro.product.brand; getprop ro.product.model"
    val result = when {
        ShizukuAccess.isGranted -> ShizukuCommandExecutor.execute(cmd, timeoutSeconds = 8)
        else -> null
    }
    return when {
        result != null -> buildString {
            appendLine("通道：Shizuku（adb shell）  exit=${result.exitCode}")
            if (result.stdout.isNotBlank()) appendLine(result.stdout.trim())
            if (result.stderr.isNotBlank()) appendLine("stderr: ${result.stderr.trim()}")
            if (result.timedOut) appendLine("（命令超时）")
        }.trim()
        RootAccess.isGranted -> "Root 通道已授权；探测命令由 Root 执行器在业务链路中调用。"
        else -> "两条提权通道均不可用：请先在上方授权 Shizuku 或 Root，再运行探测。"
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "未知"
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    return if (gb >= 1) "%.1f GB".format(gb) else "%.0f MB".format(bytes / (1024.0 * 1024.0))
}
