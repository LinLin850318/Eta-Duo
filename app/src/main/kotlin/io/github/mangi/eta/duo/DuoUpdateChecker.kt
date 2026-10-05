package io.github.mangi.eta.duo

import android.util.Log
import io.github.mangi.eta.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Eta Duo · 统一更新服务客户端。
 *
 * 数据源：Gitee `Xie-2010/MoYun-UpdateService` 仓库 raw 静态 JSON
 * （与墨云天气 / 心流手记 / 墨云日志共用同一套"统一更新日志系统"）：
 * - config/eta-duo.json     版本配置（versionCode/versionName/changelog/下载链接）
 * - announcements/index.json 公告索引（按 target 过滤）
 * - changelog/eta-duo.md    完整更新日志（Markdown）
 *
 * 网络不可用/超时一律返回失败结果，由调用方兜底，绝不阻塞主线程。
 *
 * 「更新仓库配置更新和公告弹窗」即此处对接的 MoYun-UpdateService 仓库；
 * 「发行版仓库配置更新推送」即 [UpdateConfig.primaryDownloadUrl] 默认指向
 * Gitee `Xie-2010/MoYun-Releases` 的 release APK 直链。
 */
object DuoUpdateChecker {

    private const val TAG = "EtaDuoUpdate"

    private const val BASE = "https://gitee.com/Xie-2010/MoYun-UpdateService/raw/master"
    private const val CONFIG_URL = "$BASE/config/eta-duo.json"
    private const val ANNOUNCE_URL = "$BASE/announcements/index.json"
    private const val CHANGELOG_URL = "$BASE/changelog/eta-duo.md"

    data class DownloadLink(
        val label: String,
        val url: String,
        val password: String? = null,
    )

    data class UpdateConfig(
        val schemaVersion: Int = 1,
        val versionName: String = "",
        val versionCode: Int = 0,
        val latestVersion: String = "",
        val title: String = "",
        val changelog: String = "",
        val describe: String = "",
        val force: Boolean = false,
        val channel: String = "stable",
        val downloadLinks: List<DownloadLink> = emptyList(),
        /** 统计服务上报地址（v0.1.2 新增）：远程下发的规范端点，作为用户未手动配置时的兜底默认值 */
        val statsEndpoint: String = "",
    ) {
        /** 首选下载地址：downloadLinks 首项，否则按 MoYun-Releases 直链规则拼接 */
        val primaryDownloadUrl: String
            get() = downloadLinks.firstOrNull()?.url
                ?: "https://gitee.com/Xie-2010/MoYun-Releases/releases/download/v$versionName/EtaDuo-v$versionName.apk"
    }

    data class Announcement(
        val id: String = "",
        val title: String = "",
        val content: String = "",
        val target: String = "all",
        val type: String = "dismissible",
        val date: String = "",
    )

    data class UpdateResult(
        val hasUpdate: Boolean,
        val config: UpdateConfig?,
        val announcements: List<Announcement>,
        val error: String? = null,
    )

    /** 检查更新 + 公告（IO 线程）。公告只保留 target 为 all / eta-duo 的。 */
    suspend fun check(): UpdateResult = withContext(Dispatchers.IO) {
        var config: UpdateConfig? = null
        var configError: String? = null
        val announcements = mutableListOf<Announcement>()

        // 1. 版本配置
        runCatching {
            config = parseConfig(httpGet(CONFIG_URL))
        }.onFailure {
            configError = it.message
            Log.w(TAG, "版本配置拉取失败", it)
        }

        // 2. 公告
        runCatching {
            val idx = JSONObject(httpGet(ANNOUNCE_URL))
            val items = idx.optJSONArray("items") ?: JSONArray()
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                val target = o.optString("target", "all")
                if (target == "all" || target == "eta-duo") {
                    announcements += Announcement(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        content = o.optString("content"),
                        target = target,
                        type = o.optString("type", "dismissible"),
                        date = o.optString("date"),
                    )
                }
            }
        }.onFailure { Log.w(TAG, "公告拉取失败（非致命）", it) }

        val hasUpdate = config != null && config!!.versionCode > BuildConfig.VERSION_CODE
        Log.i(TAG, "更新检测: 远程=${config?.versionName}(${config?.versionCode}) 本地=${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) 公告=${announcements.size}条 有更新=$hasUpdate")

        UpdateResult(hasUpdate = hasUpdate, config = config, announcements = announcements, error = configError)
    }

    suspend fun fetchChangelog(): String? = withContext(Dispatchers.IO) {
        runCatching { httpGet(CHANGELOG_URL).takeIf { it.isNotBlank() } }.getOrNull()
    }

    private fun parseConfig(json: String): UpdateConfig {
        val o = JSONObject(json)
        val links = mutableListOf<DownloadLink>()
        o.optJSONArray("downloadLinks")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { l ->
                    links += DownloadLink(
                        label = l.optString("label"),
                        url = l.optString("url"),
                        password = if (l.has("password") && !l.isNull("password")) l.optString("password") else null,
                    )
                }
            }
        }
        return UpdateConfig(
            schemaVersion = o.optInt("schemaVersion", 1),
            versionName = o.optString("versionName"),
            versionCode = o.optInt("versionCode", 0),
            latestVersion = o.optString("latestVersion"),
            title = o.optString("title"),
            changelog = o.optString("changelog"),
            describe = o.optString("describe"),
            force = o.optBoolean("force", false),
            channel = o.optString("channel", "stable"),
            downloadLinks = links,
            statsEndpoint = o.optString("statsEndpoint").trim(),
        )
    }

    /** 仅允许 https 且主机为 gitee.com（含子域），拦截明文/未知主机恶意跳转 */
    fun isTrustedDownloadUrl(url: String): Boolean = runCatching {
        val u = URL(url)
        u.protocol == "https" && (u.host == "gitee.com" || u.host.endsWith(".gitee.com"))
    }.getOrDefault(false)

    private fun httpGet(urlStr: String): String {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlStr)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 10000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "EtaDuo/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                throw IllegalStateException("HTTP $code")
            }
        } finally {
            conn?.disconnect()
        }
    }
}
