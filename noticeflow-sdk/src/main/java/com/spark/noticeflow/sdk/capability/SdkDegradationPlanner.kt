package com.spark.noticeflow.sdk.capability

import com.spark.noticeflow.sdk.SdkConstants

/**
 * 降级规划器：能力不可用时，为一次业务意图选择最合适的降级路径。
 *
 * 降级层级（从优到劣）：
 * - DIRECT：标准通道（宿主直接渲染）；
 * - NOTIFICATION：通知通道（若标准不可用，尝试通过通知渠道兜底）；
 * - DEFERRED：延迟重试（限流/瞬时不可用时排队）；
 * - ABORT：放弃（能力完全不可用且无兜底）。
 */
class SdkDegradationPlanner {

    enum class Level(val priority: Int) { DIRECT(4), NOTIFICATION(3), DEFERRED(2), ABORT(1) }

    data class Plan(
        val level: Level,
        val reason: String,
        val availableCapability: String? = null,
        val estimatedDelayMillis: Long = 0L,
    )

    /**
     * 为一次调用制定降级计划。
     *
     * @param operation 能力名（如 [SdkConstants.CAP_POST_CUSTOM]）。
     * @param available 该能力是否可用。
     * @param rateLimited 是否被限流。
     * @param circuitOpen 是否熔断。
     * @param hasNotificationFallback 是否有通知通道可兜底。
     */
    fun plan(
        operation: String,
        available: Boolean,
        rateLimited: Boolean = false,
        circuitOpen: Boolean = false,
        hasNotificationFallback: Boolean = false,
    ): Plan {
        if (circuitOpen) {
            return Plan(Level.ABORT, "circuit open, abort to avoid flood")
        }
        if (rateLimited) {
            return Plan(
                Level.DEFERRED,
                "rate limited, defer with backoff",
                estimatedDelayMillis = DEFAULT_DEFER_MILLIS,
            )
        }
        if (available) {
            return Plan(Level.DIRECT, "direct call", availableCapability = operation)
        }
        // 标准能力不可用
        if (hasNotificationFallback) {
            return Plan(Level.NOTIFICATION, "standard capability unavailable, fallback to notification")
        }
        return Plan(Level.ABORT, "capability unavailable and no fallback: $operation")
    }

    companion object {
        private const val DEFAULT_DEFER_MILLIS = 5_000L
    }
}
