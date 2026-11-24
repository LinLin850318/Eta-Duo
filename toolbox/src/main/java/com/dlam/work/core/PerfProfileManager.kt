package com.dlam.work.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 性能档案（墨云原生实现，对应参考包中的性能 / 调度类能力）。
 * 通过 提权通道（无线调试提权 / Root）执行预设的 shell 指令集切换性能档位。
 * 无 提权通道 时返回「需授权」提示。指令为通用读写，不影响系统稳定。
 */
object PerfProfileManager {

    enum class Profile { POWER_SAVE, BALANCED, PERFORMANCE }

    private val COMMANDS = mapOf(
        Profile.POWER_SAVE to listOf(
            "settings put global animator_duration_scale 0.5",
            "settings put global window_animation_scale 0.5",
            "settings put global transition_animation_scale 0.5",
        ),
        Profile.BALANCED to listOf(
            "settings put global animator_duration_scale 1",
            "settings put global window_animation_scale 1",
            "settings put global transition_animation_scale 1",
        ),
        Profile.PERFORMANCE to listOf(
            "settings put global animator_duration_scale 1.5",
            "settings put global window_animation_scale 1.5",
            "settings put global transition_animation_scale 1.5",
        ),
    )

    suspend fun apply(profile: Profile): OpResult = withContext(Dispatchers.IO) {
        val r = PermissionBridge.runShell(COMMANDS[profile]!!.joinToString(" ; "))
        if (r.code == 0) OpResult(true, "已切换至「${profile.name}」性能档案", r.out)
        else OpResult(false, "需 无线调试提权 / Root 才能切换性能档案", r.err.ifBlank { r.out })
    }
}
