package com.dlam.work.ui.screen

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
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dlam.work.BuildConfig
import com.dlam.work.core.DeviceInfo
import com.dlam.work.core.PerfMonitor
import com.dlam.work.core.PermissionBridge
import com.moyun.ui.component.AuroraCard
import com.moyun.ui.component.MoyunBadge
import com.moyun.ui.component.MoyunCard
import com.moyun.ui.component.MoyunListItem
import com.moyun.ui.component.MoyunPillButton
import com.moyun.ui.component.SectionHeader
import com.moyun.ui.component.StatTile
import com.moyun.ui.component.UpdateController
import com.moyun.ui.component.UpdateDialog
import com.moyun.ui.theme.MoyunTheme
import kotlinx.coroutines.delay

/**
 * 首页：设备概览 + 权限状态 + 更新横幅。
 * 所有数据本地采集，不上传（与「墨云」隐私口径一致）。
 */
@Composable
fun HomeScreen(padding: PaddingValues) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MoyunTheme.colors

    var profile by remember { mutableStateOf(DeviceInfo.collect(ctx)) }
    var perf by remember { mutableStateOf(PerfMonitor.snapshot(ctx)) }
    val mode by PermissionBridge.mode.collectAsState()
    val updater = remember {
        UpdateController("MoYunWorkbox", BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
    }
    var showUpdate by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        updater.check(scope, silent = true)
        while (true) {
            perf = PerfMonitor.snapshot(ctx)
            delay(1500)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding()
        )
    ) {
        item {
            AuroraCard(
                title = "${profile.manufacturer} ${profile.model}",
                subtitle = "Android ${profile.androidVersion} · ${profile.abi} · 本机数据仅本地采集"
            ) {
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HeroChip("内存 ${profile.availMemory} 可用", Modifier.weight(1f))
                    HeroChip("存储 ${profile.freeStorage} 可用", Modifier.weight(1f))
                }
            }
        }

        if (updater.hasUpdate) {
            item {
                val release = updater.latest
                MoyunCard(
                    modifier = Modifier.padding(top = 12.dp),
                    onClick = { showUpdate = true }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.SystemUpdate, null, tint = colors.accent)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "发现新版本 ${release?.versionName.orEmpty()}",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.labelPrimary
                            )
                            Text(
                                "点击查看更新内容并直接安装",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.labelSecondary
                            )
                        }
                        MoyunBadge("更新")
                    }
                }
            }
        }

        item {
            SectionHeader("实时状态", subtitle = "每 1.5 秒刷新 · CPU " + (perf.cpuSource.ifBlank { "读取中" }))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile(
                    label = "内存占用",
                    value = "${perf.memUsagePct}",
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
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile(
                    label = "可用存储",
                    value = profile.freeStorage,
                    icon = Icons.Rounded.Storage,
                    modifier = Modifier.weight(1f)
                )
                StatTile(
                    label = "电量",
                    value = profile.battery,
                    icon = Icons.Rounded.BatteryChargingFull,
                    modifier = Modifier.weight(1f),
                    tint = colors.success
                )
            }
        }

        item {
            SectionHeader("提权通道")
            MoyunCard {
                MoyunListItem(
                    title = "当前模式",
                    subtitle = when (mode) {
                        PermissionBridge.Mode.ROOT -> "Root：已获得 su 授权，可执行全部 pm/am 指令"
                        PermissionBridge.Mode.SHIZUKU -> "无线调试提权：Shizuku 已授权"
                        PermissionBridge.Mode.SHIZUKU_PENDING -> "无线调试提权：等待在 Shizuku 中授权"
                        else -> "未提权：冻结/隐藏等能力不可用"
                    },
                    icon = Icons.Rounded.VerifiedUser,
                    iconTint = if (mode == PermissionBridge.Mode.NONE) colors.warning else colors.success,
                    trailing = {
                        MoyunPillButton(
                            text = "刷新",
                            icon = Icons.Rounded.Refresh,
                            filled = false,
                            onClick = {
                                PermissionBridge.refreshNow()
                                profile = DeviceInfo.collect(ctx)
                            }
                        )
                    }
                )
            }
        }

        item {
            SectionHeader("快捷入口")
            MoyunCard {
                MoyunListItem(
                    title = "帧率监测浮窗",
                    subtitle = "通知栏磁贴与本页开关实时同步",
                    icon = Icons.Rounded.Memory,
                    trailing = { MoyunBadge("工具页") }
                )
                MoyunListItem(
                    title = "检查更新",
                    subtitle = "版本 ${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE})",
                    icon = Icons.Rounded.SystemUpdate,
                    onClick = {
                        showUpdate = true
                        updater.check(scope)
                    }
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "来源：MoYun-Releases 主源 + MoYun-UpdateService 兜底，下载后自动校验 SHA-256。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.labelTertiary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Spacer(Modifier.height(4.dp))
        }
    }

    if (showUpdate) {
        if (updater.hasUpdate) {
            UpdateDialog(updater, ctx, scope) { showUpdate = false }
        } else {
            AlertDialog(
                onDismissRequest = { showUpdate = false },
                containerColor = colors.surface,
                title = { Text("检查更新") },
                text = {
                    Text(
                        when {
                            updater.checking -> "正在检查……"
                            updater.error != null -> "检查失败：${updater.error}"
                            else -> "当前已是最新版本 ${BuildConfig.VERSION_NAME}"
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                confirmButton = {
                    TextButton(onClick = { showUpdate = false }) {
                        Text("知道了", color = colors.accent)
                    }
                }
            )
        }
    }
}

@Composable
private fun HeroChip(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.18f))
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            maxLines = 1
        )
    }
}
