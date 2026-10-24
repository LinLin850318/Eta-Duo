package com.spark.noticeflow.sdk.observability

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 阈值告警器：对指标做阈值监控，超过阈值时触发告警回调（节流告警）。
 *
 * 用法：
 * ```
 * val alerts = SdkThresholdAlerts()
 * alerts.register("calls.failed", threshold = 10, onAlert = { name, value -> ... })
 * alerts.evaluate("calls.failed", value = 12)   // 触发一次
 * alerts.evaluate("calls.failed", value = 5)    // 不触发（已恢复）
 * ```
 */
class SdkThresholdAlerts(
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    class Rule(
        val name: String,
        val threshold: Long,
        val cooldownMillis: Long,
        val onAlert: (String, Long) -> Unit,
    ) {
        @Volatile var alerted: Boolean = false
        @Volatile var lastAlertAt: Long = 0
    }

    private val rules = HashMap<String, Rule>()

    /** 注册一条告警规则。 */
    @Synchronized
    fun register(name: String, threshold: Long, cooldownMillis: Long = DEFAULT_COOLDOWN, onAlert: (String, Long) -> Unit) {
        rules[name] = Rule(name, threshold, cooldownMillis, onAlert)
    }

    /**
     * 评估一个指标值。
     * - 超过阈值且未在冷却期 → 触发告警回调；
     * - 低于阈值 → 复位（下次超限重新触发）。
     */
    @Synchronized
    fun evaluate(name: String, value: Long) {
        val rule = rules[name] ?: return
        val now = time.currentTimeMillis()
        if (value >= rule.threshold) {
            if (!rule.alerted && now - rule.lastAlertAt >= rule.cooldownMillis) {
                rule.alerted = true
                rule.lastAlertAt = now
                runCatching { rule.onAlert(name, value) }
            }
        } else {
            rule.alerted = false
        }
    }

    /** 手动复位某规则。 */
    @Synchronized
    fun reset(name: String) {
        rules[name]?.let { it.alerted = false; it.lastAlertAt = 0 }
    }

    /** 当前已触发告警的规则名。 */
    @Synchronized
    fun activeAlerts(): List<String> = rules.entries.filter { it.value.alerted }.map { it.key }

    companion object {
        private const val DEFAULT_COOLDOWN = 60_000L
    }
}
