package com.spark.noticeflow.sdk

import java.util.concurrent.CopyOnWriteArrayList

/**
 * SDK 监听器集合：连接状态监听 + 宿主版本监听。
 *
 * [NoticeFlowClient] 持有单例集合；接入方通过
 * [NoticeFlowClient.setConnectionListener] / [addHostChangeListener] 注册。
 */

/** 连接状态回调：state 变化时触发（含重连尝试中的 Reconnecting）。 */
fun interface ConnectionStateListener {
    fun onConnectionStateChanged(state: ConnectionState)
}

/** 宿主版本信息回调：ping/getHostInfo 获取到宿主版本或宿主变化时触发。 */
fun interface HostChangeListener {
    fun onHostChanged(hostPackage: String, version: String?)
}

/** 内部监听器注册表（线程安全）。 */
internal class SdkListenerRegistry {

    private val connectionListeners = CopyOnWriteArrayList<ConnectionStateListener>()
    private val hostListeners = CopyOnWriteArrayList<HostChangeListener>()

    fun addConnectionListener(listener: ConnectionStateListener): () -> Unit {
        connectionListeners.addIfAbsent(listener)
        return { connectionListeners.remove(listener) }
    }

    fun removeConnectionListener(listener: ConnectionStateListener) {
        connectionListeners.remove(listener)
    }

    fun addHostChangeListener(listener: HostChangeListener): () -> Unit {
        hostListeners.addIfAbsent(listener)
        return { hostListeners.remove(listener) }
    }

    fun removeHostChangeListener(listener: HostChangeListener) {
        hostListeners.remove(listener)
    }

    fun notifyConnectionState(state: ConnectionState) {
        connectionListeners.forEach { it.onConnectionStateChanged(state) }
    }

    fun notifyHostChanged(hostPackage: String, version: String?) {
        hostListeners.forEach { it.onHostChanged(hostPackage, version) }
    }

    fun clear() {
        connectionListeners.clear()
        hostListeners.clear()
    }
}
