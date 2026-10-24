package com.spark.noticeflow.sdk.capability

import com.spark.noticeflow.sdk.SdkCapability
import com.spark.noticeflow.sdk.SdkConstants
import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 能力探测器：对未知/未声明的宿主，通过探测事务（PING/GET_CAPABILITIES 等）
 * 推断可用能力。用于「自适应无感调用」场景：第三方 APP 未显式接入时，
 * 客户端仍能探测宿主是否可被调用。
 */
class SdkCapabilityProbe(
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    /** 探测方式：真实事务探测（需要调用方提供探测器）。 */
    interface Prober {
        /** 执行一次探测事务，返回是否成功。 */
        fun probe(transCode: Int): Boolean
    }

    /**
     * 探测一组能力：对每个能力名对应的探测事务执行 [Prober.probe]。
     * 返回探测结果列表（未探测的保持原状）。
     */
    fun probeCapabilities(
        prober: Prober,
        candidates: Set<String> = DEFAULT_PROBE_TARGETS,
        existing: Map<String, Boolean> = emptyMap(),
    ): List<SdkCapability> {
        val started = time.currentTimeMillis()
        val result = ArrayList<SdkCapability>(candidates.size)
        for (name in candidates) {
            val transCode = transCodeOf(name) ?: continue
            val success = runCatching { prober.probe(transCode) }.getOrDefault(false)
            result.add(SdkCapability(name = name, supported = success))
        }
        return result
    }

    /** 能力名 → 探测事务码。 */
    fun transCodeOf(capabilityName: String): Int? = when (capabilityName) {
        SdkConstants.CAP_POST_CUSTOM -> SdkConstants.TRANS_CODE_POST_CUSTOM
        SdkConstants.CAP_UPDATE -> SdkConstants.TRANS_CODE_UPDATE
        SdkConstants.CAP_DISMISS -> SdkConstants.TRANS_CODE_DISMISS
        SdkConstants.CAP_IS_ALIVE -> SdkConstants.TRANS_CODE_IS_ALIVE
        SdkConstants.CAP_DISMISS_ALL -> SdkConstants.TRANS_CODE_DISMISS_ALL
        SdkConstants.CAP_GET_ACTIVE_SESSIONS -> SdkConstants.TRANS_CODE_GET_ACTIVE_SESSIONS
        SdkConstants.CAP_GET_HOST_INFO -> SdkConstants.TRANS_CODE_GET_HOST_INFO
        else -> null
    }

    companion object {
        private const val DEFAULT_TIMEOUT_MILLIS = 2_000L

        /** 默认探测目标：标准能力全集。 */
        val DEFAULT_PROBE_TARGETS = setOf(
            SdkConstants.CAP_POST_CUSTOM,
            SdkConstants.CAP_UPDATE,
            SdkConstants.CAP_DISMISS,
            SdkConstants.CAP_IS_ALIVE,
            SdkConstants.CAP_DISMISS_ALL,
            SdkConstants.CAP_GET_ACTIVE_SESSIONS,
            SdkConstants.CAP_GET_HOST_INFO,
        )
    }
}
