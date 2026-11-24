package com.moyun.ui.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.moyun.ui.core.log.MoyunLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 墨云统一更新协议（v2）
 *
 * 数据源顺序：
 *  1. 主源：`Xie-2010/MoYun-Releases` 的 `apps.json`（按 appKey 取 `latest`）；
 *  2. 兜底源：`Xie-2010/MoYun-UpdateService` 的 `config/<appKey>.json`；
 *  3. 兼容源：`Xie-2010/MoYun-UpdateService` 的 `update.json`（旧版单应用协议）。
 *
 * 三条链路任一可用即可完成「检测 → 下载（分片合并）→ SHA-256 校验 → 拉起安装器」，
 * 全链路不依赖浏览器，也不申请存储权限（走应用私有目录 + FileProvider）。
 */
object MoyunUpdate {

    const val TAG = "MoyunUpdate"

    private const val UA = "Mozilla/5.0 (Linux; Android 15) MoYunUpdate/2.0"
    private const val BASE_UPDATE_SERVICE =
        "https://gitee.com/Xie-2010/MoYun-UpdateService/raw/master"
    private const val BASE_RELEASES =
        "https://gitee.com/Xie-2010/MoYun-Releases/raw/master"

    data class Part(
        val index: Int,
        val name: String,
        val url: String,
        val size: Long,
        val sha256: String
    )

    data class Release(
        val versionName: String,
        val versionCode: Int,
        val tag: String,
        val url: String,
        val size: Long,
        val sha256: String,
        val notes: String,
        val parts: List<Part> = emptyList(),
        val source: String = ""
    )

    sealed interface CheckResult {
        data class UpToDate(val current: String, val latest: String) : CheckResult
        data class Available(val release: Release) : CheckResult
        data class Failed(val message: String) : CheckResult
    }

    data class DownloadState(
        val downloading: Boolean = false,
        val progress: Float = 0f,
        val bytes: Long = 0,
        val total: Long = 0,
        val error: String? = null,
        val file: File? = null
    )

    // ------------------------------------------------------------ 检测

    /**
     * 检测更新。[appKey] 需与云端配置键一致（如 `MoYunWorkbox`、`XinLiuPhone`）。
     */
    suspend fun check(
        appKey: String,
        currentVersionCode: Int,
        currentVersionName: String
    ): CheckResult = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>()

        // 1) 主源：Releases/apps.json
        runCatching {
            val text = httpGet("$BASE_RELEASES/apps.json")
            val root = JSONObject(text)
            val node = root.optJSONObject(appKey)
                ?: root.optJSONObject(legacyKey(appKey))
                ?: throw IllegalStateException("apps.json 缺少 $appKey")
            val latest = node.optJSONObject("latest") ?: node
            parseRelease(latest, "MoYun-Releases")?.let { r ->
                return@withContext compare(r, currentVersionCode, currentVersionName)
            } ?: throw IllegalStateException("apps.json 中 $appKey 无有效版本")
        }.onFailure { errors += "主源：${it.message}" }

        // 2) 兜底：UpdateService/config/<appKey>.json
        runCatching {
            val text = httpGet("$BASE_UPDATE_SERVICE/config/${configFile(appKey)}")
            val obj = JSONObject(text)
            val latest = obj.optJSONObject("latest") ?: obj
            val r = parseRelease(latest, "MoYun-UpdateService")
                ?: throw IllegalStateException("配置无 downloadLinks")
            return@withContext compare(r, currentVersionCode, currentVersionName)
        }.onFailure { errors += "兜底源：${it.message}" }

        // 3) 兼容：UpdateService/update.json（旧协议，仅当本应用为其主体时有效）
        runCatching {
            val text = httpGet("$BASE_UPDATE_SERVICE/update.json")
            val obj = JSONObject(text)
            val url = obj.optString("downloadUrl")
            if (url.isBlank()) throw IllegalStateException("update.json 无 downloadUrl")
            val r = Release(
                versionName = obj.optString("versionName", "0.0.0"),
                versionCode = obj.optInt("versionCode", 0),
                tag = obj.optString("tag", ""),
                url = url,
                size = obj.optLong("size", 0L),
                sha256 = obj.optString("sha256", ""),
                notes = obj.optString("releaseNotes", ""),
                source = "MoYun-UpdateService/update.json"
            )
            return@withContext compare(r, currentVersionCode, currentVersionName)
        }.onFailure { errors += "兼容源：${it.message}" }

        CheckResult.Failed(errors.joinToString("；"))
    }

    /**
     * 只取云端最新版本信息（不与本地版本比较）。
     *
     * 用于「墨云生态」中展示其它 App 的最新版本 / 更新日志 / 下载入口。
     */
    suspend fun fetchLatest(appKey: String): Result<Release> = withContext(Dispatchers.IO) {
        runCatching {
            runCatching {
                val text = httpGet("$BASE_RELEASES/apps.json")
                val root = JSONObject(text)
                val node = root.optJSONObject(appKey)
                    ?: throw IllegalStateException("apps.json 缺少 $appKey")
                val latest = node.optJSONObject("latest") ?: node
                parseRelease(latest, "MoYun-Releases")
                    ?: throw IllegalStateException("apps.json 中 $appKey 无有效版本")
            }.getOrElse {
                val text = httpGet("$BASE_UPDATE_SERVICE/config/${configFile(appKey)}")
                val obj = JSONObject(text)
                val latest = obj.optJSONObject("latest") ?: obj
                parseRelease(latest, "MoYun-UpdateService")
                    ?: throw IllegalStateException("配置无 downloadLinks")
            }
        }
    }

    /**
     * 直链解析：如果给的是 Gitee release 页面地址，抓页面里的附件直链；
     * 已经是直链则原样返回。这样「不跳转浏览器」也能拿到安装包。
     */
    suspend fun resolveDirectUrl(url: String): String = withContext(Dispatchers.IO) {
        if (!url.contains("/releases/tag/")) return@withContext url
        runCatching {
            val html = httpGet(url)
            Regex("""https://gitee\.com/[^"']+?/releases/download/[^"']+?\.(?:apk|zip|tar\.gz)""")
                .find(html)?.value ?: url
        }.getOrDefault(url)
    }

    private fun compare(r: Release, currentCode: Int, currentName: String): CheckResult {
        val hasNew = when {
            r.versionCode > 0 && currentCode > 0 -> r.versionCode > currentCode
            else -> r.versionName.isNotBlank() && r.versionName != currentName
        }
        return if (hasNew) CheckResult.Available(r) else CheckResult.UpToDate(currentName, r.versionName)    }

    private fun parseRelease(o: JSONObject, source: String): Release? {
        var url = o.optString("url").ifBlank { o.optString("apk") }
        val partsJson: JSONArray? = o.optJSONArray("parts")
        val parts = mutableListOf<Part>()
        if (partsJson != null) {
            for (i in 0 until partsJson.length()) {
                val p = partsJson.optJSONObject(i) ?: continue
                val purl = p.optString("url")
                if (purl.isBlank()) continue
                parts += Part(
                    index = p.optInt("index", i),
                    name = p.optString("name", "part$i"),
                    url = purl,
                    size = p.optLong("size", 0L),
                    sha256 = p.optString("sha256", "")
                )
            }
        }
        if (url.isBlank()) {
            val links = o.optJSONArray("downloadLinks")
            if (links != null && links.length() > 0) {
                url = links.optJSONObject(0)?.optString("url").orEmpty()
            }
        }
        if (url.isBlank()) url = parts.firstOrNull()?.url.orEmpty()
        if (url.isBlank()) return null
        return Release(
            versionName = o.optString("versionName", o.optString("latestVersion", "0.0.0")),
            versionCode = o.optInt("versionCode", 0),
            tag = o.optString("tag", ""),
            url = url,
            size = o.optLong("size", 0L),
            sha256 = o.optString("sha256", ""),
            notes = o.optString("notes", o.optString("changelog", "")),
            parts = parts,
            source = source
        )
    }

    // ------------------------------------------------------------ 下载

    /**
     * 下载（含分片合并）到应用私有目录，完成后校验整体 SHA-256。
     *
     * @param onProgress (已下载字节, 总字节)
     */
    suspend fun download(
        context: Context,
        release: Release,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "update")
            if (!dir.exists()) dir.mkdirs()
            val fileName = "MoYun-${release.versionName}-${release.versionCode}.apk"
            val target = File(dir, fileName)
            if (target.exists() && release.sha256.isNotBlank() &&
                target.sha256().equals(release.sha256, ignoreCase = true)
            ) {
                MoyunLog.i(TAG, "命中已校验安装包：${target.name}")
                return@runCatching target
            }

            val parts = release.parts.sortedBy { it.index }
            val totalSize = if (parts.isNotEmpty()) parts.sumOf { it.size } else release.size
            var written = 0L

            fun copyStream(url: String, out: FileOutputStream) {
                val conn = open(url)
                conn.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        written += n
                        onProgress(written, totalSize)
                    }
                }
                conn.disconnect()
            }

            FileOutputStream(target).use { out ->
                if (parts.isNotEmpty()) {
                    parts.forEach { part ->
                        MoyunLog.i(TAG, "下载分片 ${part.name}")
                        copyStream(part.url, out)
                    }
                } else {
                    copyStream(release.url, out)
                }
            }

            val digest = target.sha256()
            if (release.sha256.isNotBlank() && !digest.equals(release.sha256, ignoreCase = true)) {
                target.delete()
                throw IllegalStateException("SHA-256 校验失败：期望 ${release.sha256}，实际 $digest")
            }
            MoyunLog.i(TAG, "下载完成 ${target.name} (${target.length()} B) sha256=$digest")
            target
        }
    }

    // ------------------------------------------------------------ 安装

    /** 拉起系统安装器（FileProvider 共享，无需存储权限）。 */
    fun install(context: Context, apk: File): Result<Unit> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            MoyunLog.w(TAG, "缺少「安装未知应用」权限，跳转授权页")
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return@runCatching
        }
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.moyun.fileprovider",
            apk
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    // ------------------------------------------------------------ 工具

    private fun open(url: String): HttpURLConnection {
        var current = url
        var redirects = 0
        while (true) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "*/*")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank() || redirects++ > 6) {
                    throw IllegalStateException("下载重定向异常（HTTP $code）")
                }
                current = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("HTTP $code：$current")
            }
            return conn
        }
    }

    private fun httpGet(url: String): String {
        val conn = open(url)
        return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            .also { conn.disconnect() }
    }

    private fun File.sha256(): String {
        val md = MessageDigest.getInstance("SHA-256")
        inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun configFile(appKey: String): String = when (appKey) {
        "MoYunWorkbox" -> "workbox.json"
        "XinLiuPhone" -> "xinliu-phone.json"
        "MoYunLiterature" -> "moyun-literature.json"
        "MoYun-Safety-PC" -> "moyun-safety-pc.json"
        else -> appKey.lowercase() + ".json"
    }

    private fun legacyKey(appKey: String): String = when (appKey) {
        "XinLiuPhone" -> "XinLiu"
        else -> appKey
    }
}
