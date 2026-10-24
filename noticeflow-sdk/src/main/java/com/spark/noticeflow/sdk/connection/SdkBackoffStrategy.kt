package com.spark.noticeflow.sdk.connection

import kotlin.random.Random

/**
 * 退避策略族：为重连与重试提供不同节奏的等待时间。
 *
 * - [FixedBackoff]：固定间隔（如心跳后的快速重试）；
 * - [ExponentialBackoff]：指数退避（base * 2^n），带上限，适合自动重连；
 * - [JitteredBackoff]：指数退避 + 随机抖动（±[jitterRatio]），防止多个客户端同时重试造成雪崩；
 * - [LinearBackoff]：线性递增。
 */
sealed class SdkBackoffStrategy {

    abstract fun nextDelayMillis(attempt: Int): Long

    /** 固定间隔。 */
    class FixedBackoff(private val intervalMillis: Long) : SdkBackoffStrategy() {
        init {
            require(intervalMillis >= 0) { "intervalMillis must be >= 0" }
        }

        override fun nextDelayMillis(attempt: Int): Long = intervalMillis
    }

    /** 指数退避：`base * 2^attempt`，封顶 [maxDelayMillis]。 */
    class ExponentialBackoff(
        private val baseDelayMillis: Long,
        private val maxDelayMillis: Long,
    ) : SdkBackoffStrategy() {

        init {
            require(baseDelayMillis > 0) { "baseDelayMillis must be > 0" }
            require(maxDelayMillis >= baseDelayMillis) { "maxDelayMillis must be >= baseDelayMillis" }
        }

        override fun nextDelayMillis(attempt: Int): Long {
            val exponent = attempt.coerceAtMost(16)
            val value = baseDelayMillis * (1L shl exponent)
            return value.coerceAtMost(maxDelayMillis)
        }
    }

    /** 指数退避 + 全抖（随机取 [0, 计算值]），抗惊群。 */
    class JitteredBackoff(
        private val baseDelayMillis: Long,
        private val maxDelayMillis: Long,
        private val random: Random = Random.Default,
    ) : SdkBackoffStrategy() {

        init {
            require(baseDelayMillis > 0) { "baseDelayMillis must be > 0" }
            require(maxDelayMillis >= baseDelayMillis) { "maxDelayMillis must be >= baseDelayMillis" }
        }

        override fun nextDelayMillis(attempt: Int): Long {
            val exponent = attempt.coerceAtMost(16)
            val upper = (baseDelayMillis * (1L shl exponent)).coerceAtMost(maxDelayMillis)
            return if (upper <= 1) 0 else random.nextLong(upper)
        }
    }

    /** 线性递增：`base * (attempt + 1)`，封顶 [maxDelayMillis]。 */
    class LinearBackoff(
        private val baseDelayMillis: Long,
        private val maxDelayMillis: Long,
    ) : SdkBackoffStrategy() {

        init {
            require(baseDelayMillis > 0) { "baseDelayMillis must be > 0" }
        }

        override fun nextDelayMillis(attempt: Int): Long =
            (baseDelayMillis * (attempt + 1)).coerceAtMost(maxDelayMillis)
    }

    companion object {
        /** 客户端默认重连退避：指数 + 上限。 */
        fun defaultReconnect(): ExponentialBackoff =
            ExponentialBackoff(baseDelayMillis = 1_000L, maxDelayMillis = 30_000L)

        /** 客户端默认重试退避：抖动指数，抗雪崩。 */
        fun defaultRetry(): JitteredBackoff =
            JitteredBackoff(baseDelayMillis = 500L, maxDelayMillis = 8_000L)
    }
}
