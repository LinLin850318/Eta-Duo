package com.spark.noticeflow.sdk.reliability

/**
 * 批量闸门：对批量操作（dismissAll/批量更新）做前置节流，
 * 防止高频批量调用冲击宿主限流（错误码 7）。
 */
class SdkBatchGate(
    private val maxBatchesPerMinute: Int = DEFAULT_MAX_BATCHES,
) {

    private val stamps = ArrayDeque<Long>()
    private val lock = Object()

    /** 尝试通过闸门；返回 false 表示本分钟内批量次数已达上限。 */
    fun tryOpen(): Boolean = synchronized(lock) {
        val now = System.currentTimeMillis()
        while (stamps.isNotEmpty() && now - stamps.first() > WINDOW_MILLIS) stamps.removeFirst()
        if (stamps.size >= maxBatchesPerMinute) {
            false
        } else {
            stamps.addLast(now)
            true
        }
    }

    /** 本分钟已通过的批量次数。 */
    fun openedInWindow(): Int = synchronized(lock) {
        val now = System.currentTimeMillis()
        while (stamps.isNotEmpty() && now - stamps.first() > WINDOW_MILLIS) stamps.removeFirst()
        stamps.size
    }

    fun reset() = synchronized(lock) { stamps.clear() }

    companion object {
        private const val DEFAULT_MAX_BATCHES = 10
        private const val WINDOW_MILLIS = 60_000L
    }
}
