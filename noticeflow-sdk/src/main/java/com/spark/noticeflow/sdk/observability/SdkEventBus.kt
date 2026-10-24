package com.spark.noticeflow.sdk.observability

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 内部事件总线：SDK 内部事件的发布/订阅。
 * 事件类型：连接状态变化、能力变化、会话变化、指标阈值告警等。
 *
 * 用法：
 * ```
 * eventBus.subscribe("connection") { event -> ... }
 * eventBus.publish("connection", SdkEvent("connected", mapOf("host" to "com.spark.noticeflow")))
 * ```
 */
class SdkEventBus {

    /** 一条事件。 */
    data class SdkEvent(
        val type: String,
        val payload: Map<String, Any?>,
        val atMillis: Long = System.currentTimeMillis(),
    )

    private val subscribers = ConcurrentHashMap<String, CopyOnWriteArrayList<(SdkEvent) -> Unit>>()
    private val replayBuffer = ArrayDeque<SdkEvent>()
    private val maxReplay = 64

    /** 订阅某类事件；返回取消订阅函数。 */
    fun subscribe(type: String, handler: (SdkEvent) -> Unit): () -> Unit {
        val list = subscribers.computeIfAbsent(type) { CopyOnWriteArrayList() }
        list.add(handler)
        return { list.remove(handler) }
    }

    /** 发布事件（同步投递到当前订阅者；新订阅者不收到历史事件）。 */
    fun publish(type: String, payload: Map<String, Any?>) {
        val event = SdkEvent(type, payload)
        subscribers[type]?.forEach { handler ->
            runCatching { handler(event) }
        }
        synchronized(this) {
            replayBuffer.addLast(event)
            while (replayBuffer.size > maxReplay) replayBuffer.removeFirst()
        }
    }

    /** 最近事件（诊断用）。 */
    fun recentEvents(): List<SdkEvent> = synchronized(this) { replayBuffer.toList() }

    /** 某类型订阅者数量（诊断用）。 */
    fun subscriberCount(type: String): Int = subscribers[type]?.size ?: 0

    fun clear() {
        subscribers.clear()
        synchronized(this) { replayBuffer.clear() }
    }

    companion object {
        const val TYPE_CONNECTION = "connection"
        const val TYPE_CAPABILITY = "capability"
        const val TYPE_SESSION = "session"
        const val TYPE_ALERT = "alert"
    }
}
