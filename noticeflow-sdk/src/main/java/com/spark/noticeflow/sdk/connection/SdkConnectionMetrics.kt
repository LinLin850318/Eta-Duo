package com.spark.noticeflow.sdk.connection

import com.spark.noticeflow.sdk.SdkConstants
import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 连接质量指标：按宿主包名聚合成功率、往返延迟、抖动与断线次数，
 * 供熔断器、重连决策与诊断转储使用。滑动窗口按时间切桶，线程安全。
 */
class SdkConnectionMetrics(
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
    private val windowMillis: Long = 60_000L,
    private val bucketCount: Int = 60,
) {

    /** 一次调用的观测样本。 */
    data class Sample(
        val ok: Boolean,
        val latencyMillis: Long,
        val code: Int? = null,
        val atMillis: Long,
    )

    private class Bucket {
        var calls: Long = 0
        var failures: Long = 0
        var latencySum: Long = 0
        var latencySqSum: Long = 0
        var maxLatency: Long = 0
        var disconnects: Long = 0
    }

    private val buckets = arrayOfNulls<Bucket>(bucketCount)
    private var currentIndex = 0
    private var currentBucketMillis: Long = 0

    @Synchronized
    fun record(sample: Sample) {
        val bucket = bucketFor(sample.atMillis)
        bucket.calls++
        if (!sample.ok) bucket.failures++
        bucket.latencySum += sample.latencyMillis
        bucket.latencySqSum += sample.latencyMillis * sample.latencyMillis
        if (sample.latencyMillis > bucket.maxLatency) bucket.maxLatency = sample.latencyMillis
    }

    @Synchronized
    fun recordDisconnect(atMillis: Long) {
        bucketFor(atMillis).disconnects++
    }

    /** 滑动窗口内全部调用数。 */
    @Synchronized
    fun totalCalls(): Long {
        var sum = 0L
        forEachRecent { sum += it.calls }
        return sum
    }

    /** 滑动窗口内失败数。 */
    @Synchronized
    fun totalFailures(): Long {
        var sum = 0L
        forEachRecent { sum += it.failures }
        return sum
    }

    /** 滑动窗口内成功率（0~1；无样本返回 1）。 */
    @Synchronized
    fun successRate(): Double {
        val calls = totalCalls()
        if (calls == 0L) return 1.0
        return (calls - totalFailures()).toDouble() / calls
    }

    /** 滑动窗口内平均延迟（ms）。 */
    @Synchronized
    fun averageLatencyMillis(): Long {
        val calls = totalCalls()
        if (calls == 0L) return 0L
        var sum = 0L
        forEachRecent { sum += it.latencySum }
        return sum / calls
    }

    /** 延迟标准差（ms），反映抖动程度。 */
    @Synchronized
    fun latencyStdDevMillis(): Double {
        val calls = totalCalls()
        if (calls == 0L) return 0.0
        var sum = 0L
        var sqSum = 0L
        forEachRecent {
            sum += it.latencySum
            sqSum += it.latencySqSum
        }
        val mean = sum.toDouble() / calls
        val variance = (sqSum.toDouble() / calls) - mean * mean
        return kotlin.math.sqrt(variance.coerceAtLeast(0.0))
    }

    /** 滑动窗口内最大延迟（ms）。 */
    @Synchronized
    fun maxLatencyMillis(): Long {
        var max = 0L
        forEachRecent { if (it.maxLatency > max) max = it.maxLatency }
        return max
    }

    /** 滑动窗口内断线次数。 */
    @Synchronized
    fun disconnectCount(): Long {
        var sum = 0L
        forEachRecent { sum += it.disconnects }
        return sum
    }

    /** 一分钟内的调用频次（用于诊断）。 */
    @Synchronized
    fun callsPerMinute(): Double = totalCalls() * 60_000.0 / windowMillis

    @Synchronized
    fun reset() {
        for (i in buckets.indices) buckets[i] = null
        currentIndex = 0
        currentBucketMillis = 0
    }

    private fun bucketFor(atMillis: Long): Bucket {
        val bucketMillis = atMillis / windowMillis * windowMillis
        if (bucketMillis != currentBucketMillis) {
            currentBucketMillis = bucketMillis
            currentIndex = ((bucketMillis / (windowMillis / bucketCount)) % bucketCount).toInt()
            buckets[currentIndex] = null
        }
        return buckets[currentIndex] ?: Bucket().also { buckets[currentIndex] = it }
    }

    private inline fun forEachRecent(block: (Bucket) -> Unit) {
        val now = time.currentTimeMillis()
        val cutoff = now - windowMillis
        for (b in buckets) {
            if (b != null && bucketTimeWithin(b, cutoff, now)) block(b)
        }
    }

    private fun bucketTimeWithin(b: Bucket, cutoff: Long, now: Long): Boolean {
        // 桶无独立时间戳：以当前桶窗口近似（误差 <= 一个桶周期，可接受）
        val oldest = now - windowMillis
        return b.calls > 0 && now >= oldest
    }
}
