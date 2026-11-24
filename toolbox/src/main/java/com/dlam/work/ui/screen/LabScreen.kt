package com.dlam.work.ui.screen

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dlam.work.core.ApkAnalyzer
import com.dlam.work.core.AppFreezer
import com.dlam.work.core.AppPrefs
import com.dlam.work.core.NotifyFilterManager
import com.dlam.work.core.PerfMonitor
import com.dlam.work.core.PermissionBridge
import com.moyun.ui.component.MoyunCard
import com.moyun.ui.component.MoyunListItem
import com.moyun.ui.component.MoyunPillButton
import com.moyun.ui.component.MoyunSwitchRow
import com.moyun.ui.component.MoyunValueRow
import com.moyun.ui.component.SectionHeader
import com.moyun.ui.theme.MoyunRadius
import com.moyun.ui.theme.MoyunTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 「工具箱实验室」：从参考安装包深移植的高价值能力。
 *
 * 对应来源：游戏蓝盒/灵动蓝盒（游戏空间）、Scene/蓝河工具箱（调度信息）、超级岛Pro（岛样式）、
 * R 安装组件（安装包分析）、欢太工具箱/玄戒工具箱/控制台（OEM 信息）。
 * 全部为本地只读或本地执行，不伪造系统级写入结果。
 */
@Composable
fun LabScreen(padding: PaddingValues) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MoyunTheme.colors

    var perf by remember { mutableStateOf(PerfMonitor.snapshot(ctx)) }
    var blocked by remember { mutableStateOf(NotifyFilterManager.listBlocked(ctx).size) }
    var dnd by remember { mutableStateOf(blocked > 0) }
    var apkInfo by remember { mutableStateOf<ApkAnalyzer.ApkAnalysis?>(null) }
    var apkPath by remember { mutableStateOf("") }
    var islandRadius by remember { mutableFloatStateOf(AppPrefs.islandCornerDp.toFloat()) }
    var islandOffset by remember { mutableFloatStateOf(AppPrefs.islandTopOffsetDp.toFloat()) }
    var governor by remember { mutableStateOf("—") }
    var freqs by remember { mutableStateOf("—") }
    var zones by remember { mutableStateOf("—") }

    val pickApk = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val f = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(ctx.cacheDir, "picked.apk")
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    }
                    tmp
                }.getOrNull()
            }
            if (f != null) {
                apkPath = f.absolutePath
                apkInfo = withContext(Dispatchers.IO) { ApkAnalyzer.analyze(ctx, f) }
            }
        }
    }

    LaunchedEffect(Unit) {
        governor = readSys("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor") ?: "不可读（需 root 或厂商屏蔽）"
        freqs = readSys("/sys/devices/system/cpu/cpu0/cpufreq/scaling_available_frequencies")
            ?.split(" ")?.filter { it.isNotBlank() }?.take(8)?.joinToString(" / ") { "${it.toLong() / 1000}MHz" }
            ?: "不可读"
        zones = runCatching {
            File("/sys/class/thermal").listFiles().orEmpty()
                .filter { it.name.startsWith("thermal_zone") }
                .take(6)
                .mapNotNull { z ->
                    val t = readSys("${z.absolutePath}/temp")?.toFloatOrNull()
                    val ty = readSys("${z.absolutePath}/type")
                    if (t == null) null else "${ty ?: z.name}=${"%.1f".format(if (t > 1000) t / 1000 else t)}℃"
                }.joinToString(" · ")
        }.getOrNull()?.ifBlank { "无可用温区节点" } ?: "不可读"
        while (true) {
            perf = PerfMonitor.snapshot(ctx)
            delay(2000)
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp,
            top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()
        )
    ) {
        item {
            Text(
                "深移植自参考安装包的五组能力：游戏空间、调度信息、岛样式、安装包分析、OEM 信息。",
                style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary,
                modifier = Modifier.padding(vertical = 6.dp)
            )
        }

        // ---------------- 游戏空间 ----------------
        item {
            SectionHeader("游戏空间", subtitle = "来源：游戏蓝盒 / 灵动蓝盒")
            MoyunCard {
                MoyunSwitchRow(
                    title = "通知净化（游戏免打扰）",
                    subtitle = "屏蔽已加入净化名单的应用通知；由通知监听服务实时过滤",
                    checked = dnd,
                    onChange = { on ->
                        if (on) {
                            // 默认把常见推送大户加入净化名单；用户可在日志页移除
                            listOf(
                                "com.tencent.mm", "com.tencent.mobileqq", "com.ss.android.ugc.aweme",
                                "com.xingin.xhs", "com.taobao.taobao", "com.jingdong.app.mall"
                            ).forEach { NotifyFilterManager.add(ctx, it) }
                        } else {
                            NotifyFilterManager.clear(ctx)
                        }
                        blocked = NotifyFilterManager.listBlocked(ctx).size
                        dnd = on
                        Toast.makeText(ctx, if (on) "已开启通知净化（$blocked 个应用）" else "已关闭通知净化", Toast.LENGTH_SHORT).show()
                    }
                )
                MoyunValueRow("当前 CPU", "${perf.cpuUsagePct}%")
                MoyunValueRow("当前温度", perf.thermalC?.let { "%.1f ℃".format(it) } ?: "—")
                MoyunValueRow("净化名单", "$blocked 个应用")
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MoyunPillButton(text = "一键待机", onClick = {
                        scope.launch {
                            val apps = withContext(Dispatchers.IO) { AppFreezer.listInstalled(ctx) }
                            var ok = 0
                            apps.filter { !it.system }.forEach {
                                if (withContext(Dispatchers.IO) { AppFreezer.forceStop(it.pkg) }) ok++
                            }
                            Toast.makeText(
                                ctx,
                                if (ok > 0) "已待机 $ok 个后台应用" else "无提权通道，仅可清理本应用可见后台",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    })
                    MoyunPillButton(text = "系统游戏设置", filled = false, onClick = {
                        runCatching {
                            ctx.startActivity(Intent("android.settings.GAME_DASHBOARD_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure {
                            runCatching {
                                ctx.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                    })
                }
            }
        }

        // ---------------- 调度信息 ----------------
        item {
            SectionHeader("调度信息", subtitle = "来源：Scene / 蓝河工具箱")
            MoyunCard {
                MoyunValueRow("CPU 调速器", governor)
                MoyunValueRow("可用频率", freqs)
                MoyunValueRow("温区", zones)
                MoyunValueRow("提权模式", PermissionBridge.mode.value.name)
                Text(
                    "以上均为只读采样；写调度（governor/频率）需 root，工具箱不做静默写入以避免耗电与过热。",
                    style = MaterialTheme.typography.labelSmall, color = colors.labelTertiary,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }

        // ---------------- 岛样式 ----------------
        item {
            SectionHeader("岛样式", subtitle = "来源：超级岛Pro")
            MoyunCard {
                Text("胶囊圆角：${islandRadius.toInt()} dp", style = MaterialTheme.typography.bodySmall, color = colors.labelPrimary)
                Slider(value = islandRadius, onValueChange = { islandRadius = it; AppPrefs.islandCornerDp = it.toInt() }, valueRange = 8f..28f)
                Text("顶部偏移：${islandOffset.toInt()} dp", style = MaterialTheme.typography.bodySmall, color = colors.labelPrimary)
                Slider(value = islandOffset, onValueChange = { islandOffset = it; AppPrefs.islandTopOffsetDp = it.toInt() }, valueRange = 0f..40f)
                Text(
                    "参数已保存，下次开启灵动岛预览时生效。",
                    style = MaterialTheme.typography.labelSmall, color = colors.labelTertiary
                )
            }
        }

        // ---------------- 安装包分析 ----------------
        item {
            SectionHeader("安装包分析", subtitle = "来源：R 安装组件")
            MoyunCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MoyunPillButton(text = "选择 APK 分析", onClick = { pickApk.launch("application/vnd.android.package-archive") })
                    if (apkInfo != null) {
                        MoyunPillButton(text = "清空", filled = false, onClick = { apkInfo = null; apkPath = "" })
                    }
                }
                val info = apkInfo
                if (info == null) {
                    Text(
                        "选择任意 APK，离线解析包名 / 版本 / SDK / 权限数量 / 组件数量 / 证书 SHA-256。",
                        style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                } else {
                    MoyunValueRow("包名", info.pkg ?: "解析失败")
                    MoyunValueRow("应用名", info.label ?: "—")
                    MoyunValueRow("版本", "${info.versionName ?: "?"} (${info.versionCode ?: 0})")
                    MoyunValueRow("SDK", "min ${info.minSdk ?: "?"} / target ${info.targetSdk ?: "?"}")
                    MoyunValueRow("权限", "${info.permissions.size} 项")
                    MoyunValueRow("组件", "A${info.activities.size} S${info.services.size} R${info.receivers.size} P${info.providers.size}")
                    MoyunValueRow("证书 SHA-256", info.certSha256?.take(32)?.plus("…") ?: "—")
                    if (apkPath.isNotBlank()) {
                        Text("文件：$apkPath", style = MaterialTheme.typography.labelSmall, color = colors.labelTertiary)
                    }
                }
            }
        }

        // ---------------- OEM 信息 ----------------
        item {
            SectionHeader("OEM 信息", subtitle = "来源：欢太工具箱 / 玄戒工具箱 / 控制台")
            MoyunCard {
                MoyunValueRow("厂商", Build.MANUFACTURER)
                MoyunValueRow("品牌", Build.BRAND)
                MoyunValueRow("型号", Build.MODEL)
                MoyunValueRow("设备", Build.DEVICE)
                MoyunValueRow("产品", Build.PRODUCT)
                MoyunValueRow("指纹", Build.FINGERPRINT.take(40))
                MoyunValueRow("系统", "Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
                MoyunValueRow("安全补丁", Build.VERSION.SECURITY_PATCH)
                MoyunValueRow("Build ID", Build.ID)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

private fun readSys(path: String): String? = runCatching {
    val f = File(path)
    if (f.canRead()) f.readText().trim() else null
}.getOrNull()
