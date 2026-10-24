package com.spark.noticeflow.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [SdkRetryPolicy] 退避/可重试判定单测。
 */
class SdkRetryPolicyTest {

    private val retryable = SdkRetryPolicy.DEFAULT_RETRYABLE_CODES

    @Test
    fun `retryable codes match transient failures`() {
        assertTrue(SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE in retryable)
        assertTrue(SdkConstants.CODE_ERROR_RATE_LIMITED in retryable)
        assertFalse(SdkConstants.CODE_ERROR_INVALID_CONTENT in retryable)
        assertFalse(SdkConstants.CODE_ERROR_UNAUTHORIZED in retryable)
        assertFalse(SdkConstants.CODE_ERROR_SDK_DISABLED in retryable)
    }

    @Test
    fun `shouldRetry respects maxAttempts`() {
        val policy = SdkRetryPolicy(maxAttempts = 2)
        assertTrue(policy.shouldRetry(0, SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE))
        assertTrue(policy.shouldRetry(1, SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE))
        // 已失败 2 次 → 不再重试
        assertFalse(policy.shouldRetry(2, SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE))
    }

    @Test
    fun `zero attempts never retries`() {
        val policy = SdkRetryPolicy(maxAttempts = 0)
        assertFalse(policy.shouldRetry(0, SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE))
        assertTrue(policy.shouldThrowOnFinalFailure(0))
    }

    @Test
    fun `non-retryable flag blocks retry`() {
        val policy = SdkRetryPolicy(maxAttempts = 3)
        assertFalse(policy.shouldRetry(0, SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE, retryable = false))
    }

    @Test
    fun `backoff grows exponentially and is capped`() {
        val policy = SdkRetryPolicy(maxAttempts = 10, baseDelayMs = 100, maxDelayMs = 3_000)
        val d0 = policy.nextDelayMs(0)
        val d1 = policy.nextDelayMs(1)
        assertTrue(d1 >= d0)
        assertTrue(d0 in 80..120)          // 100 ± 20%
        val far = policy.nextDelayMs(20)   // 远超指数上限
        assertTrue(far <= 3_000)
    }

    @Test
    fun `default backoff bounded by reconnect max`() {
        val policy = SdkRetryPolicy()
        repeat(10) { attempt ->
            assertTrue(policy.nextDelayMs(attempt) <= SdkConstants.RECONNECT_MAX_DELAY_MS)
        }
    }
}
