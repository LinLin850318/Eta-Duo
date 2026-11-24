package com.dlam.work.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 应用冻结核心（墨云原生实现）：
 * 通过权限桥（无线调试提权 / Root）调用 pm 完成 禁用 / 启用 / 挂起 / 解除挂起。
 * - disable ：等同系统"停用"，应用从启动器消失（setApplicationEnabledSetting）
 * - suspend ：Android 7+ 挂起态，图标变灰、通知屏蔽（setPackagesSuspended）
 * 冻结的应用需用相同通道解冻。
 */
object AppFreezer {

    data class AppItem(
        val pkg: String,
        val label: String,
        val enabled: Boolean,
        val system: Boolean,
    )

    suspend fun listInstalled(context: Context): List<AppItem> = withContext(Dispatchers.IO) {
        runCatching {
            val pm = context.packageManager
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
                .filter { it.packageName != context.packageName }
                .map { ai: ApplicationInfo ->
                    val enabled = when (pm.getApplicationEnabledSetting(ai.packageName)) {
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
                        else -> true
                    }
                    AppItem(
                        pkg = ai.packageName,
                        label = pm.getApplicationLabel(ai).toString(),
                        enabled = enabled,
                        system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                    )
                }
                .sortedWith(compareBy({ !it.system }, { it.label.lowercase() }))
        }.getOrDefault(emptyList())
    }

    private suspend fun pm(vararg args: String): Boolean {
        val cmd = "pm " + args.joinToString(" ")
        val r = PermissionBridge.runShell(cmd)
        return r.code == 0
    }

    /** 停用应用（从启动器隐藏） */
    suspend fun disable(pkg: String): Boolean = pm("disable-user", "--user", "0", pkg)

    /** 启用应用 */
    suspend fun enable(pkg: String): Boolean = pm("enable", pkg)

    /** 挂起应用（Android 7+，图标变灰、通知屏蔽） */
    suspend fun suspend(pkg: String): Boolean = pm("suspend", "--user", "0", pkg)

    /** 解除挂起 */
    suspend fun unsuspend(pkg: String): Boolean = pm("unsuspend", pkg)

    /** 隐藏应用（Android 10+ pm hide，等价「应用隐藏」，需 提权通道（无线调试 / Root） */
    suspend fun hide(pkg: String): Boolean = pm("hide", "--user", "0", pkg)

    /** 取消隐藏 */
    suspend fun unhide(pkg: String): Boolean = pm("unhide", "--user", "0", pkg)

    /** 强制停止应用及后台进程（am force-stop，用于省电 / 清理，需 提权通道（无线调试 / Root） */
    suspend fun forceStop(pkg: String): Boolean {
        val r = PermissionBridge.runShell("am force-stop $pkg")
        return r.code == 0
    }

    /** 清除应用数据（pm clear，等价于「清除数据」，保留应用本体，需 提权通道（无线调试 / Root） */
    suspend fun clearData(pkg: String): Boolean = pm("clear", "--user", "0", pkg)
}
