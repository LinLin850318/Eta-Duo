package io.github.mangi.eta.duo

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Eta Duo · 轻量偏好设置（v0.0.2）。
 *
 * - 通知/实时活动卡片刷新速率（移植自 MoYunLog 的 UiPrefs.updateIntervalMs 思路）；
 * - 日志记录开关与捕获级别。
 */
object DuoPrefs {

    private const val FILE = "eta_duo_prefs"

    /** 卡片/通知刷新速率档位（毫秒）——对齐 MoYunLog 可选档 */
    val REFRESH_OPTIONS = listOf(500L, 1000L, 2000L, 5000L)
    const val DEFAULT_REFRESH_MS = 1000L

    /** 玻璃透明度档位（0=更透亮，1=更实） */
    val GLASS_OPACITY_OPTIONS = listOf(0.45f, 0.62f, 0.80f)
    const val DEFAULT_GLASS_OPACITY = 0.62f

    data class State(
        val notifyRefreshMs: Long = DEFAULT_REFRESH_MS,
        val logEnabled: Boolean = true,
        val logVerbose: Boolean = false,
        val glassOpacity: Float = DEFAULT_GLASS_OPACITY,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs == null) {
            prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            _state.value = State(
                notifyRefreshMs = prefs!!.getLong(KEY_REFRESH, DEFAULT_REFRESH_MS),
                logEnabled = prefs!!.getBoolean(KEY_LOG_ENABLED, true),
                logVerbose = prefs!!.getBoolean(KEY_LOG_VERBOSE, false),
                glassOpacity = prefs!!.getFloat(KEY_GLASS_OPACITY, DEFAULT_GLASS_OPACITY),
            )
        }
    }

    fun setNotifyRefreshMs(ms: Long) {
        prefs?.edit()?.putLong(KEY_REFRESH, ms)?.apply()
        _state.value = _state.value.copy(notifyRefreshMs = ms)
    }

    fun setGlassOpacity(opacity: Float) {
        prefs?.edit()?.putFloat(KEY_GLASS_OPACITY, opacity)?.apply()
        _state.value = _state.value.copy(glassOpacity = opacity)
    }

    fun setLogEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_LOG_ENABLED, enabled)?.apply()
        _state.value = _state.value.copy(logEnabled = enabled)
    }

    fun setLogVerbose(verbose: Boolean) {
        prefs?.edit()?.putBoolean(KEY_LOG_VERBOSE, verbose)?.apply()
        _state.value = _state.value.copy(logVerbose = verbose)
    }

    private const val KEY_REFRESH = "notify_refresh_ms"
    private const val KEY_LOG_ENABLED = "log_enabled"
    private const val KEY_LOG_VERBOSE = "log_verbose"
    private const val KEY_GLASS_OPACITY = "glass_opacity"
}
