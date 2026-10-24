package com.spark.noticeflow.sdk.capability

import com.spark.noticeflow.sdk.SdkCapability
import com.spark.noticeflow.sdk.SdkConstants
import java.util.concurrent.ConcurrentHashMap

/**
 * 能力注册表：维护「宿主声明的能力」与「客户端期望的能力」，
 * 支持协商查询（某能力是否可用）与能力降级路径选择。
 *
 * 典型流程：
 * 1. 客户端绑定后调用 getCapabilities()；
 * 2. 宿主返回可用能力列表；
 * 3. 客户端 [upsert] 到本注册表；
 * 4. 每次业务调用前 [isAvailable] 判断，不可用时走 [SdkDegradationPlanner] 的降级。
 */
class SdkCapabilityRegistry {

    private val capabilities = ConcurrentHashMap<String, SdkCapability>()
    private val lastSyncAtMillis = java.util.concurrent.atomic.AtomicLong(0L)

    /** 整体更新能力集（getCapabilities 结果）。 */
    fun sync(caps: List<SdkCapability>) {
        capabilities.clear()
        caps.forEach { capabilities[it.name] = it }
        lastSyncAtMillis.set(System.currentTimeMillis())
    }

    /** 单条更新（宿主推送/本地探测结果）。 */
    fun upsert(cap: SdkCapability) {
        capabilities[cap.name] = cap
        lastSyncAtMillis.set(System.currentTimeMillis())
    }

    /** 查询某能力是否可用（未声明视为不可用）。 */
    fun isAvailable(name: String): Boolean =
        capabilities[name]?.supported == true

    /** 获取能力（可能为 null）。 */
    fun get(name: String): SdkCapability? = capabilities[name]

    /** 全部能力。 */
    fun all(): List<SdkCapability> = capabilities.values.toList()

    /** 可用能力名列表。 */
    fun availableNames(): Set<String> =
        capabilities.values.filter { it.supported }.map { it.name }.toSet()

    /** 是否有任意可用能力（SDK 总开关之外的快速判断）。 */
    fun hasAny(): Boolean = capabilities.values.any { it.supported }

    /** 上次同步时间。 */
    fun lastSyncAt(): Long = lastSyncAtMillis.get()

    /** 清空（解绑时）。 */
    fun clear() {
        capabilities.clear()
    }

    /** 快捷检查：标准能力集合中哪些可用（诊断用）。 */
    fun describe(): String = capabilities.values.joinToString(",") { "${it.name}=${it.supported}" }

    companion object {
        /** 标准能力常量快捷入口。 */
        val STANDARD_CAPABILITIES = setOf(
            SdkConstants.CAP_POST_CUSTOM,
            SdkConstants.CAP_UPDATE,
            SdkConstants.CAP_DISMISS,
            SdkConstants.CAP_IS_ALIVE,
            SdkConstants.CAP_DISMISS_ALL,
            SdkConstants.CAP_GET_ACTIVE_SESSIONS,
            SdkConstants.CAP_GET_HOST_INFO,
        )
    }
}
