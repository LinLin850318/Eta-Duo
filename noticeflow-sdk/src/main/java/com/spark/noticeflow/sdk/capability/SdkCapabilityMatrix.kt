package com.spark.noticeflow.sdk.capability

import com.spark.noticeflow.sdk.SdkConstants

/**
 * 能力矩阵：能力 × 宿主类型的兼容性矩阵（静态知识 + 动态覆盖）。
 *
 * 用途：
 * - 对未知宿主先按包名/类型给出"预期能力"（降低探测成本）；
 * - 动态结果（协商/探测）可覆盖静态预期。
 */
class SdkCapabilityMatrix {

    /** 宿主类型。 */
    enum class HostType { STANDARD, HYPER, UNKNOWN }

    /** 静态兼容表：标准版宿主支持全部标准能力；澎湃版支持子集（无 DismissAll 等）。 */
    private val staticMatrix: Map<HostType, Set<String>> = mapOf(
        HostType.STANDARD to SdkCapabilityRegistry.STANDARD_CAPABILITIES,
        HostType.HYPER to setOf(
            SdkConstants.CAP_POST_CUSTOM,
            SdkConstants.CAP_UPDATE,
            SdkConstants.CAP_DISMISS,
            SdkConstants.CAP_IS_ALIVE,
            SdkConstants.CAP_GET_HOST_INFO,
        ),
        HostType.UNKNOWN to setOf(SdkConstants.CAP_IS_ALIVE),
    )

    private val overrides = HashMap<String, Boolean>()

    /** 按包名推断宿主类型。 */
    fun hostTypeOf(packageName: String): HostType = when (packageName) {
        SdkConstants.HOST_PACKAGE_STANDARD -> HostType.STANDARD
        SdkConstants.HOST_PACKAGE_HYPER -> HostType.HYPER
        else -> HostType.UNKNOWN
    }

    /** 静态预期能力。 */
    fun staticCapabilities(packageName: String): Set<String> =
        staticMatrix[hostTypeOf(packageName)] ?: emptySet()

    /** 动态覆盖能力可用性。 */
    fun setOverride(capabilityName: String, available: Boolean) {
        overrides[capabilityName] = available
    }

    /** 查询能力可用性：动态覆盖优先，其次静态预期。 */
    fun isCapabilityAvailable(packageName: String, capabilityName: String): Boolean {
        overrides[capabilityName]?.let { return it }
        return capabilityName in staticCapabilities(packageName)
    }

    /** 全部能力可用性快照（诊断用）。 */
    fun describe(packageName: String): String =
        SdkCapabilityRegistry.STANDARD_CAPABILITIES.joinToString(",") { cap ->
            "$cap=${isCapabilityAvailable(packageName, cap)}"
        }

    fun clearOverrides() = overrides.clear()
}
