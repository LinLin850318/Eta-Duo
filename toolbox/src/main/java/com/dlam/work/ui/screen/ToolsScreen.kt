package com.dlam.work.ui.screen

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dlam.work.core.AppPrefs
import com.dlam.work.core.PerfMonitor
import com.dlam.work.core.PerfSnapshot
import com.dlam.work.service.FpsOverlayService
import com.dlam.work.service.IslandOverlayService
import com.dlam.work.service.WatermarkOverlayService
import com.moyun.ui.component.MoyunBadge
import com.moyun.ui.component.MoyunCard
import com.moyun.ui.component.MoyunListItem
import com.moyun.ui.component.MoyunSwitchRow
import com.moyun.ui.component.MoyunValueRow
import com.moyun.ui.component.SectionHeader
import com.moyun.ui.component.StatTile
import com.moyun.ui.theme.MoyunTheme
import kotlinx.coroutines.delay

/**
 * 工具与监测：性能实时监测 + 悬浮窗开关（帧率 / 水印 / 灵动岛）。
 */
@Composable
fun ToolsScreen(padding: PaddingValues, onOpenMore: () -> Unit = {}) {
    val ctx = LocalContext.current
    val colors = MoyunTheme.colors
    var perf by remember { mutableStateOf(PerfMonitor.snapshot(ctx)) }
    var fpsOn by remember { mutableStateOf(AppPrefs.isFpsOverlay(ctx)) }
    var watermarkOn by remember { mutableStateOf(AppPrefs.isWatermark(ctx)) }
    var islandOn by remember { mutableStateOf(false) }

    fun overlayPermission(): Boolean = Settings.canDrawOverlays(ctx)

    fun requestOverlay() {
        ctx.startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${ctx.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        Toast.makeText(ctx, "请授予「显示在其他应用上层」权限后重试", Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(Unit) {
        while (true) {
            perf = PerfMonitor.snapshot(ctx)
            delay(1000)
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding()
        )
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile(
                    label = "CPU 占用",
                    value = "${perf.cpuUsagePct}",
                    unit = "%",
                    icon = Icons.Rounded.Memory,
                    modifier = Modifier.weight(1f)
                )
                StatTile(
                    label = "温度",
                    value = perf.thermalC?.let { "%.1f".format(it) } ?: "--",
                    unit = "℃",
                    icon = Icons.Rounded.Thermostat,
                    modifier = Modifier.weight(1f),
                    tint = colors.warning
                )
                StatTile(
                    label = "GPU",
                    value = perf.gpuFreqKhz?.let { "${it / 1000}" } ?: "--",
                    unit = "MHz",
                    icon = Icons.Rounded.Speed,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            SectionHeader("逐核状态", subtitle = "占用率 /proc/stat" + (if (perf.maxFreqKhz > 0) " · 频率 sysfs" else " · 频率节点受系统限制"))
            MoyunCard {
                if (perf.onlineCores.isEmpty()) {
                    Text(
                        "此机型未开放 CPU 频率节点（sysfs 只读受限）",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelSecondary
                    )
                } else {
                    perf.onlineCores.forEach { core ->
                        val usage = perf.coreUsage[core] ?: 0
                        val khz = perf.coreFreqsKhz[core] ?: 0
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "CPU$core",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.labelSecondary,
                                modifier = Modifier.width(46.dp)
                            )
                            LinearProgressIndicator(
                                progress = { (usage / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(99.dp)),
                                color = if (usage >= 80) colors.danger else colors.accent,
                                trackColor = colors.container8
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                if (khz > 0) "${usage}% · ${khz / 1000}MHz" else "${usage}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.labelPrimary
                            )
                        }
                    }
                }
            }
        }

        item {
            SectionHeader("内存", subtitle = "总 ${perf.memTotalMb} MB / 可用 ${perf.memAvailMb} MB")
            MoyunCard {
                LinearProgressIndicator(
                    progress = { perf.memUsagePct / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(9.dp)
                        .clip(RoundedCornerShape(99.dp)),
                    color = colors.accent,
                    trackColor = colors.container8
                )
                Spacer(Modifier.height(10.dp))
                MoyunValueRow("已用内存", "${perf.memUsedMb} MB")
                MoyunValueRow("占用比例", "${perf.memUsagePct}%")
                MoyunValueRow("最高频率", if (perf.maxFreqKhz > 0) "${perf.maxFreqKhz / 1000} MHz" else "--")
            }
        }

        item {
            SectionHeader("悬浮窗与实况", subtitle = "需要「显示在其他应用上层」权限")
            MoyunCard {
                MoyunSwitchRow(
                    title = "帧率监测浮窗",
                    subtitle = "实时 FPS / 帧耗时，通知栏磁贴同步",
                    icon = Icons.Rounded.GraphicEq,
                    checked = fpsOn,
                    onChange = { on ->
                        if (on && !overlayPermission()) {
                            requestOverlay()
                        } else {
                            FpsOverlayService.startOrStop(ctx, on)
                            AppPrefs.setFpsOverlay(ctx, on)
                            fpsOn = on
                        }
                    }
                )
                MoyunSwitchRow(
                    title = "机型水印",
                    subtitle = "在截图/录屏中叠加机型水印",
                    icon = Icons.Rounded.Layers,
                    checked = watermarkOn,
                    onChange = { on ->
                        if (on && !overlayPermission()) {
                            requestOverlay()
                        } else {
                            WatermarkOverlayService.startOrStop(ctx, on)
                            AppPrefs.setWatermark(ctx, on)
                            watermarkOn = on
                        }
                    }
                )
                MoyunSwitchRow(
                    title = "灵动岛预览",
                    subtitle = "在屏幕顶部显示墨云胶囊岛",
                    icon = Icons.Rounded.Speed,
                    checked = islandOn,
                    onChange = { on ->
                        if (on && !overlayPermission()) {
                            requestOverlay()
                        } else {
                            IslandOverlayService.startOrStop(ctx, on)
                            islandOn = on
                        }
                    }
                )
            }
        }

        item {
            SectionHeader("更多能力", subtitle = "后台待机 / 电池健康 / 账户 / 自动记账 / 壁纸 / 私密 DNS")
            MoyunCard(onClick = onOpenMore) {
                MoyunListItem(
                    title = "打开能力中心",
                    subtitle = "参考 Speak 发行仓库中的常用工具，以墨云自有实现整合",
                    icon = androidx.compose.material.icons.Icons.Rounded.Layers,
                    trailing = { MoyunBadge("进入") }
                )
            }
        }

        item {
            SectionHeader("说明")
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.container8)
                    .padding(14.dp)
            ) {
                Text(
                    "监测数据全部来自本机 sysfs / procfs 只读节点，不联网、不上传；" +
                        "不同机型节点差异会导致部分指标显示「--」，属正常降级。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
