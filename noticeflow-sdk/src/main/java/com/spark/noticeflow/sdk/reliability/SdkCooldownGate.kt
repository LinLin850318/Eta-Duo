package com.spark.noticeflow.sdk.reliability

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 冷却闸门：同一会话同一操作的最小提交间隔控制（防抖）。
 * 用于音乐进度/倒计时等高频场景：30 秒内同一 sessionId 的 update 只放行一次。
 */
class SdkCooldownGate(
    private val defaultCooldownMillis: Long = DEFAULT_COOLDOWN_MILLIS,
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    private class Entry(@Volatile var lastAllowedAt: Long)

    private val entries = HashMap<String, Entry>()

    /**
     * 检查并登记；返回 true=放行（且更新最后放行时间）；false=冷却中（跳过本次）。
     */
    @Synchronized
    fun tryAllow(key: String, cooldownMillis: Long = defaultCooldownMillis): Boolean {
        val now = time.currentTimeMillis()
        val entry = entries[key]
        if (entry != null && now - entry.lastAllowedAt < cooldownMillis) {
            return false
        }
        entries[key] = Entry(now)
        // 容量保护：清理最旧
        while (entries.size > MAX_ENTRIES) {
            val oldestKey = entries.entries.minByOrNull { it.value.lastAllowedAt }?.key ?: break
            entries.remove(oldestKey)
        }
        return true
    }

    /** 是否处于冷却中（不更新状态）。 */
    @Synchronized
    fun isCooling(key: String, cooldownMillis: Long = defaultCooldownMillis): Boolean {
        val entry = entries[key] ?: return false
        return time.currentTimeMillis() - entry.lastAllowedAt < cooldownMillis
    }

    @Synchronized
    fun reset() = entries.clear()

    @Synchronized
    fun size(): Int = entries.size

    companion object {
        private const val DEFAULT_COOLDOWN_MILLIS = 5_000L
        private const val MAX_ENTRIES = 256
    }
}
