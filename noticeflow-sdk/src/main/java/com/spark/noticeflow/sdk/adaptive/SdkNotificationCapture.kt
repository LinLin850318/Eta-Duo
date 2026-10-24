package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkRingBuffer

/**
 * 通知捕获器：把一条系统通知解析为结构化的「捕获通知」。
 *
 * 真实场景由宿主注入 [CaptureHandler]（内部监听 NotificationListenerService 的
 * onNotificationPosted），本类负责：过滤（去系统通知/去重复）、解析（标题/文本/
 * 持续性）、以及捕获统计。纯 JVM 可测（注入解析函数）。
 */
class SdkNotificationCapture {

    /** 被捕获的一条通知（结构化）。 */
    data class CapturedNotification(
        val packageName: String,
        val key: String,
        val title: String?,
        val text: String?,
        val category: String?,
        val isOngoing: Boolean,
        val postTimeMillis: Long,
        val importance: Int,
    )

    /** 捕获回调：通知流入口（宿主注入）。 */
    fun interface CaptureHandler {
        fun onCaptured(notification: CapturedNotification)
    }

    /** 解析函数：从原始系统通知提取字段（宿主注入真实实现）。 */
    fun interface NotificationParser {
        fun parse(raw: Any): CapturedNotification?
    }

    private val recentKeys = SdkRingBuffer<String>(MAX_TRACKED_KEYS)
    private var capturedCount = 0
    private var filteredCount = 0

    private val lock = Any()

    /**
     * 处理一条原始通知：解析 → 过滤 → 去重 → 回调。
     *
     * @return true=已投递到回调；false=被过滤/去重。
     */
    fun handle(raw: Any, parser: NotificationParser, handler: CaptureHandler): Boolean {
        val parsed = parser.parse(raw) ?: run {
            synchronized(lock) { filteredCount++ }
            return false
        }
        // 系统/隐私包直接过滤
        if (parsed.packageName in SYSTEM_PACKAGES) {
            synchronized(lock) { filteredCount++ }
            return false
        }
        // 去重：同一 key 在缓冲内不重复投递
        val alreadySeen = recentKeys.snapshot().contains(parsed.key)
        if (alreadySeen) {
            synchronized(lock) { filteredCount++ }
            return false
        }
        recentKeys.add(parsed.key)
        synchronized(lock) { capturedCount++ }
        handler.onCaptured(parsed)
        return true
    }

    /** 捕获总数。 */
    fun capturedTotal(): Int = synchronized(lock) { capturedCount }

    /** 被过滤总数（含去重）。 */
    fun filteredTotal(): Int = synchronized(lock) { filteredCount }

    /** 捕获率（捕获/总处理）。 */
    fun captureRate(): Double {
        val total = synchronized(lock) { capturedCount + filteredCount }
        if (total == 0) return 0.0
        return capturedCount.toDouble() / total
    }

    fun reset() {
        recentKeys.clear()
        synchronized(lock) {
            capturedCount = 0
            filteredCount = 0
        }
    }

    companion object {
        private const val MAX_TRACKED_KEYS = 256

        /** 系统/隐私包名，直接过滤。 */
        private val SYSTEM_PACKAGES = setOf(
            "android", "com.android.systemui", "com.android.settings",
            "com.android.phone", "com.android.vending",
        )
    }
}
