package com.spark.noticeflow.sdk.observability

/**
 * 延迟直方图：按指数分桶统计调用延迟，提供 P50/P95/P99 等分位数。
 * 桶边界：1ms, 2, 4, 8, ..., 4096ms（指数桶，共 13 桶）+ 溢出桶。
 */
class SdkLatencyHistogram {

    companion object {
        /** 桶边界（毫秒）：1,2,4,...,4096，索引 0..12；索引 13 为溢出桶。 */
        private val BUCKET_BOUNDS = longArrayOf(
            1, 2, 4, 8, 16, 32, 64, 128, 256, 512, 1024, 2048, 4096,
        )
        const val OVERFLOW_BUCKET = 13
        const val BUCKET_COUNT = 14
    }

    private val counts = LongArray(BUCKET_COUNT)
    private var total = 0L
    private var sumMillis = 0L

    @Synchronized
    fun record(latencyMillis: Long) {
        val index = bucketIndex(latencyMillis)
        counts[index]++
        total++
        sumMillis += latencyMillis
    }

    /** 样本数。 */
    @Synchronized
    fun count(): Long = total

    /** 平均延迟（ms）。 */
    @Synchronized
    fun averageMillis(): Double = if (total == 0L) 0.0 else sumMillis.toDouble() / total

    /** 分位数（0.5=P50, 0.95=P95）。返回毫秒；无样本返回 0。 */
    @Synchronized
    fun percentile(quantile: Double): Long {
        if (total == 0L) return 0L
        val rank = (total * quantile).toLong().coerceAtLeast(1)
        var acc = 0L
        for (i in counts.indices) {
            acc += counts[i]
            if (acc >= rank) {
                return if (i == OVERFLOW_BUCKET) {
                    // 溢出桶：返回边界上限的近似值
                    8192L
                } else {
                    BUCKET_BOUNDS[i]
                }
            }
        }
        return 0L
    }

    fun p50(): Long = percentile(0.50)
    fun p95(): Long = percentile(0.95)
    fun p99(): Long = percentile(0.99)

    /** 桶分布快照（诊断用）：桶上限 → 计数。 */
    @Synchronized
    fun snapshot(): Map<String, Long> {
        val result = LinkedHashMap<String, Long>()
        for (i in 0 until BUCKET_COUNT) {
            val key = if (i == OVERFLOW_BUCKET) ">4096ms" else "<=${BUCKET_BOUNDS[i]}ms"
            result[key] = counts[i]
        }
        return result
    }

    @Synchronized
    fun reset() {
        for (i in counts.indices) counts[i] = 0
        total = 0
        sumMillis = 0
    }

    private fun bucketIndex(latencyMillis: Long): Int {
        if (latencyMillis <= 0) return 0
        for (i in BUCKET_BOUNDS.indices) {
            if (latencyMillis <= BUCKET_BOUNDS[i]) return i
        }
        return OVERFLOW_BUCKET
    }
}
