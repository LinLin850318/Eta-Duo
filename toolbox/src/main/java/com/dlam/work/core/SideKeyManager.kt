package com.dlam.work.core

import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 侧键 / 按键重映射（墨云原生实现，对应参考包中的侧键类能力）。
 *
 * 完整的系统级按键重映射需要设备 / ROM 支持或 提权通道；本模块提供：
 *  - 通过无障碍服务暴露的全局操作（返回 / 桌面 / 最近任务 / 通知栏 / 快捷设置）；
 *  - 读取部分 ROM 在 settings 中暴露的按键行为（若可用）。
 * 无法重映射时返回「需系统 / 提权支持」提示，绝不崩溃。
 */
object SideKeyManager {

    data class Action(val id: Int, val label: String)

    /** 无障碍全局操作（本应用无障碍服务已可下发）。 */
    val GLOBAL_ACTIONS = listOf(
        Action(1, "返回"),
        Action(2, "桌面"),
        Action(3, "最近任务"),
        Action(4, "通知栏"),
        Action(5, "快捷设置"),
    )

    /** 读取系统是否允许按键唤醒（样例：部分 ROM 的 settings 键）。 */
    suspend fun readKeyBehavior(ctx: Context): Map<String, String> = withContext(Dispatchers.IO) {
        runCatching {
            mapOf(
                "key_home_long_press" to (Settings.Secure.getString(ctx.contentResolver, "key_home_long_press") ?: "未暴露"),
                "key_endcall_long_press" to (Settings.Secure.getString(ctx.contentResolver, "key_endcall_long_press") ?: "未暴露"),
            )
        }.getOrDefault(emptyMap())
    }

    fun actionLabel(id: Int): String = GLOBAL_ACTIONS.firstOrNull { it.id == id }?.label ?: "未知"
}
