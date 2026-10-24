package com.spark.noticeflow.sdk.capability

/**
 * 特性开关：SDK 内部功能的运行时开关（非用户设置，而是连接环境相关的自适应开关）。
 *
 * 与宿主侧 SDK 总开关的区别：
 * - 宿主开关：用户在宿主应用内手动关闭对外 SDK（错误码 6）；
 * - 本特性开关：客户端根据「宿主版本/能力声明/运行环境」自动翻转的能力位。
 */
class SdkFeatureFlags {

    enum class Feature {
        /** 批量接口（事务码 7~10）。 */
        BULK_API,

        /** 心跳保活。 */
        KEEP_ALIVE,

        /** 内容模板（富文本模板化提交）。 */
        CONTENT_TEMPLATE,

        /** 通知捕获（监听通知流生成动态岛）。 */
        NOTIFICATION_CAPTURE,

        /** 自适应探测（无需第三方接入即可调用的探测通道）。 */
        ADAPTIVE_PROBE,

        /** 深度链接（Intent URI 跳转）。 */
        DEEP_LINK,
    }

    private val flags = mutableMapOf<Feature, Boolean>()

    @Synchronized
    fun set(feature: Feature, enabled: Boolean) {
        flags[feature] = enabled
    }

    @Synchronized
    fun isEnabled(feature: Feature): Boolean = flags[feature] ?: DEFAULT[feature] ?: false

    @Synchronized
    fun reset() = flags.clear()

    /** 全部状态快照（诊断用）。 */
    @Synchronized
    fun snapshot(): Map<Feature, Boolean> = Feature.entries.associateWith { isEnabled(it) }

    companion object {
        /** 默认开关（按能力协商前的基础值）。 */
        private val DEFAULT = mapOf(
            Feature.BULK_API to true,
            Feature.KEEP_ALIVE to true,
            Feature.CONTENT_TEMPLATE to false,
            Feature.NOTIFICATION_CAPTURE to false,
            Feature.ADAPTIVE_PROBE to true,
            Feature.DEEP_LINK to true,
        )
    }
}
