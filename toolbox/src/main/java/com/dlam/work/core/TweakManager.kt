package com.dlam.work.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 系统调校（墨云原生实现，对应参考包中的系统设置读写 / 优化类能力）。
 * 通过 提权通道（无线调试提权 / Root）调用 `settings get/put` 调整系统参数。
 * 无 提权通道 时所有预设返回「需授权」提示，绝不崩溃。
 */
object TweakManager {

    data class Preset(
        val id: String,
        val label: String,
        val namespace: String,
        val key: String,
        val on: String,
        val off: String,
        val desc: String,
    )

    /** 安全预设（仅影响动画 / 显示，不影响系统稳定）。 */
    val PRESETS = listOf(
        Preset("anim_window", "窗口动画", "global", "window_animation_scale", "1", "0", "开关窗口转场动画"),
        Preset("anim_transition", "过渡动画", "global", "transition_animation_scale", "1", "0", "开关页面过渡动画"),
        Preset("anim_duration", "动画时长", "global", "animator_duration_scale", "1", "0", "开关控件动画时长"),
        Preset("show_touches", "显示触摸操作", "system", "show_touches", "1", "0", "屏幕上显示点击位置圆圈"),
        Preset("always_wake", "插电常亮", "global", "stay_on_while_plugged_in", "3", "0", "充电时屏幕保持常亮"),
    )

    suspend fun get(preset: Preset): String = withContext(Dispatchers.IO) {
        val r = PermissionBridge.runShell("settings get ${preset.namespace} ${preset.key}")
        r.out.trim().ifBlank { "（需 提权通道）" }
    }

    suspend fun set(preset: Preset, enabled: Boolean): OpResult = withContext(Dispatchers.IO) {
        val value = if (enabled) preset.on else preset.off
        val r = PermissionBridge.runShell("settings put ${preset.namespace} ${preset.key} $value")
        if (r.code == 0) OpResult(true, "已${if (enabled) "开启" else "关闭"}「${preset.label}」", r.out)
        else OpResult(false, "需 无线调试提权 / Root 才能调校系统", r.err.ifBlank { r.out })
    }

    /** 一键性能模式：关闭动画 + 显示触摸，降低视觉开销。 */
    suspend fun performanceMode(on: Boolean): List<OpResult> {
        val targets = listOf("anim_window", "anim_transition", "anim_duration")
        return PRESETS.filter { it.id in targets }.map { set(it, !on) }
    }
}
