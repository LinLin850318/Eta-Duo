package io.github.mangi.eta.duo

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Eta Duo · 多源开源模型下载屏幕（v0.0.2）。
 *
 * - 数据源条：Hugging Face（镜像回退）/ ModelScope / Ollama Library / Gitee AI / 墨云模型库；
 * - 顶部搜索框：直接拉取模型列表让用户选择下载，后台自动从对应站点下载；
 * - 点击展开文件列表，对 .gguf / .onnx / .safetensors / .bin 等模型文件提供「下载」入口，
 *   触发 [ModelDownloadManager] 与下载前台服务（实时活动通知 + 速率可调）。
 * - 同时支持手动粘贴任意直链 URL 进行下载。
 */
@Composable
fun ModelHubScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { ModelHubRepository() }
    val manager = remember { DuoAppHolder.duoDownloadManager ?: ModelDownloadManager(context) }
    var query by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf(ModelHubRepository.ModelSource.HUGGINGFACE) }
    var results by remember { mutableStateOf<List<ModelHubRepository.ModelItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var files by remember { mutableStateOf<Map<String, List<ModelHubRepository.ModelFile>>>(emptyMap()) }
    val tasks by manager.tasks.collectAsState()

    // ---- 本地模型库（公共 Download/EtaDuo/models + 旧私有目录）：右上角入口 + 已下载对号 ----
    var showLocalModels by remember { mutableStateOf(false) }
    var localModels by remember { mutableStateOf<List<DuoModelStore.LocalModel>>(emptyList()) }
    var downloadedNames by remember { mutableStateOf(emptySet<String>()) }
    // 任务状态签名：仅当任务状态变化（如下载完成）时才重新扫描，避免进度跳动触发频繁 MediaStore 查询
    val taskSignature = tasks.entries.joinToString("|") { "${it.key}:${it.value.status}" }
    LaunchedEffect(taskSignature) {
        val (names, models) = withContext(Dispatchers.IO) {
            val all = runCatching { DuoModelStore.listAll(context) }.getOrDefault(emptyList())
            all.map { it.fileName }.toSet() to all
        }
        downloadedNames = names
        localModels = models
    }

    fun search() {
        scope.launch {
            loading = true
            expandedId = null
            results = runCatching { repo.search(source, query, 40) }
                .onFailure { DuoLogger.e("ModelHub", "搜索失败（${source.label}）：${it.message}") }
                .getOrDefault(emptyList())
            if (results.isEmpty()) DuoLogger.w("ModelHub", "${source.label} 检索无结果或网络不可达")
            loading = false
        }
    }

    LaunchedEffect(Unit) { search() }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            DuoPageHeader(
                title = "模型下载",
                actions = {
                    // 右上角入口：查看已下载到本地的模型（支持删除）
                    IconButton(onClick = { showLocalModels = true }) {
                        Icon(
                            Icons.Rounded.Folder,
                            contentDescription = "已下载模型",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
            )
            // 数据源选择条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ModelHubRepository.ModelSource.entries.forEach { s ->
                    val selected = s == source
                    Text(
                        text = s.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (selected) DuoViolet else MaterialTheme.colorScheme.surfaceContainerHigh,
                            )
                            .clickable {
                                if (source != s) {
                                    source = s
                                    search()
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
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
                        if (query.isEmpty()) Text("搜索 ${source.label} 模型…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        inner()
                    },
                )
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = ""; search() }) {
                        Icon(Icons.Rounded.Close, "清除", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(onClick = { search() }) {
                    Icon(Icons.Rounded.Search, "搜索", tint = MaterialTheme.colorScheme.primary)
                }
            }
            if (loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            // 墨云分卷模型：解析分卷直链 → 顺序下载合并为单文件（含分词器）
            val onDownloadChunks: (ModelHubRepository.ModelItem) -> Unit = { item ->
                val chunkUrls = runCatching { repo.moyunChunkUrls(item) }.getOrDefault(emptyList())
                if (chunkUrls.isNotEmpty()) {
                    val mergedName = moyunMergedName(item)
                    manager.enqueueChunks(taskKey(item.repoId, mergedName), chunkUrls, mergedName, item.tokenizerUrl)
                    DuoLogger.i("ModelHub", "开始分卷下载并合并：${item.repoId}（${chunkUrls.size} 卷）")
                    runCatching { context.startForegroundService(Intent(context, ModelDownloadService::class.java)) }
                } else {
                    DuoLogger.w("ModelHub", "墨云分卷解析失败：${item.repoId}")
                }
            }
            val dockBottomSpace = rememberDuoDockBottomSpace()
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = 16.dp,
                    end = 16.dp,
                    bottom = dockBottomSpace,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(results) { item ->
                    ModelItemCard(
                        item = item,
                        source = source,
                        expanded = expandedId == item.repoId,
                        files = files[item.repoId].orEmpty(),
                        downloadingTasks = tasks,
                        downloadedNames = downloadedNames,
                        onToggle = {
                            val newId = if (expandedId == item.repoId) null else item.repoId
                            expandedId = newId
                            if (newId != null && files[newId] == null && source.downloadable) {
                                scope.launch {
                                    files = files + (
                                        newId to runCatching { repo.listFiles(source, newId) }
                                            .onFailure { DuoLogger.e("ModelHub", "文件列表失败：${it.message}") }
                                            .getOrDefault(emptyList())
                                        )
                                }
                            }
                        },
                        onDownload = { path, url ->
                            manager.enqueue(taskKey(item.repoId, path), url, path.substringAfterLast('/'))
                            DuoLogger.i("ModelHub", "开始下载：${item.repoId} / ${path.substringAfterLast('/')}（${source.label}）")
                            // 拉起前台服务
                            runCatching { context.startForegroundService(Intent(context, ModelDownloadService::class.java)) }
                        },
                        onResolveUrl = { fileName, onReady ->
                            scope.launch {
                                val url = runCatching { repo.resolveUrl(source, item.repoId, fileName) }
                                    .onFailure { DuoLogger.e("ModelHub", "解析直链失败：${it.message}") }
                                    .getOrNull()
                                if (url != null) onReady(url)
                            }
                        },
                        onDownloadChunks = onDownloadChunks,
                    )
                }
            }
        }
        if (loading && results.isEmpty()) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center).size(40.dp))
        }
    }

    // ---- 已下载模型弹窗：查看 + 删除 ----
    if (showLocalModels) {
        AlertDialog(
            onDismissRequest = { showLocalModels = false },
            title = { Text("已下载模型（${localModels.size}）") },
            text = {
                if (localModels.isEmpty()) {
                    Text(
                        "还没有已下载到本地的模型。\n\n在下方列表点击模型展开文件，下载完成后会出现在这里" +
                            "（保存于公共目录 ${DuoModelStore.RELATIVE_DIR}，文件管理器可直接查看）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        localModels.forEach { m ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = m.fileName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = buildString {
                                            append(DuoNotifications.formatBytes(m.sizeBytes))
                                            append(" · ")
                                            append(if (m.uri != null) DuoModelStore.RELATIVE_DIR else "应用私有目录（历史版本）")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) { DuoModelStore.delete(context, m.fileName) }
                                            val all = withContext(Dispatchers.IO) {
                                                runCatching { DuoModelStore.listAll(context) }.getOrDefault(emptyList())
                                            }
                                            localModels = all
                                            downloadedNames = all.map { it.fileName }.toSet()
                                        }
                                    },
                                ) {
                                    Icon(
                                        Icons.Rounded.Delete,
                                        contentDescription = "删除",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLocalModels = false }) { Text("关闭") }
            },
        )
    }
}

@Composable
private fun ModelItemCard(
    item: ModelHubRepository.ModelItem,
    source: ModelHubRepository.ModelSource,
    expanded: Boolean,
    files: List<ModelHubRepository.ModelFile>,
    downloadingTasks: Map<String, ModelDownloadManager.DownloadTask>,
    downloadedNames: Set<String>,
    onToggle: () -> Unit,
    onDownload: (path: String, url: String) -> Unit,
    onResolveUrl: (fileName: String, onReady: (String) -> Unit) -> Unit,
    onDownloadChunks: (ModelHubRepository.ModelItem) -> Unit,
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
            text = item.name.ifBlank { item.repoId },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = item.repoId,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = buildString {
                append("↓ ${item.downloads}   ♥ ${item.likes}")
                if (item.sizeMb > 0) append("   ${item.sizeMb}MB")
                append("   ${item.pipeline ?: source.label}")
            },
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
        if (item.note.isNotBlank()) {
            Text(
                text = item.note,
                style = MaterialTheme.typography.labelSmall,
                color = DuoCyan,
            )
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                when {
                    !source.downloadable -> {
                        Text(
                            "该源为在线模型目录，不支持文件下载；请在「网页直聊」或 API 工具中使用。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    source == ModelHubRepository.ModelSource.MOYUN -> {
                        val mergedName = moyunMergedName(item)
                        if (item.chunks > 1) {
                            Text(
                                "该模型以 ${item.chunks} 卷（每卷 <10MB）分卷存放，点击后自动顺序下载并合并为「$mergedName」。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FileRow(
                                file = ModelHubRepository.ModelFile(mergedName, item.sizeMb * 1024 * 1024, true),
                                task = downloadingTasks[taskKey(item.repoId, mergedName)],
                                alreadyDownloaded = mergedName in downloadedNames,
                                onDownload = { onDownloadChunks(item) },
                            )
                        } else if (item.directUrl != null) {
                            val fileName = item.directUrl.substringAfterLast('/')
                            Text(
                                "墨云源站文件可能不可达（gitee 大模型权重常返回 404）；若下载失败，请改用 HuggingFace / Ollama 源下载 GGUF 格式模型。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FileRow(
                                file = ModelHubRepository.ModelFile(fileName, item.sizeMb * 1024 * 1024, true),
                                task = downloadingTasks[taskKey(item.repoId, fileName)],
                                alreadyDownloaded = fileName in downloadedNames,
                                onDownload = { onDownload(fileName, item.directUrl) },
                            )
                        } else {
                            Text(
                                "该源为在线模型目录，不支持文件下载；请在「网页直聊」或 API 工具中使用。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    else -> {
                        val modelFiles = files.filter { isModelFile(it.path) }.take(20)
                        if (files.isEmpty()) {
                            Text("加载文件列表中…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else if (modelFiles.isEmpty()) {
                            Text("该仓库未发现可下载模型文件", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            modelFiles.forEach { file ->
                                FileRow(
                                    file = file,
                                    task = downloadingTasks[taskKey(item.repoId, file.path)],
                                    alreadyDownloaded = file.path.substringAfterLast('/') in downloadedNames,
                                    onDownload = {
                                        onResolveUrl(file.path) { url -> onDownload(file.path, url) }
                                    },
                                )
                            }
                        }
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
    alreadyDownloaded: Boolean,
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
        if (alreadyDownloaded) {
            // 已下载：显示对号，不提供重复下载入口
            Icon(
                Icons.Rounded.CheckCircle,
                contentDescription = "已下载",
                tint = Color(0xFF34A853),
                modifier = Modifier.size(24.dp),
            )
        } else if (task != null && task.status == ModelDownloadManager.DownloadTask.Status.FAILED) {
            // 下载失败：显示原因并提供重试
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "下载失败：${task.error ?: "未知错误"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            IconButton(onClick = onDownload) {
                Icon(Icons.Rounded.Download, "重试", tint = MaterialTheme.colorScheme.error)
            }
        } else {
            IconButton(onClick = onDownload) {
                Icon(Icons.Rounded.Download, "下载", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

private fun isModelFile(path: String): Boolean {
    val lower = path.lowercase()
    return lower.endsWith(".gguf") || lower.endsWith(".onnx") || lower.endsWith(".safetensors") ||
        lower.endsWith(".bin") || lower.endsWith(".pt") || lower.contains(".gguf")
}

/**
 * 统一下载任务 key：仓库 id + 文件完整路径。
 *
 * 之前入队用文件名（substringAfterLast），而 FileRow 查找用完整路径，
 * 导致子目录文件进度不显示；现在统一用完整路径。
 */
private fun taskKey(repoId: String, path: String): String = "$repoId::$path"

/**
 * 墨云分卷模型合并后的文件名：以模型 id 为前缀避免多模型同名 `model_int8.onnx` 互相覆盖，
 * 形如 `qwen1.5-0.5b_model_int8.onnx`。分词器另存为 `{mergedName}.tokenizer.json`（ONNX 后端可命中）。
 */
private fun moyunMergedName(item: ModelHubRepository.ModelItem): String {
    val base = (item.directUrl ?: item.name).substringAfterLast('/')
    return "${item.repoId.substringAfterLast('/')}_$base"
}
