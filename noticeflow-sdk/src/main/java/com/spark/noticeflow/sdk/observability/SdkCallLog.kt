package com.spark.noticeflow.sdk.observability

import com.spark.noticeflow.sdk.util.SdkRingBuffer

/**
 * 调用日志：记录最近 N 次 SDK 调用的结构化日志（时间/操作/会话/结果/耗时），
 * 供 SDK 管理页的"最近调用"列表展示与问题排查。
 */
class SdkCallLog(private val capacity: Int = DEFAULT_CAPACITY) {

    /** 一条调用记录。 */
    data class CallEntry(
        val atMillis: Long,
        val operation: String,
        val sessionId: String,
        val code: Int,
        val success: Boolean,
        val latencyMillis: Long,
        val detail: String = "",
    )

    private val buffer = SdkRingBuffer<CallEntry>(capacity)

    fun record(
        operation: String,
        sessionId: String,
        code: Int,
        success: Boolean,
        latencyMillis: Long,
        detail: String = "",
    ) {
        buffer.add(CallEntry(System.currentTimeMillis(), operation, sessionId, code, success, latencyMillis, detail))
    }

    /** 最近调用（新→旧）。 */
    fun recent(): List<CallEntry> = buffer.snapshot().reversed()

    /** 最近失败调用（新→旧）。 */
    fun recentFailures(limit: Int = 10): List<CallEntry> =
        buffer.snapshot().filter { !it.success }.reversed().take(limit)

    /** 成功率（缓冲窗口内）。 */
    fun successRate(): Double {
        val entries = buffer.snapshot()
        if (entries.isEmpty()) return 1.0
        val ok = entries.count { it.success }
        return ok.toDouble() / entries.size
    }

    fun clear() = buffer.clear()

    val size: Int get() = buffer.count()

    companion object {
        private const val DEFAULT_CAPACITY = 100
    }
}
