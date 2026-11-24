package com.dlam.work.log

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** 日志类型（驱动 MyLog 分类筛选与图标）。 */
enum class LogType {
    NOTIFICATION, APP, SYSTEM, BATTERY, NETWORK, SECURITY, OTHER;

    val label: String
        get() = when (this) {
            NOTIFICATION -> "通知"
            APP -> "应用"
            SYSTEM -> "系统"
            BATTERY -> "电量"
            NETWORK -> "网络"
            SECURITY -> "安全"
            OTHER -> "其他"
        }
}

/** 单条日志条目（通知 / 应用事件 / 系统事件 / 电量 / 网络 / 安全）。 */
data class LogEntry(
    val id: String = UUID.randomUUID().toString(),
    val time: Long = System.currentTimeMillis(),
    val type: LogType = LogType.OTHER,
    val source: String = "",
    val title: String = "",
    val detail: String = "",
    val packageName: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("time", time); put("type", type.name)
        put("source", source); put("title", title); put("detail", detail)
        put("packageName", packageName)
    }

    companion object {
        fun fromJson(o: JSONObject) = LogEntry(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            time = o.optLong("time", System.currentTimeMillis()),
            type = runCatching { LogType.valueOf(o.optString("type", "OTHER")) }.getOrDefault(LogType.OTHER),
            source = o.optString("source", ""),
            title = o.optString("title", ""),
            detail = o.optString("detail", ""),
            packageName = o.optString("packageName", ""),
        )
    }

    val timeText: String
        get() = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(time))
}

/**
 * 墨云日志（MyLog）原生存储：文件持久化 + 内存态。
 *
 * - 文件：`context.filesDir/moyunlog/log.txt`（每行一条 JSON，追加写、新在前）；
 * - 内存：[_entries] 保存最新 [MAX_ENTRIES] 条，供 UI 直接观察；
 * - 来源：通知监听、应用安装/卸载、系统广播（电量/屏幕/网络）、安全事件。
 *
 * 完全本地化，不上传任何数据。
 */
object LogRepository {
    private const val MAX_ENTRIES = 2000
    private const val FILE_LIMIT_BYTES = 2_000_000L
    private var file: File? = null
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    fun init(context: Context) {
        if (file != null) return
        file = File(context.filesDir, "moyunlog/log.txt").also { it.parentFile?.mkdirs() }
        load()
    }

    private fun load() {
        val f = file ?: return
        if (!f.exists()) { _entries.value = emptyList(); return }
        runCatching {
            val list = f.readLines()
                .mapNotNull { line -> runCatching { LogEntry.fromJson(JSONObject(line)) }.getOrNull() }
                .reversed() // 最新在前
            _entries.value = list
        }.onFailure { _entries.value = emptyList() }
    }

    fun add(entry: LogEntry) {
        // 统一日志桥：MyLog 的系统事件同时进入墨云统一日志（「日志」页可见）
        runCatching {
            val line = "${entry.title} ${entry.detail}".trim()
            when (entry.type) {
                LogType.SECURITY -> com.moyun.ui.core.log.MoyunLog.w(entry.source, line)
                LogType.NETWORK, LogType.BATTERY ->
                    com.moyun.ui.core.log.MoyunLog.i(entry.source, line)
                else -> com.moyun.ui.core.log.MoyunLog.d(entry.source, line)
            }
        }
        val f = file ?: return
        val current = _entries.value.toMutableList().apply {
            add(0, entry)
            if (size > MAX_ENTRIES) subList(MAX_ENTRIES, size).clear()
        }
        _entries.value = current
        runCatching {
            f.appendText(entry.toJson().toString() + "\n")
            if (f.length() > FILE_LIMIT_BYTES) {
                val lines = f.readLines()
                f.writeText(lines.takeLast(MAX_ENTRIES).joinToString("\n") + "\n")
            }
        }
    }

    fun clear() {
        file?.delete()
        _entries.value = emptyList()
    }

    /** 导出为可读文本（供分享 / 保存）。 */
    fun exportText(): String = buildString {
        append("墨云日志 (MyLog) 导出\n")
        append("导出时间: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())}\n")
        append("共 ${_entries.value.size} 条\n")
        append("${"=".repeat(40)}\n\n")
        _entries.value.forEach { e ->
            append("[${e.timeText}] [${e.type.label}] ${e.source}\n")
            if (e.title.isNotBlank()) append("  ${e.title}\n")
            if (e.detail.isNotBlank()) append("  ${e.detail}\n")
            append("\n")
        }
    }

    /** 按类型统计（用于 MyLog 概览）。 */
    fun countByType(): Map<LogType, Int> =
        _entries.value.groupingBy { it.type }.eachCount()
}
