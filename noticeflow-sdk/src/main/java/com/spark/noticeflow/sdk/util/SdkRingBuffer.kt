package com.spark.noticeflow.sdk.util

import java.util.concurrent.atomic.AtomicInteger

/**
 * 固定容量环形缓冲：SDK 内部事件/日志/指标的滚动窗口。
 * 写入满时覆盖最旧条目；[snapshot] 返回按写入顺序排列的副本。
 * 非 Android 依赖（纯 JVM）。
 */
class SdkRingBuffer<T>(private val capacity: Int) {

    private val buffer = arrayOfNulls<Any?>(capacity)
    private val cursor = AtomicInteger(0)

    init {
        require(capacity > 0) { "capacity must be > 0" }
    }

    /** 写入一个条目，返回被覆盖的旧条目（可能为 null）。 */
    fun add(item: T): T? {
        val index = cursor.getAndIncrement()
        val slot = index % capacity
        @Suppress("UNCHECKED_CAST")
        val replaced = buffer[slot] as T?
        buffer[slot] = item
        return replaced
    }

    /** 已写入的条目数（最多 capacity）。 */
    fun count(): Int = cursor.get().coerceAtMost(capacity)

    /** 按写入顺序返回全部条目（可能少于 capacity）。 */
    fun snapshot(): List<T> {
        val size = count()
        val start = if (cursor.get() < capacity) 0 else cursor.get() % capacity
        val result = ArrayList<T>(size)
        for (i in 0 until size) {
            @Suppress("UNCHECKED_CAST")
            result.add(buffer[(start + i) % capacity] as T)
        }
        return result
    }

    /** 清空。 */
    fun clear() {
        for (i in buffer.indices) buffer[i] = null
        cursor.set(0)
    }

    /** 是否已写满一轮。 */
    fun isFull(): Boolean = cursor.get() >= capacity
}
