package com.spark.noticeflow.sdk.capability

/**
 * 回退链：为一次业务意图提供有序的能力降级路径。
 *
 * 例：更新一条实况通知 →
 *   1. UPDATE（首选）
 *   2. POST_CUSTOM（更新失败则重新创建）
 *   3. NOTIFICATION_FALLBACK（通知通道兜底）
 */
class SdkFallbackChain {

    data class Link(
        val capability: String,
        val fallback: String? = null,
    )

    /** 各操作的回退链定义。 */
    fun chainFor(operation: String): List<String> = when (operation) {
        "update" -> listOf("update", "post_custom", "notification_fallback")
        "dismiss" -> listOf("dismiss", "dismiss_all")
        "post_custom" -> listOf("post_custom", "notification_fallback")
        "get_active_sessions" -> listOf("get_active_sessions", "get_host_info")
        else -> listOf(operation)
    }

    /** 选出回退链中第一个可用能力（按 [isAvailable] 判断）。 */
    fun firstAvailable(operation: String, isAvailable: (String) -> Boolean): String? =
        chainFor(operation).firstOrNull { isAvailable(it) }

    /** 回退链完整描述（诊断用）。 */
    fun describe(operation: String): String = chainFor(operation).joinToString(" → ")
}
