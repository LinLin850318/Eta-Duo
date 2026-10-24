package com.spark.noticeflow.sdk.adaptive

/**
 * 自适应守卫：对自适应能力做本地保护性控制——
 * 连续失败熔断（暂停捕获）、用户主动暂停、自动恢复。
 *
 * 与 [com.spark.noticeflow.sdk.connection.SdkCircuitBreaker] 的分工：
 * 熔断器管宿主连接；本守卫管「自适应捕获流水线」本身。
 */
class SdkAdaptiveGuard {

    private val failureCounts = HashMap<String, Int>()
    private var paused = false
    private var pauseReason: String? = null

    /** 是否允许处理通知（熔断/暂停检查）。 */
    @Synchronized
    fun allowCapture(source: String): Boolean {
        if (paused) return false
        return (failureCounts[source] ?: 0) < MAX_FAILURES
    }

    /** 报告一次处理结果；连续失败达到阈值时自动暂停该来源。 */
    @Synchronized
    fun report(source: String, success: Boolean) {
        if (success) {
            failureCounts[source] = 0
        } else {
            val count = (failureCounts[source] ?: 0) + 1
            failureCounts[source] = count
            if (count >= MAX_FAILURES) {
                paused = true
                pauseReason = "$source failed $count times consecutively"
            }
        }
    }

    /** 用户/策略主动暂停。 */
    @Synchronized
    fun pause(reason: String) {
        paused = true
        pauseReason = reason
    }

    /** 恢复（自动或手动）。 */
    @Synchronized
    fun resume() {
        paused = false
        pauseReason = null
        failureCounts.clear()
    }

    @Synchronized
    fun isPaused(): Boolean = paused

    @Synchronized
    fun pauseReasonText(): String? = pauseReason

    /** 各来源失败次数快照（诊断用）。 */
    @Synchronized
    fun failureSnapshot(): Map<String, Int> = failureCounts.toMap()

    @Synchronized
    fun reset() {
        failureCounts.clear()
        paused = false
        pauseReason = null
    }

    companion object {
        private const val MAX_FAILURES = 5
    }
}
