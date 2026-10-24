package com.spark.noticeflow.sdk.util

import java.util.concurrent.atomic.AtomicLong

/**
 * 速率计：测量事件发生的速率（事件/秒），用于限流观测与负载评估。
 * 基于滑动时间窗口实现，无需协程。
 */
class SdkRateMeter(private val windowMillis: Long = DEFAULT_WINDOW_MILLIS) {

    private val counts = LongArray(2)
    private val windows = LongArray(2)
    private val total = AtomicLong(0)

    @Synchronized
    fun mark(count: Long = 1) {
        val now = System.currentTimeMillis()
        val window = now / windowMillis
        val slot = (window % 2).toInt()
        if (windows[slot] != window) {
            windows[slot] = window
            counts[slot] = 0
        }
        counts[slot] += count
        total.addAndGet(count)
    }

    /** 当前速率（事件/秒，基于最近窗口）。 */
    @Synchronized
    fun ratePerSecond(): Double {
        val now = System.currentTimeMillis()
        val window = now / windowMillis
        val slot = (window % 2).toInt()
        if (windows[slot] != window) return 0.0
        return counts[slot] * 1000.0 / windowMillis
    }

    /** 累计事件数。 */
    fun totalEvents(): Long = total.get()

    @Synchronized
    fun reset() {
        counts[0] = 0
        counts[1] = 0
        windows[0] = 0
        windows[1] = 0
        total.set(0)
    }

    companion object {
        private const val DEFAULT_WINDOW_MILLIS = 1_000L
    }
}
