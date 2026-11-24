package com.dlam.work.core

import android.content.Context

/**
 * 应用级轻量偏好（SharedPreferences）。
 * 用于「快捷设置磁贴」与「工具页开关」之间的状态同步：
 * 磁贴在通知栏切换浮窗时写入此处，工具页进入时回读，保证两处开关一致。
 */
object AppPrefs {
    private const val NAME = "moyun_workbox_prefs"
    private const val KEY_FPS_OVERLAY = "fps_overlay"
    private const val KEY_LIVE_ACTIVITY = "live_activity"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_WATERMARK = "watermark_overlay"

    private var ctx: Context? = null

    /** 应用启动时调用一次，供静态属性读写主题等全局偏好。 */
    fun attach(context: Context) {
        ctx = context.applicationContext
    }

    private fun sp(context: Context? = ctx): android.content.SharedPreferences? =
        (context ?: ctx)?.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** 0 跟随系统 / 1 浅色 / 2 深色 */
    var themeMode: Int
        get() = sp()?.getInt(KEY_THEME_MODE, 0) ?: 0
        set(value) {
            sp()?.edit()?.putInt(KEY_THEME_MODE, value)?.apply()
        }

    /** 灵动岛胶囊圆角（dp）与顶部偏移（dp），来自「工具箱实验室 → 岛样式」 */
    var islandCornerDp: Int
        get() = sp()?.getInt("island_corner_dp", 999) ?: 999
        set(v) { sp()?.edit()?.putInt("island_corner_dp", v)?.apply() }

    var islandTopOffsetDp: Int
        get() = sp()?.getInt("island_top_offset_dp", 8) ?: 8
        set(v) { sp()?.edit()?.putInt("island_top_offset_dp", v)?.apply() }

    fun isWatermark(ctx: Context): Boolean =
        sp(ctx)?.getBoolean(KEY_WATERMARK, false) ?: false

    fun setWatermark(ctx: Context, on: Boolean) {
        sp(ctx)?.edit()?.putBoolean(KEY_WATERMARK, on)?.apply()
    }

    fun isFpsOverlay(ctx: Context): Boolean =
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_FPS_OVERLAY, false)

    fun setFpsOverlay(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_FPS_OVERLAY, on).apply()
    }

    /** 实时活动通知（独立通知权限）开关偏好。 */
    fun isLiveActivity(ctx: Context): Boolean =
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_LIVE_ACTIVITY, false)

    fun setLiveActivity(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_LIVE_ACTIVITY, on).apply()
    }
}
