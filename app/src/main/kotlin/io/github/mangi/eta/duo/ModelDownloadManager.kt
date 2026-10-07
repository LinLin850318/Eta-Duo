package io.github.mangi.eta.duo

import android.content.Context
import android.util.Log
import io.github.mangi.eta.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Eta Duo · 模型下载管理器。
 *
 * - 支持 Range 续传（OkHttp `Range: bytes=...-` + RandomAccessFile 定位写入）；
 * - 单实例管理多个任务，每个任务以 [DownloadTask] 描述；
 * - 进度通过 [StateFlow] 对外暴露，供 UI 与通知实时刷新；
 * - 下载目标（v0.1.5 起）：最终模型文件经 [DuoModelStore] 写入**公共下载目录**
 *   `Download/EtaDuo/models/`（MediaStore 插入，文件管理器可见可用，无需存储权限）；
 *   断点续传的 `.part` 临时文件仍放在应用私有外部目录（RandomAccessFile 需要，完成后即删）；
 *   公共库写入失败时回退为旧私有目录，绝不丢模型。
 */
class ModelDownloadManager(private val context: Context) {

    data class DownloadTask(
        val id: String,
        val url: String,
        val fileName: String,
        val totalBytes: Long,
        val downloadedBytes: Long,
        val status: Status,
        val error: String? = null,
    ) {
        enum class Status { QUEUED, RUNNING, PAUSED, COMPLETED, FAILED, CANCELED }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _tasks = MutableStateFlow<Map<String, DownloadTask>>(emptyMap())
    val tasks: StateFlow<Map<String, DownloadTask>> = _tasks.asStateFlow()

    private val jobs = ConcurrentHashMap<String, Job>()

    private val downloadDir: File by lazy {
        File(context.getExternalFilesDir(null), "models").apply { mkdirs() }
    }

    fun modelFile(fileName: String): File = File(downloadDir, fileName)

    fun enqueue(id: String, url: String, fileName: String) {
        val existing = _tasks.value[id]
        val task = existing?.copy(url = url, fileName = fileName, status = DownloadTask.Status.QUEUED, error = null)
            ?: DownloadTask(
                id = id,
                url = url,
                fileName = fileName,
                totalBytes = 0,
                downloadedBytes = 0,
                status = DownloadTask.Status.QUEUED,
            )
        update(task)
        startInternal(id)
    }

    /**
     * 分卷模型下载：按序下载 [chunkUrls] 各卷并拼接为单个 [mergedName] 模型文件落库。
     * 同时若 [tokenizerUrl] 非空，拉取分词器并存为 "{mergedName}.tokenizer.json"（供 ONNX 后端复用）。
     * 用于墨云模型库（单模型以 <10MB 一卷分卷存放）。
     */
    fun enqueueChunks(id: String, chunkUrls: List<String>, mergedName: String, tokenizerUrl: String? = null) {
        if (chunkUrls.isEmpty()) {
            val t = _tasks.value[id]?.copy(status = DownloadTask.Status.FAILED, error = "分卷列表为空")
                ?: DownloadTask(id, "", mergedName, 0, 0, DownloadTask.Status.FAILED, "分卷列表为空")
            update(t)
            return
        }
        update(
            DownloadTask(
                id = id,
                url = chunkUrls.first(),
                fileName = mergedName,
                totalBytes = 0,
                downloadedBytes = 0,
                status = DownloadTask.Status.QUEUED,
            )
        )
        startChunksInternal(id, chunkUrls, mergedName, tokenizerUrl)
    }

    private fun startChunksInternal(id: String, chunkUrls: List<String>, mergedName: String, tokenizerUrl: String?) {
        jobs[id]?.cancel()
        jobs[id] = scope.launch {
            runChunksDownload(id, chunkUrls, mergedName, tokenizerUrl)
        }
    }

    fun pause(id: String) {
        jobs[id]?.cancel()
        _tasks.value[id]?.let {
            update(it.copy(status = DownloadTask.Status.PAUSED))
        }
    }

    fun cancel(id: String) {
        jobs[id]?.cancel()
        _tasks.value[id]?.let { task ->
            val f = modelFile(task.fileName)
            if (f.exists()) f.delete()
            update(task.copy(downloadedBytes = 0, totalBytes = 0, status = DownloadTask.Status.CANCELED))
        }
    }

    /**
     * 完成任务的清理：仅把任务从 UI 流移除，**绝不删除已下载的模型文件**。
     *
     * 下载完成后前台服务必须调用本方法（而不是 [cancel]），否则会误删刚下好的模型，
     * 表现为"能搜索、能下载，但最后没有模型"。
     */
    fun dismissCompleted(id: String) {
        jobs[id]?.cancel()
        jobs.remove(id)
        _tasks.value = _tasks.value - id
    }

    /** 主动删除某个已下载模型文件（公共库 + 旧私有目录统一清理） */
    fun deleteModelFile(fileName: String) {
        DuoModelStore.delete(context, fileName)
        // 同时清理对应任务
        val target = _tasks.value.entries.firstOrNull { it.value.fileName == fileName }?.key
        if (target != null) {
            jobs[target]?.cancel()
            jobs.remove(target)
            _tasks.value = _tasks.value - target
        }
    }

    private fun startInternal(id: String) {
        val task = _tasks.value[id] ?: return
        jobs[id]?.cancel()
        jobs[id] = scope.launch {
            runDownload(task.copy(status = DownloadTask.Status.RUNNING))
        }
    }

    private suspend fun runDownload(task: DownloadTask) {
        val target = modelFile(task.fileName)
        val partFile = File(target.parentFile, "${target.name}.part")
        try {
            var existingBytes = if (partFile.exists()) partFile.length() else 0L
            val builder = Request.Builder().url(task.url).get()
                .header("User-Agent", "EtaDuo/${BuildConfig.VERSION_NAME}")
            if (existingBytes > 0) {
                builder.header("Range", "bytes=$existingBytes-")
            }
            val req = builder.build()
            val resp = client.newCall(req).execute()
            if (!resp.isSuccessful && resp.code != 206) {
                // 403 多见于 HF 门控仓库（如 meta-llama）或热链保护，给用户可执行的提示
                val hint = when (resp.code) {
                    403 -> "（该模型为门控/受限资源，需登录授权；请改用 ModelScope 或墨云模型库下载）"
                    404 -> "（文件不存在或已被移除）"
                    else -> ""
                }
                throw RuntimeException("HTTP ${resp.code}$hint")
            }
            // 200 表示服务端忽略 Range、返回完整内容。此时若 part 已有数据，
            // 继续 seek(existing) 会把完整内容从偏移处写入 → 文件损坏；
            // 必须截断并从 0 重新写。
            val resumeHonored = resp.code == 206
            if (!resumeHonored && existingBytes > 0) {
                existingBytes = 0L
            }
            val total = parseTotal(resp)
            update(task.copy(totalBytes = total, downloadedBytes = existingBytes))
            val raf = RandomAccessFile(partFile, "rw")
            if (existingBytes > 0) {
                raf.seek(existingBytes)
            } else {
                raf.setLength(0)
                raf.seek(0)
            }
            val source = resp.body?.byteStream() ?: error("empty body")
            source.use { input ->
                val buffer = ByteArray(64 * 1024)
                var read: Int
                var written = existingBytes
                while (true) {
                    read = input.read(buffer)
                    if (read <= 0) break
                    raf.write(buffer, 0, read)
                    written += read
                    update(task.copy(downloadedBytes = written, totalBytes = total))
                }
            }
            raf.close()
            // v0.1.5：最终产物优先写入公共模型库（Download/EtaDuo/models，用户可见可用）；
            // 失败回退为旧私有目录，绝不丢模型。.part 临时文件两种路径下都会清理。
            val finalBytes = if (total > 0) total else partFile.length()
            val publicUri = DuoModelStore.insertFromCache(context, partFile, target.name)
            if (publicUri != null) {
                partFile.delete()
                DuoLogger.i("ModelDownload", "下载完成：${target.name}（$finalBytes bytes → ${DuoModelStore.RELATIVE_DIR}）")
            } else {
                if (target.exists()) target.delete()
                val renamed = partFile.renameTo(target)
                if (!renamed) {
                    // 某些设备跨挂载点 rename 会失败，退化为拷贝。
                    partFile.copyTo(target, overwrite = true)
                    partFile.delete()
                }
                DuoLogger.i("ModelDownload", "下载完成（私有目录回退）：${target.name}（${target.length()} bytes）")
            }
            update(task.copy(status = DownloadTask.Status.COMPLETED, downloadedBytes = finalBytes, totalBytes = total))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) {
                // 暂停/取消，不标记失败
                throw e
            }
            Log.w("EtaDuoDownload", "下载失败 ${task.id}", e)
            DuoLogger.e("ModelDownload", "下载失败：${task.fileName} / ${e.message}")
            update(task.copy(status = DownloadTask.Status.FAILED, error = e.message))
        }
    }

    /**
     * 分卷下载主流程：HEAD 估算总大小 → 逐卷 GET 顺序追加到临时合并文件 →
     * 落库为公共模型（{mergedName}）→ 一并下载分词器（{mergedName}.tokenizer.json）。
     */
    private suspend fun runChunksDownload(id: String, chunkUrls: List<String>, mergedName: String, tokenizerUrl: String?) {
        val tmp = File(downloadDir, "$mergedName.chunks.tmp")
        try {
            tmp.delete()
            // 先 HEAD 各卷拿到总大小（失败则 0，UI 显示“大小未知”）
            var total = 0L
            for (u in chunkUrls) {
                runCatching {
                    client.newCall(
                        Request.Builder().url(u).head()
                            .header("User-Agent", "EtaDuo/${BuildConfig.VERSION_NAME}").build()
                    ).execute().use { r ->
                        if (r.isSuccessful) total += r.header("Content-Length")?.toLongOrNull() ?: 0L
                    }
                }
            }
            val running = _tasks.value[id]?.copy(
                status = DownloadTask.Status.RUNNING, totalBytes = total, downloadedBytes = 0
            ) ?: DownloadTask(id, chunkUrls.first(), mergedName, total, 0, DownloadTask.Status.RUNNING)
            update(running)
            var written = 0L
            tmp.outputStream().use { out ->
                for (u in chunkUrls) {
                    val req = Request.Builder().url(u).get()
                        .header("User-Agent", "EtaDuo/${BuildConfig.VERSION_NAME}").build()
                    val resp = client.newCall(req).execute()
                    if (!resp.isSuccessful) {
                        throw RuntimeException("分卷下载失败 HTTP ${resp.code}：${u.substringAfterLast('/')}")
                    }
                    resp.body?.byteStream()?.use { inp ->
                        val buf = ByteArray(64 * 1024)
                        var r: Int
                        while (inp.read(buf).also { r = it } > 0) {
                            out.write(buf, 0, r)
                            written += r
                            update(
                                _tasks.value[id]?.copy(downloadedBytes = written, totalBytes = total)
                                    ?: DownloadTask(id, u, mergedName, total, written, DownloadTask.Status.RUNNING)
                            )
                        }
                    }
                }
            }
            // 分词器（小文件，可选；命名 {mergedName}.tokenizer.json 供 ONNX 后端命中）
            if (!tokenizerUrl.isNullOrBlank()) {
                runCatching {
                    val tkName = "$mergedName.tokenizer.json"
                    val tkReq = Request.Builder().url(tokenizerUrl).get()
                        .header("User-Agent", "EtaDuo/${BuildConfig.VERSION_NAME}").build()
                    client.newCall(tkReq).execute().use { r2 ->
                        if (r2.isSuccessful) {
                            val tkTmp = File(downloadDir, tkName)
                            r2.body?.byteStream()?.use { inp -> tkTmp.outputStream().use { inp.copyTo(it) } }
                            if (DuoModelStore.insertFromCache(context, tkTmp, tkName) == null) {
                                tkTmp.renameTo(File(downloadDir, tkName))
                            } else {
                                tkTmp.delete()
                            }
                        }
                    }
                }.onFailure { DuoLogger.w("ModelDownload", "分词器下载跳过：${it.message}") }
            }
            // 合并模型落库
            val finalBytes = tmp.length()
            val publicUri = DuoModelStore.insertFromCache(context, tmp, mergedName)
            if (publicUri != null) {
                tmp.delete()
                DuoLogger.i("ModelDownload", "分卷合并完成：$mergedName（$finalBytes bytes → ${DuoModelStore.RELATIVE_DIR}）")
            } else {
                val target = modelFile(mergedName)
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                DuoLogger.i("ModelDownload", "分卷合并完成（私有目录回退）：$mergedName（${target.length()} bytes）")
            }
            update(
                _tasks.value[id]?.copy(
                    status = DownloadTask.Status.COMPLETED, downloadedBytes = finalBytes, totalBytes = finalBytes
                ) ?: DownloadTask(id, chunkUrls.first(), mergedName, finalBytes, finalBytes, DownloadTask.Status.COMPLETED)
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w("EtaDuoDownload", "分卷下载失败 $id", e)
            DuoLogger.e("ModelDownload", "分卷下载失败：$mergedName / ${e.message}")
            update(
                _tasks.value[id]?.copy(status = DownloadTask.Status.FAILED, error = e.message)
                    ?: DownloadTask(id, chunkUrls.first(), mergedName, 0, 0, DownloadTask.Status.FAILED, e.message)
            )
            tmp.delete()
        }
    }

    private fun parseTotal(resp: Response): Long {
        val contentRange = resp.header("Content-Range")
        if (!contentRange.isNullOrBlank()) {
            // bytes start-end/total
            val slash = contentRange.lastIndexOf('/')
            if (slash in contentRange.indices && slash + 1 < contentRange.length) {
                val total = contentRange.substring(slash + 1).trim().toLongOrNull()
                if (total != null && total > 0) return total
            }
        }
        val len = resp.body?.contentLength() ?: -1L
        return if (len > 0) len else 0L
    }

    private fun update(task: DownloadTask) {
        _tasks.value = _tasks.value + (task.id to task)
    }

    fun snapshot(): Map<String, DownloadTask> = _tasks.value
}
