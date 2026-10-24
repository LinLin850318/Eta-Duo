package com.spark.noticeflow.sdk.util

/**
 * 滑动窗口计数器：统计最近窗口内的事件次数（如错误数、调用数）。
 * 用于限流与熔断决策的底层计数（与时间桶实现，无锁开销高时用同步保护）。
 */
class SdkSlidingWindow(
    private val windowMillis: Long = DEFAULT_WINDOW_MILLIS,
    private val bucketCount: Int = DEFAULT_BUCKET_COUNT,
) {

    private val buckets = LongArray(bucketCount)
    private val bucketStart = LongArray(bucketCount)

    /** 记录一个事件，返回窗口内总数。 */
    @Synchronized
    fun add(count: Long = 1L): Long {
        val now = System.currentTimeMillis()
        val bucketSize = windowMillis / bucketCount
        val bucket = ((now / bucketSize) % bucketCount).toInt()
        val start = bucket * bucketSize
        if (bucketStart[bucket] != start) {
            bucketStart[bucket] = start
            buckets[bucket] = 0
        }
        buckets[bucket] += count
        return total(now)
    }

    /** 窗口内事件总数。 */
    @Synchronized
    fun total(): Long = total(System.currentTimeMillis())

    @Synchronized
    fun reset() {
        for (i in buckets.indices) {
            buckets[i] = 0
            bucketStart[i] = 0
        }
    }

    private fun total(now: Long): Long {
        val cutoff = now - windowMillis
        var sum = 0L
        for (i in buckets.indices) {
            if (bucketStart[i] >= cutoff) sum += buckets[i]
        }
        return sum
    }

    companion object {
        private const val DEFAULT_WINDOW_MILLIS = 60_000L
        private const val DEFAULT_BUCKET_COUNT = 60
    }
}
