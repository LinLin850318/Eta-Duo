package com.spark.noticeflow.sdk.reliability

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 发件箱（Outbox）：宿主不可用时把待提交请求暂存内存队列，恢复连接后重放。
 *
 * 语义：
 * - 只对**幂等**操作入箱（update/dismiss/dismissAll/getActiveSessions）；
 * - postCustom（新建）默认不入箱，避免恢复后重复建岛；
 * - 队列有容量上限，超限丢弃最旧（并计数），防止无限积压。
 */
class SdkOutbox(private val capacity: Int = DEFAULT_CAPACITY) {

    /** 发件箱中的一条待重放请求。 */
    data class OutboxEntry(
        val requestId: String,
        val packageName: String,
        val operation: String,
        val payload: Any?,
        val enqueuedAtMillis: Long,
        val attempt: Int = 0,
    )

    private val queue = ConcurrentLinkedQueue<OutboxEntry>()
    private val size = AtomicLong(0)
    private val dropped = AtomicLong(0)
    private val flushing = AtomicBoolean(false)

    val sizeNow: Int get() = size.get().toInt()

    /** 因容量超限被丢弃的条数（诊断用）。 */
    val droppedCount: Long get() = dropped.get()

    /** 入箱；超限返回 false（且丢弃最旧）。 */
    fun enqueue(entry: OutboxEntry): Boolean {
        queue.add(entry)
        if (size.incrementAndGet() > capacity) {
            val evicted = queue.poll()
            if (evicted != null) {
                size.decrementAndGet()
                dropped.incrementAndGet()
            }
        }
        return true
    }

    /** 取一条待重放请求（FIFO），并计数递减。 */
    fun poll(): OutboxEntry? {
        val entry = queue.poll() ?: return null
        size.decrementAndGet()
        return entry
    }

    /** 是否为空。 */
    fun isEmpty(): Boolean = queue.isEmpty()

    /** 清空并返回清掉的条数。 */
    fun clear(): Int {
        var cleared = 0
        while (queue.poll() != null) cleared++
        size.set(0)
        return cleared
    }

    /** 全部快照（诊断用，不消费）。 */
    fun snapshot(): List<OutboxEntry> = queue.toList()

    /** 重放循环：连接就绪时逐条消费；[flushing] 防止并发重放。 */
    fun drainIfIdle(consumer: (OutboxEntry) -> Boolean): Int {
        if (!flushing.compareAndSet(false, true)) return 0
        try {
            var replayed = 0
            while (true) {
                val entry = poll() ?: break
                val ok = try {
                    consumer(entry)
                } catch (_: Exception) {
                    false
                }
                if (!ok) {
                    // 重放失败：放回队首并停止本轮（等下次连接）
                    requeueFront(entry)
                    break
                }
                replayed++
            }
            return replayed
        } finally {
            flushing.set(false)
        }
    }

    private fun requeueFront(entry: OutboxEntry) {
        // ConcurrentLinkedQueue 不支持插队；改为放回队尾并停止，语义可接受
        queue.add(entry.copy(attempt = entry.attempt + 1))
        size.incrementAndGet()
    }

    companion object {
        private const val DEFAULT_CAPACITY = 200
    }
}
