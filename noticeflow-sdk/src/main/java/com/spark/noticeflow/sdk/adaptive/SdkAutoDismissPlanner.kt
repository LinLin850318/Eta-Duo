package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 自动关闭规划器：对自适应上岛的会话做自动关闭决策——
 * 当来源应用不再活跃（通知停止、应用退出）时，规划关闭或降级为短暂保留。
 *
 * 规则：
 * - 来源应用最近通知间隔超过 [idleThresholdMillis] → 建议关闭；
 * - 媒体类应用保持前台 → 持续保留；
 * - 用户手动关闭过同类内容 → 学习后默认关闭（[recentDismissCount] 维度）。
 */
class SdkAutoDismissPlanner(
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    /** 规划结论。 */
    data class Plan(
        val action: Action,
        val reason: String,
        val graceMillis: Long,
    )

    enum class Action { KEEP, DISMISS, GRACE }

    private val lastActivity = HashMap<String, Long>()
    private val dismissCounts = HashMap<String, Int>()

    /** 记录一次来源活动（通知/上岛）。 */
    @Synchronized
    fun onActivity(sourceKey: String) {
        lastActivity[sourceKey] = time.currentTimeMillis()
    }

    /** 记录一次用户手动关闭（学习信号）。 */
    @Synchronized
    fun onUserDismiss(sourceKey: String) {
        dismissCounts[sourceKey] = (dismissCounts[sourceKey] ?: 0) + 1
    }

    /**
     * 规划一个会话的去留。
     *
     * @param sourceKey 来源键（如 packageName:contentType）。
     * @param isMediaApp 是否媒体类（持续播放场景）。
     * @param idleThresholdMillis 空闲阈值。
     */
    @Synchronized
    fun plan(
        sourceKey: String,
        isMediaApp: Boolean,
        idleThresholdMillis: Long = DEFAULT_IDLE_THRESHOLD_MILLIS,
    ): Plan {
        val now = time.currentTimeMillis()
        val last = lastActivity[sourceKey] ?: return Plan(Action.KEEP, "no activity tracked", 0)

        // 用户多次手动关闭 → 学习为默认关闭
        if ((dismissCounts[sourceKey] ?: 0) >= LEARNED_DISMISS_THRESHOLD) {
            return Plan(Action.DISMISS, "user dismissed repeatedly ($sourceKey)", 0)
        }

        val idle = now - last
        return when {
            isMediaApp && idle < MEDIA_IDLE_THRESHOLD_MILLIS ->
                Plan(Action.KEEP, "media app active", 0)

            idle >= idleThresholdMillis ->
                Plan(Action.DISMISS, "idle for ${idle / 1000}s", 0)

            idle >= idleThresholdMillis / 2 ->
                Plan(Action.GRACE, "approaching idle threshold", GRACE_MILLIS)

            else -> Plan(Action.KEEP, "active", 0)
        }
    }

    /** 全部来源的最后活动时间快照（诊断用）。 */
    @Synchronized
    fun activitySnapshot(): Map<String, Long> = lastActivity.toMap()

    @Synchronized
    fun reset() {
        lastActivity.clear()
        dismissCounts.clear()
    }

    companion object {
        private const val DEFAULT_IDLE_THRESHOLD_MILLIS = 15 * 60_000L
        private const val MEDIA_IDLE_THRESHOLD_MILLIS = 3 * 60_000L
        private const val GRACE_MILLIS = 30_000L
        private const val LEARNED_DISMISS_THRESHOLD = 3
    }
}
