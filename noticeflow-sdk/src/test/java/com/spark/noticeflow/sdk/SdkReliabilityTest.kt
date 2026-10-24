package com.spark.noticeflow.sdk

import com.spark.noticeflow.sdk.connection.SdkCircuitBreaker
import com.spark.noticeflow.sdk.connection.SdkReconnectScheduler
import com.spark.noticeflow.sdk.util.SdkTimeProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 可控时钟，用于熔断/重连/退避测试。 */
class FakeTime : SdkTimeProvider {
    var now: Long = 1_000_000L
    override fun currentTimeMillis(): Long = now
    fun advance(millis: Long) {
        now += millis
    }
}

class SdkCircuitBreakerTest {

    @Test
    fun `closed allows requests and opens after consecutive failures`() {
        val time = FakeTime()
        val breaker = SdkCircuitBreaker(
            failureThreshold = 3,
            openTimeoutMillis = 10_000,
            halfOpenMaxProbes = 3,
            time = time,
        )
        assertTrue(breaker.allowRequest())

        breaker.onResult(false)
        breaker.onResult(false)
        breaker.onResult(false)
        // 达到阈值 3 → Open
        assertTrue(breaker.isOpen)
        assertFalse(breaker.allowRequest())

        // 冷却 10s 后进入半开并放行探活
        time.advance(11_000)
        assertTrue(breaker.allowRequest())
        assertEquals(SdkCircuitBreaker.State.HALF_OPEN, breaker.currentState)

        // 探活失败一次 → 重新 Open
        breaker.onResult(false)
        assertTrue(breaker.isOpen)
    }

    @Test
    fun `half open closes after enough successes`() {
        val time = FakeTime()
        val breaker = SdkCircuitBreaker(
            failureThreshold = 2,
            openTimeoutMillis = 1_000,
            halfOpenMaxProbes = 3,
            time = time,
        )
        breaker.onResult(false)
        breaker.onResult(false)
        assertTrue(breaker.isOpen)

        time.advance(2_000)
        assertTrue(breaker.allowRequest())
        breaker.onResult(true)
        assertTrue(breaker.allowRequest())
        breaker.onResult(true)
        // 半开 2 次成功 → 关闭
        assertEquals(SdkCircuitBreaker.State.CLOSED, breaker.currentState)
        assertTrue(breaker.allowRequest())
    }

    @Test
    fun `reset restores closed state`() {
        val breaker = SdkCircuitBreaker(failureThreshold = 1, time = FakeTime())
        breaker.onResult(false)
        assertTrue(breaker.isOpen)
        breaker.reset()
        assertFalse(breaker.isOpen)
        assertTrue(breaker.allowRequest())
    }
}

class SdkReconnectSchedulerTest {

    @Test
    fun `schedule counts failures and pauses at max attempts`() {
        val time = FakeTime()
        val scheduler = SdkReconnectScheduler(
            backoff = com.spark.noticeflow.sdk.connection.SdkBackoffStrategy.FixedBackoff(100),
            maxAttempts = 3,
            time = time,
        )
        assertEquals(0L, scheduler.schedule("host")) // 首次立即
        assertEquals(100L, scheduler.schedule("host"))
        assertEquals(100L, scheduler.schedule("host"))
        // 达到上限 → PAUSED，返回 -1
        assertEquals(-1L, scheduler.schedule("host"))
        assertTrue(scheduler.isPaused)

        // 唤醒后恢复
        scheduler.wakeUp("host")
        assertFalse(scheduler.isPaused)
        assertEquals(0L, scheduler.schedule("host"))
    }

    @Test
    fun `success resets failure count`() {
        val scheduler = SdkReconnectScheduler(maxAttempts = 10)
        scheduler.schedule("host")
        scheduler.schedule("host")
        assertEquals(2, scheduler.consecutiveFailures)
        scheduler.onReconnectSuccess("host")
        assertEquals(0, scheduler.consecutiveFailures)
        assertEquals(SdkReconnectScheduler.State.IDLE, scheduler.currentState)
    }
}
