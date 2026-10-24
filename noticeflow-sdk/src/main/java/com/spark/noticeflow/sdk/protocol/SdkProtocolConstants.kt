package com.spark.noticeflow.sdk.protocol

/**
 * 协议常量汇总：帧协议与业务协议的边界常量，独立于 [com.spark.noticeflow.sdk.SdkConstants]
 * （后者为对外 SDK 功能常量；本文件为线协议内部常量）。
 */
object SdkProtocolConstants {

    // ── 帧协议 ────────────────────────────────────────────────────────────

    /** 载荷最大长度（约 64KB，Binder 单次事务安全上限）。 */
    const val MAX_PAYLOAD_BYTES = 64 * 1024

    /** 帧头占用字节数。 */
    const val FRAME_HEADER_BYTES = 25

    /** 协议魔数。 */
    const val FRAME_MAGIC = 0x4E_46_53_44 // "NFSD"

    /** 帧协议版本。 */
    const val FRAME_VERSION = 1

    // ── 事务边界 ──────────────────────────────────────────────────────────

    /** 单事务超时（ms）。 */
    const val TRANSACTION_TIMEOUT_MILLIS = 5_000L

    /** 批量事务单批上限。 */
    const val BATCH_MAX_ITEMS = 50

    /** 会话列表返回上限。 */
    const val MAX_SESSIONS_RETURNED = 256

    // ── 内容边界（与 SdkContentPipeline 对齐） ────────────────────────────

    const val MAX_TITLE_LENGTH = 64
    const val MAX_TEXT_LENGTH = 2_048
    const val MAX_FULL_TEXT_LENGTH = 20_000

    // ── 标准事务码（与 SdkConstants.TRANS_CODE_* 一致，线协议侧引用） ──────

    const val TX_PING = 1
    const val TX_GET_CAPABILITIES = 2
    const val TX_POST_CUSTOM = 3
    const val TX_UPDATE = 4
    const val TX_DISMISS = 5
    const val TX_IS_ALIVE = 6
    const val TX_GET_HOST_INFO = 7
    const val TX_DISMISS_ALL = 8
    const val TX_GET_ACTIVE_SESSIONS = 9
    const val TX_GET_STATS = 10

    /** 全部标准事务码集合。 */
    val ALL_TRANS_CODES: Set<Int> = setOf(
        TX_PING, TX_GET_CAPABILITIES, TX_POST_CUSTOM, TX_UPDATE, TX_DISMISS,
        TX_IS_ALIVE, TX_GET_HOST_INFO, TX_DISMISS_ALL, TX_GET_ACTIVE_SESSIONS, TX_GET_STATS,
    )
}
