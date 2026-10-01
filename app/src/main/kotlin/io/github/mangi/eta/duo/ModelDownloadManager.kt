package io.github.mangi.eta.duo

import android.content.Context
import android.util.Log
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
 * - 下载目标：`getExternalFilesDir("models")/<safeName>`，应用私有外部目录，无需存储权限。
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
            val existingBytes = if (partFile.exists()) partFile.length() else 0L
            val builder = Request.Builder().url(task.url).get()
                .header("User-Agent", "EtaDuo/0.0.2")
            if (existingBytes > 0) {
                builder.header("Range", "bytes=$existingBytes-")
            }
            val req = builder.build()
            val resp = client.newCall(req).execute()
            if (!resp.isSuccessful && resp.code != 206) {
                throw RuntimeException("HTTP ${resp.code}")
            }
            val total = parseTotal(resp, existingBytes)
            update(task.copy(totalBytes = total, downloadedBytes = existingBytes))
            val raf = RandomAccessFile(partFile, "rw")
            raf.seek(existingBytes)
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
            partFile.renameTo(target)
            update(task.copy(status = DownloadTask.Status.COMPLETED, downloadedBytes = target.length()))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) {
                // 暂停/取消，不标记失败
                throw e
            }
            Log.w("EtaDuoDownload", "下载失败 ${task.id}", e)
            update(task.copy(status = DownloadTask.Status.FAILED, error = e.message))
        }
    }

    private fun parseTotal(resp: Response, existing: Long): Long {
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
        return if (len > 0) len + existing else 0L
    }

    private fun update(task: DownloadTask) {
        _tasks.value = _tasks.value + (task.id to task)
    }

    fun snapshot(): Map<String, DownloadTask> = _tasks.value
}
