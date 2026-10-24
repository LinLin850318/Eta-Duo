package com.spark.noticeflow.sdk.util

/**
 * 秒表：测量一段操作的耗时（毫秒/微秒），支持分段与复用。
 */
class SdkStopwatch {

    private var startNanos: Long = 0
    private var running: Boolean = false

    /** 启动（若已在运行则复位后启动）。 */
    fun start(): SdkStopwatch {
        startNanos = System.nanoTime()
        running = true
        return this
    }

    /** 停止并返回已过毫秒数。 */
    fun stop(): Long {
        val elapsed = elapsedMillis()
        running = false
        return elapsed
    }

    /** 当前已过毫秒数（运行中或已停止均可读）。 */
    fun elapsedMillis(): Long =
        if (running) (System.nanoTime() - startNanos) / 1_000_000L else 0L

    /** 当前已过微秒数。 */
    fun elapsedMicros(): Long =
        if (running) (System.nanoTime() - startNanos) / 1_000L else 0L

    val isRunning: Boolean get() = running

    companion object {
        /** 便捷：同步测量一段代码并返回耗时（ms）。 */
        inline fun <T> measure(block: () -> T): Pair<T, Long> {
            val sw = SdkStopwatch().start()
            val result = block()
            return result to sw.stop()
        }
    }
}
