package io.github.mangi.eta.duo

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * Eta Duo · 轻量偏好设置（v0.0.2）。
 *
 * - 通知/实时活动卡片刷新速率（移植自 MoYunLog 的 UiPrefs.updateIntervalMs 思路）；
 * - 日志记录开关与捕获级别；
 * - 匿名设备统计（机型/系统/ROM/版本）上报开关与统计服务端地址（墨云统计服务）。
 */
object DuoPrefs {

    private const val FILE = "eta_duo_prefs"

    /** 卡片/通知刷新速率档位（毫秒）——对齐 MoYunLog 可选档 */
    val REFRESH_OPTIONS = listOf(500L, 1000L, 2000L, 5000L)
    const val DEFAULT_REFRESH_MS = 1000L

    /** 玻璃透明度档位（0=更透亮，1=更实） */
    val GLASS_OPACITY_OPTIONS = listOf(0.45f, 0.62f, 0.80f)
    const val DEFAULT_GLASS_OPACITY = 0.62f

    /** 统计服务默认地址：留空表示未配置，应用内可关闭且不外发（对齐墨云天气做法） */
    const val DEFAULT_STATS_ENDPOINT = ""
    const val DEFAULT_STATS_ENABLED = true

    data class State(
        val notifyRefreshMs: Long = DEFAULT_REFRESH_MS,
        val logEnabled: Boolean = true,
        val logVerbose: Boolean = false,
        val glassOpacity: Float = DEFAULT_GLASS_OPACITY,
        val statsEnabled: Boolean = DEFAULT_STATS_ENABLED,
        val statsEndpoint: String = DEFAULT_STATS_ENDPOINT,
        /** 远程更新配置下发的统计端点（用户未手动配置时作为兜底默认） */
        val remoteStatsEndpoint: String = "",
        /** 隐私政策首次启动告知是否已展示（采集项披露，合规要求） */
        val privacyConsentShown: Boolean = false,
        /** 对话页当前选用的本地离线模型文件名（null = 使用云端模型） */
        val localChatModelFile: String? = null,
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
                statsEnabled = prefs!!.getBoolean(KEY_STATS_ENABLED, DEFAULT_STATS_ENABLED),
                statsEndpoint = prefs!!.getString(KEY_STATS_ENDPOINT, DEFAULT_STATS_ENDPOINT) ?: DEFAULT_STATS_ENDPOINT,
                remoteStatsEndpoint = prefs!!.getString(KEY_REMOTE_STATS_ENDPOINT, "") ?: "",
                privacyConsentShown = prefs!!.getBoolean(KEY_PRIVACY_CONSENT, false),
                localChatModelFile = prefs!!.getString(KEY_LOCAL_CHAT_MODEL, null)?.takeIf { it.isNotBlank() },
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

    fun setStatsEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_STATS_ENABLED, enabled)?.apply()
        _state.value = _state.value.copy(statsEnabled = enabled)
    }

    fun setStatsEndpoint(endpoint: String) {
        val trimmed = endpoint.trim()
        prefs?.edit()?.putString(KEY_STATS_ENDPOINT, trimmed)?.apply()
        _state.value = _state.value.copy(statsEndpoint = trimmed)
    }

    /** 写入远程下发的统计端点（更新检测成功时调用，作为用户未手动配置时的兜底） */
    fun setRemoteStatsEndpoint(endpoint: String) {
        val trimmed = endpoint.trim()
        if (trimmed == _state.value.remoteStatsEndpoint) return
        prefs?.edit()?.putString(KEY_REMOTE_STATS_ENDPOINT, trimmed)?.apply()
        _state.value = _state.value.copy(remoteStatsEndpoint = trimmed)
    }

    /** 标记隐私政策首次启动告知已展示（采集项披露，合规要求） */
    fun setPrivacyConsentShown(shown: Boolean) {
        prefs?.edit()?.putBoolean(KEY_PRIVACY_CONSENT, shown)?.apply()
        _state.value = _state.value.copy(privacyConsentShown = shown)
    }

    /** 设置对话页本地离线模型（null 表示切回云端模型） */
    fun setLocalChatModelFile(fileName: String?) {
        val trimmed = fileName?.trim().takeUnless { it.isNullOrEmpty() }
        prefs?.edit()?.putString(KEY_LOCAL_CHAT_MODEL, trimmed)?.apply()
        _state.value = _state.value.copy(localChatModelFile = trimmed)
    }

    /** 取持久化随机安装 ID（每次安装生成，卸载即失效；用于统计去重） */
    fun installId(): String {
        val p = prefs ?: return UUID.randomUUID().toString()
        var id = p.getString(KEY_INSTALL_ID, null)
        if (id.isNullOrBlank()) {
            id = UUID.randomUUID().toString()
            p.edit().putString(KEY_INSTALL_ID, id).apply()
        }
        return id
    }

    private const val KEY_REFRESH = "notify_refresh_ms"
    private const val KEY_LOG_ENABLED = "log_enabled"
    private const val KEY_LOG_VERBOSE = "log_verbose"
    private const val KEY_GLASS_OPACITY = "glass_opacity"
    private const val KEY_STATS_ENABLED = "stats_enabled"
    private const val KEY_STATS_ENDPOINT = "stats_endpoint"
    private const val KEY_REMOTE_STATS_ENDPOINT = "remote_stats_endpoint"
    private const val KEY_PRIVACY_CONSENT = "privacy_consent_shown"
    private const val KEY_LOCAL_CHAT_MODEL = "local_chat_model_file"
    private const val KEY_INSTALL_ID = "install_id"
}
