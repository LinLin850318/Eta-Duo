package com.spark.noticeflow.sdk

import kotlin.math.pow

/**
 * 重试策略：对幂等操作（update / dismiss / dismissAll / getActiveSessions）在
 * 瞬时故障（服务不可用 / 超时 / RemoteException）下做指数退避重试。
 *
 * postCustom（新建会话）默认不重试：重复提交会创建重复会话，宁可返回失败由调用方决策。
 *
 * 计算规则：
 * - 第 n 次重试前等待 `baseDelayMs * 2^n`，封顶 [maxDelayMs]；
 * - 超过 [maxAttempts] 次后放弃（-1 表示无限，配合 [maxDelayMs] 兜底）。
 */
class SdkRetryPolicy(
    private val maxAttempts: Int = SdkConstants.DEFAULT_MAX_RETRIES,
    private val baseDelayMs: Long = 500L,
    private val maxDelayMs: Long = SdkConstants.RECONNECT_MAX_DELAY_MS,
    private val retryableCodes: Set<Int> = DEFAULT_RETRYABLE_CODES,
) {

    companion object {
        /** 可重试的错误码：服务不可用（含超时映射）、限流（退避后可重试）。 */
        val DEFAULT_RETRYABLE_CODES = setOf(
            SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE,
            SdkConstants.CODE_ERROR_RATE_LIMITED,
        )
    }

    /**
     * 判断某次失败是否值得重试。
     *
     * @param attempt 已经失败的次数（0 = 首次失败）。
     */
    fun shouldRetry(attempt: Int, code: Int, retryable: Boolean = true): Boolean {
        if (!retryable) return false
        if (code !in retryableCodes) return false
        if (maxAttempts == 0) return false
        if (maxAttempts > 0 && attempt >= maxAttempts) return false
        return true
    }

    /** 第 [attempt] 次重试前的等待毫秒数（指数退避 + 抖动 ±20%）。 */
    fun nextDelayMs(attempt: Int): Long {
        val exp = baseDelayMs * 2.0.pow(attempt.coerceAtMost(10))
        val jitter = 0.8 + (0.4 * ((attempt * 7919) % 5) / 5.0)
        return (exp * jitter).toLong().coerceIn(0, maxDelayMs)
    }

    /** 单次调用失败（未进入重试）时是否抛异常：true=抛 SdkException。 */
    fun shouldThrowOnFinalFailure(attempt: Int): Boolean = maxAttempts == 0 || attempt >= maxAttempts
}
