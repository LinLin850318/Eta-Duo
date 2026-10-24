package com.spark.noticeflow.sdk.session

import com.spark.noticeflow.sdk.SdkConstants
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * 批量调度器：把 N 条提交请求拆成小批、按节奏限速提交，
 * 避免一次性向宿主发起过多 Binder 事务导致限流（错误码 7）或卡顿。
 *
 * 特性：
 * - 分批（[batchSize]）与批间隔（[batchIntervalMillis]）；
 * - 全局节流（每 [throttleWindowMillis] 最多 [maxPerWindow] 条）；
 * - 单条失败不影响其余（逐条回调结果）。
 */
class SdkBulkDispatcher(
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
    private val batchIntervalMillis: Long = DEFAULT_BATCH_INTERVAL_MILLIS,
    private val maxPerWindow: Int = DEFAULT_MAX_PER_WINDOW,
    private val throttleWindowMillis: Long = DEFAULT_THROTTLE_WINDOW_MILLIS,
) {

    /** 批量调度结果。 */
    data class BulkResult<T>(
        val succeeded: List<T>,
        val failed: List<Pair<T, Throwable>>,
        val skippedByThrottle: Int,
    )

    private val windowStamps = ConcurrentLinkedQueue<Long>()

    /**
     * 调度一批操作（阻塞式逐批执行，可挂起）。
     *
     * @param items 待提交条目。
     * @param submit 单条提交函数（挂起）。
     */
    suspend fun <T> dispatch(
        items: List<T>,
        submit: suspend (T) -> Unit,
    ): BulkResult<T> {
        val succeeded = ArrayList<T>()
        val failed = ArrayList<Pair<T, Throwable>>()
        var skipped = 0

        val chunks = items.chunked(batchSize)
        for ((index, chunk) in chunks.withIndex()) {
            if (index > 0) kotlinx.coroutines.delay(batchIntervalMillis)
            for (item in chunk) {
                if (!allow()) {
                    skipped++
                    continue
                }
                try {
                    submit(item)
                    succeeded.add(item)
                } catch (e: Throwable) {
                    failed.add(item to e)
                }
            }
        }
        return BulkResult(succeeded = succeeded, failed = failed, skippedByThrottle = skipped)
    }

    /** 当前窗口是否还有配额。 */
    private fun allow(): Boolean {
        val now = System.currentTimeMillis()
        while (windowStamps.isNotEmpty() && now - windowStamps.peek() >= throttleWindowMillis) {
            windowStamps.poll()
        }
        if (windowStamps.size >= maxPerWindow) return false
        windowStamps.add(now)
        return true
    }

    /** 重置节流窗口（诊断/测试用）。 */
    fun resetThrottle() = windowStamps.clear()

    companion object {
        private const val DEFAULT_BATCH_SIZE = 10
        private const val DEFAULT_BATCH_INTERVAL_MILLIS = 200L
        private const val DEFAULT_MAX_PER_WINDOW = 40
        private const val DEFAULT_THROTTLE_WINDOW_MILLIS = 60_000L
    }
}
