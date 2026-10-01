package io.github.mangi.eta.duo

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Eta Duo · 应用内日志系统（对齐 MoYunLog / 墨云天气 日志体验）。
 *
 * - 内存环形缓冲 + 节流批量发布（RENDER_INTERVAL_MS，同 MoYunLog）；
 * - 文件落盘 filesDir/logs/duo_*.log，4MB 分段、最多保留 12 段（同 MoYunLog LogFileStore）；
 * - 支持导出为文本（剪贴板/分享）。
 *
 * 采集层不依赖 Shizuku/Root：记录应用自身运行日志（下载/通知/更新/网页直聊等），
 * 同时以 Timer 挂接主线程未捕获异常，崩溃写入独立崩溃段。
 */
object DuoLogger {

    enum class Level(val tag: String) { DEBUG("D"), INFO("I"), WARN("W"), ERROR("E") }

    data class LogEntry(
        val time: Long = System.currentTimeMillis(),
        val level: Level = Level.INFO,
        val tag: String,
        val message: String,
    ) {
        fun format(): String =
            "$timeFmt ${level.tag}/$tag: $message"

        private val timeFmt: String
            get() = tsFormat.get().format(Date(time))
    }

    private const val MAX_MEMORY_ENTRIES = 600
    private const val RENDER_INTERVAL_MS = 120L          // 同 MoYunLog RENDER_INTERVAL_MS
    private const val MAX_FILE_BYTES = 4L * 1024 * 1024  // 4MB 分段
    private const val MAX_SEGMENTS = 12

    private val tsFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = Channel<LogEntry>(capacity = 512, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries

    @Volatile private var logDir: File? = null
    @Volatile private var started = false

    fun init(context: Context) {
        if (started) return
        started = true
        logDir = File(context.applicationContext.filesDir, "logs").apply { mkdirs() }
        scope.launch { writerLoop() }
        // 未捕获异常记录（崩溃段）
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { logBlocking("Crash", Level.ERROR, "未捕获异常 @${t.name}: ${e.stackTraceToString().take(4000)}") }
            previous?.uncaughtException(t, e)
        }
        log("DuoLogger", Level.INFO, "日志系统已启动（文件目录：${logDir?.absolutePath}）")
    }

    fun log(tag: String, level: Level = Level.INFO, message: String) {
        if (!DuoPrefs.state.value.logEnabled) return
        val entry = LogEntry(tag = tag, level = level, message = message)
        pending.trySend(entry)
    }

    fun d(tag: String, message: String) = log(tag, Level.DEBUG, message)
    fun i(tag: String, message: String) = log(tag, Level.INFO, message)
    fun w(tag: String, message: String) = log(tag, Level.WARN, message)
    fun e(tag: String, message: String) = log(tag, Level.ERROR, message)

    /** 同步写入（仅崩溃路径使用） */
    private fun logBlocking(tag: String, level: Level, message: String) {
        val entry = LogEntry(tag = tag, level = level, message = message)
        appendToMemory(entry)
        appendToFile(entry)
    }

    private suspend fun writerLoop() {
        val batch = ArrayList<LogEntry>(32)
        for (entry in pending) {
            batch.clear()
            batch.add(entry)
            // 短窗口聚批（节流，同 MoYunLog 思路）
            val deadline = System.currentTimeMillis() + RENDER_INTERVAL_MS
            while (System.currentTimeMillis() < deadline) {
                batch.add(pending.tryReceive().getOrNull() ?: break)
            }
            batch.forEach { appendToMemory(it) }
            batch.forEach { appendToFile(it) }
        }
    }

    private fun appendToMemory(entry: LogEntry) {
        val current = _entries.value.toMutableList()
        current.add(entry)
        if (current.size > MAX_MEMORY_ENTRIES) {
            current.subList(0, current.size - MAX_MEMORY_ENTRIES).clear()
        }
        _entries.value = current
    }

    private fun appendToFile(entry: LogEntry) {
        val dir = logDir ?: return
        runCatching {
            val file = File(dir, "duo_${SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())}.log")
            if (file.length() > MAX_FILE_BYTES) rotate(dir)
            file.appendText("[${entry.format()}]\n")
        }
    }

    private fun rotate(dir: File) {
        runCatching {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val current = File(dir, "duo_${SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())}.log")
            if (current.exists()) current.renameTo(File(dir, "duo_${stamp}.log"))
            val segments = dir.listFiles { f -> f.name.startsWith("duo_") }?.sortedByDescending { it.name } ?: return
            segments.drop(MAX_SEGMENTS).forEach { it.delete() }
        }
    }

    /** 导出全部日志为文本（供分享/剪贴板） */
    suspend fun exportText(limit: Int = 500): String = withContext(Dispatchers.IO) {
        _entries.value.takeLast(limit).joinToString("\n") { it.format() }
    }

    /** 读取今日日志文件全文（若存在） */
    suspend fun readTodayFile(): String? = withContext(Dispatchers.IO) {
        val dir = logDir ?: return@withContext null
        val file = File(dir, "duo_${SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())}.log")
        if (file.exists()) file.readText().takeLast(200_000) else null
    }

    fun logDirPath(): String = logDir?.absolutePath.orEmpty()
}
