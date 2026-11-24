package com.dlam.work.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * 全局主题状态（本轮修复「深色模式无效」）。
 *
 * 之前 MainActivity 只在启动时读一次 `AppPrefs.themeMode`，设置页改了 SharedPreferences
 * 之后没有可观察的状态，Compose 不会重组 → 界面看起来「切了没反应」。
 * 现在改为单一事实源：Compose State + 持久化，任意页面改动都会立刻触发全树重组。
 */
object ThemeState {

    const val FOLLOW_SYSTEM = 0
    const val LIGHT = 1
    const val DARK = 2

    var mode by mutableIntStateOf(FOLLOW_SYSTEM)
        private set

    fun load(context: Context) {
        mode = AppPrefs.themeMode.coerceIn(0, 2)
    }

    fun set(context: Context, value: Int) {
        val v = value.coerceIn(0, 2)
        mode = v
        AppPrefs.themeMode = v
    }

    fun isDark(systemDark: Boolean): Boolean = when (mode) {
        LIGHT -> false
        DARK -> true
        else -> systemDark
    }
}
