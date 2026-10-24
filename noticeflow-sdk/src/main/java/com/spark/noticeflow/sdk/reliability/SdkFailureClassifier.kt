package com.spark.noticeflow.sdk.reliability

import com.spark.noticeflow.sdk.SdkConstants

/**
 * 失败分类器：把一次调用失败归为「瞬时（可重试）/ 永久（不可重试）/ 业务拒绝」，
 * 供重试编排与熔断器使用。分类依据错误码与异常类型。
 */
object SdkFailureClassifier {

    enum class Category {
        /** 瞬时故障：服务不可用/超时/限流（可退避重试）。 */
        TRANSIENT,

        /** 永久错误：协议不匹配/未授权/开关关闭/内容非法（重试无意义）。 */
        PERMANENT,

        /** 业务拒绝：配额已满/内容过大（重试不一定有用，但清理后可能成功）。 */
        BUSINESS_REJECT,
    }

    fun classify(code: Int): Category = when (code) {
        SdkConstants.CODE_OK -> Category.PERMANENT // 成功不参与分类
        SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE,
        SdkConstants.CODE_ERROR_RATE_LIMITED,
        -> Category.TRANSIENT

        SdkConstants.CODE_ERROR_QUOTA_EXCEEDED,
        SdkConstants.CODE_ERROR_CONTENT_TOO_LARGE,
        -> Category.BUSINESS_REJECT

        SdkConstants.CODE_ERROR_UNSUPPORTED,
        SdkConstants.CODE_ERROR_UNAUTHORIZED,
        SdkConstants.CODE_ERROR_SDK_DISABLED,
        SdkConstants.CODE_ERROR_INVALID_CONTENT,
        SdkConstants.CODE_ERROR_SESSION_NOT_FOUND,
        -> Category.PERMANENT

        else -> Category.PERMANENT
    }

    /** 该错误码是否值得重试。 */
    fun isRetryable(code: Int): Boolean = classify(code) == Category.TRANSIENT

    /** 异常层面的分类：RemoteException/超时视为瞬时。 */
    fun classifyException(e: Throwable): Category = when (e) {
        is android.os.RemoteException -> Category.TRANSIENT
        is kotlinx.coroutines.TimeoutCancellationException -> Category.TRANSIENT
        is java.net.ConnectException -> Category.TRANSIENT
        is java.io.IOException -> Category.TRANSIENT
        is IllegalArgumentException -> Category.PERMANENT
        else -> Category.TRANSIENT
    }

    /** 是否为「需要用户/业务动作后才能继续」的拒绝（如配额满需先 dismiss）。 */
    fun requiresUserAction(code: Int): Boolean =
        code == SdkConstants.CODE_ERROR_QUOTA_EXCEEDED
}
