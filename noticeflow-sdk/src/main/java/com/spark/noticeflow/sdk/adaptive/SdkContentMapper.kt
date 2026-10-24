package com.spark.noticeflow.sdk.adaptive

/**
 * 内容映射器：把捕获到的通知内容映射为「岛/实况展示内容」。
 *
 * 映射规则：
 * - 标题/文本清洗（去系统前缀、折叠空白）；
 * - 文本过长截断（展示适配）；
 * - 按分类补充展示建议（媒体 → 标题+副文本；进度 → 百分比）。
 */
class SdkContentMapper {

    /** 映射结果（可直接用于 postCustom/update 的字段）。 */
    data class MappedContent(
        val title: String,
        val text: String?,
        val capsule: String?,
        val isMediaLike: Boolean,
        val progress: Int?,
    )

    /** 映射一条捕获通知为展示内容。 */
    fun map(
        packageName: String,
        title: String?,
        text: String?,
        category: String?,
    ): MappedContent {
        val cleanTitle = clean(title).take(MAX_TITLE)
        val cleanText = clean(text).take(MAX_TEXT)
        val isMedia = MEDIA_CATEGORIES.contains(category) || containsMediaHint(title, text)
        val progress = extractProgress(text)

        val capsule = when {
            isMedia && cleanTitle.isNotBlank() -> cleanTitle
            progress != null -> "$progress%"
            else -> packageName.take(MAX_CAPSULE)
        }
        return MappedContent(
            title = cleanTitle.ifBlank { packageName },
            text = cleanText.ifBlank { null },
            capsule = capsule,
            isMediaLike = isMedia,
            progress = progress,
        )
    }

    /** 清洗：折叠空白、去除常见系统前缀。 */
    fun clean(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var text = raw.trim().replace(WHITESPACE_REGEX, " ")
        for (prefix in STRIP_PREFIXES) {
            if (text.startsWith(prefix)) {
                text = text.removePrefix(prefix).trim()
                break
            }
        }
        return text
    }

    /** 从文本中提取进度百分比（如 "45%"、"下载进度 50%"）。 */
    fun extractProgress(text: String?): Int? {
        if (text.isNullOrBlank()) return null
        val match = PROGRESS_REGEX.find(text) ?: return null
        val value = match.groupValues[1].toIntOrNull() ?: return null
        return value.coerceIn(0, 100)
    }

    private fun containsMediaHint(title: String?, text: String?): Boolean {
        val joined = "${title.orEmpty()} ${text.orEmpty()}"
        return MEDIA_HINTS.any { joined.contains(it) }
    }

    companion object {
        private const val MAX_TITLE = 32
        private const val MAX_TEXT = 120
        private const val MAX_CAPSULE = 16

        private val WHITESPACE_REGEX = Regex("\\s+")
        private val PROGRESS_REGEX = Regex("(\\d{1,3})\\s*%")
        private val STRIP_PREFIXES = listOf("[通知] ", "[动态] ", "通知：", "消息：")
        private val MEDIA_CATEGORIES = setOf("media_play", "transport", "music", "audio")
        private val MEDIA_HINTS = listOf("播放", "暂停", "正在播放", "♪", "歌曲", "专辑", "音乐")
    }
}
