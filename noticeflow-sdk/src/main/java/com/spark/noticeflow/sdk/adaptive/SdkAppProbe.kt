package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 应用探测器：对设备上的第三方 APP 做非侵入探测，
 * 判断其「是否可作为无感调用的内容来源」。
 *
 * 探测维度：
 * - 安装状态（是否安装、版本）；
 * - 运行状态（是否前台/后台）；
 * - 通知活跃度（近期是否有通知发出——通过 [NotificationStats] 统计）；
 * - 白/黑名单命中（由 [SdkCapturePolicyStore] 提供）。
 *
 * 所有探测通过 [ProbeHandler] 回调注入真实实现，本类只做判定逻辑，纯 JVM 可测。
 */
class SdkAppProbe(
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    /** 探测回调：由宿主侧注入真实实现（PackageManager/NotificationListener）。 */
    interface ProbeHandler {
        /** 是否已安装。 */
        fun isInstalled(packageName: String): Boolean

        /** 是否在前台。 */
        fun isForeground(packageName: String): Boolean

        /** 应用版本名。 */
        fun versionName(packageName: String): String?

        /** 近窗口内的通知条数。 */
        fun notificationsInWindow(packageName: String, windowMillis: Long): Int
    }

    /** 一次探测的结论。 */
    data class ProbeResult(
        val packageName: String,
        val installed: Boolean,
        val foreground: Boolean,
        val versionName: String?,
        val recentNotificationCount: Int,
        val score: Double,
        val probedAtMillis: Long,
    )

    /**
     * 探测一个应用并评分（0~1，越高越适合无感调用）。
     *
     * 评分模型：安装 +0.3；前台 +0.3；近 10 分钟有通知 +0.4（按条数线性，上限 0.4）。
     */
    fun probe(
        packageName: String,
        handler: ProbeHandler,
        notificationWindowMillis: Long = DEFAULT_NOTIFICATION_WINDOW_MILLIS,
    ): ProbeResult {
        val at = time.currentTimeMillis()
        val installed = handler.isInstalled(packageName)
        if (!installed) {
            return ProbeResult(packageName, false, false, null, 0, 0.0, at)
        }
        val foreground = handler.isForeground(packageName)
        val version = handler.versionName(packageName)
        val notifCount = handler.notificationsInWindow(packageName, notificationWindowMillis)

        var score = 0.0
        if (installed) score += 0.3
        if (foreground) score += 0.3
        if (notifCount > 0) {
            score += (notifCount.toDouble() / NOTIFICATIONS_FOR_FULL_SCORE).coerceAtMost(0.4)
        }
        return ProbeResult(
            packageName = packageName,
            installed = installed,
            foreground = foreground,
            versionName = version,
            recentNotificationCount = notifCount,
            score = score.coerceIn(0.0, 1.0),
            probedAtMillis = at,
        )
    }

    /** 批量探测多个应用（按分数降序）。 */
    fun probeAll(
        packageNames: List<String>,
        handler: ProbeHandler,
    ): List<ProbeResult> = packageNames
        .map { probe(it, handler) }
        .sortedByDescending { it.score }

    companion object {
        private const val DEFAULT_NOTIFICATION_WINDOW_MILLIS = 10 * 60_000L

        /** 通知条数达到该值时记满通知分。 */
        private const val NOTIFICATIONS_FOR_FULL_SCORE = 3
    }
}
