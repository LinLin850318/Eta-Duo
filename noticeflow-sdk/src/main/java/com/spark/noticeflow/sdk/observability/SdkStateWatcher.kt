package com.spark.noticeflow.sdk.observability

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 状态观察器：周期性快照关键状态（连接/熔断/队列/配额），
 * 检测状态漂移（如意外断连、队列积压）并触发回调。
 */
class SdkStateWatcher(private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM) {

    interface StateProvider {
        /** 返回一组命名状态值。 */
        fun snapshot(): Map<String, String>
    }

    data class Drift(
        val key: String,
        val previous: String?,
        val current: String,
        val atMillis: Long,
    )

    private val lastSnapshot = HashMap<String, String>()
    private val drifts = ArrayDeque<Drift>()
    private val maxDrifts = 64
    private var lastWatchAt: Long = 0

    var onDrift: ((Drift) -> Unit)? = null

    /** 执行一次观察；返回本次检测到的漂移列表。 */
    @Synchronized
    fun watch(provider: StateProvider): List<Drift> {
        val now = time.currentTimeMillis()
        val current = provider.snapshot()
        val detected = ArrayList<Drift>()
        for ((key, value) in current) {
            val previous = lastSnapshot[key]
            if (previous != null && previous != value) {
                val drift = Drift(key, previous, value, now)
                detected.add(drift)
                drifts.addLast(drift)
                while (drifts.size > maxDrifts) drifts.removeFirst()
                runCatching { onDrift?.invoke(drift) }
            }
            lastSnapshot[key] = value
        }
        lastWatchAt = now
        return detected
    }

    /** 最近漂移（诊断用）。 */
    @Synchronized
    fun recentDrifts(): List<Drift> = drifts.toList()

    /** 最近一次观察时间。 */
    fun lastWatchAtMillis(): Long = lastWatchAt

    @Synchronized
    fun reset() {
        lastSnapshot.clear()
        drifts.clear()
        lastWatchAt = 0
    }
}
