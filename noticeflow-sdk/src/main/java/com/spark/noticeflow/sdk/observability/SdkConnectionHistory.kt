package com.spark.noticeflow.sdk.observability

import com.spark.noticeflow.sdk.util.SdkRingBuffer

/**
 * 连接状态历史：记录连接状态机的每次迁移（时间 + 状态 + 原因），
 * 用于诊断"什么时候断的、为什么断"以及稳定性评估。
 */
class SdkConnectionHistory(private val capacity: Int = 64) {

    data class StateChange(
        val atMillis: Long,
        val from: String,
        val to: String,
        val reason: String,
    )

    private val buffer = SdkRingBuffer<StateChange>(capacity)

    fun record(from: String, to: String, reason: String) {
        buffer.add(StateChange(System.currentTimeMillis(), from, to, reason))
    }

    fun snapshot(): List<StateChange> = buffer.snapshot()

    /** 最近一次状态迁移。 */
    fun lastChange(): StateChange? = buffer.snapshot().lastOrNull()

    fun clear() = buffer.clear()

    /** 状态变化次数（诊断：频繁抖动说明连接不稳定）。 */
    fun changeCount(): Int = buffer.count()
}
