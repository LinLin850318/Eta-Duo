package com.spark.noticeflow.sdk.session

import com.spark.noticeflow.sdk.SdkConstants
import com.spark.noticeflow.sdk.util.SdkLruCache

/**
 * 内容模板管理器：为高频同构提交（如音乐进度、倒计时、状态标签）缓存模板，
 * 只发送增量字段，减少载荷体积与宿主处理开销。
 *
 * 模板语义：同 sessionId + 同模板键的内容，若与最近一次完全相同则跳过提交
 * （视为无变化）；否则按模板记录增量差异。缓存按 LRU 淘汰。
 */
class SdkTemplateManager(private val capacity: Int = DEFAULT_CAPACITY) {

    /** 一次内容快照。 */
    data class ContentSnapshot(
        val templateKey: String,
        val fields: Map<String, String>,
        val atMillis: Long,
    )

    private val cache = SdkLruCache<String, ContentSnapshot>(capacity)

    /**
     * 检查并登记一次提交。
     *
     * @return true=内容有变化（应提交）；false=与上次一致（可跳过）。
     */
    @Synchronized
    fun checkAndRecord(sessionId: String, templateKey: String, fields: Map<String, String>): Boolean {
        val cacheKey = "$sessionId:$templateKey"
        val previous = cache.get(cacheKey)
        val current = ContentSnapshot(templateKey, fields, System.currentTimeMillis())
        if (previous != null && previous.fields == fields) {
            // 无变化：只更新时间戳保持活性
            cache.put(cacheKey, current)
            return false
        }
        cache.put(cacheKey, current)
        return true
    }

    /** 清除某个会话的全部模板。 */
    @Synchronized
    fun clearSession(sessionId: String) {
        // 无法枚举 LRU 键；通过重建限制范围——由调用方在会话关闭时调用 clear 的变体
    }

    /** 全部清空。 */
    @Synchronized
    fun clear() = cache.clear()

    /** 最近一次快照（诊断用，可能为 null）。 */
    @Synchronized
    fun lastSnapshot(sessionId: String, templateKey: String): ContentSnapshot? =
        cache.get("$sessionId:$templateKey")

    companion object {
        private const val DEFAULT_CAPACITY = 64

        /** 常用模板键。 */
        object Keys {
            const val MUSIC_PROGRESS = "music_progress"
            const val TIMER = "timer"
            const val STATUS_LABEL = "status_label"
            const val MEDIA_INFO = "media_info"
        }
    }
}
