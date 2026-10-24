package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 规则评估器：对自适应捕获应用附加时间/频次规则。
 *
 * 支持规则：
 * - 时段规则：仅在指定小时范围内捕获（如 8:00~23:00）；
 * - 频次规则：单应用每分钟最多捕获 N 条；
 * - 全局节流：全局每分钟最多捕获 M 条。
 */
class SdkRuleEvaluator(
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    /** 规则配置。 */
    data class Rules(
        val startHour: Int = 8,
        val endHour: Int = 23,
        val maxPerAppPerMinute: Int = 10,
        val maxGlobalPerMinute: Int = 60,
    )

    private val perAppStamps = HashMap<String, ArrayDeque<Long>>()
    private val globalStamps = ArrayDeque<Long>()
    private val lock = Object()

    /**
     * 评估一条捕获是否通过规则。
     */
    fun evaluate(packageName: String, rules: Rules): Boolean = synchronized(lock) {
        val now = time.currentTimeMillis()
        val hour = java.util.Calendar.getInstance().let {
            it.timeInMillis = now
            it.get(java.util.Calendar.HOUR_OF_DAY)
        }
        // 时段规则（允许跨天，如 22:00~02:00）
        val inWindow = if (rules.startHour <= rules.endHour) {
            hour in rules.startHour..rules.endHour
        } else {
            hour >= rules.startHour || hour <= rules.endHour
        }
        if (!inWindow) return false

        // 单应用频次
        prune(perAppStamps.computeIfAbsent(packageName) { ArrayDeque() }, now)
        if ((perAppStamps[packageName]?.size ?: 0) >= rules.maxPerAppPerMinute) return false

        // 全局频次
        prune(globalStamps, now)
        if (globalStamps.size >= rules.maxGlobalPerMinute) return false

        perAppStamps[packageName]?.addLast(now)
        globalStamps.addLast(now)
        true
    }

    private fun prune(queue: ArrayDeque<Long>, now: Long) {
        while (queue.isNotEmpty() && now - queue.first() > WINDOW_MILLIS) queue.removeFirst()
    }

    @Synchronized
    fun reset() {
        perAppStamps.clear()
        globalStamps.clear()
    }

    companion object {
        private const val WINDOW_MILLIS = 60_000L
    }
}
