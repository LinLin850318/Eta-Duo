package com.spark.noticeflow.sdk.protocol

import com.spark.noticeflow.sdk.SdkConstants

/**
 * 消息分发器：把一次 Binder 事务组织成「请求 → 响应」的完整消息流，
 * 负责：请求序号登记、帧头写入、业务载荷编解码路由、结果登记。
 *
 * 注意：SDK 客户端目前是同步 transact（响应即返回），无异步推送通道；
 * 本分发器将编解码与序号管理收敛为统一入口，并为后续扩展异步消息留出结构。
 */
class SdkMessageDispatcher(private val tracker: SdkSequenceTracker = SdkSequenceTracker()) {

    /** 一次请求的上下文（供调用方在事务前后使用）。 */
    data class RequestContext(
        val seq: Long,
        val transCode: Int,
        val startedAtMillis: Long,
    )

    /** 开始一次请求：分配序号并登记。 */
    fun begin(transCode: Int): RequestContext {
        val seq = tracker.beginRequest(transCode)
        return RequestContext(seq = seq, transCode = transCode, startedAtMillis = System.currentTimeMillis())
    }

    /** 结束一次请求并登记结果码。 */
    fun end(context: RequestContext, resultCode: Int?) {
        tracker.endRequest(context.seq, resultCode)
    }

    /** 帧头写入（与业务载荷拼装前调用）。 */
    fun writeFrameHeader(data: android.os.Parcel, context: RequestContext) {
        SdkWireCodec.writeHeader(data, SdkWireFrame.of(context.transCode, flags = 0))
    }

    /** 读取响应帧头；不合法返回 null。 */
    fun readFrameHeader(data: android.os.Parcel): SdkWireFrame? = SdkWireCodec.readHeader(data)

    /** 事务码是否在已知范围内（诊断用）。 */
    fun isKnownTransCode(code: Int): Boolean = code in KNOWN_TRANS_CODES

    /** 事务码的人类可读名（日志/诊断）。 */
    fun transCodeName(code: Int): String = when (code) {
        SdkConstants.TRANS_CODE_PING -> "PING"
        SdkConstants.TRANS_CODE_GET_CAPABILITIES -> "GET_CAPABILITIES"
        SdkConstants.TRANS_CODE_POST_CUSTOM -> "POST_CUSTOM"
        SdkConstants.TRANS_CODE_UPDATE -> "UPDATE"
        SdkConstants.TRANS_CODE_DISMISS -> "DISMISS"
        SdkConstants.TRANS_CODE_IS_ALIVE -> "IS_ALIVE"
        SdkConstants.TRANS_CODE_GET_HOST_INFO -> "GET_HOST_INFO"
        SdkConstants.TRANS_CODE_DISMISS_ALL -> "DISMISS_ALL"
        SdkConstants.TRANS_CODE_GET_ACTIVE_SESSIONS -> "GET_ACTIVE_SESSIONS"
        SdkConstants.TRANS_CODE_GET_STATS -> "GET_STATS"
        else -> "UNKNOWN($code)"
    }

    /** 最近请求记录（诊断转储用）。 */
    fun recentRequests() = tracker.recentRequests()

    companion object {
        private val KNOWN_TRANS_CODES = setOf(
            SdkConstants.TRANS_CODE_PING,
            SdkConstants.TRANS_CODE_GET_CAPABILITIES,
            SdkConstants.TRANS_CODE_POST_CUSTOM,
            SdkConstants.TRANS_CODE_UPDATE,
            SdkConstants.TRANS_CODE_DISMISS,
            SdkConstants.TRANS_CODE_IS_ALIVE,
            SdkConstants.TRANS_CODE_GET_HOST_INFO,
            SdkConstants.TRANS_CODE_DISMISS_ALL,
            SdkConstants.TRANS_CODE_GET_ACTIVE_SESSIONS,
            SdkConstants.TRANS_CODE_GET_STATS,
        )
    }
}
