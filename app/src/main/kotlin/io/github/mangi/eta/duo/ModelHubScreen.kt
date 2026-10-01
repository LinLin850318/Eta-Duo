package io.github.mangi.eta.duo

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Eta Duo · 开源模型下载屏幕。
 *
 * - 顶部搜索框：输入关键字检索 Hugging Face Hub 公共模型；
 * - 列表：每条模型卡片展示仓库名 / 下载量 / 标签；
 * - 点击展开文件列表，对 .gguf / .onnx / .safetensors / .bin 等模型文件提供「下载」入口，
 *   触发 [ModelDownloadManager] 与下载前台服务（实时活动通知）。
 * - 同时支持手动粘贴任意直链 URL 进行下载。
 */
@Composable
fun ModelHubScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { ModelHubRepository() }
    val manager = remember { DuoAppHolder.duoDownloadManager ?: ModelDownloadManager(context) }
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ModelHubRepository.ModelItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var files by remember { mutableStateOf<Map<String, List<ModelHubRepository.ModelFile>>>(emptyMap()) }
    val tasks by manager.tasks.collectAsState()

    LaunchedEffect(Unit) {
        loading = true
        runCatching { results = repo.search("llama", 30) }
        loading = false
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", tint = MaterialTheme.colorScheme.onSurface)
                }
                Text("模型下载", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            }
            // 搜索框
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface),
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        if (query.isEmpty()) Text("搜索 Hugging Face 模型…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        inner()
                    },
                )
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Rounded.Close, "清除", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(onClick = {
                    scope.launch {
                        loading = true
                        runCatching { results = repo.search(query, 40) }
                        loading = false
                    }
                }) {
                    Icon(Icons.Rounded.Search, "搜索", tint = MaterialTheme.colorScheme.primary)
                }
            }
            if (loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(results) { item ->
                    ModelItemCard(
                        item = item,
                        expanded = expandedId == item.repoId,
                        files = files[item.repoId].orEmpty(),
                        downloadingTasks = tasks,
                        onToggle = {
                            val newId = if (expandedId == item.repoId) null else item.repoId
                            expandedId = newId
                            if (newId != null && files[newId] == null) {
                                scope.launch {
                                    files = files + (newId to runCatching { repo.listFiles(newId) }.getOrDefault(emptyList()))
                                }
                            }
                        },
                        onDownloadFile = { file ->
                            val url = repo.resolveUrl(item.repoId, file.path)
                            manager.enqueue(item.repoId + "::" + file.path, url, file.path.split("/").last())
                            // 拉起前台服务
                            runCatching { context.startForegroundService(Intent(context, ModelDownloadService::class.java)) }
                        },
                    )
                }
            }
        }
        if (loading && results.isEmpty()) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center).size(40.dp))
        }
    }
}

@Composable
private fun ModelItemCard(
    item: ModelHubRepository.ModelItem,
    expanded: Boolean,
    files: List<ModelHubRepository.ModelFile>,
    downloadingTasks: Map<String, ModelDownloadManager.DownloadTask>,
    onToggle: () -> Unit,
    onDownloadFile: (ModelHubRepository.ModelFile) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onToggle)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = item.repoId,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "↓ ${item.downloads}   ♥ ${item.likes}   ${item.pipeline ?: ""}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (item.tags.isNotEmpty()) {
            Text(
                text = item.tags.take(6).joinToString(" · ") { "#$it" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                if (files.isEmpty()) {
                    Text("加载文件列表中…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    files.filter { isModelFile(it.path) }.take(20).forEach { file ->
                        FileRow(
                            file = file,
                            task = downloadingTasks[file.path],
                            onDownload = { onDownloadFile(file) },
                        )
                    }
                    if (files.none { isModelFile(it.path) }) {
                        Text("该仓库未发现可下载模型文件", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun FileRow(
    file: ModelHubRepository.ModelFile,
    task: ModelDownloadManager.DownloadTask?,
    onDownload: () -> Unit,
) {
    val progress = if (task != null && task.totalBytes > 0) (task.downloadedBytes * 100 / task.totalBytes).toInt() else 0
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(file.path, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = if (file.size > 0) DuoNotifications.formatBytes(file.size) else "大小未知",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (task != null && task.status == ModelDownloadManager.DownloadTask.Status.RUNNING) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
                Text("$progress% · ${DuoNotifications.formatBytes(task.downloadedBytes)} / ${DuoNotifications.formatBytes(task.totalBytes)}",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = onDownload) {
            Icon(Icons.Rounded.Download, "下载", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

private fun isModelFile(path: String): Boolean {
    val lower = path.lowercase()
    return lower.endsWith(".gguf") || lower.endsWith(".onnx") || lower.endsWith(".safetensors") ||
        lower.endsWith(".bin") || lower.endsWith(".pt") || lower.endsWith(".gguf-00001-of-00005") ||
        lower.contains(".gguf")
}

