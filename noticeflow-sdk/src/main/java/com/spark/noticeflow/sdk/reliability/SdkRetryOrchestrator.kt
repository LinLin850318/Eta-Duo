package com.spark.noticeflow.sdk.reliability

import com.spark.noticeflow.sdk.SdkConstants
import com.spark.noticeflow.sdk.SdkException
import com.spark.noticeflow.sdk.connection.SdkBackoffStrategy
import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 重试编排器：把「失败分类 + 退避策略 + 重试预算 + 熔断闸门」组合成统一的
 * 重试决策入口。请求方按返回值决定是否重试、等待多久、是否放弃。
 *
 * 与 [com.spark.noticeflow.sdk.NoticeFlowClient.withRetry] 的分工：
 * 客户端已有轻量 withRetry；本编排器提供可注入策略/预算/熔断的生产级替代，
 * 供批量调度与高阶接入方使用。
 */
class SdkRetryOrchestrator(
    private val backoff: SdkBackoffStrategy = SdkBackoffStrategy.defaultRetry(),
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
    private val retryableCheck: (Int) -> Boolean = SdkFailureClassifier::isRetryable,
) {

    /** 一次重试决策的结果。 */
    data class Decision(
        /** true=应重试；false=放弃（失败或成功）。 */
        val shouldRetry: Boolean,
        /** 重试前等待毫秒。 */
        val delayMillis: Long,
        /** 已消耗的重试次数（不含首次尝试）。 */
        val attempt: Int,
        /** 放弃原因（shouldRetry=false 时有效）。 */
        val reason: String? = null,
    )

    /**
     * 计算下一次决策。
     *
     * @param attempt 已失败的次数（0 = 首次失败）。
     * @param success 本次调用是否成功（成功则无重试）。
     * @param code 失败错误码（仅失败时有效）。
     * @param circuitOpen 熔断是否打开（打开直接放弃）。
     */
    fun next(
        attempt: Int,
        success: Boolean,
        code: Int = SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE,
        circuitOpen: Boolean = false,
    ): Decision {
        if (success) {
            return Decision(shouldRetry = false, delayMillis = 0, attempt = attempt, reason = "success")
        }
        if (circuitOpen) {
            return Decision(false, 0, attempt, "circuit open")
        }
        if (attempt >= maxAttempts) {
            return Decision(false, 0, attempt, "max attempts reached")
        }
        if (!retryableCheck(code)) {
            return Decision(false, 0, attempt, "not retryable (code=$code)")
        }
        return Decision(
            shouldRetry = true,
            delayMillis = backoff.nextDelayMillis(attempt),
            attempt = attempt + 1,
        )
    }

    /** 便捷包装：给挂起函数用的标准重试循环。 */
    suspend fun <T> retry(
        block: suspend (attempt: Int) -> Result<T>,
    ): Result<T> {
        var attempt = 0
        while (true) {
            val result = block(attempt)
            val code = result.exceptionOrNull()?.let { extractCode(it) } ?: SdkConstants.CODE_OK
            val decision = next(
                attempt = attempt,
                success = result.isSuccess,
                code = code,
                circuitOpen = false,
            )
            if (result.isSuccess || !decision.shouldRetry) return result
            kotlinx.coroutines.delay(decision.delayMillis)
            attempt = decision.attempt
        }
    }

    private fun extractCode(e: Throwable): Int = when (e) {
        is SdkException -> e.code
        else -> SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE
    }

    companion object {
        private const val DEFAULT_MAX_ATTEMPTS = 3
    }
}
