package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.SdkPostRequest

/**
 * 自适应桥：把自适应引擎的产出（MappedContent）转译为对外 SDK 的提交，
 * 并支持「无感模式」——SDK 总开关关闭或宿主不可用时，自动降级为
 * 系统通知通道（由宿主注入 fallback）。
 *
 * 这是"第三方 APP 无需接入即可无感调用"在宿主侧的最后一段接线。
 */
class SdkAdaptiveBridge {

    /** 提交执行器（宿主注入：内部调对外 SDK postCustom/update）。 */
    interface Submitter {
        fun post(request: SdkPostRequest): Boolean
        fun update(sessionId: String, request: SdkPostRequest): Boolean
    }

    /** 降级通道（宿主注入：走系统通知）。 */
    interface FallbackChannel {
        fun postFallback(title: String, text: String?): Boolean
    }

    /** 桥接模式。 */
    enum class Mode {
        /** 正常：走对外 SDK。 */
        SDK,

        /** 无感降级：走系统通知通道。 */
        FALLBACK,

        /** 仅记录不展示（诊断）。 */
        TRACE,
    }

    private var submitter: Submitter? = null
    private var fallback: FallbackChannel? = null

    @Volatile
    var mode: Mode = Mode.SDK

    fun attach(submitter: Submitter, fallback: FallbackChannel) {
        this.submitter = submitter
        this.fallback = fallback
    }

    /** 是否已接好桥。 */
    fun isReady(): Boolean = submitter != null && fallback != null

    /**
     * 提交一条映射内容。
     *
     * @param action 动作（CREATE/UPDATE）。
     * @param sessionId 目标会话（UPDATE 时必须）。
     * @param content 映射内容。
     * @return true=提交成功或被降级通道接受。
     */
    fun submit(
        action: SdkAutoSessionRouter.Action,
        sessionId: String?,
        content: SdkContentMapper.MappedContent,
    ): Boolean {
        when (mode) {
            Mode.TRACE -> return true
            Mode.FALLBACK -> {
                return fallback?.postFallback(content.title, content.text) == true
            }
            Mode.SDK -> {
                val submitter = submitter ?: return false
                val request = SdkPostRequest(
                    sessionId = sessionId ?: "auto-${System.currentTimeMillis()}",
                    title = content.title,
                    text = content.text ?: "",
                    capsule = content.capsule,
                    timeoutSec = DEFAULT_TIMEOUT_SEC,
                )
                return when (action) {
                    SdkAutoSessionRouter.Action.CREATE -> submitter.post(request)
                    SdkAutoSessionRouter.Action.UPDATE -> {
                        val target = sessionId ?: return false
                        submitter.update(target, request)
                    }
                    SdkAutoSessionRouter.Action.IGNORE -> true
                }
            }
        }
    }

    /** 根据宿主可达性自动切换模式（宿主注入判断）。 */
    fun autoSwitch(sdkAvailable: Boolean) {
        mode = if (sdkAvailable) Mode.SDK else Mode.FALLBACK
    }

    companion object {
        private const val DEFAULT_TIMEOUT_SEC = 30
    }
}
