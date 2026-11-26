package io.github.mangi.eta.duo

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Eta Duo · 更新中心（对接 Gitee `MoYun-UpdateService`）。
 *
 * - 启动 1.5s 后自动检测：仅提示最新一条公告，确认后若有新版本再弹更新弹窗；
 * - 设置页可手动「检查更新」/ 查看「更新日志」；
 * - 弹窗统一使用全局磨砂毛玻璃弹窗 [DuoGlassDialog]，与 MoYunLog 视觉对齐；
 * - 安装前由 [DuoSigningPin] 校验签名指纹，防中间人替换。
 */
object DuoUpdateCenter {

    private const val PREFS = "eta_duo_updates"
    private const val KEY_DISMISSED = "dismissed_announcement_ids"

    var pendingAnnouncement by mutableStateOf<DuoUpdateChecker.Announcement?>(null)
        private set
    var pendingUpdate by mutableStateOf<DuoUpdateChecker.UpdateConfig?>(null)
        private set
    var showUpToDate by mutableStateOf(false)
        private set
    var checking by mutableStateOf(false)
        private set
    var lastCheckError by mutableStateOf<String?>(null)
        private set

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 更新检测成功且远程配置了统计端点时，写入本地缓存作为兜底默认（用户未手动配置才生效） */
    private fun applyRemoteStatsEndpoint(result: DuoUpdateChecker.UpdateResult) {
        result.config?.statsEndpoint?.takeIf { it.isNotBlank() }?.let {
            DuoPrefs.setRemoteStatsEndpoint(it)
        }
    }

    fun dismissedIds(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_DISMISSED, emptySet()) ?: emptySet()

    private fun markDismissed(context: Context, id: String) {
        val p = prefs(context)
        val cur = dismissedIds(context).toMutableSet().apply { add(id) }
        p.edit().putStringSet(KEY_DISMISSED, cur).apply()
    }

    /** 启动自动检测：公告只取最新一条；旧公告静默标记已读。失败时 20s 后自动重试一次。 */
    fun startupCheck(context: Context, scope: CoroutineScope) {
        scope.launch {
            // 错峰 1.5s，避免与冷启动争抢资源
            delay(1500)
            val result = DuoUpdateChecker.check()
            if (result.config == null || result.hasUpdate) {
                applyRemoteStatsEndpoint(result)
                val dismissed = dismissedIds(context)
                result.announcements.drop(1).forEach {
                    if (it.id !in dismissed) markDismissed(context, it.id)
                }
                pendingAnnouncement = result.announcements.firstOrNull()?.takeIf { it.id !in dismissed }
                pendingUpdate = if (result.hasUpdate) result.config else null
                lastCheckError = result.error
            } else {
                // 配置拉取失败（网络抖动）：延迟重试一次，避免用户收不到更新提示
                DuoLogger.w("EtaDuoUpdate", "启动更新检测失败，20s 后重试：${result.error}")
                delay(20_000)
                val retry = DuoUpdateChecker.check()
                val dismissed = dismissedIds(context)
                pendingAnnouncement = retry.announcements.firstOrNull()?.takeIf { it.id !in dismissed }
                pendingUpdate = if (retry.hasUpdate) retry.config else null
                lastCheckError = retry.error
            }
        }
    }

    /** 手动检查：有更新弹更新弹窗，否则提示已是最新 */
    fun manualCheck(context: Context, scope: CoroutineScope) {
        checking = true
        lastCheckError = null
        scope.launch {
            try {
                val result = DuoUpdateChecker.check()
                applyRemoteStatsEndpoint(result)
                if (result.hasUpdate && result.config != null) {
                    pendingUpdate = result.config
                } else if (result.config != null) {
                    showUpToDate = true
                } else {
                    lastCheckError = result.error ?: "网络不可用"
                    if (lastCheckError != null) Toast.makeText(context, lastCheckError, Toast.LENGTH_SHORT).show()
                }
            } finally {
                checking = false
            }
        }
    }

    fun onAnnouncementConfirmed(context: Context) {
        pendingAnnouncement?.let { markDismissed(context, it.id) }
        pendingAnnouncement = null
    }

    fun dismissUpdate() { pendingUpdate = null }
    fun dismissUpToDate() { showUpToDate = false }

    /** 历史公告（设置页「历史公告」入口查看） */
    var announcementHistory by mutableStateOf<List<DuoUpdateChecker.Announcement>>(emptyList())
        private set
    var showAnnouncementHistory by mutableStateOf(false)
        private set

    fun openAnnouncementHistory(context: Context, scope: CoroutineScope) {
        showAnnouncementHistory = true
        scope.launch {
            val result = DuoUpdateChecker.check()
            applyRemoteStatsEndpoint(result)
            announcementHistory = result.announcements
        }
    }

    fun dismissAnnouncementHistory() { showAnnouncementHistory = false }

    /**
     * 应用内下载更新：优先 Gitee Release 直链 / 蓝奏云直链，进度由
     * [DuoApkInstaller] 驱动；下载完成由弹窗「安装」按钮唤起安装器，无需跳转浏览器。
     */
    private var lastDownloadUrl: String? = null

    fun startInAppUpdate(context: Context, scope: CoroutineScope, config: DuoUpdateChecker.UpdateConfig) {
        val url = config.primaryDownloadUrl
        lastDownloadUrl = url
        DuoApkInstaller.reset()
        scope.launch {
            DuoApkInstaller.download(context, url)
        }
    }

    /** 下载失败后「重试」：复用最近一次地址重新下载。 */
    fun retryCurrentDownload(context: Context, scope: CoroutineScope) {
        val url = lastDownloadUrl ?: run { DuoApkInstaller.reset(); return }
        DuoApkInstaller.beginRetry(url)
        scope.launch {
            DuoApkInstaller.download(context, url)
        }
    }

    /** 下载被拦截（如 403 热链保护）时，回退到系统浏览器打开可信下载页。 */
    fun openCurrentDownload(context: Context) {
        val url = lastDownloadUrl ?: return
        if (!DuoUpdateChecker.isTrustedDownloadUrl(url)) {
            Log.w("EtaDuoUpdate", "拒绝打开不受信任的下载地址: $url")
            Toast.makeText(context, "下载地址不受信任", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun openDownload(context: Context, config: DuoUpdateChecker.UpdateConfig) {
        val url = config.primaryDownloadUrl
        if (!DuoUpdateChecker.isTrustedDownloadUrl(url)) {
            Log.w("EtaDuoUpdate", "拒绝打开不受信任的下载地址: $url")
            Toast.makeText(context, "下载地址不受信任", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** 本地内置兜底更新日志（网络不可用时展示） */
    val fallbackChangelog: String
        get() = buildString {
            appendLine("## v${BuildConfig.VERSION_NAME}（当前版本）")
            appendLine("**Eta Duo — 基于 Eta 二次开发，融合 MoYunLog 液态玻璃 UI**")
            appendLine()
            appendLine("1. 液态玻璃主题：全局磨砂毛玻璃弹窗与相关主题（移植 MoYunLog haze 体系）")
            appendLine("2. 网页直聊：内置主流模型官方网页 WebView 直聊（Kimi / DeepSeek / 豆包 / 通义 / 智谱 / 元宝 / 文心 / 百川 / ChatGPT / Claude / Gemini / Grok）")
            appendLine("3. 模型下载：从 Hugging Face 等开源站直接搜索并下载模型到本地（.gguf / .onnx / .safetensors / .bin）")
            appendLine("4. 实时活动通知：Android 16 Live Update 上岛卡片 + 自绘进度卡片")
            appendLine("5. 多通道通知：实时活动 / 普通 / 焦点 / 气泡 / 关键事件 五通道")
            appendLine("6. 更新与公告：对接 MoYun-UpdateService 更新仓库 + MoYun-Releases 发行版仓库")
            appendLine("7. 证书绑定与签名校验：MoYun (DLAM) 正式证书签名，SHA-256 指纹固化")
            appendLine("8. R8 混淆构建：release 启用 minify + 资源缩减")
            appendLine()
            appendLine("(网络不可用，当前展示内置日志；联网后自动拉取完整日志)")
        }
}

/**
 * 更新中心全局弹窗层：在应用根处挂载一次。
 * 公告确认后若同时有新版本，接续弹出更新弹窗。
 */
@Composable
fun DuoUpdateCenterOverlay() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ann = DuoUpdateCenter.pendingAnnouncement
    val update = DuoUpdateCenter.pendingUpdate

    if (ann != null) {
        DuoGlassDialog(
            onDismissRequest = { DuoUpdateCenter.onAnnouncementConfirmed(context) },
            title = if (ann.date.isNotBlank()) "${ann.title.ifBlank { "公告" }} · ${ann.date}" else ann.title.ifBlank { "公告" },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(ann.content, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    if (update != null) {
                        Text("检测到新版本 v${update.versionName}，确认后可前往更新。",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            confirmText = if (update != null) "查看更新" else "我知道了",
            onConfirm = { DuoUpdateCenter.onAnnouncementConfirmed(context) },
            dismissText = null,
            onDismiss = null,
        )
        return
    }

    update?.let { config ->
        DuoGlassDialog(
            onDismissRequest = { if (!config.force) DuoUpdateCenter.dismissUpdate() },
            title = "发现新版本 v${config.versionName}",
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (config.title.isNotBlank() && config.title != "发现新版本") {
                        Text(config.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(config.changelog.ifBlank { config.describe }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "当前 v${BuildConfig.VERSION_NAME} → 新版本 v${config.versionName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            confirmText = "应用内更新",
            onConfirm = { DuoUpdateCenter.startInAppUpdate(context, scope, config); if (!config.force) DuoUpdateCenter.dismissUpdate() },
            dismissText = if (config.force) null else "稍后",
            onDismiss = if (config.force) null else ({ DuoUpdateCenter.dismissUpdate() }),
            dismissOnBackPress = !config.force,
            dismissOnClickOutside = !config.force,
        )
        return
    }

    // 应用内下载进度弹窗
    val dlState by DuoApkInstaller.state.collectAsState()
    val dlProgress by DuoApkInstaller.progress.collectAsState()
    val dlError by DuoApkInstaller.error.collectAsState()
    if (dlState != DuoApkInstaller.State.IDLE) {
        val isDownloading = dlState == DuoApkInstaller.State.DOWNLOADING
        val is403 = dlState == DuoApkInstaller.State.FAILED && dlError?.contains("403") == true
        // 下载中无确认按钮（仅「取消下载」）；其余态确认按钮语义不同
        val onConfirm: (() -> Unit)? = when (dlState) {
            DuoApkInstaller.State.DONE -> ({ DuoApkInstaller.install(context) })
            DuoApkInstaller.State.FAILED -> ({ DuoUpdateCenter.retryCurrentDownload(context, scope) })
            DuoApkInstaller.State.CANCELLED -> ({ /* onDismissRequest 会 reset 关闭 */ })
            else -> null
        }
        DuoGlassDialog(
            // 非下载态点击外部/返回一律 reset 关闭弹窗（关键修复：取消后「关闭」不再失效）
            onDismissRequest = { if (!isDownloading) DuoApkInstaller.reset() },
            title = when (dlState) {
                DuoApkInstaller.State.DOWNLOADING -> "正在下载更新"
                DuoApkInstaller.State.DONE -> "下载完成"
                DuoApkInstaller.State.FAILED -> "下载失败"
                else -> "已取消"
            },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (isDownloading) {
                        LinearProgressIndicator(
                            progress = { dlProgress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Text(
                        when (dlState) {
                            DuoApkInstaller.State.DOWNLOADING -> "${(dlProgress * 100).toInt()}% · 请勿退出应用"
                            DuoApkInstaller.State.DONE -> "准备唤起安装器…"
                            DuoApkInstaller.State.FAILED -> dlError ?: "下载失败"
                            DuoApkInstaller.State.CANCELLED -> "已取消下载"
                            else -> ""
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (is403) {
                        Text(
                            "应用内直链被资源热链保护拦截，可点「浏览器下载」在浏览器中完成更新。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            },
            confirmText = when (dlState) {
                DuoApkInstaller.State.DONE -> "安装"
                DuoApkInstaller.State.FAILED -> "重试"
                else -> "关闭"
            },
            onConfirm = onConfirm,
            dismissText = when (dlState) {
                DuoApkInstaller.State.DOWNLOADING -> "取消下载"
                DuoApkInstaller.State.DONE -> "关闭"
                DuoApkInstaller.State.FAILED -> if (is403) "浏览器下载" else "关闭"
                else -> null
            },
            onDismiss = when (dlState) {
                DuoApkInstaller.State.DOWNLOADING -> ({ DuoApkInstaller.cancel() })
                DuoApkInstaller.State.DONE -> ({ DuoApkInstaller.reset() })
                DuoApkInstaller.State.FAILED -> ({ if (is403) DuoUpdateCenter.openCurrentDownload(context) else DuoApkInstaller.reset() })
                else -> null
            },
            dismissOnBackPress = !isDownloading,
            dismissOnClickOutside = !isDownloading,
        )
        return
    }

    // 历史公告弹窗
    if (DuoUpdateCenter.showAnnouncementHistory) {
        val items = DuoUpdateCenter.announcementHistory
        DuoGlassDialog(
            onDismissRequest = { DuoUpdateCenter.dismissAnnouncementHistory() },
            title = "历史公告",
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (items.isEmpty()) {
                        Text("暂无历史公告", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        items.forEach { a ->
                            Text(
                                buildString {
                                    if (a.date.isNotBlank()) append("[${a.date}] ")
                                    append(a.title.ifBlank { "公告" })
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(a.content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            },
            confirmText = "关闭",
            onConfirm = { DuoUpdateCenter.dismissAnnouncementHistory() },
            dismissText = null,
            onDismiss = null,
        )
        return
    }

    if (DuoUpdateCenter.showUpToDate) {
        DuoGlassDialog(
            onDismissRequest = { DuoUpdateCenter.dismissUpToDate() },
            title = "检查更新",
            content = {
                Text(
                    "当前已是最新版本 v${BuildConfig.VERSION_NAME}（versionCode ${BuildConfig.VERSION_CODE}）",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            },
            confirmText = "好的",
            onConfirm = { },
            dismissText = null,
            onDismiss = null,
        )
    }
}
