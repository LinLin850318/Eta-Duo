package com.spark.noticeflow.sdk.util

/**
 * 时钟抽象：让依赖当前时间的逻辑（退避、熔断窗口、限流补充、指标聚合）
 * 可在单元测试中注入可控时钟，避免真实 sleep。
 */
interface SdkTimeProvider {
    /** 当前墙钟时间（epoch millis）。 */
    fun currentTimeMillis(): Long

    /** 当前单调时钟（纳秒，用于间隔测量，不受系统改时间影响）。 */
    fun monotonicNanos(): Long = System.nanoTime()

    companion object {
        /** 默认实现：直接透传系统时钟。 */
        val SYSTEM: SdkTimeProvider = object : SdkTimeProvider {
            override fun currentTimeMillis(): Long = System.currentTimeMillis()
            override fun monotonicNanos(): Long = System.nanoTime()
        }
    }
}

/** 便捷函数：以毫秒为单位的单调时钟差值。 */
fun SdkTimeProvider.elapsedMillis(sinceNanos: Long): Long =
    (monotonicNanos() - sinceNanos) / 1_000_000L
