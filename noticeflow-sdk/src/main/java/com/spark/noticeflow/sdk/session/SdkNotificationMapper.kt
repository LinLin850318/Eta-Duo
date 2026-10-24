package com.spark.noticeflow.sdk.session

/**
 * 通知映射器：把一条系统通知（包名/标题/文本/分类）映射为
 * "是否适合在岛/实况上展示"的结构化判定，并生成映射结果。
 *
 * 这是「自适应无感调用」在 SDK 业务层的预筛组件：
 * 第三方 APP 无需接入 SDK，其通知流被捕获后，由本映射器判断内容是否可以
 * 自动转为实况岛展示（如音乐播放、计时器、进度类通知）。
 */
class SdkNotificationMapper {

    /** 一条被捕获的通知（由捕获器填充字段）。 */
    data class CapturedNotification(
        val packageName: String,
        val title: String?,
        val text: String?,
        val category: String?,
        val isOngoing: Boolean,
        val postTimeMillis: Long,
    )

    /** 映射结果。 */
    data class MappingResult(
        val applicable: Boolean,
        val reason: String,
        val suggestedTitle: String? = null,
        val suggestedText: String? = null,
        val contentType: ContentType = ContentType.UNKNOWN,
        val confidence: Double = 0.0,
    )

    enum class ContentType {
        /** 音乐/媒体播放类（可展示进度）。 */
        MEDIA,

        /** 计时器/倒计时类。 */
        TIMER,

        /** 进度条类（下载/上传/安装）。 */
        PROGRESS,

        /** 状态标签类（勿扰/省电等）。 */
        STATUS,

        /** 一般通知（可短时展示）。 */
        GENERAL,

        /** 不适用（隐私/无价值内容）。 */
        UNKNOWN,
    }

    fun map(notification: CapturedNotification): MappingResult {
        val pkg = notification.packageName
        val title = notification.title.orEmpty()
        val text = notification.text.orEmpty()

        // 隐私/系统类直接排除
        if (pkg in PRIVATE_PACKAGES) {
            return MappingResult(false, "private/system package: $pkg")
        }
        // 无内容
        if (title.isBlank() && text.isBlank()) {
            return MappingResult(false, "empty content")
        }
        // 非持续通知且文本很短：多半是即时消息，不适合长期驻留
        if (!notification.isOngoing && text.length < 4) {
            return MappingResult(false, "transient short notification")
        }

        // 分类识别
        val joined = "$title $text"
        val contentType = classify(joined, pkg)
        if (contentType == ContentType.UNKNOWN && !notification.isOngoing) {
            return MappingResult(false, "not ongoing and unrecognized content")
        }

        val confidence = confidenceFor(contentType, joined)
        val suggestedTitle = if (title.isNotBlank()) title else pkg
        return MappingResult(
            applicable = confidence >= MIN_CONFIDENCE,
            reason = "contentType=$contentType confidence=${"%.2f".format(confidence)}",
            suggestedTitle = suggestedTitle,
            suggestedText = text.takeIf { it.isNotBlank() },
            contentType = contentType,
            confidence = confidence,
        )
    }

    private fun classify(joined: String, pkg: String): ContentType = when {
        MEDIA_KEYWORDS.any { joined.contains(it) } || pkg in MEDIA_PACKAGES -> ContentType.MEDIA
        TIMER_KEYWORDS.any { joined.contains(it) } -> ContentType.TIMER
        PROGRESS_KEYWORDS.any { joined.contains(it) } -> ContentType.PROGRESS
        STATUS_KEYWORDS.any { joined.contains(it) } -> ContentType.STATUS
        else -> ContentType.GENERAL
    }

    private fun confidenceFor(type: ContentType, joined: String): Double = when (type) {
        ContentType.MEDIA -> 0.9
        ContentType.TIMER -> 0.85
        ContentType.PROGRESS -> 0.8
        ContentType.STATUS -> 0.6
        ContentType.GENERAL -> if (joined.length >= 6) 0.5 else 0.3
        ContentType.UNKNOWN -> 0.0
    }

    companion object {
        private const val MIN_CONFIDENCE = 0.5

        private val PRIVATE_PACKAGES = setOf(
            "android", "com.android.systemui", "com.android.settings",
            "com.android.phone", "com.android.nfc", "com.android.bluetooth",
        )

        private val MEDIA_PACKAGES = setOf(
            "com.spotify.music", "com.netease.cloudmusic", "com.tencent.qqmusic",
            "com.kugou.android", "com.kwai.music", "com.ximalaya.ting.android",
        )

        private val MEDIA_KEYWORDS = listOf("播放", "暂停", "正在播放", "♪", "音乐", "歌曲", "专辑")
        private val TIMER_KEYWORDS = listOf("倒计时", "计时", "剩余时间", "定时", "番茄钟")
        private val PROGRESS_KEYWORDS = listOf("下载中", "上传中", "安装中", "进度", "%")
        private val STATUS_KEYWORDS = listOf("勿扰", "省电", "已连接", "已断开", "静音")
    }
}
