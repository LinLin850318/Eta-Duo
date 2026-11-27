package com.dlam.work.ui.screen

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.MaterialTheme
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
import com.dlam.work.core.AccountsHelper
import com.dlam.work.core.AppFreezer
import com.dlam.work.core.AutoLedger
import com.dlam.work.core.BatteryHealth
import com.dlam.work.core.PerfMonitor
import com.dlam.work.core.PermissionBridge
import com.moyun.ui.component.EmptyState
import com.moyun.ui.component.MoyunCard
import com.moyun.ui.component.MoyunListItem
import com.moyun.ui.component.MoyunPillButton
import com.moyun.ui.component.MoyunValueRow
import com.moyun.ui.component.SectionHeader
import com.moyun.ui.theme.MoyunTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 能力中心（参考安装包能力整合）：
 *  - 后台待机 / 一键清理（对应「黑阈 / Hail / 场景」类后台管理能力，走权限桥）
 *  - 电池健康（对应「蓝厂小护士」类电池信息）
 *  - 账户查看（对应「查看手机用户 Accounts」）
 *  - 通知自动记账（对应「自动记账」）
 *  - 壁纸设置（对应「壁纸蓝盒」）
 *  - 私密 DNS / 刷新率信息（对应「净广 / 帧率」类工具）
 */
@Composable
fun MoreToolsScreen(padding: PaddingValues, onOpenDevTools: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MoyunTheme.colors

    var battery by remember { mutableStateOf(BatteryHealth.read(ctx)) }
    var accounts by remember { mutableStateOf(AccountsHelper.summary(ctx)) }
    var ledger by remember { mutableStateOf(AutoLedger.list(ctx)) }
    var summary by remember { mutableStateOf(AutoLedger.summary(ctx)) }
    var perf by remember { mutableStateOf(PerfMonitor.snapshot(ctx)) }
    var busy by remember { mutableStateOf(false) }
    var dnsOn by remember { mutableStateOf(com.dlam.work.service.MoyunDnsVpnService.running) }
    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK) {
            com.dlam.work.service.MoyunDnsVpnService.start(ctx)
            dnsOn = true
        }
    }

    val pickWallpaper = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val wm = android.app.WallpaperManager.getInstance(ctx)
                    ctx.contentResolver.openInputStream(uri)?.use { wm.setStream(it) }
                    true
                }.getOrDefault(false)
            }
            Toast.makeText(ctx, if (ok) "壁纸已设置" else "设置失败（请检查权限）", Toast.LENGTH_SHORT).show()
        }
    }

    fun openSystem(action: String) {
        runCatching {
            ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Toast.makeText(ctx, "当前系统不支持该设置项", Toast.LENGTH_SHORT).show() }
    }

    /** 私人 DNS 设置入口：不同 ROM 支持的 Action 不同，逐级回退，避免误报「不支持」。 */
    fun openPrivateDns() {
        val actions = buildList {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                add("android.settings.PRIVATE_DNS_SETTINGS")
            }
            add(Settings.ACTION_WIRELESS_SETTINGS)
            add(Settings.ACTION_SETTINGS)
        }
        for (action in actions) {
            val ok = runCatching {
                ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
            if (ok) return
        }
        Toast.makeText(ctx, "当前系统未提供 DNS 设置入口，可直接使用本页「净广」VPN 拦截", Toast.LENGTH_SHORT).show()
    }

    fun standbyAll() {
        if (busy) return
        busy = true
        scope.launch {
            val apps = withContext(Dispatchers.IO) { AppFreezer.listInstalled(ctx) }
            val candidates = apps.filter { !it.system }
            var okCount = 0
            candidates.forEach { app ->
                val ok = withContext(Dispatchers.IO) { AppFreezer.forceStop(app.pkg) }
                if (ok) okCount++
            }
            if (okCount == 0) {
                // 无提权通道时的系统级兜底：系统自带的杀后台 API（仅能清理本应用可见的后台进程）
                val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                candidates.take(30).forEach { runCatching { am.killBackgroundProcesses(it.pkg) } }
                Toast.makeText(ctx, "已尝试系统级清理（无提权通道，效果有限）", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(ctx, "已待机 $okCount 个后台应用", Toast.LENGTH_SHORT).show()
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            battery = BatteryHealth.read(ctx)
            perf = PerfMonitor.snapshot(ctx)
            delay(3000)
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
        // ---------------- 后台管理 ----------------
        item {
            SectionHeader("后台管理", subtitle = "对应参考包：黑阈 / Hail / 场景类后台压制")
            MoyunCard {
                MoyunListItem(
                    title = "一键待机",
                    subtitle = "强制停止全部第三方后台应用（需 Root / Shizuku；无提权时降级系统清理）",
                    icon = Icons.Rounded.CleaningServices,
                    onClick = { standbyAll() },
                    trailing = {
                        if (busy) {
                            MoyunPillButton(text = "处理中", filled = false, onClick = {})
                        } else {
                            MoyunPillButton(text = "执行", onClick = { standbyAll() })
                        }
                    }
                )
                MoyunValueRow("当前提权模式", when (PermissionBridge.mode.value.name) {
                    "ROOT" -> "Root"
                    "SHIZUKU" -> "Shizuku 已授权"
                    "SHIZUKU_PENDING" -> "Shizuku 待授权"
                    else -> "未提权"
                })
                MoyunValueRow("屏幕刷新率", perf.refreshRateHz?.let { "%.0f Hz".format(it) } ?: "未知")
            }
        }

        // ---------------- 电池健康 ----------------
        item {
            SectionHeader("电池健康", subtitle = "对应参考包：蓝厂小护士类电池信息")
            MoyunCard {
                MoyunValueRow("电量", if (battery.levelPct >= 0) "${battery.levelPct}%" else "未知")
                MoyunValueRow("充电状态", if (battery.charging) "充电中（${battery.plugged}）" else "未充电")
                MoyunValueRow("健康度", battery.health)
                battery.temperatureC?.let { MoyunValueRow("电池温度", "%.1f ℃".format(it)) }
                battery.voltageMv?.let { MoyunValueRow("电压", "$it mV") }
                battery.designCapacityMah?.let { MoyunValueRow("设计容量", "$it mAh") }
                battery.cycleCount?.let { MoyunValueRow("循环次数", "$it 次") }
                battery.capacityPercent?.let { MoyunValueRow("容量估算", "$it%") }
                battery.tech?.let { MoyunValueRow("电芯技术", it) }
                Text(
                    "部分机型对第三方应用屏蔽 charge_full / cycle_count 节点，缺失项属正常的系统限制。",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.labelTertiary,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }

        // ---------------- 账户 ----------------
        item {
            SectionHeader("账户查看", subtitle = "只读列出本机已登录账户（不上传）")
            MoyunCard {
                if (accounts.isEmpty()) {
                    Text(
                        "未读取到账户（部分系统需要「账户」权限或该机型不开放）",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelSecondary
                    )
                } else {
                    accounts.entries.take(12).forEach { (type, count) ->
                        MoyunValueRow(type, "$count 个")
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    MoyunPillButton(
                        text = "刷新",
                        icon = Icons.Rounded.Refresh,
                        filled = false,
                        onClick = { accounts = AccountsHelper.summary(ctx) }
                    )
                }
            }
        }

        // ---------------- 自动记账 ----------------
        item {
            SectionHeader("通知自动记账", subtitle = "离线解析支付通知，不上传账单")
            MoyunCard {
                MoyunValueRow("今日支出", "¥ %.2f".format(summary.first))
                MoyunValueRow("本月支出", "¥ %.2f".format(summary.second))
                MoyunValueRow("记录条数", "${ledger.size}")
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MoyunPillButton(
                        text = "刷新",
                        filled = false,
                        onClick = {
                            ledger = AutoLedger.list(ctx)
                            summary = AutoLedger.summary(ctx)
                        }
                    )
                    MoyunPillButton(
                        text = "清空账本",
                        filled = false,
                        onClick = {
                            AutoLedger.clear(ctx)
                            ledger = emptyList()
                            summary = 0.0 to 0.0
                            Toast.makeText(ctx, "已清空", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
                if (ledger.isEmpty()) {
                    EmptyState(
                        title = "暂无账目",
                        subtitle = "开启通知使用权后，微信 / 支付宝 / 银行的支付通知会自动记账",
                        icon = Icons.Rounded.AccountBalanceWallet
                    )
                } else {
                    Spacer(Modifier.height(6.dp))
                    ledger.take(15).forEach { e ->
                        MoyunValueRow(
                            "${e.timeText}  ${e.source}",
                            (if (e.expense) "-¥" else "+¥") + "%.2f".format(e.amount),
                            valueColor = if (e.expense) colors.danger else colors.success
                        )
                    }
                }
            }
        }

        // ---------------- 净广（DNS 广告拦截） ----------------
        item {
            SectionHeader("净广 · DNS 广告拦截", subtitle = "仅接管 DNS 的本地广告拦截（VpnService，自有实现）")
            MoyunCard {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("开启本地 DNS 过滤", style = MaterialTheme.typography.bodyLarge, color = colors.labelPrimary)
                        Text(
                            if (dnsOn) "运行中 · 已拦截 ${com.dlam.work.service.MoyunDnsVpnService.blockedCount} 次广告解析"
                            else "关闭 · 开启后全局按清单拦截广告/追踪域名",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.labelSecondary
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = dnsOn,
                        onCheckedChange = { on ->
                            if (on) {
                                val prep = android.net.VpnService.prepare(ctx)
                                if (prep != null) vpnLauncher.launch(prep)
                                else { com.dlam.work.service.MoyunDnsVpnService.start(ctx); dnsOn = true }
                            } else {
                                com.dlam.work.service.MoyunDnsVpnService.stop(ctx)
                                dnsOn = false
                            }
                        }
                    )
                }
                MoyunValueRow("拦截清单", "${com.dlam.work.service.MoyunDnsVpnService.BLOCKLIST.size} 条广告/追踪域名")
                MoyunValueRow("上游解析器", "223.5.5.5（仅 DNS，不接管其它流量）")
            }
        }

        // ---------------- 开发者工具 ----------------
        item {
            SectionHeader("开发者工具", subtitle = "本地纯计算 · 不发起网络请求")
            MoyunCard {
                MoyunListItem(
                    title = "编码 / 哈希 / JSON / 进制 / 时间戳",
                    subtitle = "Base64 编解码、MD5 / SHA-1 / SHA-256、JSON 格式化与压缩、时间戳互转、进制互转",
                    icon = Icons.Rounded.Code,
                    onClick = onOpenDevTools
                )
            }
            Spacer(Modifier.height(8.dp))
        }

        // ---------------- 外观与网络 ----------------
        item {
            SectionHeader("显示与网络", subtitle = "对应参考包：壁纸蓝盒 / 净广 / 帧率测试")
            MoyunCard {
                MoyunListItem(
                    title = "设置壁纸",
                    subtitle = "从本地图片选择并设为系统壁纸",
                    icon = Icons.Rounded.Image,
                    onClick = { pickWallpaper.launch("image/*") }
                )
                MoyunListItem(
                    title = "私人 DNS（可选）",
                    subtitle = "已内置「净广」VPN 通道广告拦截；系统级加密 DNS 可点此跳转（多入口兜底）",
                    icon = Icons.Rounded.Dns,
                    onClick = { openPrivateDns() }
                )
                MoyunListItem(
                    title = "刷新率 / 显示设置",
                    subtitle = "当前 ${perf.refreshRateHz?.let { "%.0f Hz".format(it) } ?: "未知"}，跳转系统显示设置",
                    icon = Icons.Rounded.BatteryFull,
                    onClick = { openSystem(Settings.ACTION_DISPLAY_SETTINGS) }
                )
                MoyunListItem(
                    title = "本机账户与应用来源",
                    subtitle = "已安装应用 ${runCatching { ctx.packageManager.getInstalledApplications(0).size }.getOrDefault(0)} 个",
                    icon = Icons.Rounded.People
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "说明：以上能力均为本地只读或本地执行，参考自 Speak 发布仓库中的常用工具安装包，" +
                    "以墨云自有实现方式整合，不包含任何第三方代码或资源。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.labelTertiary
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}
