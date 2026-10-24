package com.spark.noticeflow.sdk

import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList

/**
 * SDK 内部日志：统一 tag、分级输出、内存环形缓冲。
 *
 * 设计目标：
 * - 第三方集成排查时无需逐行追源码：最近 [RING_BUFFER_SIZE] 条日志可通过 [dumpRingBuffer] 取出；
 * - 生产环境可整体关闭（[isEnabled] = false），零开销；
 * - 通过 [setLevel] 控制输出级别（默认 WARN，仅暴露异常；调试期可调 DEBUG）。
 */
object SdkLogger {

    const val TAG = "NoticeFlowSdk"

    /** 环形缓冲容量。 */
    const val RING_BUFFER_SIZE = 200

    /** 日志级别：数值越大越详细。 */
    const val LEVEL_ERROR = 1
    const val LEVEL_WARN = 2
    const val LEVEL_INFO = 3
    const val LEVEL_DEBUG = 4

    /** 当前输出级别。 */
    @Volatile
    var level: Int = LEVEL_WARN

    /** 全局开关：关闭后不产生任何输出与缓冲。 */
    @Volatile
    var isEnabled: Boolean = true

    /** 环形缓冲条目。 */
    data class Entry(
        val level: Int,
        val message: String,
        val timestampMillis: Long,
        val threadName: String,
    ) {
        val levelTag: String
            get() = when (level) {
                LEVEL_ERROR -> "E"
                LEVEL_WARN -> "W"
                LEVEL_INFO -> "I"
                LEVEL_DEBUG -> "D"
                else -> "?"
            }
    }

    private val buffer = ArrayDeque<Entry>(RING_BUFFER_SIZE)
    private val listeners = CopyOnWriteArrayList<(Entry) -> Unit>()

    /**
     * 记录一条日志：按 [level] 过滤输出到 logcat，同时写入环形缓冲。
     * 调用方可传自定义 tag 段（如 "SdkSessionManager"）拼在统一 TAG 后。
     */
    fun log(level: Int, message: String, tag: String = "") {
        if (!isEnabled) return
        val fullTag = if (tag.isBlank()) TAG else "$TAG:$tag"
        when (level) {
            LEVEL_ERROR -> Log.e(fullTag, message)
            LEVEL_WARN -> Log.w(fullTag, message)
            LEVEL_INFO -> Log.i(fullTag, message)
            LEVEL_DEBUG -> Log.d(fullTag, message)
        }
        if (level <= this.level) {
            synchronized(buffer) {
                if (buffer.size >= RING_BUFFER_SIZE) buffer.removeFirst()
                buffer.addLast(
                    Entry(
                        level = level,
                        message = message,
                        timestampMillis = System.currentTimeMillis(),
                        threadName = Thread.currentThread().name,
                    ),
                )
            }
            listeners.forEach { it(Entry(level, message, System.currentTimeMillis(), Thread.currentThread().name)) }
        }
    }

    fun error(message: String, tag: String = "") = log(LEVEL_ERROR, message, tag)
    fun warn(message: String, tag: String = "") = log(LEVEL_WARN, message, tag)
    fun info(message: String, tag: String = "") = log(LEVEL_INFO, message, tag)
    fun debug(message: String, tag: String = "") = log(LEVEL_DEBUG, message, tag)

    /** 取出环形缓冲中的最近日志（旧→新）。 */
    fun dumpRingBuffer(): List<Entry> = synchronized(buffer) { buffer.toList() }

    /** 注册日志监听（如接入方自己的日志系统）；返回后可用于移除。 */
    fun addListener(listener: (Entry) -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    /** 清空环形缓冲。 */
    fun clear() = synchronized(buffer) { buffer.clear() }
}
