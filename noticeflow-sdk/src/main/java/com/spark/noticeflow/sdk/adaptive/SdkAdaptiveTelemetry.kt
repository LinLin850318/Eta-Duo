package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkJson

/**
 * 自适应遥测：把自适应运行数据（统计/策略/审计摘要）聚合为一次遥测包，
 * 供宿主上报（匿名、仅诊断用途）。
 */
class SdkAdaptiveTelemetry {

    /** 遥测收集器（宿主注入：把遥测包写出）。 */
    interface Collector {
        fun collect(payload: String)
    }

    private var collector: Collector? = null

    fun attachCollector(collector: Collector) {
        this.collector = collector
    }

    /**
     * 生成并发送一次遥测包。
     */
    fun emit(stats: SdkAdaptiveStats, policy: SdkPolicyController, config: SdkAdaptiveConfig) {
        val payload = buildPayload(stats, policy, config)
        runCatching { collector?.collect(payload) }
    }

    /** 生成遥测 JSON（不发送）。 */
    fun buildPayload(stats: SdkAdaptiveStats, policy: SdkPolicyController, config: SdkAdaptiveConfig): String {
        val body = linkedMapOf<String, Any?>(
            "type" to "adaptive_telemetry",
            "emittedAtMillis" to System.currentTimeMillis(),
            "stats" to stats.snapshot(),
            "policy" to linkedMapOf(
                "whitelistCount" to (policy.snapshot()["whitelist"] as? List<*>)?.size,
                "blacklistCount" to (policy.snapshot()["blacklist"] as? List<*>)?.size,
            ),
            "config" to linkedMapOf(
                "captureEnabled" to config.captureEnabled,
                "foregroundOnly" to config.foregroundOnly,
                "minConfidence" to config.minConfidence,
                "maxAutoIslands" to config.maxAutoIslands,
            ),
        )
        return SdkJson.encode(body)
    }
}
