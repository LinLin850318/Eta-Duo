package com.spark.noticeflow.sdk.observability

import com.spark.noticeflow.sdk.util.SdkJson

/**
 * 指标导出器：把 [SdkMetricsRegistry] 的快照定期/手动导出为 JSON 字符串，
 * 供日志落盘或管理页展示。支持导出时间戳与导出次数统计。
 */
class SdkMetricsExporter(private val registry: SdkMetricsRegistry) {

    private var exportCount = 0L

    /** 导出为 JSON 文本。 */
    fun exportJson(): String {
        exportCount++
        val body = linkedMapOf<String, Any?>(
            "exportCount" to exportCount,
            "exportedAtMillis" to System.currentTimeMillis(),
            "metrics" to registry.snapshot(),
        )
        return SdkJson.encode(body)
    }

    /** 导出为可读文本（日志友好）。 */
    fun exportText(): String {
        val sb = StringBuilder()
        sb.append("SDK metrics export #$exportCount @ ${System.currentTimeMillis()}\n")
        registry.snapshot().forEach { (k, v) -> sb.append("  $k = $v\n") }
        return sb.toString().trimEnd()
    }

    val exports: Long get() = exportCount
}
