package com.spark.noticeflow.sdk.reliability

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 重试预算：滑动窗口内限制重试总量，防止重试风暴压垮宿主。
 *
 * 与 [SdkRetryOrchestrator] 的分工：
 * - 编排器决定"某次失败要不要重试"（策略/分类/退避）；
 * - 预算是全局闸门："窗口内已经重试太多次，本轮先放弃"。
 */
class SdkRetryBudget(
    private val maxRetriesPerWindow: Int = DEFAULT_MAX_PER_WINDOW,
    private val windowMillis: Long = DEFAULT_WINDOW_MILLIS,
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    private val stamps = ArrayDeque<Long>()
    private val lock = Any()

    /** 尝试占一个重试名额；返回 false 表示预算已耗尽。 */
    fun tryConsume(): Boolean = synchronized(lock) {
        val now = time.currentTimeMillis()
        while (stamps.isNotEmpty() && now - stamps.first() > windowMillis) stamps.removeFirst()
        if (stamps.size >= maxRetriesPerWindow) {
            false
        } else {
            stamps.addLast(now)
            true
        }
    }

    /** 窗口内已用重试次数。 */
    fun used(): Int = synchronized(lock) {
        val now = time.currentTimeMillis()
        while (stamps.isNotEmpty() && now - stamps.first() > windowMillis) stamps.removeFirst()
        stamps.size
    }

    /** 剩余可重试次数。 */
    fun remaining(): Int = synchronized(lock) {
        val now = time.currentTimeMillis()
        while (stamps.isNotEmpty() && now - stamps.first() > windowMillis) stamps.removeFirst()
        (maxRetriesPerWindow - stamps.size).coerceAtLeast(0)
    }

    fun reset() = synchronized(lock) { stamps.clear() }

    companion object {
        private const val DEFAULT_MAX_PER_WINDOW = 10
        private const val DEFAULT_WINDOW_MILLIS = 60_000L
    }
}
