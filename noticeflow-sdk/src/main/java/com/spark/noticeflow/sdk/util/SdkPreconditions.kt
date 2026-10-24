package com.spark.noticeflow.sdk.util

/**
 * 前置条件检查：参数防御的统一入口，抛出带明确消息的 [IllegalArgumentException]。
 * 与 [com.spark.noticeflow.sdk.SdkValidator] 的分工：
 * - SdkValidator 校验**业务内容**（sessionId/URI/长度）；
 * - 本工具校验**库层参数**（超时、容量、枚举值等）。
 */
object SdkPreconditions {

    fun checkArgument(condition: Boolean, message: () -> String) {
        if (!condition) throw IllegalArgumentException(message())
    }

    fun checkNotNull(value: Any?, name: String): Any {
        if (value == null) throw IllegalArgumentException("$name must not be null")
        return value
    }

    /** 校验超时毫秒：必须 > 0（0 或负数视为非法参数）。 */
    fun checkTimeoutMs(timeoutMs: Long, name: String = "timeoutMs") {
        checkArgument(timeoutMs > 0) { "$name must be > 0, got $timeoutMs" }
    }

    /** 校验容量：必须 >= 0。 */
    fun checkNonNegative(value: Int, name: String) {
        checkArgument(value >= 0) { "$name must be >= 0, got $value" }
    }

    /** 校验区间：必须 in [min, max]。 */
    fun checkInRange(value: Int, min: Int, max: Int, name: String) {
        checkArgument(value in min..max) { "$name must be in $min..$max, got $value" }
    }

    /** 校验字符串非空。 */
    fun checkNotBlank(value: String?, name: String): String {
        if (value.isNullOrBlank()) throw IllegalArgumentException("$name must not be blank")
        return value
    }
}
