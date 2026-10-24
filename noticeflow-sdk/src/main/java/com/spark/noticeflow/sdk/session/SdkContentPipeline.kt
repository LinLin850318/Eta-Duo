package com.spark.noticeflow.sdk.session

import com.spark.noticeflow.sdk.SdkConstants
import com.spark.noticeflow.sdk.SdkPostRequest
import com.spark.noticeflow.sdk.util.SdkPreconditions

/**
 * 内容管道：对外 SDK 提交前的统一处理链：
 * 校验（长度/必填/格式）→ 规范化（trim/换行/默认值）→ 富化（缺失字段补默认）。
 *
 * 校验失败的定位结果：[ContentIssue]（字段名 + 原因），调用方据此返回
 * [SdkConstants.CODE_ERROR_INVALID_CONTENT]。
 */
class SdkContentPipeline {

    enum class Issue {
        SESSION_ID_BLANK,
        TITLE_AND_TEXT_BLANK,
        TITLE_TOO_LONG,
        TEXT_TOO_LONG,
        FULL_TEXT_TOO_LONG,
        TIMEOUT_OUT_OF_RANGE,
        PROGRESS_INVALID,
    }

    data class ValidationResult(
        val valid: Boolean,
        val issues: List<Issue> = emptyList(),
        val normalized: SdkPostRequest? = null,
    )

    /** 校验 + 规范化。 */
    fun process(request: SdkPostRequest): ValidationResult {
        val issues = ArrayList<Issue>()

        if (request.sessionId.isBlank()) issues.add(Issue.SESSION_ID_BLANK)
        if (request.title.isBlank() && request.text.isBlank()) issues.add(Issue.TITLE_AND_TEXT_BLANK)
        if (request.title.length > MAX_TITLE_LENGTH) issues.add(Issue.TITLE_TOO_LONG)
        if (request.text.length > MAX_TEXT_LENGTH) issues.add(Issue.TEXT_TOO_LONG)
        if ((request.fullText?.length ?: 0) > MAX_FULL_TEXT_LENGTH) issues.add(Issue.FULL_TEXT_TOO_LONG)
        if (request.timeoutSec !in 0..MAX_TIMEOUT_SEC) issues.add(Issue.TIMEOUT_OUT_OF_RANGE)
        request.progress?.let {
            if (it < 0) issues.add(Issue.PROGRESS_INVALID)
        }
        request.progressMax?.let {
            if (it <= 0) issues.add(Issue.PROGRESS_INVALID)
        }
        request.progress?.let { p ->
            request.progressMax?.let { m -> if (p > m) issues.add(Issue.PROGRESS_INVALID) }
        }

        if (issues.isNotEmpty()) {
            return ValidationResult(valid = false, issues = issues)
        }
        return ValidationResult(valid = true, normalized = normalize(request))
    }

    private fun normalize(request: SdkPostRequest): SdkPostRequest = request.copy(
        title = request.title.trim(),
        text = request.text.trim().let { if (it.length > MAX_TEXT_DISPLAY) it.take(MAX_TEXT_DISPLAY) else it },
        capsule = request.capsule?.trim()?.takeIf { it.isNotBlank() },
        timeoutSec = request.timeoutSec.coerceIn(0, MAX_TIMEOUT_SEC),
    )

    /** 校验并抛 [IllegalArgumentException]（供便捷调用）。 */
    fun requireValid(request: SdkPostRequest) {
        val result = process(request)
        if (!result.valid) {
            throw IllegalArgumentException("invalid content: ${result.issues.joinToString(",")}")
        }
    }

    companion object {
        const val MAX_TITLE_LENGTH = 64
        const val MAX_TEXT_LENGTH = 2_048
        const val MAX_TEXT_DISPLAY = 500
        const val MAX_FULL_TEXT_LENGTH = 20_000
        const val MAX_TIMEOUT_SEC = 3_600
    }
}
