package com.spark.noticeflow.sdk.protocol

import com.spark.noticeflow.sdk.SdkConstants

/**
 * 响应校验器：校验 Binder 响应的合法性（帧头/长度/结果码），
 * 非法响应统一归类为可诊断的失败原因。
 */
object SdkResponseValidator {

    enum class Verdict { OK, BAD_MAGIC, BAD_VERSION, TRUNCATED, UNEXPECTED_CODE }

    data class Validation(
        val verdict: Verdict,
        val code: Int = SdkConstants.CODE_OK,
        val message: String = "",
    )

    /** 校验帧头。 */
    fun validateFrame(frame: com.spark.noticeflow.sdk.protocol.SdkWireFrame?): Validation {
        if (frame == null) return Validation(Verdict.BAD_MAGIC, message = "null or bad magic")
        if (frame.magic != com.spark.noticeflow.sdk.protocol.SdkWireFrame.MAGIC) {
            return Validation(Verdict.BAD_MAGIC, message = "bad magic=${frame.magic}")
        }
        if (frame.frameVersion > com.spark.noticeflow.sdk.protocol.SdkWireFrame.FRAME_VERSION) {
            return Validation(Verdict.BAD_VERSION, message = "unsupported frame version=${frame.frameVersion}")
        }
        return Validation(Verdict.OK)
    }

    /** 校验结果码：成功码之外的分类说明。 */
    fun validateCode(code: Int): Validation = when (code) {
        SdkConstants.CODE_OK -> Validation(Verdict.OK, code = code, message = "ok")
        SdkConstants.CODE_ERROR_UNSUPPORTED -> Validation(Verdict.UNEXPECTED_CODE, code, "unsupported")
        SdkConstants.CODE_ERROR_UNAUTHORIZED -> Validation(Verdict.UNEXPECTED_CODE, code, "unauthorized")
        SdkConstants.CODE_ERROR_INVALID_CONTENT -> Validation(Verdict.UNEXPECTED_CODE, code, "invalid content")
        SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE -> Validation(Verdict.UNEXPECTED_CODE, code, "service unavailable")
        SdkConstants.CODE_ERROR_SESSION_NOT_FOUND -> Validation(Verdict.UNEXPECTED_CODE, code, "session not found")
        SdkConstants.CODE_ERROR_SDK_DISABLED -> Validation(Verdict.UNEXPECTED_CODE, code, "sdk disabled")
        SdkConstants.CODE_ERROR_RATE_LIMITED -> Validation(Verdict.UNEXPECTED_CODE, code, "rate limited")
        SdkConstants.CODE_ERROR_QUOTA_EXCEEDED -> Validation(Verdict.UNEXPECTED_CODE, code, "quota exceeded")
        SdkConstants.CODE_ERROR_CONTENT_TOO_LARGE -> Validation(Verdict.UNEXPECTED_CODE, code, "content too large")
        else -> Validation(Verdict.UNEXPECTED_CODE, code, "unknown code=$code")
    }
}
