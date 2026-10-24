package com.spark.noticeflow.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [SdkRateLimiter] 令牌桶单测。
 */
class SdkRateLimiterTest {

    @Test
    fun `burst within capacity passes`() {
        val limiter = SdkRateLimiter(capacity = 3, refillPerMinute = 60)
        assertTrue(limiter.tryAcquire())
        assertTrue(limiter.tryAcquire())
        assertTrue(limiter.tryAcquire())
        // 桶空：第 4 次失败
        assertFalse(limiter.tryAcquire())
    }

    @Test
    fun `tokens refill over time`() {
        val limiter = SdkRateLimiter(capacity = 1, refillPerMinute = 600)
        assertTrue(limiter.tryAcquire())
        assertFalse(limiter.tryAcquire())
        // 600/分钟 = 10/秒；等 120ms 补充约 1.2 个令牌
        Thread.sleep(120)
        assertTrue(limiter.tryAcquire())
    }

    @Test
    fun `disabled limiter always passes`() {
        val limiter = SdkRateLimiter(capacity = 0, refillPerMinute = 0)
        assertFalse(limiter.enabled)
        repeat(100) { assertTrue(limiter.tryAcquire()) }
    }

    @Test
    fun `bulk acquire consumes multiple tokens`() {
        val limiter = SdkRateLimiter(capacity = 5, refillPerMinute = 60)
        assertTrue(limiter.tryAcquire(5))
        assertFalse(limiter.tryAcquire(1))
        assertTrue(limiter.tryAcquire(0))
    }

    @Test
    fun `reset restores full tokens`() {
        val limiter = SdkRateLimiter(capacity = 2, refillPerMinute = 60)
        assertTrue(limiter.tryAcquire())
        assertTrue(limiter.tryAcquire())
        assertFalse(limiter.tryAcquire())
        limiter.reset()
        assertTrue(limiter.tryAcquire())
    }

    @Test
    fun `availableTokens reflects remaining`() {
        val limiter = SdkRateLimiter(capacity = 4, refillPerMinute = 60)
        assertEquals(4.0, limiter.availableTokens, 0.001)
        limiter.tryAcquire()
        assertEquals(3.0, limiter.availableTokens, 0.001)
    }
}
