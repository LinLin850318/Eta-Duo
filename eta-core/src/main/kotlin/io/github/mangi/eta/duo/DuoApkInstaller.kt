package io.github.mangi.eta.duo

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
    /** 最近一次下载地址，供「重试 / 浏览器下载」回退使用 */
    private var lastUrl: String? = null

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

    /** 关闭下载弹窗（回到空闲）。仅在非下载态调用，避免误中止进行中的下载。 */
    fun reset() {
        currentJob = null
        _state.value = State.IDLE
        _progress.value = 0f
        _error.value = null
    }

    /** 同步进入下载态，供「重试」按钮在真正启动协程前立即隐藏关闭态弹窗，避免闪退/竞态。 */
    fun beginRetry(url: String) {
        lastUrl = url
        currentJob = url
        _state.value = State.DOWNLOADING
        _progress.value = 0f
        _error.value = null
    }

    /** 应用内下载（IO 线程）。返回是否成功。 */
    suspend fun download(context: Context, url: String): Boolean = withContext(Dispatchers.IO) {
        lastUrl = url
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
                // Gitee 发行版附件对脚本 UA / 缺失 Referer 会返回 403 热链保护，
                // 必须带浏览器 UA 与 Referer 才能正常下载。
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
                )
                setRequestProperty("Referer", "https://gitee.com/")
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val msg = when (code) {
                    403 -> "下载被拒绝(403)：资源启用了热链保护，请改用「浏览器下载」"
                    else -> "HTTP $code"
                }
                throw IllegalStateException(msg)
            }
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

    /**
     * 唤起系统安装器。
     *
     * - Android 8+ 需持有 `REQUEST_INSTALL_PACKAGES` 权限；若用户在设置中关闭了
     *   「安装未知应用」授权，[PackageManager.canRequestPackageInstalls] 会返回 false，
     *   此时直接 `ACTION_VIEW` 会被系统拦截而无法拉起安装器。这里先跳转设置页让用户授权，
     *   授权后再次点击安装即可正常拉起。
     * - v0.1.30：持有 Shizuku 授权时优先走 `pm install` 静默安装（dsh-Go 同款特权安装
     *   能力），未授权或静默失败回退系统安装器，不阻断更新。
     */
    fun install(context: Context): Boolean {
        val f = outFile(context)
        if (!f.exists()) return false
        // 优先：Shizuku 静默安装（shell 身份 pm install，免授权弹窗免跳设置）
        if (io.github.mangi.eta.agent.device.ShizukuAccess.isGranted) {
            val silent = runCatching {
                io.github.mangi.eta.agent.device.ShizukuCommandExecutor.execute(
                    "pm install -r -d '${f.absolutePath}'",
                    timeoutSeconds = 90,
                )
            }.getOrNull()
            if (silent != null && silent.ok && silent.stdout.contains("Success", ignoreCase = true)) {
                Log.i(TAG, "Shizuku 静默安装成功")
                _state.value = State.DONE
                return true
            }
            Log.w(TAG, "Shizuku 静默安装未成功（exit=${silent?.exitCode}, err=${silent?.stderr?.take(120)}），回退系统安装器")
        }
        // Android 8+：缺少「安装未知应用」授权时，跳转设置页让用户在授予后重试
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            runCatching {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }.onFailure { Log.w(TAG, "跳转安装授权设置失败", it) }
            return false
        }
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
