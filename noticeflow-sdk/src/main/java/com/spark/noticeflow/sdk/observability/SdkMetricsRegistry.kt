package com.spark.noticeflow.sdk.observability

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 指标注册表：SDK 内部计数型/计量型指标的统一登记与读取。
 *
 * - 计数（Counter）：调用次数、失败次数、重试次数；
 * - 计量（Gauge）：当前活跃会话数、队列长度；
 * - 直方图（简化为最近值窗口）：延迟毫秒的最近值/最大/均值。
 */
class SdkMetricsRegistry {

    private val counters = ConcurrentHashMap<String, AtomicLong>()
    private val gauges = ConcurrentHashMap<String, AtomicLong>()
    private val latest = ConcurrentHashMap<String, AtomicLong>()

    fun increment(name: String, delta: Long = 1L) {
        counters.computeIfAbsent(name) { AtomicLong(0) }.addAndGet(delta)
    }

    fun setGauge(name: String, value: Long) {
        gauges.computeIfAbsent(name) { AtomicLong(0) }.set(value)
    }

    fun recordLatest(name: String, value: Long) {
        latest.computeIfAbsent(name) { AtomicLong(0) }.set(value)
        // 同时维护最大值
        val maxName = "$name.max"
        latest.computeIfAbsent(maxName) { AtomicLong(0) }.let {
            var current = it.get()
            while (value > current && !it.compareAndSet(current, value)) {
                current = it.get()
            }
        }
    }

    fun counter(name: String): Long = counters[name]?.get() ?: 0L

    fun gauge(name: String): Long = gauges[name]?.get() ?: 0L

    fun latest(name: String): Long = latest[name]?.get() ?: 0L

    /** 快照：全部指标（诊断/导出用）。 */
    fun snapshot(): Map<String, Long> {
        val result = LinkedHashMap<String, Long>()
        counters.forEach { (k, v) -> result["counter.$k"] = v.get() }
        gauges.forEach { (k, v) -> result["gauge.$k"] = v.get() }
        latest.forEach { (k, v) -> result["latest.$k"] = v.get() }
        return result
    }

    fun reset() {
        counters.clear()
        gauges.clear()
        latest.clear()
    }

    companion object {
        // 常用指标名
        const val CALLS_TOTAL = "calls.total"
        const val CALLS_FAILED = "calls.failed"
        const val CALLS_RETRIED = "calls.retried"
        const val BINDS_TOTAL = "binds.total"
        const val BINDS_FAILED = "binds.failed"
        const val SESSIONS_ACTIVE = "sessions.active"
        const val OUTBOX_SIZE = "outbox.size"
        const val LATENCY_MS = "latency.ms"
        const val RATE_LIMITED = "rate.limited"
        const val QUOTA_REJECTED = "quota.rejected"
    }
}
