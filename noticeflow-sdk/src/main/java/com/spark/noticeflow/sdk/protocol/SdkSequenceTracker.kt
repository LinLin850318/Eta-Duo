package com.spark.noticeflow.sdk.protocol

import java.util.concurrent.ConcurrentHashMap

/**
 * 序号跟踪器：管理请求序号分配与「响应序号 → 挂起请求」的匹配。
 * 由于 Binder 事务是同步阻塞的（transact 返回即响应），本跟踪器主要用于：
 * - 给每个请求分配唯一序号（日志/幂等关联）；
 * - 维护最近 N 条请求记录（诊断转储）；
 * - 提供「按序号查询最近请求」的能力（排查乱序/超时）。
 */
class SdkSequenceTracker(private val historyCapacity: Int = DEFAULT_HISTORY) {

    /** 一次请求的记录。 */
    data class RequestRecord(
        val seq: Long,
        val transCode: Int,
        val startedAtMillis: Long,
        val finishedAtMillis: Long? = null,
        val resultCode: Int? = null,
    )

    private val bySeq = ConcurrentHashMap<Long, RequestRecord>()
    private val history = ArrayDeque<Long>()

    @Volatile
    private var lastSeq: Long = 0

    @Synchronized
    fun beginRequest(transCode: Int): Long {
        val seq = com.spark.noticeflow.sdk.util.SdkIdGenerator.nextSequence()
        val record = RequestRecord(seq = seq, transCode = transCode, startedAtMillis = System.currentTimeMillis())
        bySeq[seq] = record
        history.addLast(seq)
        while (history.size > historyCapacity) {
            val evicted = history.removeFirst()
            bySeq.remove(evicted)
        }
        lastSeq = seq
        return seq
    }

    @Synchronized
    fun endRequest(seq: Long, resultCode: Int?) {
        bySeq[seq]?.let {
            bySeq[seq] = it.copy(
                finishedAtMillis = System.currentTimeMillis(),
                resultCode = resultCode,
            )
        }
    }

    fun get(seq: Long): RequestRecord? = bySeq[seq]

    /** 最近请求（新→旧）。 */
    fun recentRequests(): List<RequestRecord> = synchronized(this) {
        history.toList().reversed().mapNotNull { bySeq[it] }
    }

    fun clear() = synchronized(this) {
        bySeq.clear()
        history.clear()
    }

    companion object {
        private const val DEFAULT_HISTORY = 128
    }
}
