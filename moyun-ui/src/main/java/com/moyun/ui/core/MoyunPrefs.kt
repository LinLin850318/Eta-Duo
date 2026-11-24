package com.moyun.ui.core

import android.content.Context
import android.content.SharedPreferences

/**
 * 轻量偏好存储：各 App 共用同一套键值约定，避免每处重复写 SharedPreferences 模板。
 */
class MoyunPrefs(context: Context, name: String = "moyun_settings") {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    var darkMode: Int
        get() = sp.getInt(KEY_DARK, 0)
        set(v) = sp.edit().putInt(KEY_DARK, v).apply()          // 0 跟随系统 / 1 浅色 / 2 深色

    var dynamicColor: Boolean
        get() = sp.getBoolean(KEY_MONET, false)
        set(v) = sp.edit().putBoolean(KEY_MONET, v).apply()

    var lastCheckAt: Long
        get() = sp.getLong(KEY_LAST_CHECK, 0L)
        set(v) = sp.edit().putLong(KEY_LAST_CHECK, v).apply()

    var skippedVersionCode: Int
        get() = sp.getInt(KEY_SKIP_VERSION, 0)
        set(v) = sp.edit().putInt(KEY_SKIP_VERSION, v).apply()

    var agreedPrivacy: Boolean
        get() = sp.getBoolean(KEY_PRIVACY, false)
        set(v) = sp.edit().putBoolean(KEY_PRIVACY, v).apply()

    var firstLaunchAt: Long
        get() = sp.getLong(KEY_FIRST_LAUNCH, 0L)
        set(v) = sp.edit().putLong(KEY_FIRST_LAUNCH, v).apply()

    fun putString(key: String, value: String) = sp.edit().putString(key, value).apply()

    fun getString(key: String, def: String = ""): String = sp.getString(key, def) ?: def

    fun putBoolean(key: String, value: Boolean) = sp.edit().putBoolean(key, value).apply()

    fun getBoolean(key: String, def: Boolean = false): Boolean = sp.getBoolean(key, def)

    fun putInt(key: String, value: Int) = sp.edit().putInt(key, value).apply()

    fun getInt(key: String, def: Int = 0): Int = sp.getInt(key, def)

    fun remove(key: String) = sp.edit().remove(key).apply()

    private companion object {
        const val KEY_DARK = "ui_dark_mode"
        const val KEY_MONET = "ui_dynamic_color"
        const val KEY_LAST_CHECK = "update_last_check"
        const val KEY_SKIP_VERSION = "update_skip_version"
        const val KEY_PRIVACY = "privacy_agreed"
        const val KEY_FIRST_LAUNCH = "first_launch_at"
    }
}
