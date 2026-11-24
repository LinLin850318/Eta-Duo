package com.dlam.work.core

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray

/**
 * 通知过滤（墨云原生实现，对应参考包中的「净广 / 通知净化」类能力）。
 * 规则持久化于私有 SharedPreferences：黑名单内的包名通知将被静默丢弃（不写入日志、不闪现胶囊）。
 * 由 [com.dlam.work.service.WorkboxNotificationListener] 在收到通知时调用 [shouldBlock]。
 */
object NotifyFilterManager {

    private const val SP = "moyun_notify_filter"
    private const val KEY = "block_list"

    private fun sp(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)

    /** 是否拦截该包名的通知。 */
    fun shouldBlock(ctx: Context, pkg: String): Boolean {
        val set = sp(ctx).getStringSet(KEY, emptySet()) ?: emptySet()
        return pkg in set
    }

    fun listBlocked(ctx: Context): Set<String> =
        sp(ctx).getStringSet(KEY, emptySet()) ?: emptySet()

    fun add(ctx: Context, pkg: String) {
        sp(ctx).edit { putStringSet(KEY, listBlocked(ctx) + pkg) }
    }

    fun remove(ctx: Context, pkg: String) {
        sp(ctx).edit { putStringSet(KEY, listBlocked(ctx) - pkg) }
    }

    fun clear(ctx: Context) {
        sp(ctx).edit { remove(KEY) }
    }
}
