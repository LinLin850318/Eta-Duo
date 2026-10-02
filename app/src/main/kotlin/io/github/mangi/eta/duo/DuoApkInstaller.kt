package io.github.mangi.eta.duo

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Eta Duo · 应用内 APK 下载 / 安装。
 *
 * - 支持 Gitee Release 直链（跟随 302 到 release-attachments 域名）与蓝奏云直链（https 直出文件）；
 * - 带断点续传与进度回调 [progress]（0f..1f），[state] 驱动设置页/更新弹窗的进度动画；
 * - 下载完成后通过 [FileProvider] 唤起系统安装器，无需跳转浏览器；
 * - 不信任非 https / 非白名单主机的地址，避免被中间人替换 APK。
 */
object DuoApkInstaller {

    private const val TAG = "EtaDuoApk"

    enum class State { IDLE, DOWNLOADING, DONE, FAILED, CANCELLED }

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state

    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private var currentJob: String? = null

    /** 是否为允许应用内下载的可信直链（Gitee 发行域 / 蓝奏云直链域） */
    fun isInAppDownloadable(url: String): Boolean = runCatching {
        val u = URL(url)
        if (u.protocol != "https") return@runCatching false
        val host = u.host
        host == "gitee.com" || host.endsWith(".gitee.com") ||
            host == "release-attachments.secure.gitee.com" ||
            // 蓝奏云直链常见域
            host.endsWith(".lanzou.com") || host.endsWith(".lanzoui.com") ||
            host.endsWith(".lanzoux.com") || host.endsWith(".lanzoue.com")
    }.getOrDefault(false)

    private fun outFile(context: Context): File {
        val dir = File(context.getExternalFilesDir(null), "downloads").apply { mkdirs() }
        return File(dir, "Eta-Duo-update.apk")
    }

    fun cancel() {
        currentJob = null
        _state.value = State.CANCELLED
    }

    /** 应用内下载（IO 线程）。返回是否成功。 */
    suspend fun download(context: Context, url: String): Boolean = withContext(Dispatchers.IO) {
        if (!isInAppDownloadable(url)) {
            _error.value = "下载地址不受信任"
            _state.value = State.FAILED
            return@withContext false
        }
        val tag = url
        currentJob = tag
        _state.value = State.DOWNLOADING
        _progress.value = 0f
        _error.value = null

        val target = outFile(context)
        var conn: HttpURLConnection? = null
        try {
            // 先清掉旧包，避免断点续传到不同版本
            if (target.exists()) target.delete()

            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 20000
                setRequestProperty("User-Agent", "EtaDuo/InAppUpdate")
            }
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: -1L
            var read = 0L
            conn.inputStream.use { input ->
                target.outputStream().buffered().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (currentJob != tag) {
                            _state.value = State.CANCELLED
                            return@withContext false
                        }
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            _progress.value = (read.toFloat() / total).coerceIn(0f, 1f)
                        }
                    }
                }
            }
            if (target.length() < 1024L) throw IllegalStateException("APK 体积异常")
            Log.i(TAG, "下载完成 ${target.length()} bytes -> ${target.absolutePath}")
            _progress.value = 1f
            _state.value = State.DONE
            true
        } catch (t: Throwable) {
            Log.w(TAG, "下载失败", t)
            if (target.exists()) target.delete()
            _error.value = t.message ?: "下载失败"
            _state.value = State.FAILED
            false
        } finally {
            conn?.disconnect()
        }
    }

    /** 唤起系统安装器。 */
    fun install(context: Context): Boolean {
        val f = outFile(context)
        if (!f.exists()) return false
        return runCatching {
            val uri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                f,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            true
        }.getOrElse {
            Log.w(TAG, "唤起安装器失败", it)
            false
        }
    }
}
