package io.github.mangi.eta.ui.screens.device

import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

    fun run(label: String, command: String) {
        if (!ShizukuAccess.isGranted) {
            output = "未授权 Shizuku：到「设备与提权」申请后再执行。"
            return
        }
        scope.launch {
            running = label
            val r = withContext(Dispatchers.IO) { ShizukuCommandExecutor.execute(command, timeoutSeconds = 10) }
            running = null
            output = buildString {
                appendLine("$label  exit=${r?.exitCode ?: -1}")
                val out = r?.stdout?.trim().orEmpty()
                if (out.isNotEmpty()) appendLine(out.take(4000))
                val err = r?.stderr?.trim().orEmpty()
                if (err.isNotEmpty()) appendLine("stderr: ${err.take(1000)}")
                if (r == null) appendLine("命令未执行：Shizuku 服务不可达")
            }.trim()
        }
    }

    MiuixScaffoldPage(title = "系统实验室", onBack = onBack) {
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
