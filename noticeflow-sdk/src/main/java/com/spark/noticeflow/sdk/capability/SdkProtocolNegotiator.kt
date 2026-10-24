package com.spark.noticeflow.sdk.capability

import com.spark.noticeflow.sdk.SdkConstants

/**
 * 协议版本协商器：客户端与宿主就 API 版本、能力集合、事务码集合达成一致。
 *
 * 协商结果：
 * - [maxSupportedVersion]：双方都支持的最高 API 版本；
 * - [negotiatedCapabilities]：取双方能力交集；
 * - [compatible]：是否可继续通信（版本差过大视为不兼容，返回 UNSUPPORTED）。
 */
class SdkProtocolNegotiator {

    data class Negotiation(
        val compatible: Boolean,
        val maxSupportedVersion: Int,
        val negotiatedCapabilities: Set<String>,
        val reason: String? = null,
    )

    /**
     * 执行协商。
     *
     * @param hostVersion 宿主声明的 API 版本。
     * @param hostCapabilities 宿主声明的能力名集合。
     * @param clientVersion 客户端支持的 API 版本。
     * @param clientCapabilities 客户端期望的能力名集合。
     */
    fun negotiate(
        hostVersion: Int,
        hostCapabilities: Set<String>,
        clientVersion: Int = SdkConstants.API_VERSION,
        clientCapabilities: Set<String> = DEFAULT_CLIENT_CAPABILITIES,
    ): Negotiation {
        val compatible = hostVersion in MIN_HOST_VERSION..MAX_HOST_VERSION
        if (!compatible) {
            return Negotiation(
                compatible = false,
                maxSupportedVersion = hostVersion,
                negotiatedCapabilities = emptySet(),
                reason = "host apiVersion=$hostVersion out of supported range $MIN_HOST_VERSION..$MAX_HOST_VERSION",
            )
        }
        val negotiated = clientCapabilities.intersect(hostCapabilities)
        return Negotiation(
            compatible = true,
            maxSupportedVersion = minOf(hostVersion, clientVersion),
            negotiatedCapabilities = negotiated,
        )
    }

    /** 宿主是否支持某个事务码（按能力名推导，诊断用）。 */
    fun transCodeSupported(negotiated: Set<String>, transCode: Int): Boolean = when (transCode) {
        SdkConstants.TRANS_CODE_PING -> true
        SdkConstants.TRANS_CODE_GET_CAPABILITIES -> true
        SdkConstants.TRANS_CODE_POST_CUSTOM -> SdkConstants.CAP_POST_CUSTOM in negotiated
        SdkConstants.TRANS_CODE_UPDATE -> SdkConstants.CAP_UPDATE in negotiated
        SdkConstants.TRANS_CODE_DISMISS -> SdkConstants.CAP_DISMISS in negotiated
        SdkConstants.TRANS_CODE_IS_ALIVE -> SdkConstants.CAP_IS_ALIVE in negotiated
        SdkConstants.TRANS_CODE_GET_HOST_INFO -> SdkConstants.CAP_GET_HOST_INFO in negotiated
        SdkConstants.TRANS_CODE_DISMISS_ALL -> SdkConstants.CAP_DISMISS_ALL in negotiated
        SdkConstants.TRANS_CODE_GET_ACTIVE_SESSIONS -> SdkConstants.CAP_GET_ACTIVE_SESSIONS in negotiated
        SdkConstants.TRANS_CODE_GET_STATS -> SdkConstants.CAP_GET_HOST_INFO in negotiated
        else -> false
    }

    companion object {
        /** 客户端默认期望的能力集。 */
        val DEFAULT_CLIENT_CAPABILITIES = setOf(
            SdkConstants.CAP_POST_CUSTOM,
            SdkConstants.CAP_UPDATE,
            SdkConstants.CAP_DISMISS,
            SdkConstants.CAP_IS_ALIVE,
            SdkConstants.CAP_DISMISS_ALL,
            SdkConstants.CAP_GET_ACTIVE_SESSIONS,
            SdkConstants.CAP_GET_HOST_INFO,
        )

        /** 兼容的宿主版本下限（低于此版本视为过旧，不兼容）。 */
        const val MIN_HOST_VERSION = 1

        /** 兼容的宿主版本上限。 */
        const val MAX_HOST_VERSION = 2
    }
}
