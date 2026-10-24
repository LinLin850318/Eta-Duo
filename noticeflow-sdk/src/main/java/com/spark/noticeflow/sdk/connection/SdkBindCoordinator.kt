package com.spark.noticeflow.sdk.connection

/**
 * 绑定协调器：多宿主场景下决定「先绑谁、谁优先、何时切换」。
 *
 * 策略：
 * - 优先绑定 primary 宿主；primary 不可用时回退到备用宿主（fallback）；
 * - 绑定失败按宿主计数，连续失败触发降级（该宿主暂停绑定）；
 * - 提供 [onBindDecision] 回调，让调用方（NoticeFlowClient）执行真实绑定动作。
 */
class SdkBindCoordinator {

    enum class Decision { BIND_PRIMARY, BIND_FALLBACK, SKIP, RETRY_PRIMARY }

    data class BindRecord(
        val hostPackage: String,
        val success: Boolean,
        val atMillis: Long,
    )

    private val failuresByHost = HashMap<String, Int>()
    private val records = ArrayDeque<BindRecord>()
    private val maxRecord = 32

    /** 当前失败次数（按宿主）。 */
    @Synchronized
    fun failureCount(hostPackage: String): Int = failuresByHost[hostPackage] ?: 0

    /** 报告一次绑定结果。 */
    @Synchronized
    fun report(hostPackage: String, success: Boolean) {
        if (success) {
            failuresByHost[hostPackage] = 0
        } else {
            failuresByHost[hostPackage] = (failuresByHost[hostPackage] ?: 0) + 1
        }
        records.addLast(BindRecord(hostPackage, success, System.currentTimeMillis()))
        while (records.size > maxRecord) records.removeFirst()
    }

    /**
     * 计算下一次绑定动作。
     *
     * @param primary 主宿主包名。
     * @param fallbacks 备用宿主列表（按优先级排列）。
     * @param primaryConnected 主宿主当前是否已连接。
     * @param maxFailures 宿主连续失败多少此后暂停尝试。
     */
    @Synchronized
    fun nextAction(
        primary: String,
        fallbacks: List<String>,
        primaryConnected: Boolean,
        maxFailures: Int = DEFAULT_MAX_FAILURES,
    ): Decision {
        if (primaryConnected) return Decision.SKIP
        val primaryFailures = failureCount(primary)
        if (primaryFailures < maxFailures) return Decision.RETRY_PRIMARY
        // primary 连续失败过多：尝试备用宿主
        for (fallback in fallbacks) {
            if (failureCount(fallback) < maxFailures) return Decision.BIND_FALLBACK
        }
        // 全部宿主都被暂停：仍返回主宿主（由上层决定是否强制重试）
        return Decision.RETRY_PRIMARY
    }

    /** 最近绑定记录（诊断用）。 */
    @Synchronized
    fun recentRecords(): List<BindRecord> = records.toList()

    @Synchronized
    fun reset() {
        failuresByHost.clear()
        records.clear()
    }

    companion object {
        private const val DEFAULT_MAX_FAILURES = 3
    }
}
