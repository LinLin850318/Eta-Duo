package com.spark.noticeflow.sdk

/**
 * SDK 连接状态机。
 *
 * 状态流转：
 * ```
 * Idle ──bind()──▶ Binding ──onServiceConnected──▶ Connected
 *                    │                                   │
 *                    │ bind 失败/超时                    │ onServiceDisconnected / RemoteException
 *                    ▼                                   ▼
 *                Disconnected ◀─────────── Reconnecting（自动重连：指数退避）
 *                    ▲                                   │
 *                    └──────── reconnect() 成功 ──────────┘
 * ```
 *
 * 通过 [NoticeFlowClient.connectionState]（StateFlow）观察，
 * 或注册 [ConnectionStateListener] 获取回调。
 */
sealed interface ConnectionState {

    /** 初始态：从未绑定过宿主。 */
    data object Idle : ConnectionState

    /** 正在绑定远程服务（bindService 已发出，等待 onServiceConnected）。 */
    data object Binding : ConnectionState

    /** 已连接：hostPackage 为当前宿主包名，version 为宿主 API 版本（首次连接时可为空）。 */
    data class Connected(
        val hostPackage: String,
        val version: String? = null,
    ) : ConnectionState

    /** 已断开：reason 给出原因，message 为附加信息（可为 null）。 */
    data class Disconnected(
        val reason: DisconnectReason,
        val message: String? = null,
    ) : ConnectionState

    /** 自动重连中：attempt 为第几次尝试，nextDelayMs 为下次尝试前的等待毫秒数。 */
    data class Reconnecting(
        val attempt: Int,
        val nextDelayMs: Long,
    ) : ConnectionState
}

/** 断开原因，供调用方区分「可恢复」与「不可恢复」的断连。 */
enum class DisconnectReason {
    /** 主动 unbind() 或未绑定就断开。 */
    MANUAL,

    /** 宿主服务被系统回收 / 崩溃（onServiceDisconnected）。可自动重连。 */
    SERVICE_DISCONNECTED,

    /** bindService 返回 false（宿主未安装 / 服务不可见 / 无权限）。 */
    BIND_FAILED,

    /** IPC 调用抛 RemoteException。可自动重连。 */
    REMOTE_ERROR,

    /** 请求超时（bind 等待或 IPC 调用超时）。 */
    TIMEOUT,

    /** 宿主包名在设备上不存在。 */
    HOST_NOT_INSTALLED,
}
