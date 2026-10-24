package com.spark.noticeflow.sdk.adaptive

/**
 * 自适应配置：自适应无感调用功能的配置项（默认值 + 运行时读写）。
 */
class SdkAdaptiveConfig {

    /** 是否启用自适应捕获。 */
    @Volatile
    var captureEnabled: Boolean = true

    /** 是否仅在前台应用时捕获。 */
    @Volatile
    var foregroundOnly: Boolean = true

    /** 置信度最低阈值（低于此值的通知不上岛）。 */
    @Volatile
    var minConfidence: Double = 0.5

    /** 捕获防抖窗口（毫秒）：同 key 通知在此窗口内不重复上岛。 */
    @Volatile
    var debounceMillis: Long = 5_000L

    /** 通知采样窗口（毫秒）：探测时统计的通知时间窗。 */
    @Volatile
    var notificationWindowMillis: Long = 10 * 60_000L

    /** 最大同时自动上岛数。 */
    @Volatile
    var maxAutoIslands: Int = 3

    /** 通知内容最大长度（超出截断）。 */
    @Volatile
    var maxContentLength: Int = 120

    /** 是否在无宿主连接时也尝试捕获（捕获后入发件箱）。 */
    @Volatile
    var captureWhenOffline: Boolean = false

    /** 快照（诊断/持久化用）。 */
    fun snapshot(): Map<String, Any> = linkedMapOf(
        "captureEnabled" to captureEnabled,
        "foregroundOnly" to foregroundOnly,
        "minConfidence" to minConfidence,
        "debounceMillis" to debounceMillis,
        "notificationWindowMillis" to notificationWindowMillis,
        "maxAutoIslands" to maxAutoIslands,
        "maxContentLength" to maxContentLength,
        "captureWhenOffline" to captureWhenOffline,
    )

    /** 应用快照。 */
    fun apply(snapshot: Map<String, Any>) {
        (snapshot["captureEnabled"] as? Boolean)?.let { captureEnabled = it }
        (snapshot["foregroundOnly"] as? Boolean)?.let { foregroundOnly = it }
        (snapshot["minConfidence"] as? Number)?.let { minConfidence = it.toDouble().coerceIn(0.0, 1.0) }
        (snapshot["debounceMillis"] as? Number)?.let { debounceMillis = it.toLong().coerceAtLeast(0) }
        (snapshot["notificationWindowMillis"] as? Number)?.let { notificationWindowMillis = it.toLong() }
        (snapshot["maxAutoIslands"] as? Number)?.let { maxAutoIslands = it.toInt().coerceAtLeast(1) }
        (snapshot["maxContentLength"] as? Number)?.let { maxContentLength = it.toInt().coerceAtLeast(16) }
        (snapshot["captureWhenOffline"] as? Boolean)?.let { captureWhenOffline = it }
    }
}
