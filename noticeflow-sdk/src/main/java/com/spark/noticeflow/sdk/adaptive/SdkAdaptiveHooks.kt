package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkRingBuffer

/**
 * 自适应接入钩子：为宿主提供标准化的接入点定义与接线辅助。
 *
 * 宿主（NoticeFlow APP）接入自适应能力时，按本钩子把真实实现接到
 * [SdkAdaptiveEngine] 上，完成「无感调用」闭环：
 * - 通知监听服务 → [SdkNotificationCapture.CaptureHandler]；
 * - 包管理/运行状态 → [SdkAppProbe.ProbeHandler]；
 * - 会话状态查询 → [SdkAutoSessionRouter.SessionLookup]；
 * - 上岛提交 → 内部调用对外 SDK 的 postCustom/update。
 */
object SdkAdaptiveHooks {

    /** 钩子注册结果。 */
    data class HookStatus(
        val captureHooked: Boolean,
        val probeHooked: Boolean,
        val lookupHooked: Boolean,
        val submitHooked: Boolean,
        val message: String,
    )

    /** 最近接线事件（诊断用）。 */
    private val eventLog = SdkRingBuffer<String>(32)

    /**
     * 把宿主实现全部接到引擎上。
     *
     * @param engine 引擎实例。
     * @param probeHandler 应用探测实现（可空）。
     * @param captureParser 通知解析实现（可空）。
     * @param sessionLookup 会话查询实现（可空）。
     * @param submitter 提交实现：返回 true 表示提交成功（可空）。
     */
    fun hook(
        engine: SdkAdaptiveEngine,
        probeHandler: SdkAppProbe.ProbeHandler? = null,
        captureParser: SdkNotificationCapture.NotificationParser? = null,
        sessionLookup: SdkAutoSessionRouter.SessionLookup? = null,
        submitter: ((SdkAutoSessionRouter.Action, String?, SdkContentMapper.MappedContent) -> Boolean)? = null,
    ): HookStatus {
        engine.probeHandler = probeHandler
        engine.captureParser = captureParser
        engine.sessionLookup = sessionLookup
        engine.onSubmit = submitter
        val status = HookStatus(
            captureHooked = captureParser != null,
            probeHooked = probeHandler != null,
            lookupHooked = sessionLookup != null,
            submitHooked = submitter != null,
            message = "adaptive hooks attached: probe=${probeHandler != null} capture=${captureParser != null} " +
                "lookup=${sessionLookup != null} submit=${submitter != null}",
        )
        eventLog.add(status.message)
        return status
    }

    /** 最近接线事件（诊断用）。 */
    fun recentEvents(): List<String> = eventLog.snapshot().reversed()
}
