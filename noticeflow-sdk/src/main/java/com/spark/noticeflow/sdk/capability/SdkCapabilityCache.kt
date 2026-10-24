package com.spark.noticeflow.sdk.capability

import com.spark.noticeflow.sdk.SdkCapability
import com.spark.noticeflow.sdk.util.SdkLruCache
import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 能力缓存：缓存最近一次能力协商结果并带过期时间，
 * 避免每次调用前都重新协商（减少 Binder 往返）。
 */
class SdkCapabilityCache(
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
    private val capacity: Int = DEFAULT_CAPACITY,
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    private class Entry(val capabilities: Map<String, SdkCapability>, val atMillis: Long)

    private val cache = SdkLruCache<String, Entry>(capacity)

    /** 写入缓存（hostPackage → 能力集）。 */
    fun put(hostPackage: String, capabilities: List<SdkCapability>) {
        cache.put(hostPackage, Entry(capabilities.associateBy { it.name }, time.currentTimeMillis()))
    }

    /** 读取缓存（已过期返回 null）。 */
    fun get(hostPackage: String): List<SdkCapability>? {
        val entry = cache.get(hostPackage) ?: return null
        if (time.currentTimeMillis() - entry.atMillis >= ttlMillis) {
            cache.remove(hostPackage)
            return null
        }
        return entry.capabilities.values.toList()
    }

    /** 查询单个能力（未命中或过期返回 null）。 */
    fun query(hostPackage: String, capabilityName: String): SdkCapability? =
        get(hostPackage)?.firstOrNull { it.name == capabilityName }

    /** 是否命中且未过期。 */
    fun isFresh(hostPackage: String): Boolean = get(hostPackage) != null

    /** 过期时间戳（诊断用）。 */
    fun expiresAt(hostPackage: String): Long? =
        cache.get(hostPackage)?.let { it.atMillis + ttlMillis }

    fun clear() = cache.clear()

    companion object {
        private const val DEFAULT_TTL_MILLIS = 5 * 60_000L
        private const val DEFAULT_CAPACITY = 4
    }
}
