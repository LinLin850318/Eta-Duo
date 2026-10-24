package com.spark.noticeflow.sdk

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext

/**
 * 对外 SDK 客户端入口（单例）。
 *
 * 生产级能力：
 * - 完整连接状态机（[ConnectionState]），支持自动重连（指数退避）与心跳保活；
 * - 请求串行化（内部 Mutex）与每请求超时；
 * - 本地令牌桶限流（[SdkRateLimiter]）与幂等操作重试（[SdkRetryPolicy]）；
 * - 本地会话快照（[SdkSessionManager]），无需向宿主查询即可感知会话状态；
 * - 批量能力：dismissAll / getActiveSessions / getHostInfo / getStats；
 * - 内容字段全映射：计时器、双额外按钮、自由跳转、滚动、媒体标记等。
 *
 * 用法：
 * ```
 * val client = NoticeFlowClient.get(context)
 * client.addConnectionListener { state -> ... }
 * scope.launch {
 *     val result = client.postCustom(SdkPostRequest(sessionId = "s1", title = "外卖"))
 * }
 * ```
 */
class NoticeFlowClient private constructor(private val appContext: Context) {

    // ── 连接状态 ──────────────────────────────────────────────────────────

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val connectionState: StateFlow<ConnectionState> = _connectionState

    /** 当前是否已连接。 */
    val isConnected: Boolean
        get() = _connectionState.value is ConnectionState.Connected

    /** 当前绑定/尝试绑定的宿主包名。 */
    val hostPackage: String get() = hostPackageInternal

    @Volatile
    private var hostPackageInternal: String = SdkConstants.DEFAULT_HOST_PACKAGE

    // ── 底层连接 ──────────────────────────────────────────────────────────

    /** 跨线程可见：onServiceConnected 在主线程写入，协程线程轮询读取。 */
    @Volatile
    private var remoteBinder: IBinder? = null

    @Volatile
    private var bound = false

    @Volatile
    private var manualUnbind = false

    private var connection: ServiceConnection? = null

    @Volatile
    private var bindOptions = SdkBindOptions()

    private val clientTag: String = appContext.packageName

    // ── 基础设施 ──────────────────────────────────────────────────────────

    private val listeners = SdkListenerRegistry()
    private val requestMutex = Mutex()
    private val rateLimiter = SdkRateLimiter()
    private val retryPolicy = SdkRetryPolicy()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var heartbeatJob: Job? = null

    @Volatile
    private var reconnectJob: Job? = null

    private var reconnectGeneration = 0

    /** 本地会话快照管理器（接入方可直接读取/监听）。 */
    val sessions: SdkSessionManager = SdkSessionManager()

    // ── 绑定 / 解绑 / 重连 ────────────────────────────────────────────────

    /** 绑定默认宿主（标准版），使用默认绑定选项。 */
    fun bind(): Boolean = bind(SdkConstants.DEFAULT_HOST_PACKAGE, SdkBindOptions())

    /** 绑定指定宿主，使用默认绑定选项。 */
    fun bind(hostPackage: String): Boolean = bind(hostPackage, SdkBindOptions())

    /**
     * 绑定指定宿主并应用连接选项（自动重连/心跳/限流/重试）。
     * 首次调用任何 API 前建议先 bind；API 内部未连接时会自动 bind。
     */
    fun bind(hostPackage: String, options: SdkBindOptions): Boolean {
        if (remoteBinder != null && hostPackageInternal == hostPackage) return true
        manualUnbind = false
        unbindInternal()
        hostPackageInternal = hostPackage
        bindOptions = options

        val intent = Intent(SdkConstants.SERVICE_ACTION).setPackage(hostPackage)
        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                remoteBinder = service
                _connectionState.value = ConnectionState.Connected(hostPackageInternal, null)
                SdkLogger.info("service connected: $name", "client")
                listeners.notifyConnectionState(ConnectionState.Connected(hostPackageInternal, null))
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                onServiceDisconnectedInternal()
            }
        }

        _connectionState.value = ConnectionState.Binding
        listeners.notifyConnectionState(ConnectionState.Binding)
        bound = runCatching {
            appContext.bindService(intent, connection!!, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!bound) {
            _connectionState.value = ConnectionState.Disconnected(
                DisconnectReason.BIND_FAILED,
                "bindService returned false (host not installed or no permission)",
            )
            listeners.notifyConnectionState(
                ConnectionState.Disconnected(
                    DisconnectReason.BIND_FAILED,
                    "bindService returned false",
                ),
            )
        }
        return bound
    }

    /** 解绑并释放连接；重复调用安全。 */
    fun unbind() {
        manualUnbind = true
        unbindInternal()
        _connectionState.value = ConnectionState.Disconnected(DisconnectReason.MANUAL, "unbind()")
        listeners.notifyConnectionState(ConnectionState.Disconnected(DisconnectReason.MANUAL, "unbind()"))
    }

    private fun unbindInternal() {
        stopHeartbeat()
        stopReconnect()
        if (bound) {
            connection?.let { runCatching { appContext.unbindService(it) } }
            bound = false
        }
        connection = null
        remoteBinder = null
    }

    /** 手动触发重连（当前已断开时）。 */
    fun reconnect() {
        if (remoteBinder != null) {
            SdkLogger.info("reconnect() ignored: already connected", "client")
            return
        }
        manualUnbind = false
        scheduleReconnect(delayMs = 0)
    }

    // ── 监听器 ────────────────────────────────────────────────────────────

    /** 注册连接状态监听；返回移除函数。 */
    fun addConnectionListener(listener: ConnectionStateListener): () -> Unit =
        listeners.addConnectionListener(listener)

    /** 移除连接状态监听。 */
    fun removeConnectionListener(listener: ConnectionStateListener) {
        listeners.removeConnectionListener(listener)
    }

    /** 注册宿主变化监听（版本信息变化）；返回移除函数。 */
    fun addHostChangeListener(listener: HostChangeListener): () -> Unit =
        listeners.addHostChangeListener(listener)

    /** 移除宿主变化监听。 */
    fun removeHostChangeListener(listener: HostChangeListener) {
        listeners.removeHostChangeListener(listener)
    }

    // ── 心跳保活 ──────────────────────────────────────────────────────────

    /**
     * 启动心跳：周期性调用 [isAlive] 探测连接，失败自动进入断线处理
     * （触发自动重连）。intervalSec 需大于 0；重复调用会先停止旧心跳。
     */
    fun startHeartbeat(intervalSec: Int = SdkConstants.DEFAULT_HEARTBEAT_INTERVAL_SEC) {
        if (intervalSec <= 0) {
            stopHeartbeat()
            return
        }
        stopHeartbeat()
        heartbeatJob = scope.launch {
            while (true) {
                delay(intervalSec * 1_000L)
                if (manualUnbind) break
                // 未连接时不主动探测：交由重连循环处理，避免与重连的 bind 竞争
                if (remoteBinder == null) continue
                try {
                    isAlive(SdkConstants.HEARTBEAT_TIMEOUT_MS)
                } catch (e: SdkException) {
                    if (manualUnbind) break
                    SdkLogger.warn("heartbeat failed: code=${e.code} msg=${e.message}", "heartbeat")
                    onRemoteError(DisconnectReason.TIMEOUT, "heartbeat failed: ${e.message}")
                }
            }
        }
    }

    /** 停止心跳。 */
    fun stopHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    // ── 核心 API ──────────────────────────────────────────────────────────

    /** 连接自检。 */
    suspend fun ping(timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS): SdkPingResult =
        transactOnce(SdkConstants.TRANS_CODE_PING, timeoutMs,
            write = { data ->
                data.writeString(appContext.packageName)
                data.writeString(clientTag)
            },
        ) { reply ->
            val success = reply.readInt() != 0
            val version = reply.readString() ?: ""
            val message = reply.readString() ?: ""
            SdkPingResult(success, version, message)
        }

    /** 宿主能力列表；未授权/开关关闭返回空列表。 */
    suspend fun getCapabilities(timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS): List<SdkCapability> =
        transactOnce(SdkConstants.TRANS_CODE_GET_CAPABILITIES, timeoutMs,
            write = { data -> data.writeString(appContext.packageName) },
        ) { reply ->
            val count = reply.readInt()
            if (count <= 0) {
                emptyList()
            } else {
                (0 until count).map {
                    (reply.readParcelable<SdkCapability>(SdkCapability::class.java.classLoader)
                        ?: throw SdkException(SdkConstants.CODE_ERROR_UNSUPPORTED, "Host returned null SdkCapability (protocol mismatch or older host)"))
                }
            }
        }

    /** 宿主信息（版本/开关/白名单/上岛模式/限流状态）。 */
    suspend fun getHostInfo(timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS): SdkHostInfo =
        transactOnce(SdkConstants.TRANS_CODE_GET_HOST_INFO, timeoutMs,
            write = { data -> data.writeString(appContext.packageName) },
        ) { reply ->
            (reply.readParcelable<SdkHostInfo>(SdkHostInfo::class.java.classLoader)
                        ?: throw SdkException(SdkConstants.CODE_ERROR_UNSUPPORTED, "Host returned null SdkHostInfo (protocol mismatch or older host)"))
        }

    /**
     * 推送一条自定义实况通知（新建会话）。
     * 本地参数校验失败抛 [SdkValidator.SdkValidationException]；
     * 限流命中返回 code=CODE_ERROR_RATE_LIMITED 的结果。
     */
    suspend fun postCustom(
        request: SdkPostRequest,
        timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS,
    ): SdkPostResult {
        val sanitized = SdkValidator.sanitizeRequest(request)
        if (!rateLimiter.tryAcquire()) {
            return SdkPostResult(
                SdkConstants.CODE_ERROR_RATE_LIMITED, null,
                "Local rate limit exceeded",
            )
        }
        sessions.onSubmitted(sanitized)
        return try {
            val result = transactOnce(SdkConstants.TRANS_CODE_POST_CUSTOM, timeoutMs,
                write = { data ->
                    data.writeString(appContext.packageName)
                    data.writeParcelable(
                        sanitized.copy(
                            apiVersion = SdkConstants.API_VERSION,
                            clientTag = sanitized.clientTag ?: clientTag,
                        ),
                        0,
                    )
                },
            ) { reply ->
                (reply.readParcelable<SdkPostResult>(SdkPostResult::class.java.classLoader)
                        ?: throw SdkException(SdkConstants.CODE_ERROR_UNSUPPORTED, "Host returned null SdkPostResult (protocol mismatch or older host)"))
            }
            sessions.onPostedResult(result)
            result
        } catch (e: SdkException) {
            sessions.onFailure(sanitized.sessionId, e.code, e.message)
            throw e
        }
    }

    /**
     * 更新已有会话（幂等，失败自动重试）。
     */
    suspend fun update(
        request: SdkPostRequest,
        timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS,
    ): SdkPostResult {
        val sanitized = SdkValidator.sanitizeRequest(request)
        if (!rateLimiter.tryAcquire()) {
            return SdkPostResult(
                SdkConstants.CODE_ERROR_RATE_LIMITED, null,
                "Local rate limit exceeded",
            )
        }
        sessions.onUpdateSubmitted(sanitized)
        return withRetry {
            transactOnce(SdkConstants.TRANS_CODE_UPDATE, timeoutMs,
                write = { data ->
                    data.writeString(appContext.packageName)
                    data.writeParcelable(
                        sanitized.copy(
                            apiVersion = SdkConstants.API_VERSION,
                            clientTag = sanitized.clientTag ?: clientTag,
                        ),
                        0,
                    )
                },
            ) { reply ->
                (reply.readParcelable<SdkPostResult>(SdkPostResult::class.java.classLoader)
                        ?: throw SdkException(SdkConstants.CODE_ERROR_UNSUPPORTED, "Host returned null SdkPostResult (protocol mismatch or older host)"))
            }
        }
    }

    /**
     * 关闭会话（幂等，失败自动重试）。
     */
    suspend fun dismiss(
        sessionId: String,
        clientTag: String? = null,
        timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS,
    ): SdkPostResult {
        SdkValidator.validateSessionId(sessionId)
        if (!rateLimiter.tryAcquire()) {
            return SdkPostResult(
                SdkConstants.CODE_ERROR_RATE_LIMITED, null,
                "Local rate limit exceeded",
            )
        }
        val result = withRetry {
            transactOnce(SdkConstants.TRANS_CODE_DISMISS, timeoutMs,
                write = { data ->
                    data.writeString(appContext.packageName)
                    data.writeString(sessionId)
                    data.writeString(clientTag ?: this.clientTag)
                },
            ) { reply ->
                (reply.readParcelable<SdkPostResult>(SdkPostResult::class.java.classLoader)
                        ?: throw SdkException(SdkConstants.CODE_ERROR_UNSUPPORTED, "Host returned null SdkPostResult (protocol mismatch or older host)"))
            }
        }
        if (result.code == SdkConstants.CODE_OK) {
            sessions.onDismissed(sessionId)
        }
        return result
    }

    /**
     * 批量关闭本应用全部会话（幂等，失败自动重试）。
     */
    suspend fun dismissAll(timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS): SdkDismissAllResult {
        if (!rateLimiter.tryAcquire(1)) {
            return SdkDismissAllResult(
                SdkConstants.CODE_ERROR_RATE_LIMITED, 0,
                "Local rate limit exceeded",
            )
        }
        val result = withRetry {
            transactOnce(SdkConstants.TRANS_CODE_DISMISS_ALL, timeoutMs,
                write = { data -> data.writeString(appContext.packageName) },
            ) { reply ->
                (reply.readParcelable<SdkDismissAllResult>(SdkDismissAllResult::class.java.classLoader)
                        ?: throw SdkException(SdkConstants.CODE_ERROR_UNSUPPORTED, "Host returned null SdkDismissAllResult (protocol mismatch or older host)"))
            }
        }
        if (result.code == SdkConstants.CODE_OK) {
            sessions.dismissAllLocal()
        }
        return result
    }

    /**
     * 查询本应用在宿主上的活跃会话。
     */
    suspend fun getActiveSessions(timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS): List<SdkSessionInfo> =
        withRetry {
            transactOnce(SdkConstants.TRANS_CODE_GET_ACTIVE_SESSIONS, timeoutMs,
                write = { data -> data.writeString(appContext.packageName) },
            ) { reply ->
                val count = reply.readInt()
                if (count <= 0) {
                    emptyList()
                } else {
                    (0 until count).map {
                        (reply.readParcelable<SdkSessionInfo>(SdkSessionInfo::class.java.classLoader)
                        ?: throw SdkException(SdkConstants.CODE_ERROR_UNSUPPORTED, "Host returned null SdkSessionInfo (protocol mismatch or older host)"))
                    }
                }
            }
        }

    /** 调用统计（活跃会话数/总调用/限流状态/配额）。 */
    suspend fun getStats(timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS): SdkStats =
        transactOnce(SdkConstants.TRANS_CODE_GET_STATS, timeoutMs,
            write = { data -> data.writeString(appContext.packageName) },
        ) { reply ->
            (reply.readParcelable<SdkStats>(SdkStats::class.java.classLoader)
                        ?: throw SdkException(SdkConstants.CODE_ERROR_UNSUPPORTED, "Host returned null SdkStats (protocol mismatch or older host)"))
        }

    /** 宿主服务是否存活（无需授权，用于预检）。 */
    suspend fun isAlive(timeoutMs: Long = 3_000): Boolean =
        transactOnce(SdkConstants.TRANS_CODE_IS_ALIVE, timeoutMs,
            write = { data -> data.writeString(appContext.packageName) },
        ) { reply ->
            reply.readInt() != 0
        }

    // ── 内部实现 ──────────────────────────────────────────────────────────

    /** 通用 Parcel 事务：确保连接 → 串行化 → 写请求 → 读回复。 */
    private suspend fun <T> transactOnce(
        code: Int,
        timeoutMs: Long,
        write: (Parcel) -> Unit,
        read: (Parcel) -> T,
    ): T {
        val binder = ensureConnected(timeoutMs)
        // 注意：Binder.transact 是阻塞调用，且不可被协程取消中断——因此
        // 1) 必须切到 IO 线程执行，避免调用方在主线程时 ANR；
        // 2) withTimeout 只覆盖"等待连接/等待锁/后续解析"，对已在执行的 transact 不生效，
        //    真正的兜底是宿主侧每个事务都有 try/catch 且不长时间持锁。
        return withTimeout(timeoutMs) {
            withContext(Dispatchers.IO) {
            requestMutex.withLock {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    write(data)
                    try {
                        binder.transact(code, data, reply, 0)
                    } catch (e: RemoteException) {
                        onRemoteError(DisconnectReason.REMOTE_ERROR, e.message ?: "Remote error")
                        throw SdkException(
                            SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE,
                            e.message ?: "Remote error",
                        )
                    }
                    read(reply)
                } catch (e: SdkException) {
                    throw e
                } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                    // 请求超时：单独映射为「服务不可用」，区别于协议不兼容
                    SdkLogger.warn("transact $code timed out", "transact")
                    throw SdkException(
                        SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE,
                        "Request timed out",
                    )
                } catch (e: Exception) {
                    // Parcel 协议不匹配 / 序列化失败：视为宿主版本不兼容
                    SdkLogger.error("transact $code failed: ${e.message}", "transact")
                    throw SdkException(
                        SdkConstants.CODE_ERROR_UNSUPPORTED,
                        "Protocol mismatch on transact $code: ${e.message}",
                    )
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            }
            }
        }
    }

    /** 幂等操作重试包装。 */
    private suspend fun <T> withRetry(block: suspend () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: SdkException) {
                if (retryPolicy.shouldRetry(attempt, e.code)) {
                    val delayMs = retryPolicy.nextDelayMs(attempt)
                    SdkLogger.warn(
                        "retrying after failure (attempt=$attempt, delay=${delayMs}ms): ${e.message}",
                        "retry",
                    )
                    delay(delayMs)
                    attempt++
                } else {
                    throw e
                }
            }
        }
    }

    /** 确保已与宿主建立连接：未绑定则先 bind，并在超时内等待 binder。 */
    private suspend fun ensureConnected(timeoutMs: Long): IBinder {
        remoteBinder?.let { return it }
        if (!bound) {
            if (!bind(hostPackageInternal, bindOptions)) {
                throw SdkException(
                    SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE,
                    "Service not available (bind failed)",
                )
            }
        }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            remoteBinder?.let { return it }
            if (System.currentTimeMillis() >= deadline) {
                onRemoteError(DisconnectReason.TIMEOUT, "Bind timed out")
                throw SdkException(SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE, "Bind timed out")
            }
            delay(50)
        }
    }

    /** 服务断开回调（宿主主动断开/回收）。 */
    private fun onServiceDisconnectedInternal() {
        remoteBinder = null
        _connectionState.value = ConnectionState.Disconnected(
            DisconnectReason.SERVICE_DISCONNECTED,
            "host service disconnected",
        )
        listeners.notifyConnectionState(
            ConnectionState.Disconnected(DisconnectReason.SERVICE_DISCONNECTED, "host service disconnected"),
        )
        if (!manualUnbind && bindOptions.autoReconnect) {
            scheduleReconnect(delayMs = SdkConstants.RECONNECT_BASE_DELAY_MS)
        }
    }

    /** IPC 远程错误：断线并（可选）触发自动重连。 */
    private fun onRemoteError(reason: DisconnectReason, message: String?) {
        remoteBinder = null
        _connectionState.value = ConnectionState.Disconnected(reason, message)
        listeners.notifyConnectionState(ConnectionState.Disconnected(reason, message))
        if (!manualUnbind && bindOptions.autoReconnect) {
            scheduleReconnect(delayMs = SdkConstants.RECONNECT_BASE_DELAY_MS)
        }
    }

    /** 调度自动重连（幂等：同一代只允许一个重连循环）。 */
    private fun scheduleReconnect(delayMs: Long) {
        val generation = ++reconnectGeneration
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            var attempt = 0
            var nextDelay = delayMs
            while (true) {
                if (manualUnbind || generation != reconnectGeneration) return@launch
                if (remoteBinder != null) {
                    _connectionState.value = ConnectionState.Connected(hostPackageInternal, null)
                    listeners.notifyConnectionState(ConnectionState.Connected(hostPackageInternal, null))
                    return@launch
                }
                if (nextDelay > 0) {
                    _connectionState.value = ConnectionState.Reconnecting(attempt, nextDelay)
                    listeners.notifyConnectionState(ConnectionState.Reconnecting(attempt, nextDelay))
                    delay(nextDelay)
                }
                if (SdkConstants.RECONNECT_MAX_ATTEMPTS > 0 &&
                    attempt >= SdkConstants.RECONNECT_MAX_ATTEMPTS
                ) {
                    SdkLogger.warn("reconnect giving up after $attempt attempts", "reconnect")
                    _connectionState.value = ConnectionState.Disconnected(
                        DisconnectReason.SERVICE_DISCONNECTED,
                        "reconnect attempts exhausted",
                    )
                    listeners.notifyConnectionState(
                        ConnectionState.Disconnected(
                            DisconnectReason.SERVICE_DISCONNECTED,
                            "reconnect attempts exhausted",
                        ),
                    )
                    return@launch
                }
                val ok = runCatching { bind(hostPackageInternal, bindOptions) }.getOrDefault(false)
                attempt++
                if (ok && remoteBinder != null) {
                    SdkLogger.info("reconnected after $attempt attempt(s)", "reconnect")
                    return@launch
                }
                nextDelay = (SdkConstants.RECONNECT_BASE_DELAY_MS *
                    (1L shl attempt.coerceAtMost(5)))
                    .coerceAtMost(SdkConstants.RECONNECT_MAX_DELAY_MS)
            }
        }
    }

    /** 停止重连循环。 */
    private fun stopReconnect() {
        reconnectGeneration++
        reconnectJob?.cancel()
        reconnectJob = null
    }

    // ── 便捷 API（3.6.0）：三档上岛目标 + 极简发岛 ─────────────────────────

    /** 只用实况通知。 */
    suspend fun postLiveUpdate(
        request: SdkPostRequest,
        timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS,
    ): SdkPostResult = postCustom(
        request.copy(islandTarget = SdkConstants.ISLAND_TARGET_LIVE_UPDATE), timeoutMs,
    )

    /** 只用超级岛；宿主不支持时返回 code=CODE_ERROR_UNSUPPORTED，不会静默降级。 */
    suspend fun postSuperIsland(
        request: SdkPostRequest,
        timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS,
    ): SdkPostResult = postCustom(
        request.copy(islandTarget = SdkConstants.ISLAND_TARGET_SUPER_ISLAND), timeoutMs,
    )

    /** 自动：超级岛优先，不可用时降级为实况通知（默认行为）。 */
    suspend fun postAuto(
        request: SdkPostRequest,
        timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS,
    ): SdkPostResult = postCustom(
        request.copy(islandTarget = SdkConstants.ISLAND_TARGET_AUTO), timeoutMs,
    )

    /**
     * 一行发岛（最常用）：
     * ```
     * val r = client.postIsland(title = "下载中", text = "文件.zip", progress = 42, progressMax = 100)
     * ```
     * @param target 见 [SdkConstants.ISLAND_TARGET_AUTO] / [SdkConstants.ISLAND_TARGET_LIVE_UPDATE] / [SdkConstants.ISLAND_TARGET_SUPER_ISLAND]
     * @return 结果里的 `islandMode` 会告诉你实际落在 super_island 还是 live_update
     */
    suspend fun postIsland(
        title: String,
        text: String = "",
        sessionId: String = "sdk-" + appContext.packageName + "-" + System.currentTimeMillis(),
        target: String = SdkConstants.ISLAND_TARGET_AUTO,
        capsule: String? = null,
        progress: Int? = null,
        progressMax: Int? = null,
        timeoutSec: Int = 0,
        iconUri: String? = null,
        clickIntentUri: String? = null,
        showDismissAction: Boolean = true,
        clientTag: String? = null,
        /** 仅超级岛：息屏文案（模板 aodTitle），缺省用胶囊第一行 */
        aodTitle: String? = null,
        /** 仅超级岛：胶囊第二行（模板 ticker），缺省用胶囊内容 */
        ticker: String? = null,
        /** 仅超级岛：是否展开悬浮；null 跟随宿主「超级岛展开」设置 */
        floatEnabled: Boolean? = null,
        /** 仅超级岛：是否发光；null 跟随宿主「超级岛发光」设置 */
        glowEnabled: Boolean? = null,
        timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS,
    ): SdkPostResult = postCustom(
        SdkPostRequest(
            sessionId = sessionId,
            title = title,
            text = text,
            capsule = capsule,
            progress = progress,
            progressMax = progressMax,
            timeoutSec = timeoutSec,
            iconUri = iconUri,
            clickIntentUri = clickIntentUri,
            showDismissAction = showDismissAction,
            clientTag = clientTag,
            islandTarget = target,
            aodTitle = aodTitle,
            ticker = ticker,
            floatEnabled = floatEnabled,
            glowEnabled = glowEnabled,
        ),
        timeoutMs,
    )

    /** 原地更新进度（同一个 sessionId）。 */
    suspend fun updateProgress(
        sessionId: String,
        progress: Int,
        progressMax: Int = 100,
        text: String? = null,
        target: String = SdkConstants.ISLAND_TARGET_AUTO,
        timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS,
    ): SdkPostResult = update(
        SdkPostRequest(
            sessionId = sessionId,
            title = "",
            text = text.orEmpty(),
            progress = progress,
            progressMax = progressMax,
            islandTarget = target,
        ),
        timeoutMs,
    )

    /** 撤岛（不改变原有业务状态）。 */
    suspend fun dismissIsland(
        sessionId: String,
        timeoutMs: Long = SdkConstants.DEFAULT_TIMEOUT_MS,
    ): SdkPostResult = dismiss(sessionId, timeoutMs = timeoutMs)

    companion object {
        @Volatile
        private var instance: NoticeFlowClient? = null

        /** 获取单例（进程内唯一）。 */
        fun get(context: Context): NoticeFlowClient =
            instance ?: synchronized(this) {
                instance ?: NoticeFlowClient(context.applicationContext).also { instance = it }
            }
    }
}

/** SDK 异常：code 见 [SdkConstants.CODE_*]。 */
class SdkException(val code: Int, message: String) : Exception(message)
