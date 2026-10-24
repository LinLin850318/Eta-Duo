package com.spark.noticeflow.sdk.reliability

import com.spark.noticeflow.sdk.util.SdkIdGenerator
import java.util.concurrent.ConcurrentHashMap

/**
 * 幂等存储：按请求指纹去重，保证同一逻辑请求（含重试）只向宿主提交一次。
 *
 * 指纹由调用方传入（如 sessionId+operation 的哈希，或显式 requestId）；
 * 条目在 [ttlMillis] 后自动过期，避免内存无限增长。
 */
class SdkIdempotencyStore(
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
) {

    private class Entry(@Volatile var fingerprint: String, @Volatile var atMillis: Long)

    private val entries = ConcurrentHashMap<String, Entry>()

    /**
     * 尝试登记一个指纹；返回 true 表示「首次出现，允许执行」，
     * false 表示「重复请求，应跳过执行直接返回已有结果语义」。
     */
    fun tryAcquire(fingerprint: String): Boolean {
        val now = System.currentTimeMillis()
        prune(now)
        val prev = entries.putIfAbsent(fingerprint, Entry(fingerprint, now))
        return prev == null
    }

    /** 完成（无论成败）后释放指纹，允许后续再次提交（如用户主动重发）。 */
    fun release(fingerprint: String) {
        entries.remove(fingerprint)
    }

    /** 是否仍处于幂等窗口内。 */
    fun isPending(fingerprint: String): Boolean {
        val entry = entries[fingerprint] ?: return false
        return System.currentTimeMillis() - entry.atMillis < ttlMillis
    }

    /** 当前登记数（诊断用）。 */
    fun pendingCount(): Int = entries.size

    fun clear() = entries.clear()

    private fun prune(now: Long) {
        entries.entries.removeIf { (_, e) -> now - e.atMillis >= ttlMillis }
    }

    companion object {
        /** 默认幂等窗口：10 分钟（覆盖重试与批量重放场景）。 */
        const val DEFAULT_TTL_MILLIS = 10 * 60 * 1000L

        /** 便捷：为一次提交生成幂等指纹。 */
        fun fingerprintFor(sessionId: String, operation: String): String =
            SdkIdGenerator.fingerprint(sessionId, operation)
    }
}
