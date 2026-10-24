package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 自适应调度器：周期性地执行「应用探测 + 策略刷新 + 统计导出」，
 * 保证自适应能力在后台持续收敛（无需第三方接入、也无需用户操作）。
 *
 * 调度项：
 * - 探测任务：按 [probeIntervalMillis] 周期性探测候选应用；
 * - 统计导出：按 [statsIntervalMillis] 周期回调 [onStatsTick]。
 */
class SdkAdaptiveScheduler(
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    /** 调度任务：一次周期执行。 */
    fun interface Task {
        /** 执行并返回是否成功。 */
        fun run(): Boolean
    }

    private val probeTask = HashMap<String, Task>()
    private var probeIntervalMillis = DEFAULT_PROBE_INTERVAL_MILLIS
    private var statsIntervalMillis = DEFAULT_STATS_INTERVAL_MILLIS
    private var lastProbeAt: Long = 0
    private var lastStatsAt: Long = 0
    private var running = false

    /** 注册一个周期性探测任务（按包名去重）。 */
    fun registerProbeTask(key: String, task: Task, intervalMillis: Long = probeIntervalMillis) {
        probeTask[key] = task
        if (intervalMillis > 0) probeIntervalMillis = intervalMillis
    }

    fun removeProbeTask(key: String) = probeTask.remove(key)

    /** 统计回调（宿主注入：用于导出指标到 SDK 管理页）。 */
    var onStatsTick: (() -> Unit)? = null

    /** 启动调度（幂等）。 */
    fun start() {
        running = true
        lastProbeAt = time.currentTimeMillis()
        lastStatsAt = time.currentTimeMillis()
    }

    /** 停止调度。 */
    fun stop() {
        running = false
    }

    val isRunning: Boolean get() = running

    /**
     * 执行一轮调度（由宿主在协程循环/定时器回调中调用）。
     * @return 执行的任务数。
     */
    fun tick(): Int {
        if (!running) return 0
        var executed = 0
        val now = time.currentTimeMillis()

        if (now - lastProbeAt >= probeIntervalMillis) {
            lastProbeAt = now
            for ((key, task) in probeTask) {
                val ok = runCatching { task.run() }.getOrDefault(false)
                if (ok) executed++
            }
        }

        if (now - lastStatsAt >= statsIntervalMillis) {
            lastStatsAt = now
            runCatching { onStatsTick?.invoke() }
            executed++
        }
        return executed
    }

    /** 调度状态快照（诊断用）。 */
    fun snapshot(): Map<String, Any> = linkedMapOf(
        "running" to running,
        "probeTasks" to probeTask.size,
        "probeIntervalMillis" to probeIntervalMillis,
        "statsIntervalMillis" to statsIntervalMillis,
        "lastProbeAt" to lastProbeAt,
        "lastStatsAt" to lastStatsAt,
    )

    fun reset() {
        probeTask.clear()
        running = false
        lastProbeAt = 0
        lastStatsAt = 0
    }

    companion object {
        private const val DEFAULT_PROBE_INTERVAL_MILLIS = 5 * 60_000L
        private const val DEFAULT_STATS_INTERVAL_MILLIS = 60_000L
    }
}
