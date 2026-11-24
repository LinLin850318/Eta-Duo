package com.moyun.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moyun.ui.core.MoyunUpdate
import com.moyun.ui.theme.MoyunTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 更新状态机（各 App 共用）：
 * 检查 → 展示更新说明 → 下载（含分片）→ 校验 → 拉起系统安装器。
 */
class UpdateController(
    private val appKey: String,
    private val currentVersionCode: Int,
    private val currentVersionName: String
) {
    var checking by mutableStateOf(false)
        private set

    var latest by mutableStateOf<MoyunUpdate.Release?>(null)
        private set

    var upToDate by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    var download by mutableStateOf(MoyunUpdate.DownloadState())
        private set

    val hasUpdate: Boolean get() = latest != null

    fun check(scope: CoroutineScope, silent: Boolean = false) {
        if (checking) return
        checking = true
        error = null
        scope.launch {
            val result = MoyunUpdate.check(appKey, currentVersionCode, currentVersionName)
            when (result) {
                is MoyunUpdate.CheckResult.Available -> latest = result.release
                is MoyunUpdate.CheckResult.UpToDate -> if (!silent) upToDate = true
                is MoyunUpdate.CheckResult.Failed -> if (!silent) error = result.message
            }
            checking = false
        }
    }

    fun dismiss() {
        latest = null
        upToDate = false
        error = null
    }

    fun download(context: android.content.Context, scope: CoroutineScope) {
        val release = latest ?: return
        if (download.downloading) return
        download = MoyunUpdate.DownloadState(downloading = true)
        scope.launch {
            MoyunUpdate.download(context, release) { read, total ->
                download = download.copy(
                    bytes = read,
                    total = total,
                    progress = if (total > 0) (read.toFloat() / total) else 0f
                )
            }.onSuccess { file ->
                download = download.copy(downloading = false, progress = 1f, file = file)
                withContext(Dispatchers.Main) { MoyunUpdate.install(context, file) }
            }.onFailure {
                download = download.copy(downloading = false, error = it.message ?: "下载失败")
            }
        }
    }
}

/** 更新弹窗：说明 + 下载进度 + 立即安装 */
@Composable
fun UpdateDialog(
    controller: UpdateController,
    context: android.content.Context,
    scope: CoroutineScope,
    onDismiss: () -> Unit
) {
    val c = MoyunTheme.colors
    val release = controller.latest ?: return
    val state = controller.download

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        title = {
            Text(
                "发现新版本 ${release.versionName}",
                style = MaterialTheme.typography.titleLarge,
                color = c.labelPrimary
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "当前版本 ${releaseSource(controller)} · 新版本 ${release.versionName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelSecondary
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    release.notes.ifBlank { "本次更新包含体验与稳定性优化。" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.labelPrimary
                )
                if (state.downloading || state.progress > 0f) {
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(
                        progress = { state.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = c.accent,
                        trackColor = c.container8
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (state.downloading) {
                            "正在下载 ${(state.progress * 100).toInt()}%  " +
                                "(${com.moyun.ui.core.MoyunFormat.bytes(state.bytes)} / ${com.moyun.ui.core.MoyunFormat.bytes(state.total)})"
                        } else {
                            "安装包已就绪，点击「安装」拉起系统安装器"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = c.labelSecondary
                    )
                }
                if (state.error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(state.error!!, style = MaterialTheme.typography.bodySmall, color = c.danger)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (state.file != null) {
                        com.moyun.ui.core.MoyunUpdate.install(context, state.file!!)
                    } else {
                        controller.download(context, scope)
                    }
                },
                enabled = !state.downloading
            ) {
                Text(
                    if (state.file != null) "安装" else "下载并安装",
                    color = c.accent,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { controller.dismiss(); onDismiss() }) {
                    Text("稍后", color = c.labelSecondary)
                }
            }
        }
    )
}

private fun releaseSource(controller: UpdateController): String = "已安装版本"
