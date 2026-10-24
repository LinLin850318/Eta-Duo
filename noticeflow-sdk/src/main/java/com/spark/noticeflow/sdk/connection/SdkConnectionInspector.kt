package com.spark.noticeflow.sdk.connection

/**
 * 连接探查器：对宿主做轻量健康探查（PING/IS_ALIVE 语义的本地模拟），
 * 为「自适应无感调用」提供宿主可达性判断。
 *
 * 真实场景中，[ProbeHandler] 由调用方注入（内部执行 Binder transact）；
 * 本类负责探查节奏与结论判定。
 */
class SdkConnectionInspector {

    interface ProbeHandler {
        /** 执行一次探查；返回是否成功。 */
        fun probe(): Boolean
    }

    data class Inspection(
        val alive: Boolean,
        val consecutiveFailures: Int,
        val atMillis: Long,
    )

    private var failures = 0
    private var lastResult: Boolean? = null
    private var lastProbeAt: Long = 0

    /** 执行一次探查并更新状态。 */
    fun inspect(handler: ProbeHandler): Inspection {
        val ok = runCatching { handler.probe() }.getOrDefault(false)
        failures = if (ok) 0 else failures + 1
        lastResult = ok
        lastProbeAt = System.currentTimeMillis()
        return Inspection(alive = ok, consecutiveFailures = failures, atMillis = lastProbeAt)
    }

    /** 当前存活判定（未探查过返回 false）。 */
    fun isAlive(): Boolean = lastResult == true

    /** 连续失败次数（供重连决策）。 */
    fun consecutiveFailures(): Int = failures

    /** 是否需要触发重连（连续失败超过阈值）。 */
    fun needsReconnect(threshold: Int = DEFAULT_FAILURE_THRESHOLD): Boolean =
        failures >= threshold

    fun reset() {
        failures = 0
        lastResult = null
        lastProbeAt = 0
    }

    companion object {
        private const val DEFAULT_FAILURE_THRESHOLD = 3
    }
}
