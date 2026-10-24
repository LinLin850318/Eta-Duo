package com.spark.noticeflow.sdk.adaptive

/**
 * 自适应校验器：对自适应能力的关键输入做防御性校验，
 * 防止脏数据进入流水线导致异常。
 */
object SdkAdaptiveValidator {

    private const val MAX_SESSION_ID_LENGTH = 128
    private const val MAX_TEXT_LENGTH = 120

    /** 校验包名（非空、不含空白）。 */
    fun isValidPackageName(packageName: String): Boolean =
        packageName.isNotBlank() && !packageName.any { it.isWhitespace() }

    /** 校验置信度（0~1）。 */
    fun isValidConfidence(confidence: Double): Boolean = confidence in 0.0..1.0

    /** 校验会话 ID（非空，长度受限）。 */
    fun isValidSessionId(sessionId: String): Boolean =
        sessionId.isNotBlank() && sessionId.length <= MAX_SESSION_ID_LENGTH

    /** 校验文本长度（超出返回截断后的合法长度）。 */
    fun maxTextLength(): Int = MAX_TEXT_LENGTH

    /** 校验捕获对象（标题/文本至少一个非空）。 */
    fun hasContent(title: String?, text: String?): Boolean =
        !title.isNullOrBlank() || !text.isNullOrBlank()

    /** 校验规则参数（时段合法）。 */
    fun isValidTimeWindow(startHour: Int, endHour: Int): Boolean =
        startHour in 0..23 && endHour in 0..23
}
