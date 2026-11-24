package com.moyun.ui.core.log

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 墨云统一日志（轻量）
 *
 * - 内存环形缓冲（最近 [MAX_MEMORY] 条）供「日志」页实时渲染；
 * - 落盘到 `filesDir/logs/moyun-YYYYMMDD.log`（自带滚动，保留 7 天）；
 * - 安装全局未捕获异常处理器，崩溃前一天的最后现场也能导出；
 * - 不依赖第三方库，R8 下无需额外 keep 规则。
 */
object MoyunLog {

    enum class Level { DEBUG, INFO, WARN, ERROR, CRASH }

    data class Entry(
        val time: Long,
        val level: Level,
        val tag: String,
        val message: String
    )

    private const val MAX_MEMORY = 800
    private const val RETENTION_DAYS = 7

    private val buffer = CopyOnWriteArrayList<Entry>()
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())

    val entries: StateFlow<List<Entry>> = _entries

    private var appTag: String = "MoYun"
    private var logDir: File? = null
    private var installed = false

    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
    private val fileFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
    private val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())

    fun init(context: Context, tag: String = "MoYun") {
        appTag = tag
        val dir = File(context.filesDir, "logs")
        if (!dir.exists()) dir.mkdirs()
        logDir = dir
        pruneOld(dir)
        if (!installed) {
            installed = true
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    val sw = StringWriter()
                    throwable.printStackTrace(PrintWriter(sw))
                    append(Level.CRASH, "Crash", "线程 ${thread.name} 崩溃：\n${sw}")
                }
                previous?.uncaughtException(thread, throwable)
            }
        }
        i("MoyunLog", "日志系统就绪，目录 ${dir.absolutePath}")
    }

    fun d(tag: String, msg: String) = append(Level.DEBUG, tag, msg)

    fun i(tag: String, msg: String) = append(Level.INFO, tag, msg)

    fun w(tag: String, msg: String) = append(Level.WARN, tag, msg)

    fun e(tag: String, msg: String, tr: Throwable? = null) {
        val text = if (tr == null) msg else buildString {
            append(msg).append('\n')
            val sw = StringWriter()
            tr.printStackTrace(PrintWriter(sw))
            append(sw.toString())
        }
        append(Level.ERROR, tag, text)
    }

    private fun append(level: Level, tag: String, msg: String) {
        val entry = Entry(System.currentTimeMillis(), level, tag, msg)
        buffer.add(entry)
        while (buffer.size > MAX_MEMORY) buffer.removeAt(0)
        _entries.value = buffer.toList()

        when (level) {
            Level.DEBUG -> Log.d(tag, msg)
            Level.INFO -> Log.i(tag, msg)
            Level.WARN -> Log.w(tag, msg)
            Level.ERROR -> Log.e(tag, msg)
            Level.CRASH -> Log.e(tag, msg)
        }
        write(entry)
    }

    private fun write(entry: Entry) {
        val dir = logDir ?: return
        runCatching {
            val file = File(dir, "moyun-${dayFmt.format(Date(entry.time))}.log")
            file.appendText(
                "${fileFmt.format(Date(entry.time))} [${entry.level.name.first()}] " +
                    "${entry.tag}: ${entry.message}\n",
                Charsets.UTF_8
            )
        }
    }

    fun clear() {
        buffer.clear()
        _entries.value = emptyList()
        logDir?.listFiles()?.forEach { it.delete() }
        i("MoyunLog", "日志已清空")
    }

    /** 导出全部日志为单个文本，供「分享日志」使用。 */
    fun export(): String = buildString {
        appendLine("== $appTag 日志导出 ${fileFmt.format(Date())} ==")
        logDir?.listFiles()?.sortedBy { it.name }?.forEach { f ->
            appendLine("---- ${f.name} ----")
            appendLine(runCatching { f.readText() }.getOrDefault("<读取失败>"))
        }
    }

    private fun pruneOld(dir: File) {
        runCatching {
            val cutoff = System.currentTimeMillis() - RETENTION_DAYS * 24L * 3600 * 1000
            dir.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
        }
    }
}
