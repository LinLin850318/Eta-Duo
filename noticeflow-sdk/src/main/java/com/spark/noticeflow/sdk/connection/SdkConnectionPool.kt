package com.spark.noticeflow.sdk.connection

import com.spark.noticeflow.sdk.SdkConstants

/**
 * 多宿主连接池：同一进程内可管理标准版/澎湃版（或未来更多宿主）的多条连接，
 * 提供按包名取连接、自动故障转移（failover）与统一关闭。
 *
 * 典型用法：
 * ```
 * val pool = SdkConnectionPool()
 * pool.register(SdkConstants.HOST_PACKAGE_STANDARD, primary = true)
 * pool.register(SdkConstants.HOST_PACKAGE_HYPER)
 * val target = pool.select()            // 优先 primary 且非熔断的连接
 * pool.reportFailure(target, success = false)
 * ```
 */
class SdkConnectionPool {

    /** 单个宿主的连接登记。 */
    data class HostEntry(
        val hostPackage: String,
        val primary: Boolean,
        @Volatile var circuitBreaker: SdkCircuitBreaker? = null,
        @Volatile var connected: Boolean = false,
        @Volatile var lastError: String? = null,
    )

    private val entries = LinkedHashMap<String, HostEntry>()
    private val lock = Any()

    /** 注册一个宿主；[primary] 表示默认优先（故障转移时优先回切）。 */
    fun register(hostPackage: String, primary: Boolean = false): HostEntry = synchronized(lock) {
        entries[hostPackage] = HostEntry(hostPackage = hostPackage, primary = primary)
        entries[hostPackage]!!
    }

    /** 注销一个宿主。 */
    fun unregister(hostPackage: String) = synchronized(lock) { entries.remove(hostPackage) }

    /** 注册连接回调（熔断器按宿主独立）。 */
    fun attachCircuitBreaker(hostPackage: String, breaker: SdkCircuitBreaker) = synchronized(lock) {
        entries[hostPackage]?.circuitBreaker = breaker
    }

    fun setConnected(hostPackage: String, connected: Boolean) = synchronized(lock) {
        entries[hostPackage]?.let { it.connected = connected }
    }

    fun setLastError(hostPackage: String, error: String?) = synchronized(lock) {
        entries[hostPackage]?.lastError = error
    }

    fun get(hostPackage: String): HostEntry? = synchronized(lock) { entries[hostPackage] }

    /**
     * 选一个可用目标：优先 primary 且已连接且未熔断；否则回退到任意未熔断的已连接宿主。
     * 全部不可用时返回 primary 条目（由调用方决定重试还是报错）。
     */
    fun select(): HostEntry? = synchronized(lock) {
        val connected = entries.values.filter { it.connected && !isTripped(it) }
        if (connected.isEmpty()) {
            entries.values.firstOrNull()
        } else {
            connected.firstOrNull { it.primary } ?: connected.first()
        }
    }

    /** 报告一次调用结果：更新熔断器状态。 */
    fun reportResult(hostPackage: String, success: Boolean) = synchronized(lock) {
        entries[hostPackage]?.circuitBreaker?.onResult(success)
    }

    fun reportFailure(hostPackage: String) = reportResult(hostPackage, success = false)

    /** 全部宿主包名（诊断用）。 */
    fun hostPackages(): List<String> = synchronized(lock) { entries.keys.toList() }

    /** 连接概览（诊断转储用）。 */
    fun snapshot(): List<HostEntry> = synchronized(lock) { entries.values.toList() }

    fun clear() = synchronized(lock) {
        entries.clear()
    }

    private fun isTripped(entry: HostEntry): Boolean =
        entry.circuitBreaker?.currentState == SdkCircuitBreaker.State.OPEN
}
