package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.session.SdkNotificationMapper
import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 自适应引擎：把「应用探测 → 通知捕获 → 内容映射 → 策略判定 → 置信度评分 →
 * 自动路由 → 上岛提交」串联为一条完整的无感调用流水线。
 *
 * 核心价值：**第三方 APP 无需接入 SDK**，只要系统能提供其通知流，
 * 引擎即可自动将其内容映射为实况通知（无感调用）。
 *
 * 使用方式（宿主侧注入真实实现）：
 * ```
 * val engine = SdkAdaptiveEngine()
 * engine.probeHandler = realProbe
 * engine.captureParser = realParser
 * engine.onSubmit = { action, sessionId, content -> ... }   // 内部调用 SDK post/update
 * engine.onNotificationCaptured(parsed)
 * ```
 */
class SdkAdaptiveEngine(
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    // ── 子系统 ────────────────────────────────────────────────────────────

    val classifier = SdkAppClassifier()
    val probe = SdkAppProbe(time)
    val capture = SdkNotificationCapture()
    val mapper = SdkContentMapper()
    val policy = SdkPolicyController()
    val scorer = SdkConfidenceScorer()
    val stats = SdkAdaptiveStats()
    val config = SdkAdaptiveConfig()
    val router = SdkAutoSessionRouter()
    val notificationMapper = SdkNotificationMapper()

    // ── 宿主注入 ──────────────────────────────────────────────────────────

    /** 应用探测实现（安装/前台/版本/通知计数）。 */
    var probeHandler: SdkAppProbe.ProbeHandler? = null

    /** 通知解析实现（原始系统通知 → 结构化通知）。 */
    var captureParser: SdkNotificationCapture.NotificationParser? = null

    /** 活跃会话查询（路由用）。 */
    var sessionLookup: SdkAutoSessionRouter.SessionLookup? = null

    /** 提交回调：引擎产出一次上岛动作（创建/更新）时调用。 */
    var onSubmit: ((SdkAutoSessionRouter.Action, String?, SdkContentMapper.MappedContent) -> Boolean)? = null

    /** 被忽略通知的回调（诊断/审计用）。 */
    var onIgnored: ((String, String) -> Unit)? = null

    // ── 主流程：通知捕获 → 无感上岛 ────────────────────────────────────────

    /**
     * 处理一条捕获的通知（通知监听服务的入口）。
     * 完整流水线：解析 → 捕获 → 映射 → 策略 → 置信度 → 路由 → 提交。
     *
     * @return true=产生了一次上岛/更新动作。
     */
    fun handleCaptured(raw: Any): Boolean {
        if (!config.captureEnabled) return false
        val parser = captureParser ?: return false

        // 1) 捕获与解析
        var handled = false
        val captured = capture.handle(raw, parser) { notification ->
            handled = processCapturedNotification(notification)
        }
        return handled
    }

    private fun processCapturedNotification(notification: SdkNotificationCapture.CapturedNotification): Boolean {
        stats.onCapture()
        val pkg = notification.packageName
        val category = classifier.classify(pkg).name

        // 2) 策略判定
        val currentIslands = sessionLookup?.let { countActiveFor(pkg) } ?: 0
        val policyDecision = policy.decide(
            packageName = pkg,
            category = category,
            isForeground = notification.isOngoing, // 持续通知视为"活跃中"
            currentIslands = currentIslands,
        )
        if (!policyDecision.allow) {
            stats.onPolicyBlocked()
            onIgnored?.invoke(pkg, "policy: ${policyDecision.reason}")
            return false
        }

        // 3) 内容映射 + 分类
        val mapped = mapper.map(pkg, notification.title, notification.text, notification.category)
        val mappedResult = notificationMapper.map(
            SdkNotificationMapper.CapturedNotification(
                packageName = pkg,
                title = notification.title,
                text = notification.text,
                category = notification.category,
                isOngoing = notification.isOngoing,
                postTimeMillis = notification.postTimeMillis,
            ),
        )

        // 4) 置信度评分
        val confidence = scorer.score(
            SdkConfidenceScorer.Input(
                titleLength = mapped.title.length,
                textLength = mapped.text?.length ?: 0,
                isOngoing = notification.isOngoing,
                category = category,
                progressExtracted = mapped.progress != null,
            ),
        )
        stats.recordConfidence(confidence)
        if (confidence < config.minConfidence) {
            stats.onLowConfidence()
            onIgnored?.invoke(pkg, "low confidence=${"%.2f".format(confidence)}")
            return false
        }

        // 5) 自动路由
        val lookup = sessionLookup ?: return false
        val route = router.route(
            packageName = pkg,
            contentType = mappedResult.contentType,
            lookup = lookup,
            debounceMillis = config.debounceMillis,
        )
        return when (route.action) {
            SdkAutoSessionRouter.Action.CREATE -> {
                val ok = onSubmit?.invoke(SdkAutoSessionRouter.Action.CREATE, route.sessionId, mapped) == true
                if (ok) stats.onIslandCreated(route.sessionId ?: "")
                ok
            }
            SdkAutoSessionRouter.Action.UPDATE -> {
                val ok = onSubmit?.invoke(SdkAutoSessionRouter.Action.UPDATE, route.sessionId, mapped) == true
                if (ok) stats.onIslandUpdated()
                ok
            }
            SdkAutoSessionRouter.Action.IGNORE -> {
                onIgnored?.invoke(pkg, "route: ${route.reason}")
                false
            }
        }
    }

    /**
     * 主动探测一个应用并尝试无感上岛（非通知触发路径，如用户点击"尝试捕获"）。
     */
    fun probeAndAttempt(packageName: String): Boolean {
        val handler = probeHandler ?: return false
        stats.onProbe()
        val result = probe.probe(packageName, handler)
        if (result.score < PROBE_MIN_SCORE) {
            onIgnored?.invoke(packageName, "probe score=${"%.2f".format(result.score)}")
            return false
        }
        // 探测成功但不一定产生内容：此处仅记录，通知流会继续驱动
        stats.onProbe()
        return result.installed
    }

    /** 记录一次上岛结果（用户保留/关闭），更新置信度历史。 */
    fun recordIslandOutcome(kept: Boolean) {
        scorer.recordOutcome(kept)
    }

    /** 全量状态快照（诊断/管理页展示）。 */
    fun snapshot(): Map<String, Any> = linkedMapOf(
        "config" to config.snapshot(),
        "policy" to policy.snapshot(),
        "stats" to stats.snapshot(),
        "historySuccessRate" to scorer.historySuccessRate(),
    )

    fun reset() {
        classifier.clearOverrides()
        capture.reset()
        policy.clear()
        stats.reset()
        scorer.resetHistory()
    }

    private fun countActiveFor(packageName: String): Int = 0 // 由宿主通过 sessionLookup 提供精确值

    companion object {
        private const val PROBE_MIN_SCORE = 0.3
    }
}
