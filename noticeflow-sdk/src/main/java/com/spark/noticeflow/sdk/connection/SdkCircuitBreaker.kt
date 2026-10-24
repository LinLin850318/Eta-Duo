package com.spark.noticeflow.sdk.connection

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 熔断器：当宿主连接连续失败达到阈值时打开熔断，快速失败并停止无效重试；
 * 冷却后进入半开状态放行探活请求，成功则关闭熔断。
 *
 * 状态机：Closed（正常）→ Open（熔断，拒绝请求）→ HalfOpen（试探）→ Closed/Open。
 * 与 [com.spark.noticeflow.sdk.reliability.SdkRetryOrchestrator] 配合：
 * 熔断打开时重试编排直接放弃，避免雪崩。
 */
class SdkCircuitBreaker(
    private val failureThreshold: Int = DEFAULT_FAILURE_THRESHOLD,
    private val openTimeoutMillis: Long = DEFAULT_OPEN_TIMEOUT_MILLIS,
    private val halfOpenMaxProbes: Int = DEFAULT_HALF_OPEN_MAX_PROBES,
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    enum class State { CLOSED, OPEN, HALF_OPEN }

    /** 瞬时失败计数（窗口内）。 */
    private class FailureWindow(private val windowMillis: Long, private val time: SdkTimeProvider) {
        private val stamps = ArrayDeque<Long>()

        @Synchronized
        fun record(at: Long) {
            prune(at)
            stamps.addLast(at)
        }

        @Synchronized
        fun count(at: Long): Int {
            prune(at)
            return stamps.size
        }

        @Synchronized
        fun reset() = stamps.clear()

        private fun prune(at: Long) {
            while (stamps.isNotEmpty() && at - stamps.first() > windowMillis) stamps.removeFirst()
        }
    }

    private val failureWindow = FailureWindow(DEFAULT_FAILURE_WINDOW_MILLIS, time)

    @Volatile
    private var state: State = State.CLOSED

    @Volatile
    private var openedAtMillis: Long = 0L

    @Volatile
    private var halfOpenProbes: Int = 0

    @Volatile
    private var halfOpenSuccesses: Int = 0

    val currentState: State get() = state

    /**
     * 是否允许发起请求。
     * - CLOSED：允许；
     * - OPEN：冷却已过则转 HALF_OPEN 并允许（作为探活）；否则拒绝；
     * - HALF_OPEN：允许的探活配额内放行，其余拒绝。
     */
    @Synchronized
    fun allowRequest(): Boolean {
        val now = time.currentTimeMillis()
        when (state) {
            State.CLOSED -> return true
            State.OPEN -> {
                if (now - openedAtMillis >= openTimeoutMillis) {
                    transitionToHalfOpen()
                    return true
                }
                return false
            }
            State.HALF_OPEN -> {
                return halfOpenProbes < halfOpenMaxProbes
            }
        }
    }

    /** 记录一次调用结果：失败计数 / 成功复位。 */
    @Synchronized
    fun onResult(success: Boolean) {
        val now = time.currentTimeMillis()
        when (state) {
            State.CLOSED -> {
                if (!success) {
                    failureWindow.record(now)
                    if (failureWindow.count(now) >= failureThreshold) transitionToOpen()
                } else {
                    failureWindow.reset()
                }
            }
            State.OPEN -> Unit // 探活请求不会走到这里
            State.HALF_OPEN -> {
                if (success) {
                    halfOpenSuccesses++
                    halfOpenProbes++
                    if (halfOpenSuccesses >= MIN_HALF_OPEN_SUCCESSES) {
                        close()
                    }
                } else {
                    transitionToOpen()
                }
            }
        }
    }

    /** 手动重置为关闭状态（宿主切换/重新绑定时）。 */
    @Synchronized
    fun reset() {
        state = State.CLOSED
        failureWindow.reset()
        halfOpenProbes = 0
        halfOpenSuccesses = 0
    }

    /** 是否正在熔断（诊断用）。 */
    val isOpen: Boolean get() = state == State.OPEN

    private fun transitionToOpen() {
        state = State.OPEN
        openedAtMillis = time.currentTimeMillis()
        halfOpenProbes = 0
        halfOpenSuccesses = 0
    }

    private fun transitionToHalfOpen() {
        state = State.HALF_OPEN
        halfOpenProbes = 0
        halfOpenSuccesses = 0
    }

    private fun close() {
        state = State.CLOSED
        failureWindow.reset()
        halfOpenProbes = 0
        halfOpenSuccesses = 0
    }

    companion object {
        private const val DEFAULT_FAILURE_THRESHOLD = 5
        private const val DEFAULT_FAILURE_WINDOW_MILLIS = 30_000L
        private const val DEFAULT_OPEN_TIMEOUT_MILLIS = 10_000L
        private const val DEFAULT_HALF_OPEN_MAX_PROBES = 3
        private const val MIN_HALF_OPEN_SUCCESSES = 2
    }
}
