package com.spark.noticeflow.sdk.connection

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 动态心跳控制器：根据近期链路活跃度自动调整探测间隔。
 *
 * - 正常时使用 [baseIntervalMillis]；
 * - 最近 [staleThresholdMillis] 内没有成功业务调用时，心跳加密到 [probeIntervalMillis]
 *   （更快发现宿主进程死亡，缩短恢复时间）；
 * - 有成功业务调用时恢复宽松间隔（业务调用本身就是活性证明）。
 */
class SdkKeepAliveController(
    private val baseIntervalMillis: Long = DEFAULT_BASE_INTERVAL_MILLIS,
    private val probeIntervalMillis: Long = DEFAULT_PROBE_INTERVAL_MILLIS,
    private val staleThresholdMillis: Long = DEFAULT_STALE_THRESHOLD_MILLIS,
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    @Volatile
    private var lastSuccessAtMillis: Long = time.currentTimeMillis()

    /** 记录一次成功业务调用（活性证据）。 */
    fun onBusinessSuccess() {
        lastSuccessAtMillis = time.currentTimeMillis()
    }

    /** 当前应使用的心跳间隔。 */
    fun currentIntervalMillis(): Long {
        val now = time.currentTimeMillis()
        return if (now - lastSuccessAtMillis >= staleThresholdMillis) {
            probeIntervalMillis
        } else {
            baseIntervalMillis
        }
    }

    /** 是否处于"链路疑似空闲/失活"的加密探测模式。 */
    fun isProbing(): Boolean = currentIntervalMillis() == probeIntervalMillis

    fun reset() {
        lastSuccessAtMillis = time.currentTimeMillis()
    }

    companion object {
        private const val DEFAULT_BASE_INTERVAL_MILLIS = 30_000L
        private const val DEFAULT_PROBE_INTERVAL_MILLIS = 10_000L
        private const val DEFAULT_STALE_THRESHOLD_MILLIS = 60_000L
    }
}
