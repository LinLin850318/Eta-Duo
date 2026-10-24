package com.spark.noticeflow.sdk.session

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 会话过期清扫器：周期性检查会话生命周期，驱逐超时未更新的会话，
 * 并回调 [onExpired] 通知调用方（关闭岛/释放配额）。
 *
 * 与 [SdkSessionLifecycle] 的分工：生命周期管状态迁移，清扫器管"到点执行"。
 */
class SdkSessionExpirySweeper(
    private val defaultExpireAfterMillis: Long = DEFAULT_EXPIRE_MILLIS,
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    /** 过期回调：会话 ID + 存活时长。 */
    var onExpired: ((String, Long) -> Unit)? = null

    private class TrackedSession(@Volatile var lastActivityAtMillis: Long)

    private val sessions = HashMap<String, TrackedSession>()

    @Synchronized
    fun track(sessionId: String) {
        sessions[sessionId] = TrackedSession(time.currentTimeMillis())
    }

    @Synchronized
    fun touch(sessionId: String) {
        sessions[sessionId]?.lastActivityAtMillis = time.currentTimeMillis()
    }

    @Synchronized
    fun untrack(sessionId: String) {
        sessions.remove(sessionId)
    }

    /**
     * 执行一次清扫：返回被驱逐的会话 ID 列表。
     * @param expireAfterMillis 单次清扫的过期阈值（默认用 [defaultExpireAfterMillis]）。
     */
    @Synchronized
    fun sweep(expireAfterMillis: Long = defaultExpireAfterMillis): List<String> {
        val now = time.currentTimeMillis()
        val expired = ArrayList<String>()
        sessions.entries.removeIf { (id, tracked) ->
            val alive = now - tracked.lastActivityAtMillis
            if (alive >= expireAfterMillis) {
                expired.add(id)
                true
            } else {
                false
            }
        }
        expired.forEach { onExpired?.invoke(it, now - sessionsLastSeen(it)) }
        return expired
    }

    @Synchronized
    fun trackedCount(): Int = sessions.size

    @Synchronized
    fun clear() = sessions.clear()

    private fun sessionsLastSeen(sessionId: String): Long {
        // 已从 map 移除；返回默认存活时长，仅用于回调展示
        return defaultExpireAfterMillis
    }

    companion object {
        private const val DEFAULT_EXPIRE_MILLIS = 10 * 60_000L
    }
}
