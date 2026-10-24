package com.spark.noticeflow.sdk

/**
 * 请求参数校验器：客户端侧在发起 IPC 前做防御式校验与裁剪，
 * 避免无效内容进入 Binder（也减少宿主侧拒绝的往返）。
 *
 * 校验规则与宿主侧一致（见 [SdkConstants] 内容限制），裁剪策略：
 * - sessionId：非法字符直接拒绝（[SdkValidationException]）；
 * - 超长文本：按上限裁剪而非拒绝（业务可接受降级）；
 * - progress 超界：裁剪到 [0, progressMax]；
 * - timeoutSec：裁剪到 [0, MAX_TIMEOUT_SEC]。
 */
object SdkValidator {

    /** 校验失败时抛出，携带客户端错误码 CODE_ERROR_INVALID_CONTENT。 */
    class SdkValidationException(message: String) :
        IllegalArgumentException(message)

    /** 校验 sessionId：非空、长度与字符集。 */
    fun validateSessionId(sessionId: String?) {
        if (sessionId.isNullOrBlank()) {
            throw SdkValidationException("sessionId is required")
        }
        if (sessionId.length > SdkConstants.MAX_SESSION_ID_LENGTH) {
            throw SdkValidationException(
                "sessionId too long: ${sessionId.length} > ${SdkConstants.MAX_SESSION_ID_LENGTH}",
            )
        }
        if (!sessionId.matches(Regex(SdkConstants.SESSION_ID_PATTERN))) {
            throw SdkValidationException(
                "sessionId contains illegal characters: '$sessionId' " +
                    "(allowed: A-Z a-z 0-9 _ - . :)",
            )
        }
    }

    /** 校验并裁剪标题。 */
    fun sanitizeTitle(title: String): String =
        title.trim().take(SdkConstants.MAX_TITLE_LENGTH)

    /** 校验并裁剪正文。 */
    fun sanitizeText(text: String): String =
        text.trim().take(SdkConstants.MAX_TEXT_LENGTH)

    /** 校验并裁剪展开态全文；空白返回 null。 */
    fun sanitizeFullText(fullText: String?): String? =
        fullText?.trim()?.takeIf { it.isNotEmpty() }?.take(SdkConstants.MAX_FULL_TEXT_LENGTH)

    /** 校验并裁剪胶囊文字；空白返回 null。 */
    fun sanitizeCapsule(capsule: String?): String? =
        capsule?.trim()?.takeIf { it.isNotEmpty() }?.take(SdkConstants.MAX_TEXT_LENGTH)

    /** 校验 URI：非空、长度上限；非法 scheme 直接拒绝。 */
    fun validateUri(uri: String?, fieldName: String): String? {
        if (uri.isNullOrBlank()) return null
        if (uri.length > SdkConstants.MAX_URI_LENGTH) {
            throw SdkValidationException("$fieldName too long: ${uri.length} > ${SdkConstants.MAX_URI_LENGTH}")
        }
        val scheme = uri.substringBefore(':').lowercase()
        if (scheme !in SUPPORTED_SCHEMES) {
            throw SdkValidationException("$fieldName has unsupported scheme: '$scheme'")
        }
        return uri
    }

    /** 支持的内容 URI scheme。 */
    private val SUPPORTED_SCHEMES = setOf(
        "content", "file", "android.resource", "intent", "http", "https",
    )

    /** 校验并裁剪进度值：progress 必须落在 [0, progressMax]。 */
    fun sanitizeProgress(progress: Int?, progressMax: Int?): Pair<Int?, Int?> {
        if (progress == null || progressMax == null) return progress to progressMax
        val max = progressMax.coerceIn(1, SdkConstants.MAX_PROGRESS_MAX)
        val cur = progress.coerceIn(0, max)
        return cur to max
    }

    /** 校验并裁剪超时秒数。 */
    fun sanitizeTimeoutSec(timeoutSec: Int): Int =
        timeoutSec.coerceIn(0, SdkConstants.MAX_TIMEOUT_SEC)

    /** 校验并裁剪滚动阈值。 */
    fun sanitizeMarqueeThreshold(threshold: Int): Int =
        threshold.coerceIn(0, SdkConstants.MAX_FULL_TEXT_LENGTH)

    /** 对请求做全量校验：非法即抛；合法则返回规范化副本。 */
    fun sanitizeRequest(request: SdkPostRequest): SdkPostRequest {
        validateSessionId(request.sessionId)
        val (progress, progressMax) = sanitizeProgress(request.progress, request.progressMax)
        return request.copy(
            title = sanitizeTitle(request.title),
            text = sanitizeText(request.text),
            capsule = sanitizeCapsule(request.capsule),
            fullText = sanitizeFullText(request.fullText),
            iconUri = validateUri(request.iconUri, "iconUri"),
            appIconUri = validateUri(request.appIconUri, "appIconUri"),
            clickIntentUri = validateUri(request.clickIntentUri, "clickIntentUri"),
            freeformIntentUri = validateUri(request.freeformIntentUri, "freeformIntentUri"),
            extraActionIntentUri = validateUri(request.extraActionIntentUri, "extraActionIntentUri"),
            secondaryActionIntentUri = validateUri(request.secondaryActionIntentUri, "secondaryActionIntentUri"),
            timeoutSec = sanitizeTimeoutSec(request.timeoutSec),
            progress = progress,
            progressMax = progressMax,
            marqueeThreshold = sanitizeMarqueeThreshold(request.marqueeThreshold),
            apiVersion = if (request.apiVersion <= 0) SdkConstants.API_VERSION else request.apiVersion,
        )
    }
}
