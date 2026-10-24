package com.spark.noticeflow.sdk

/**
 * 客户端侧令牌桶限流器：在发起 IPC 前本地限流，避免瞬间打爆宿主（宿主侧还有独立限流）。
 *
 * 令牌桶算法：
 * - 桶容量 [capacity]：允许的最大突发请求数；
 * - 补充速率 [refillPerMinute]：每分钟补充令牌数；
 * - [tryAcquire] 有令牌则消耗 1 并返回 true，否则返回 false（调用方可直接返回
 *   CODE_ERROR_RATE_LIMITED，无需走 IPC）。
 *
 * 纯 JVM 逻辑（无 Android 依赖），可在单元测试中直接验证。
 */
class SdkRateLimiter(
    private val capacity: Int = SdkConstants.DEFAULT_RATE_LIMIT_CAPACITY,
    private val refillPerMinute: Int = SdkConstants.DEFAULT_RATE_LIMIT_PER_MINUTE,
) {

    init {
        require(capacity >= 0) { "capacity must be >= 0" }
        require(refillPerMinute >= 0) { "refillPerMinute must be >= 0" }
    }

    /** 是否启用限流（capacity>0 且 refillPerMinute>0）。 */
    val enabled: Boolean get() = capacity > 0 && refillPerMinute > 0

    @Volatile
    private var tokens: Double = capacity.toDouble()

    @Volatile
    private var lastRefillMillis: Long = System.nanoTime() / 1_000_000L

    /** 当前可用令牌数（诊断用）。 */
    val availableTokens: Double get() = refill()

    /** 尝试获取一个令牌；成功返回 true。 */
    fun tryAcquire(): Boolean {
        if (!enabled) return true
        synchronized(this) {
            val current = refill()
            if (current >= 1.0) {
                tokens = current - 1.0
                return true
            }
            return false
        }
    }

    /**
     * 尝试获取 [n] 个令牌（用于批量接口）；不足则返回 false 且不消耗。
     */
    fun tryAcquire(n: Int): Boolean {
        if (!enabled) return true
        if (n <= 0) return true
        synchronized(this) {
            val current = refill()
            if (current >= n) {
                tokens = current - n
                return true
            }
            return false
        }
    }

    /** 重置（切换宿主/重新绑定时可调用）。 */
    fun reset() {
        synchronized(this) {
            tokens = capacity.toDouble()
            lastRefillMillis = System.nanoTime() / 1_000_000L
        }
    }

    /** 按经过时间补充令牌。 */
    private fun refill(): Double {
        synchronized(this) {
            if (!enabled) return capacity.toDouble()
            val now = System.nanoTime() / 1_000_000L
            val elapsedMs = now - lastRefillMillis
            if (elapsedMs <= 0) return tokens
            val added = elapsedMs / 60_000.0 * refillPerMinute
            tokens = (tokens + added).coerceAtMost(capacity.toDouble())
            lastRefillMillis = now
            return tokens
        }
    }
}
