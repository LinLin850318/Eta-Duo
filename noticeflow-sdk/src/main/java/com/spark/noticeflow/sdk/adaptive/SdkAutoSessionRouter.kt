package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.session.SdkNotificationMapper
import com.spark.noticeflow.sdk.util.SdkIdGenerator

/**
 * 自动会话路由：决定一条捕获通知「应创建新会话 / 更新已有会话 / 忽略」。
 *
 * 路由依据：
 * - 同一应用同一内容键（packageName + key 前缀）已有活跃会话 → 更新；
 * - 会话已过期/关闭 → 重新创建；
 * - 同一 key 的会话在本窗口内刚创建 → 忽略（防抖）。
 */
class SdkAutoSessionRouter {

    /** 一次路由的结论。 */
    data class Route(
        val action: Action,
        val sessionId: String?,
        val reason: String,
    )

    enum class Action { CREATE, UPDATE, IGNORE }

    /** 活跃会话查询（由宿主注入：查 SDK 会话池/宿主活跃会话）。 */
    interface SessionLookup {
        /** 返回该应用的活跃会话 ID（无则 null）。 */
        fun findActiveSession(packageName: String): String?

        /** 返回最近创建时间（毫秒；无则 0）。 */
        fun lastCreatedAt(packageName: String): Long
    }

    /** 内容 key 生成：应用 + 内容类型。 */
    fun contentKey(packageName: String, contentType: SdkNotificationMapper.ContentType): String =
        "$packageName:${contentType.name}"

    /**
     * 路由一条捕获通知。
     *
     * @param packageName 来源应用。
     * @param contentType 内容类型。
     * @param lookup 活跃会话查询。
     * @param debounceMillis 同 key 防抖窗口。
     */
    fun route(
        packageName: String,
        contentType: SdkNotificationMapper.ContentType,
        lookup: SessionLookup,
        debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
    ): Route {
        val key = contentKey(packageName, contentType)
        val existing = lookup.findActiveSession(key)
        if (existing != null) {
            return Route(Action.UPDATE, existing, "existing session for $key")
        }
        val lastCreated = lookup.lastCreatedAt(key)
        if (lastCreated > 0 && System.currentTimeMillis() - lastCreated < debounceMillis) {
            return Route(Action.IGNORE, null, "debounce window for $key")
        }
        return Route(Action.CREATE, newSessionId(packageName), "no active session for $key")
    }

    /** 生成会话 ID。 */
    fun newSessionId(packageName: String): String =
        "auto-${SdkIdGenerator.fingerprint(packageName, System.currentTimeMillis().toString()).take(12)}"

    companion object {
        private const val DEFAULT_DEBOUNCE_MILLIS = 5_000L
    }
}
