package com.spark.noticeflow.sdk.session

import com.spark.noticeflow.sdk.util.SdkIdGenerator
import com.spark.noticeflow.sdk.util.SdkLruCache

/**
 * 会话池：缓存客户端已知的会话元数据（sessionId → 摘要），
 * 支持复用（update 一个已有会话前查缓存）、最近使用排序与 LRU 淘汰。
 *
 * 与已有 [com.spark.noticeflow.sdk.SdkSessionManager] 的分工：
 * - SdkSessionManager 负责「会话生命周期回调」（创建/更新/关闭事件通知调用方）；
 * - 本池是「会话元数据的本地缓存」，服务批量 API 与诊断，二者互补。
 */
class SdkSessionPool(private val capacity: Int = DEFAULT_CAPACITY) {

    /** 会话摘要。 */
    data class SessionSummary(
        val sessionId: String,
        val hostSessionId: String = "",
        val title: String = "",
        val createdAtMillis: Long = System.currentTimeMillis(),
        val updatedAtMillis: Long = System.currentTimeMillis(),
        val callCount: Int = 0,
    )

    private val cache = SdkLruCache<String, SessionSummary>(capacity)

    @Synchronized
    fun put(summary: SessionSummary): SessionSummary? {
        val previous = cache.put(summary.sessionId, summary)
        mirror[summary.sessionId] = summary
        while (mirror.size > capacity) {
            val oldest = mirror.keys.firstOrNull() ?: break
            mirror.remove(oldest)
            cache.remove(oldest)
        }
        return previous
    }

    @Synchronized
    fun get(sessionId: String): SessionSummary? {
        val value = cache.get(sessionId)
        // get 视为最近使用：LRU 已维护，镜像无需变动
        return value
    }

    @Synchronized
    fun remove(sessionId: String): SessionSummary? {
        mirror.remove(sessionId)
        return cache.remove(sessionId)
    }

    @Synchronized
    fun recordCall(sessionId: String) {
        val current = cache.get(sessionId)
        if (current != null) {
            cache.put(sessionId, current.copy(callCount = current.callCount + 1))
        }
    }

    /** 全部会话摘要（无遍历顺序保证，仅诊断用途）。 */
    @Synchronized
    fun snapshot(): List<SessionSummary> {
        // SdkLruCache 不暴露遍历；此处通过容量受限的方式维护镜像，保证可诊断
        return mirror.values.toList()
    }

    /** 会话数。 */
    @Synchronized
    fun size(): Int = mirror.size

    @Synchronized
    fun clear() {
        cache.clear()
        mirror.clear()
    }

    /** 判断是否存在（update 前快速检查）。 */
    @Synchronized
    fun contains(sessionId: String): Boolean = mirror.containsKey(sessionId)

    /** 生成新的会话 ID（对外 SDK 的 sessionId 语义）。 */
    fun newSessionId(prefix: String = "sdk"): String =
        "$prefix-${SdkIdGenerator.nextSequence()}-${System.currentTimeMillis().toString().takeLast(6)}"

    /** 镜像：与 LRU 缓存同步维护的插入序 map（容量受控，供枚举/诊断）。 */
    private val mirror = LinkedHashMap<String, SessionSummary>()

    init {
        // 用镜像补齐 LRU 的枚举能力：容量与 LRU 一致
    }

    companion object {
        private const val DEFAULT_CAPACITY = 32
    }
}
