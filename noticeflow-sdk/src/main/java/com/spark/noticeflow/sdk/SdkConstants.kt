package com.spark.noticeflow.sdk

/**
 * 对外 SDK 全局常量：协议事务码、错误码、宿主信息与默认策略参数。
 *
 * 协议约定（与宿主 `SdkBridgeService` 严格对齐，双方同步修改）：
 * - 所有请求第一个 Parcel 字段为调用方包名（String），后续字段随事务不同；
 * - 所有回复均先 `writeNoException()`，再写业务数据；
 * - Parcel 协议版本由 [API_VERSION] 标识，宿主拒绝更高版本请求。
 */
object SdkConstants {

    // ── 协议版本 / 服务定位 ──────────────────────────────────────────────

    /** 当前 API 版本。第三方传入的 apiVersion 大于此值返回 CODE_ERROR_UNSUPPORTED。 */
    const val API_VERSION = 1

    /** 宿主服务 Action（标准版与澎湃版共用）。 */
    const val SERVICE_ACTION = "com.spark.noticeflow.sdk.BIND"

    /** 自定义权限：第三方需持有方可绑定宿主服务（SDK 库 manifest 已自动声明）。 */
    const val PERMISSION = "com.spark.noticeflow.sdk.permission.ACCESS"

    /** 标准版宿主包名。 */
    const val HOST_PACKAGE_STANDARD = "com.spark.noticeflow"

    /** 澎湃版宿主包名。 */
    const val HOST_PACKAGE_HYPER = "com.spark.noticeflow.hyper"

    /** bind() 不带参数时默认绑定的宿主。 */
    const val DEFAULT_HOST_PACKAGE = HOST_PACKAGE_STANDARD

    // ── Binder 事务码（1~6 为 v1 既有，向后兼容；7~10 为生产级扩充） ──────

    /** 连接自检：in(包名, tag) → out(success, version, message)。 */
    const val TRANS_CODE_PING = 1

    /** 能力列表：in(包名) → out(count, capability...)；未授权返回 count=0。 */
    const val TRANS_CODE_GET_CAPABILITIES = 2

    /** 推送（新建会话）：in(包名, SdkPostRequest) → out(SdkPostResult)。 */
    const val TRANS_CODE_POST_CUSTOM = 3

    /** 更新会话：in(包名, SdkPostRequest) → out(SdkPostResult)。 */
    const val TRANS_CODE_UPDATE = 4

    /** 关闭会话：in(包名, sessionId, tag) → out(SdkPostResult)。 */
    const val TRANS_CODE_DISMISS = 5

    /** 存活探测：in() → out(1/0)。 */
    const val TRANS_CODE_IS_ALIVE = 6

    /** 宿主信息：in(包名) → out(SdkHostInfo)。 */
    const val TRANS_CODE_GET_HOST_INFO = 7

    /** 关闭本应用全部会话：in(包名) → out(SdkDismissAllResult)。 */
    const val TRANS_CODE_DISMISS_ALL = 8

    /** 查询本应用在宿主上的活跃会话：in(包名) → out(count, SdkSessionInfo...)。 */
    const val TRANS_CODE_GET_ACTIVE_SESSIONS = 9

    /** 调用统计（限流/配额诊断）：in(包名) → out(SdkStats)。 */
    const val TRANS_CODE_GET_STATS = 10

    // ── 结果码 ────────────────────────────────────────────────────────────

    const val CODE_OK = 0
    const val CODE_ERROR_UNSUPPORTED = 1
    const val CODE_ERROR_UNAUTHORIZED = 2
    const val CODE_ERROR_INVALID_CONTENT = 3
    const val CODE_ERROR_SERVICE_UNAVAILABLE = 4
    const val CODE_ERROR_SESSION_NOT_FOUND = 5
    const val CODE_ERROR_SDK_DISABLED = 6
    const val CODE_ERROR_RATE_LIMITED = 7

    /** 配额超限：该包名活跃会话数超过宿主上限（新增）。 */
    const val CODE_ERROR_QUOTA_EXCEEDED = 8

    /** 请求内容超过宿主允许长度上限（新增）。 */
    const val CODE_ERROR_CONTENT_TOO_LARGE = 9

    // ── 能力名 ────────────────────────────────────────────────────────────

    const val CAP_POST_CUSTOM = "postCustom"
    const val CAP_UPDATE = "update"
    const val CAP_DISMISS = "dismiss"
    const val CAP_IS_ALIVE = "isAlive"
    const val CAP_DISMISS_ALL = "dismissAll"
    const val CAP_GET_ACTIVE_SESSIONS = "getActiveSessions"
    const val CAP_GET_HOST_INFO = "getHostInfo"
    // ── 上岛形态能力（3.6.0）：接入方可据此在 UI 上说明"当前由超级岛还是实况通知呈现" ──
    /** 当前宿主运行在澎湃超级岛模式（小米 HyperOS + Shizuku + 焦点通知权限齐备时） */
    const val CAP_ISLAND_HYPER = "islandHyper"

    /** 当前宿主运行在安卓实况通知（Live Update）模式 */
    const val CAP_ISLAND_LIVE_UPDATE = "islandLiveUpdate"

    /** 宿主已具备焦点通知权限（超级岛可用性前提之一） */
    const val CAP_FOCUS_PERMISSION = "focusPermission"
    /** 接入方可按会话指定上岛目标（能力名，见 getCapabilities()） */
    const val CAP_ISLAND_TARGET_SELECTION = "islandTargetSelection"

    // ── 上岛目标（SdkPostRequest.islandTarget）────────────────────────────
    /** 自动：澎湃超级岛优先，不可用时自动降级为实况通知（默认） */
    const val ISLAND_TARGET_AUTO = "auto"

    /** 只用实况通知（Live Update） */
    const val ISLAND_TARGET_LIVE_UPDATE = "live_update"

    /** 只用超级岛；宿主不支持时返回 CODE_ERROR_UNSUPPORTED，不静默降级 */
    const val ISLAND_TARGET_SUPER_ISLAND = "super_island"

    /** 合法目标集合（宿主校验用） */
    val ISLAND_TARGETS = setOf(ISLAND_TARGET_AUTO, ISLAND_TARGET_LIVE_UPDATE, ISLAND_TARGET_SUPER_ISLAND)

    // ── 内容限制（与宿主侧校验器保持一致） ───────────────────────────────

    /** sessionId 允许的最大长度。 */
    const val MAX_SESSION_ID_LENGTH = 64

    /** sessionId 允许的字符集：字母、数字、下划线、中划线、点、冒号。 */
    const val SESSION_ID_PATTERN = "^[A-Za-z0-9_.:-]+$"

    /** 标题最大长度。 */
    const val MAX_TITLE_LENGTH = 64

    /** 正文/胶囊文本最大长度。 */
    const val MAX_TEXT_LENGTH = 256

    /** 展开态完整文本最大长度。 */
    const val MAX_FULL_TEXT_LENGTH = 2048

    /** 进度条最大值上限。 */
    const val MAX_PROGRESS_MAX = 10_000

    /** 图标/跳转 URI 最大长度。 */
    const val MAX_URI_LENGTH = 2048

    /** timeoutSec 上限（超过按上限截断，避免宿主误配长期常驻）。 */
    const val MAX_TIMEOUT_SEC = 86_400

    // ── 客户端默认策略 ─────────────────────────────────────────────────────

    /** IPC 调用默认超时（毫秒）。 */
    const val DEFAULT_TIMEOUT_MS = 5_000L

    /** bind 等待 onServiceConnected 的超时（毫秒）。 */
    const val BIND_TIMEOUT_MS = 8_000L

    /** 心跳默认间隔（秒）；0 表示不启动心跳。 */
    const val DEFAULT_HEARTBEAT_INTERVAL_SEC = 30

    /** 心跳单次调用超时（毫秒），需小于心跳间隔。 */
    const val HEARTBEAT_TIMEOUT_MS = 3_000L

    /** 自动重连：最大尝试次数（-1 = 无限）。 */
    const val RECONNECT_MAX_ATTEMPTS = -1

    /** 自动重连：初始退避（毫秒）。 */
    const val RECONNECT_BASE_DELAY_MS = 1_000L

    /** 自动重连：最大退避（毫秒）。 */
    const val RECONNECT_MAX_DELAY_MS = 30_000L

    /** 本地令牌桶：默认容量（每时间窗可发请求数）。 */
    const val DEFAULT_RATE_LIMIT_CAPACITY = 30

    /** 本地令牌桶：默认补充速率（每分钟）。 */
    const val DEFAULT_RATE_LIMIT_PER_MINUTE = 60

    /** 重试：update/dismiss 等幂等操作的默认最大重试次数。 */
    const val DEFAULT_MAX_RETRIES = 2

    // ── 宿主默认策略（SdkRateLimitPolicy / 会话配额） ─────────────────────

    /** 宿主限流：默认每分钟允许次数（令牌桶补充速率）。 */
    const val HOST_DEFAULT_RATE_LIMIT_PER_MINUTE = 60

    /** 宿主限流：令牌桶容量（突发允许量）。 */
    const val HOST_DEFAULT_RATE_LIMIT_CAPACITY = 20

    /** 宿主默认每应用活跃会话上限。 */
    const val HOST_DEFAULT_MAX_ACTIVE_SESSIONS = 20

    /** 会话注册表：超过该时长未更新即视为失效（配合 timeoutSec 兜底清理）。 */
    const val HOST_SESSION_STALE_MILLIS = 10 * 60 * 1_000L
}
