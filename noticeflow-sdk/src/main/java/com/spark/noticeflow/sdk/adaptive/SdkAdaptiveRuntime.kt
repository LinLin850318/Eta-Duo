package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 自适应运行时：自适应能力的统一门面与生命周期管理。
 *
 * 职责：
 * - 装配全部自适应子系统（引擎/调度/守卫/审计/遥测/桥）；
 * - 提供 start/stop 生命周期；
 * - 提供单入口 [onSystemNotification] 供宿主通知监听服务调用；
 * - 提供状态查询与诊断快照。
 */
class SdkAdaptiveRuntime(
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    val engine = SdkAdaptiveEngine(time)
    val scheduler = SdkAdaptiveScheduler(time)
    val guard = SdkAdaptiveGuard()
    val audit = SdkCaptureAuditLog()
    val telemetry = SdkAdaptiveTelemetry()
    val bridge = SdkAdaptiveBridge()
    val ruleEvaluator = SdkRuleEvaluator(time)
    val migrator = SdkAdaptivePolicyMigrator()
    val validator = SdkAdaptiveValidator

    @Volatile
    private var started = false

    /** 启动运行时：接入调度任务（周期探测 + 统计遥测）。 */
    fun start() {
        if (started) return
        started = true
        scheduler.onStatsTick = {
            telemetry.emit(engine.stats, engine.policy, engine.config)
        }
        scheduler.registerProbeTask(key = "adaptive-probe", task = { runProbeCycle() })
        scheduler.start()
    }

    /** 停止运行时。 */
    fun stop() {
        started = false
        scheduler.stop()
    }

    val isRunning: Boolean get() = started

    /**
     * 系统通知入口：通知监听服务每收到一条通知调用一次。
     * 内部经过：守卫 → 规则 → 引擎 → 审计，全程无感。
     *
     * @return true=产生了一次上岛/更新动作。
     */
    fun onSystemNotification(raw: Any): Boolean {
        if (!started) return false
        // 守卫检查
        val sourceHint = rawSourceHint(raw)
        if (!guard.allowCapture(sourceHint)) return false

        // 规则检查（时段/频次）
        if (!ruleEvaluator.evaluate(sourceHint, DEFAULT_RULES)) return false

        // 引擎流水线
        val handled = runCatching { engine.handleCaptured(raw) }.getOrDefault(false)
        guard.report(sourceHint, handled)
        audit.record(
            packageName = sourceHint,
            title = null,
            decision = if (handled) SdkCaptureAuditLog.Decision.CAPTURED else SdkCaptureAuditLog.Decision.IGNORED,
            reason = if (handled) "handled" else "not applicable",
        )
        return handled
    }

    /** 周期探测轮次（调度器回调）。 */
    private fun runProbeCycle(): Boolean {
        val handler = engine.probeHandler ?: return false
        engine.probeAndAttempt("adaptive-probe-cycle")
        return true
    }

    /** 从原始通知提取来源提示（宿主可覆盖；默认用包名/类名）。 */
    private fun rawSourceHint(raw: Any): String = raw::class.simpleName ?: "unknown"

    /** 诊断快照。 */
    fun snapshot(): Map<String, Any?> = linkedMapOf(
        "started" to started,
        "engine" to engine.snapshot(),
        "scheduler" to scheduler.snapshot(),
        "guardPaused" to guard.isPaused(),
        "guardReason" to guard.pauseReasonText(),
    )

    /** 复位全部（解绑/清除数据）。 */
    fun reset() {
        stop()
        engine.reset()
        scheduler.reset()
        guard.reset()
        audit.clear()
    }

    companion object {
        private val DEFAULT_RULES = SdkRuleEvaluator.Rules()
    }
}
