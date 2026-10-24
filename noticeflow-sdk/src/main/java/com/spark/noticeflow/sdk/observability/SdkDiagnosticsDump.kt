package com.spark.noticeflow.sdk.observability

import com.spark.noticeflow.sdk.util.SdkJson
import com.spark.noticeflow.sdk.util.SdkRingBuffer

/**
 * 诊断转储器：把 SDK 内部状态（指标、最近事件、连接状态、会话概览）汇总为
 * 结构化 JSON 文本，供 SDK 管理页/调试工具直接展示。
 */
class SdkDiagnosticsDump(
    private val eventBuffer: SdkRingBuffer<String> = SdkRingBuffer(200),
) {

    /** 记录一条诊断事件（环形缓冲，自动淘汰最旧）。 */
    fun recordEvent(event: String) {
        eventBuffer.add(event)
    }

    /** 生成完整诊断转储。 */
    fun dump(
        metrics: Map<String, Long> = emptyMap(),
        connections: List<Pair<String, String>> = emptyList(),
        sessions: List<Pair<String, String>> = emptyList(),
        extra: Map<String, Any?> = emptyMap(),
    ): String {
        val body = linkedMapOf<String, Any?>(
            "generatedAtMillis" to System.currentTimeMillis(),
            "metrics" to metrics,
            "connections" to connections.map { (k, v) -> linkedMapOf("host" to k, "state" to v) },
            "sessions" to sessions.map { (k, v) -> linkedMapOf("sessionId" to k, "state" to v) },
            "recentEvents" to eventBuffer.snapshot(),
            "extra" to extra,
        )
        return SdkJson.encode(body)
    }

    /** 便捷：单段转储（无状态输入时）。 */
    fun dumpPlain(extra: Map<String, Any?> = emptyMap()): String =
        dump(extra = extra)

    fun recentEvents(): List<String> = eventBuffer.snapshot()

    fun clearEvents() = eventBuffer.clear()
}
