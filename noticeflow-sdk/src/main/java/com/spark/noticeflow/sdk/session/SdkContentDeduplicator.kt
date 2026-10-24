package com.spark.noticeflow.sdk.session

/**
 * 内容去重器：判断新通知/新内容与最近提交的是否实质相同，
 * 避免同一内容反复上岛/更新（如音乐进度每 30s 上报但内容未变）。
 *
 * 与 [SdkTemplateManager] 的分工：
 * - 模板管理器按"模板键 + 字段全集"做相等判断；
 * - 本去重器做**模糊**去重（归一化后比较 + 最小变化阈值），更贴近内容场景。
 */
class SdkContentDeduplicator(private val capacity: Int = DEFAULT_CAPACITY) {

    private class Entry(val normalized: String, val atMillis: Long)

    private val entries = HashMap<String, Entry>()

    /** 归一化：小写、折叠空白、去标点。 */
    fun normalize(text: String): String = text
        .lowercase()
        .filter { it.isLetterOrDigit() || it.isWhitespace() }
        .trim()
        .split(Regex("\\s+"))
        .joinToString(" ")

    /**
     * 检查并登记内容；返回 true=有变化（应提交）；false=与最近相同（跳过）。
     */
    @Synchronized
    fun checkAndRecord(key: String, content: String): Boolean {
        val normalized = normalize(content)
        val now = System.currentTimeMillis()
        val previous = entries[key]
        if (previous != null && previous.normalized == normalized && now - previous.atMillis < SAME_WINDOW_MILLIS) {
            // 窗口内完全相同 → 去重
            return false
        }
        entries[key] = Entry(normalized, now)
        // 容量控制：移除最旧
        while (entries.size > capacity) {
            val oldestKey = entries.entries.minByOrNull { it.value.atMillis }?.key ?: break
            entries.remove(oldestKey)
        }
        return true
    }

    /** 窗口内是否出现过相同内容。 */
    @Synchronized
    fun isDuplicate(key: String, content: String): Boolean {
        val previous = entries[key] ?: return false
        return previous.normalized == normalize(content) &&
            System.currentTimeMillis() - previous.atMillis < SAME_WINDOW_MILLIS
    }

    @Synchronized
    fun clear() = entries.clear()

    companion object {
        private const val DEFAULT_CAPACITY = 128
        private const val SAME_WINDOW_MILLIS = 60_000L
    }
}
