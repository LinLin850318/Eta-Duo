package com.spark.noticeflow.sdk.observability

import com.spark.noticeflow.sdk.util.SdkIdGenerator

/**
 * 调用链追踪：为每次 SDK 调用生成 traceId + span 记录，支持
 * 跨组件（bind → negotiate → submit → result）串联与问题定位。
 *
 * 日志输出样例：
 * `[trace=abc123] BIND start host=com.spark.noticeflow`
 * `[trace=abc123] POST_CUSTOM ok session=sdk-1 latency=12ms`
 */
class SdkTrace {

    data class Span(
        val traceId: String,
        val step: String,
        val atMillis: Long,
        val detail: String,
    )

    private val spans = ArrayDeque<Span>()
    private val maxSpans = 512

    /** 开启一条新调用链。 */
    fun begin(): String {
        val traceId = SdkIdGenerator.fingerprint("trace", SdkIdGenerator.nextRequestId())
        synchronized(this) { spans.add(Span(traceId, "begin", System.currentTimeMillis(), "trace started")) }
        return traceId
    }

    /** 记录一个步骤。 */
    fun step(traceId: String, step: String, detail: String = "") {
        synchronized(this) {
            spans.add(Span(traceId, step, System.currentTimeMillis(), detail))
            while (spans.size > maxSpans) spans.removeFirst()
        }
    }

    /** 按 traceId 取全部 span（诊断用）。 */
    fun spansOf(traceId: String): List<Span> = synchronized(this) {
        spans.filter { it.traceId == traceId }
    }

    /** 最近全部 span（诊断转储用）。 */
    fun allSpans(): List<Span> = synchronized(this) { spans.toList() }

    fun clear() = synchronized(this) { spans.clear() }

    /** 便捷：格式化一行日志。 */
    fun format(traceId: String, message: String): String = "[trace=$traceId] $message"
}
