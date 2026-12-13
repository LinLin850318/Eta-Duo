package io.github.mangi.eta.ui.screens.device

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.material.icons.rounded.DisplaySettings
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.ScreenLockPortrait
import androidx.compose.material.icons.rounded.SettingsSuggest
import androidx.compose.material.icons.rounded.StayCurrentLandscape
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.device.RootAccessStatus
import io.github.mangi.eta.agent.device.ShizukuAccess
import io.github.mangi.eta.agent.device.ShizukuCommandExecutor
import io.github.mangi.eta.ui.components.EtaPreference
import io.github.mangi.eta.ui.components.EtaPreferenceColors
import io.github.mangi.eta.ui.components.EtaPreferenceDivider
import io.github.mangi.eta.ui.components.EtaPreferenceGroup
import io.github.mangi.eta.ui.components.EtaPreferenceGroupTitle
import io.github.mangi.eta.ui.components.EtaPreferenceIcon
import io.github.mangi.eta.ui.components.EtaTextButton
import io.github.mangi.eta.ui.components.MiuixScaffoldPage
import io.github.mangi.eta.core.AndroidAgentLogger
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 系统实验室：把工具箱 APK 的功能页与 FreeShift 的能力目录收进一处。
 * 每条命令都经 Shizuku（adb shell，uid 2000）执行，不内置 su。
 */
@Composable
fun SystemLabScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf<String?>(null) }
    var output by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    val rootState by RootAccess.state.collectAsState()

    fun run(label: String, command: String, preferRoot: Boolean = false) {
        if (!RootAccess.isGranted && !ShizukuAccess.isGranted) {
            output = "未授权提权通道：先点上面「申请 Root」，或在「设备与提权」里授权 Shizuku。"
            return
        }
        scope.launch {
            running = label
            val r = withContext(Dispatchers.IO) {
                BoundedRootCommandExecutor(
                    AndroidAgentLogger,
                    rootAvailable = { if (preferRoot) RootAccess.isGranted else RootAccess.isGranted },
                    shizukuAvailable = { ShizukuAccess.isGranted },
                ).use { it.execute(command, timeoutMillis = 20_000L, maxOutputBytes = 12_000) }
            }
            running = null
            output = buildString {
                appendLine("$label  exit=${r.exitCode}")
                if (r.stdout.isNotBlank()) appendLine(r.stdout.trim().take(5000))
                if (r.stderr.isNotBlank()) appendLine("stderr: ${r.stderr.trim().take(1500)}")
                if (!r.ok && r.stdout.isBlank() && r.stderr.isBlank()) appendLine("命令未执行：$label ${RootAccess.state.value.status}")
            }.trim()
        }
    }

    var settingsScope by remember { mutableStateOf("system") }
    var settingsKey by remember { mutableStateOf("") }
    var settingsValue by remember { mutableStateOf("") }

    val installLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            running = "安装 FreeShift 模块"
            val target = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(context.cacheDir, "freeshift-module.apk")
                    context.contentResolver.openInputStream(uri)!!.use { input ->
                        file.outputStream().use { out -> input.copyTo(out) }
                    }
                    file
                }.getOrNull()
            }
            if (target == null) {
                running = null
                output = "读取安装包失败。"
                return@launch
            }
            withContext(Dispatchers.IO) {
                BoundedRootCommandExecutor(
                    AndroidAgentLogger,
                    rootAvailable = { RootAccess.isGranted },
                    shizukuAvailable = { ShizukuAccess.isGranted },
                ).use { it.execute("pm install -r -g ${target.absolutePath}", timeoutMillis = 120_000L) }
            }.also { r ->
                running = null
                output = buildString {
                    appendLine("安装 FreeShift 模块 exit=${r.exitCode}")
                    if (r.stdout.isNotBlank()) appendLine(r.stdout.trim().take(3000))
                    if (r.stderr.isNotBlank()) appendLine(r.stderr.trim().take(1500))
                    appendLine("下一步：打开 LSPosed 管理器，启用 FreeShift 并勾选系统界面/系统框架作用域，然后重启。")
                }.trim()
            }
        }
    }

    val rootSummary = when (rootState.status) {
        RootAccessStatus.GRANTED -> "Root 已授权，可执行系统级私有接口"
        RootAccessStatus.UNAVAILABLE -> "未检测到 su，可改用 Shizuku"
        RootAccessStatus.DENIED -> "Root 请求被拒绝，可重新申请"
        RootAccessStatus.NOT_GRANTED -> "检测到 su，尚未授权"
        RootAccessStatus.TIMED_OUT -> "Root 授权超时"
        RootAccessStatus.UNKNOWN -> "Root 状态未知"
    } + if (ShizukuAccess.isGranted) " · Shizuku 已授权" else ""

    MiuixScaffoldPage(title = "系统实验室", onBack = onBack) {
        item(key = "root_title") {
            EtaPreferenceGroupTitle("Root / LSPosed 模块通道")
        }
        item(key = "root") {
            EtaPreferenceGroup {
                EtaPreference(
                    title = "提权状态",
                    summary = rootSummary,
                    startAction = { EtaPreferenceIcon(Icons.Rounded.DeveloperMode, tint = EtaPreferenceColors.Green) },
                    onClick = { RootAccess.request(context) },
                    endActions = { EtaTextButton(text = "申请 Root", onClick = { RootAccess.request(context) }) },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "探测 LSPosed / FreeShift 模块",
                    summary = "检查 LSPosed 管理器、FreeShift 安装状态、模块目录与作用域配置目录",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.SettingsSuggest, tint = EtaPreferenceColors.Violet) },
                    onClick = {
                        run(
                            "模块状态",
                            "pm list packages | grep -E 'org.lsposed.manager|com.bloom.freeshift'; " +
                                "echo LSPD:; ls -d /data/adb/lspd 2>/dev/null; " +
                                "echo MODULES:; ls /data/adb/modules 2>/dev/null | head -20; " +
                                "echo LSPOSED_DB:; ls -l /data/adb/lspd/config 2>/dev/null",
                            preferRoot = true,
                        )
                    },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "安装 FreeShift 模块",
                    summary = "选择 FreeShift APK，经 Root 安装；装完到 LSPosed 勾选作用域并重启",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.Bolt, tint = EtaPreferenceColors.Orange) },
                    onClick = { installLauncher.launch(arrayOf("application/vnd.android.package-archive")) },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "打开 LSPosed 管理器",
                    summary = "启用 FreeShift、勾选系统界面 / 系统框架 / 桌面作用域",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.Tune, tint = EtaPreferenceColors.Blue) },
                    onClick = { run("LSPosed", "am start -n org.lsposed.manager/.ui.activity.MainActivity || am start -a android.intent.action.MAIN -p org.lsposed.manager") },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "重启使模块生效",
                    summary = "svc power reboot，执行前请保存工作",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.Memory, tint = EtaPreferenceColors.Orange) },
                    onClick = { run("重启", "svc power reboot", preferRoot = true) },
                    endActions = { EtaTextButton(text = "重启", onClick = { run("重启", "svc power reboot", preferRoot = true) }) },
                )
            }
        }

        item(key = "vendor_title") {
            EtaPreferenceGroupTitle("厂商私有接口")
        }
        item(key = "vendor") {
            EtaPreferenceGroup {
                EtaPreference(
                    title = "厂商环境与私有服务探测",
                    summary = "读取 ROM 标识、OPPO/Flyme/小米/华为私有服务与系统设置键",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.Phone, tint = EtaPreferenceColors.Yellow) },
                    onClick = {
                        run(
                            "厂商探测",
                            "getprop ro.product.brand; getprop ro.build.version.oplusrom; getprop ro.build.version.flyme; getprop ro.miui.ui.version.name; " +
                                "echo SERVICES:; service list | grep -Ei 'oplus|oppo|flyme|meizu|miui|xiaomi|huawei|hw' | head -40; " +
                                "echo SETTINGS:; settings list system | grep -Ei 'oplus|oppo|flyme|meizu|miui|xiaomi|huawei|hw' | head -40",
                            preferRoot = true,
                        )
                    },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "ColorOS 私有开关 · 隐藏导航栏",
                    summary = "写 secure hide_navigationbar_enable，1 隐藏 / 0 恢复",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.DisplaySettings, tint = EtaPreferenceColors.Violet) },
                    onClick = { run("隐藏导航栏", "settings put secure hide_navigationbar_enable 1; settings get secure hide_navigationbar_enable", preferRoot = true) },
                    endActions = { EtaTextButton(text = "恢复", onClick = { run("恢复导航栏", "settings put secure hide_navigationbar_enable 0; settings get secure hide_navigationbar_enable", preferRoot = true) }) },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "ColorOS 私有开关 · 全局模糊 / 键盘模糊",
                    summary = "写 oplus_global_blur / oplus_keyboard_blur，部分机型由系统界面接管",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.Bolt, tint = EtaPreferenceColors.Blue) },
                    onClick = { run("全局模糊", "settings put system oplus_global_blur 1; settings put system oplus_keyboard_blur 1; settings get system oplus_global_blur", preferRoot = true) },
                    endActions = { EtaTextButton(text = "关闭", onClick = { run("关闭模糊", "settings put system oplus_global_blur 0; settings put system oplus_keyboard_blur 0", preferRoot = true) }) },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "私有设置读写控制台",
                    summary = "任意厂商键值：选择 system/secure/global，写入后自动回读",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.Tune, tint = EtaPreferenceColors.Orange) },
                )
            }
        }

        item(key = "console") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    listOf("system", "secure", "global").forEach { tab ->
                        Button(
                            onClick = { settingsScope = tab },
                            modifier = Modifier.padding(end = 8.dp),
                        ) { Text(if (settingsScope == tab) "[$tab]" else tab) }
                    }
                }
                OutlinedTextField(
                    value = settingsKey,
                    onValueChange = { settingsKey = it },
                    label = { Text("键名，如 oplus_customize_screen_refresh_rate") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                OutlinedTextField(
                    value = settingsValue,
                    onValueChange = { settingsValue = it },
                    label = { Text("值，留空则只读取") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                Spacer(Modifier.width(8.dp))
                Row(Modifier.padding(top = 8.dp)) {
                    EtaTextButton(text = "读取", onClick = {
                        if (settingsKey.isNotBlank()) run("读取私有键", "settings get $settingsScope ${settingsKey.trim()}", preferRoot = true)
                    })
                    EtaTextButton(text = "写入", onClick = {
                        if (settingsKey.isNotBlank()) {
                            val safe = settingsValue.replace("'", "'\\''")
                            run("写入私有键", "settings put $settingsScope ${settingsKey.trim()} '$safe'; settings get $settingsScope ${settingsKey.trim()}", preferRoot = true)
                        }
                    })
                }
            }
        }

        item(key = "hint") {
            EtaPreferenceGroupTitle("显示与动画")
        }
        item(key = "display") {
            EtaPreferenceGroup {
                EtaPreference(
                    title = "刷新率 · 60Hz",
                    summary = "写入 peak/min_refresh_rate，恢复项在下一行",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.DisplaySettings, tint = EtaPreferenceColors.Blue) },
                    onClick = { run("刷新率 60", "settings put system peak_refresh_rate 60; settings put system min_refresh_rate 60") },
                    endActions = { if (running == "刷新率 60") CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(8.dp)) },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "刷新率 · 90Hz / 120Hz",
                    summary = "部分 ColorOS 机型由 display 仲裁接管，写入可能被覆盖",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.Bolt, tint = EtaPreferenceColors.Orange) },
                    onClick = { run("刷新率 120", "settings put system peak_refresh_rate 120; settings put system min_refresh_rate 120") },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "刷新率 · 恢复系统默认",
                    summary = "删除厂商与 AOSP 的三组刷新率覆盖键",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.SettingsSuggest, tint = EtaPreferenceColors.Green) },
                    onClick = {
                        run(
                            "恢复刷新率",
                            "settings delete system peak_refresh_rate; settings delete system min_refresh_rate; settings delete system user_refresh_rate; settings delete secure oplus_customize_screen_refresh_rate; cmd display clear-user-preferred-display-mode",
                        )
                    },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "动画速度 · 0.5× / 1× / 2×",
                    summary = "window / transition / animator 三组缩放一起写",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.Tune, tint = EtaPreferenceColors.Violet) },
                    onClick = {
                        run(
                            "动画 1×",
                            "settings put global window_animation_scale 1; settings put global transition_animation_scale 1; settings put global animator_duration_scale 1",
                        )
                    },
                    endActions = {
                        EtaTextButton(text = "0.5×", onClick = {
                            run(
                                "动画 0.5×",
                                "settings put global window_animation_scale 0.5; settings put global transition_animation_scale 0.5; settings put global animator_duration_scale 0.5",
                            )
                        })
                        EtaTextButton(text = "2×", onClick = {
                            run(
                                "动画 2×",
                                "settings put global window_animation_scale 2; settings put global transition_animation_scale 2; settings put global animator_duration_scale 2",
                            )
                        })
                    },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "屏幕超时 · 30 秒",
                    summary = "15 秒 / 1 分钟 / 5 分钟在右侧",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.ScreenLockPortrait, tint = EtaPreferenceColors.Blue) },
                    onClick = { run("超时 30 秒", "settings put system screen_off_timeout 30000") },
                    endActions = {
                        EtaTextButton(text = "15s", onClick = { run("超时 15 秒", "settings put system screen_off_timeout 15000") })
                        EtaTextButton(text = "5m", onClick = { run("超时 5 分钟", "settings put system screen_off_timeout 300000") })
                    },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "屏幕常亮开关",
                    summary = "svc power stayon，充电调试时用",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.StayCurrentLandscape, tint = EtaPreferenceColors.Green) },
                    onClick = { run("屏幕常亮", "svc power stayon true") },
                    endActions = { EtaTextButton(text = "关闭", onClick = { run("取消常亮", "svc power stayon false") }) },
                )
            }
        }

        item(key = "battery_title") { EtaPreferenceGroupTitle("电池与性能") }
        item(key = "battery") {
            EtaPreferenceGroup {
                EtaPreference(
                    title = "电池健康与状态",
                    summary = "dumpsys battery，含温度、电压、健康度",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.BatteryChargingFull, tint = EtaPreferenceColors.Green) },
                    onClick = { run("电池状态", "dumpsys battery") },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "模拟充电 / 断电",
                    summary = "演示与截图用，不改真实电量；恢复用 reset",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.BatteryChargingFull, tint = EtaPreferenceColors.Yellow) },
                    onClick = { run("模拟充电", "dumpsys battery set usb 1; dumpsys battery set status 2") },
                    endActions = {
                        EtaTextButton(text = "断电", onClick = { run("模拟断电", "dumpsys battery set usb 0; dumpsys battery set status 4") })
                        EtaTextButton(text = "恢复", onClick = { run("恢复电池", "dumpsys battery reset") })
                    },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "性能模式 / 电量伪装",
                    summary = "ColorOS power_save_type 与系统更新红点清理需按机型核对",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.Memory, tint = EtaPreferenceColors.Orange) },
                    onClick = { run("性能模式查询", "settings get secure system_property_power_mode_type; settings get secure power_save_type") },
                )
            }
        }

        item(key = "device_title") { EtaPreferenceGroupTitle("设备与开发者") }
        item(key = "device") {
            EtaPreferenceGroup {
                EtaPreference(
                    title = "设备名称",
                    summary = "写入 global device_name 并回读",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.SettingsSuggest, tint = EtaPreferenceColors.Blue) },
                    onClick = {
                        run(
                            "设备名称",
                            "settings put global device_name 'MoYun'; settings get global device_name",
                        )
                    },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "分辨率与密度",
                    summary = "wm size / wm density，只读查询",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.DisplaySettings, tint = EtaPreferenceColors.Violet) },
                    onClick = { run("屏幕参数", "wm size; wm density") },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "开发者选项开关",
                    summary = "打开全局开发者选项；USB 调试等仍需手动确认",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.DeveloperMode, tint = EtaPreferenceColors.Green) },
                    onClick = { run("开发者选项", "settings put global development_settings_enabled 1; settings get global development_settings_enabled") },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "通知图标黑名单",
                    summary = "读取 secure icon_blacklist，便于排查状态栏图标",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.Phone, tint = EtaPreferenceColors.Yellow) },
                    onClick = { run("通知图标", "settings get secure icon_blacklist") },
                )
                EtaPreferenceDivider(hasLeading = true)
                EtaPreference(
                    title = "游戏助手",
                    summary = "ColorOS 游戏空间开发选项；其他 ROM 返回 Activity 不存在",
                    startAction = { EtaPreferenceIcon(Icons.Rounded.DeveloperMode, tint = EtaPreferenceColors.Orange) },
                    onClick = {
                        run(
                            "游戏助手",
                            "am start -n com.oplus.games/business.compact.activity.GameDevelopOptionsActivity -a oplus.intent.action.GAMESPACE_GAME_DEVELOP_OPTIONS -c android.intent.category.DEFAULT",
                        )
                    },
                )
            }
        }

        item(key = "free_title") { EtaPreferenceGroupTitle("FreeShift 功能页（需模块与 LSPosed 作用域）") }
        item(key = "free") {
            EtaPreferenceGroup {
                FreeShiftRow("小窗与自由窗口", "Flyme 小窗、Dock、上滑迷你窗、任务收尾动画")
                EtaPreferenceDivider(hasLeading = false)
                FreeShiftRow("手势与快捷键", "三击、长按、侧滑、快捷键协议与 Aicy 联动")
                EtaPreferenceDivider(hasLeading = false)
                FreeShiftRow("流体云与通知", "流体云卡片高光、锁屏胶囊、通知收纳与图标")
                EtaPreferenceDivider(hasLeading = false)
                FreeShiftRow("材质与模糊", "全局背景模糊、微信输入法实时模糊、Dock 玻璃材质")
                EtaPreferenceDivider(hasLeading = false)
                FreeShiftRow("性能与显示", "刷新率仲裁、ADFR、动画倍率、120 帧")
                EtaPreferenceDivider(hasLeading = false)
                FreeShiftRow("系统与安全", "SIM PIN 自动解锁、USB 调试自动授权、OPEX 补丁")
            }
        }

        item(key = "dial_title") { EtaPreferenceGroupTitle("拨号代码（只读清单）") }
        item(key = "dial") {
            EtaPreferenceGroup {
                DialRow("*#*#4636#*#*", "设备信息 / 网络")
                EtaPreferenceDivider(hasLeading = false)
                DialRow("*#*#6484#*#*", "硬件测试")
                EtaPreferenceDivider(hasLeading = false)
                DialRow("*#800#", "ColorOS 反馈日志")
                EtaPreferenceDivider(hasLeading = false)
                DialRow("*#899#", "OPPO 工程模式")
            }
        }

        item(key = "output") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("执行结果", modifier = Modifier.padding(bottom = 6.dp))
                Text(
                    text = output ?: "选择上面任意一项，经 Shizuku 执行后结果显示在这里。",
                    maxLines = 18,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FreeShiftRow(title: String, summary: String) {
    EtaPreference(
        title = title,
        summary = "$summary · 本机未内置模块时仅作目录与状态参考",
        startAction = { EtaPreferenceIcon(Icons.Rounded.SettingsSuggest, tint = EtaPreferenceColors.Violet) },
    )
}

@Composable
private fun DialRow(code: String, summary: String) {
    EtaPreference(
        title = code,
        summary = summary,
        startAction = { EtaPreferenceIcon(Icons.Rounded.Phone, tint = EtaPreferenceColors.Green) },
    )
}
