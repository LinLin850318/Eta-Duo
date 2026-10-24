package com.spark.noticeflow.sdk.protocol

import com.spark.noticeflow.sdk.SdkConstants
import com.spark.noticeflow.sdk.SdkPostRequest
import com.spark.noticeflow.sdk.SdkCapability
import com.spark.noticeflow.sdk.SdkSessionInfo
import com.spark.noticeflow.sdk.SdkStats

/**
 * 载荷构建器：把业务对象（SdkPostRequest/能力列表/会话列表/统计）转换为
 * Binder 事务可写入的 Parcel 载荷。与 [SdkWireCodec] 配合：
 * 帧头由 dispatch 写入，payload 由本构建器写入，保持单点编解码。
 */
object SdkPayloadBuilder {

    /** 构建 postCustom/update 请求载荷。 */
    fun buildPostPayload(data: android.os.Parcel, request: SdkPostRequest) {
        SdkProtocolCodec.writePostRequest(data, request)
    }

    /** 构建 update 载荷（sessionId + 增量字段，可缺省）。 */
    fun buildUpdatePayload(
        data: android.os.Parcel,
        sessionId: String,
        title: String? = null,
        text: String? = null,
        progress: Int? = null,
    ) {
        data.writeString(sessionId)
        data.writeString(title)
        data.writeString(text)
        data.writeInt(if (progress != null) 1 else 0)
        if (progress != null) data.writeInt(progress)
    }

    /** 构建 dismiss 载荷。 */
    fun buildDismissPayload(data: android.os.Parcel, sessionId: String) {
        data.writeString(sessionId)
    }

    /** 构建 dismissAll 载荷（无参数，仅占位）。 */
    fun buildDismissAllPayload(data: android.os.Parcel) {
        data.writeInt(0)
    }

    /** 构建 ping 载荷（无参数，仅占位）。 */
    fun buildPingPayload(data: android.os.Parcel) {
        data.writeInt(0)
    }

    /** 构建 isAlive 载荷（无参数，仅占位）。 */
    fun buildIsAlivePayload(data: android.os.Parcel) {
        data.writeInt(0)
    }

    /** 构建 getCapabilities 载荷（无参数，仅占位）。 */
    fun buildGetCapabilitiesPayload(data: android.os.Parcel) {
        data.writeInt(0)
    }

    // ── 响应侧解析（与载荷对称） ──────────────────────────────────────────

    /** 解析能力列表（getCapabilities 响应）。 */
    fun parseCapabilities(data: android.os.Parcel): List<SdkCapability> {
        val size = readSize(data)
        if (size <= 0 || size > MAX_LIST_SIZE) return emptyList()
        val result = ArrayList<SdkCapability>(size)
        for (i in 0 until size) {
            SdkProtocolCodec.readCapability(data)?.let { result.add(it) }
        }
        return result
    }

    /** 解析会话列表（getActiveSessions 响应）。 */
    fun parseSessions(data: android.os.Parcel): List<SdkSessionInfo> {
        val size = readSize(data)
        if (size <= 0 || size > MAX_LIST_SIZE) return emptyList()
        val result = ArrayList<SdkSessionInfo>(size)
        for (i in 0 until size) {
            result.add(SdkProtocolCodec.readSessionInfo(data))
        }
        return result
    }

    /** 解析统计（getStats 响应）。 */
    fun parseStats(data: android.os.Parcel): SdkStats = SdkProtocolCodec.readStats(data)

    private fun readSize(data: android.os.Parcel): Int =
        runCatching { data.readInt() }.getOrDefault(0)

    private const val MAX_LIST_SIZE = 256
}
