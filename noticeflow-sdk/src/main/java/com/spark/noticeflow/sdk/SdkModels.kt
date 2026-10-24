package com.spark.noticeflow.sdk

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * 对外 SDK 数据模型。所有跨进程数据类均为 Parcelable，
 * 客户端/宿主两侧通过手写 Parcel 协议读写（见 [SdkConstants] 协议约定）。
 */

/** ping 结果：success 表示与宿主连接正常，version 为宿主 API 版本。 */
@Parcelize
data class SdkPingResult(
    val success: Boolean,
    val version: String,
    val message: String,
) : Parcelable

/** 能力项：name 见 [SdkConstants.CAP_*]，supported 表示宿主是否支持。 */
@Parcelize
data class SdkCapability(
    val name: String,
    val supported: Boolean,
) : Parcelable

/**
 * 推送/更新请求。postCustom（新建会话）与 update（更新会话）共用同一数据类，
 * 以 sessionId 标识会话；字段与宿主 `LiveUpdateContent` 能力一一映射。
 *
 * @property sessionId 会话唯一标识（必填），update/dismiss 复用同一值。
 * @property title 标题，为空时宿主默认「自定义消息」。
 * @property text 正文内容。
 * @property capsule 胶囊文字（显示在标题旁）。
 * @property iconUri 胶囊小图标 URI（content:// 或 file://）。
 * @property appIconUri 卡片大图标 URI；未设置时回退用 [iconUri]。
 * @property clickIntentUri 点击通知跳转的 Intent URI（`Intent.toUri(Intent.URI_INTENT_SCHEME)` 生成）。
 * @property freeformIntentUri 自由形式跳转 Intent URI（与 clickIntent 二选一，优先自由形式）。
 * @property timeoutSec 超时自动关闭秒数（0 = 不超时；上限 [SdkConstants.MAX_TIMEOUT_SEC]）。
 * @property progress / progressMax 进度条（两者同时设置才显示）。
 * @property showDismissAction 是否显示「关闭」按钮（还受宿主「SDK 关闭按钮」偏好约束）。
 * @property fullText 展开态完整文本；为空回退 [text]。
 * @property timerStartMillis 岛上系统计时器起点（如录屏开始时间）；null 不显示计时。
 * @property extraActionTitle / extraActionIntentUri 第一个额外操作按钮（如「换位」）。
 * @property secondaryActionTitle / secondaryActionIntentUri 第二个额外操作按钮（如「换源」）。
 * @property notificationRoute 通知路由标识（供宿主去重/分类，如 "NORMAL"/"PROGRESS"）。
 * @property isMediaNotification 是否为媒体类内容（媒体更新不得走 cancel+notify）。
 * @property marqueeEnabled 是否允许跑马灯滚动。
 * @property marqueeThreshold 从多少字开始滚动。
 * @property apiVersion 调用方使用的 API 版本（客户端自动填当前版本）。
 * @property clientTag 调用方自定义标签。
 */
@Parcelize
data class SdkPostRequest(
    val sessionId: String,
    val title: String = "",
    val text: String = "",
    val capsule: String? = null,
    val iconUri: String? = null,
    val timeoutSec: Int = 0,
    val progress: Int? = null,
    val progressMax: Int? = null,
    val appIconUri: String? = null,
    val clickIntentUri: String? = null,
    val freeformIntentUri: String? = null,
    val showDismissAction: Boolean = true,
    val fullText: String? = null,
    val timerStartMillis: Long? = null,
    val extraActionTitle: String? = null,
    val extraActionIntentUri: String? = null,
    val secondaryActionTitle: String? = null,
    val secondaryActionIntentUri: String? = null,
    val notificationRoute: String? = null,
    val isMediaNotification: Boolean = false,
    val marqueeEnabled: Boolean = false,
    val marqueeThreshold: Int = 0,
    val apiVersion: Int = SdkConstants.API_VERSION,
    val clientTag: String? = null,
    /** 上岛目标：auto（默认，超级岛优先可降级）/ live_update / super_island */
    val islandTarget: String = SdkConstants.ISLAND_TARGET_AUTO,

    // ── 以下 4 项仅在超级岛（澎湃 Focus V3）生效，其它引擎忽略；null = 跟随宿主全局设置 ──
    /** 息屏焦点通知文案（模板 aodTitle）；缺省用胶囊第一行 */
    val aodTitle: String? = null,
    /** 状态栏/胶囊第二行文案（模板 ticker）；缺省用胶囊内容 */
    val ticker: String? = null,
    /** 是否展开悬浮（islandFirstFloat / enableFloat） */
    val floatEnabled: Boolean? = null,
    /** 是否发光（outEffectSrc=glow） */
    val glowEnabled: Boolean? = null,
) : Parcelable

/** 单次操作结果：code 见 [SdkConstants.CODE_*]。 */
@Parcelize
data class SdkPostResult(
    val code: Int,
    val sessionId: String?,
    val message: String?,
    /** 实际承载形态："super_island" / "live_update"（auto 时由宿主决定，可据此提示用户） */
    val islandMode: String? = null,
) : Parcelable

/** 宿主信息：getHostInfo() 返回值。 */
@Parcelize
data class SdkHostInfo(
    /** 宿主包名。 */
    val hostPackage: String,
    /** 宿主支持的最大 API 版本。 */
    val apiVersion: Int,
    /** 宿主应用版本名（如 "3.5.2"）。 */
    val hostVersionName: String,
    /** 宿主应用版本号（versionCode）。 */
    val hostVersionCode: Long,
    /** SDK 总开关是否开启。 */
    val sdkEnabled: Boolean,
    /** 本包名是否在白名单内。 */
    val whitelisted: Boolean,
    /** 宿主上岛模式描述（"live_update" / "hyper"）。 */
    val islandMode: String,
    /** 本次调用是否被限流。 */
    val rateLimited: Boolean,
) : Parcelable

/** 宿主上活跃会话信息：getActiveSessions() 返回项。 */
@Parcelize
data class SdkSessionInfo(
    /** 调用方原始 sessionId（不含宿主命名空间前缀）。 */
    val sessionId: String,
    /** 宿主完整会话 ID（含 "sdk:包名:" 前缀）。 */
    val hostSessionId: String,
    /** 会话标题（最近一次推送内容）。 */
    val title: String,
    /** 创建时间（宿主收到 postCustom 的时刻）。 */
    val createdAtMillis: Long,
    /** 最后更新时间（宿主收到 update 的时刻）。 */
    val updatedAtMillis: Long,
    /** 是否设置了自动超时（timeoutSec > 0）。 */
    val autoDismiss: Boolean,
) : Parcelable

/** dismissAll() 结果：批量关闭本应用全部会话。 */
@Parcelize
data class SdkDismissAllResult(
    /** 请求被接受（code==OK）与否。 */
    val code: Int,
    /** 实际关闭的会话数。 */
    val dismissedCount: Int,
    /** 描述信息。 */
    val message: String?,
) : Parcelable

/** 调用统计：getStats() 返回值，用于限流/配额诊断。 */
@Parcelize
data class SdkStats(
    /** 本包名当前活跃会话数。 */
    val activeSessions: Int,
    /** 本包名历史调用总次数（宿主侧计数）。 */
    val totalCalls: Long,
    /** 最近一次调用时间戳（epoch millis；0 表示从未调用）。 */
    val lastCallMillis: Long,
    /** 本包名是否被限流（本次请求被令牌桶拒绝过）。 */
    val rateLimited: Boolean,
    /** 宿主每包名活跃会话上限。 */
    val maxActiveSessions: Int,
    /** 宿主限流速率（每分钟）。 */
    val rateLimitPerMinute: Int,
) : Parcelable

/**
 * 客户端本地会话快照（不跨进程）：由 [NoticeFlowClient.sessionManager] 维护。
 * 状态流转：Pending（已提交）→ Posted（宿主接受）→ Updated（已更新）→ Dismissed（已关闭）/ Failed。
 */
@Parcelize
data class SdkSessionStatus(
    val sessionId: String,
    val state: SessionState,
    val title: String,
    val text: String,
    val progress: Int? = null,
    val progressMax: Int? = null,
    val createdAtMillis: Long,
    val lastUpdatedMillis: Long,
    val lastErrorCode: Int? = null,
    val lastErrorMessage: String? = null,
) : Parcelable

/** 客户端会话状态。 */
enum class SessionState {
    /** 已提交宿主，尚未收到回复。 */
    PENDING,

    /** 宿主已接受（上岛）。 */
    POSTED,

    /** 已更新。 */
    UPDATED,

    /** 已关闭（dismiss 成功或宿主侧消失）。 */
    DISMISSED,

    /** 失败（未授权/无效内容/服务不可用等）。 */
    FAILED,
}

/**
 * 绑定选项：控制连接行为。
 *
 * @property autoReconnect 服务断开后是否自动重连（指数退避）。
 * @property heartbeatIntervalSec 心跳间隔（秒）；0 表示不启动心跳。
 * @property rateLimitCapacity 本地令牌桶容量（0 表示不限流）。
 * @property rateLimitPerMinute 本地令牌桶补充速率（每分钟）。
 * @property maxRetries update/dismiss 等幂等操作的最大重试次数。
 */
@Parcelize
data class SdkBindOptions(
    val autoReconnect: Boolean = true,
    val heartbeatIntervalSec: Int = SdkConstants.DEFAULT_HEARTBEAT_INTERVAL_SEC,
    val rateLimitCapacity: Int = SdkConstants.DEFAULT_RATE_LIMIT_CAPACITY,
    val rateLimitPerMinute: Int = SdkConstants.DEFAULT_RATE_LIMIT_PER_MINUTE,
    val maxRetries: Int = SdkConstants.DEFAULT_MAX_RETRIES,
) : Parcelable
