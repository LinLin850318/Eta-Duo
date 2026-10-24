package com.spark.noticeflow.sdk.observability

import com.spark.noticeflow.sdk.SdkConstants

/**
 * 健康报告聚合器：把连接、熔断、配额、限流等维度汇总为一个健康评分（0~100），
 * 并给出人类可读的状态摘要与建议动作。
 *
 * 评分模型：
 * - 连接正常 +50；断线重连中 +25；无连接 0；
 * - 熔断关闭 +25；半开 +10；打开 0；
 * - 未接近配额 +25；接近 +15；超限 0。
 */
class SdkHealthReport {

    enum class Status { HEALTHY, DEGRADED, CRITICAL }

    data class Report(
        val score: Int,
        val status: Status,
        val summary: String,
        val suggestions: List<String>,
    )

    fun report(
        connected: Boolean,
        reconnecting: Boolean = false,
        circuitOpen: Boolean = false,
        circuitHalfOpen: Boolean = false,
        nearQuota: Boolean = false,
        quotaExceeded: Boolean = false,
        rateLimited: Boolean = false,
    ): Report {
        var score = 0
        val suggestions = ArrayList<String>()

        // 连接维度
        when {
            connected -> score += 50
            reconnecting -> {
                score += 25
                suggestions.add("连接中断，正在自动重连，请稍候")
            }
            else -> {
                suggestions.add("未连接到宿主服务，请确认宿主应用已安装并开启对外 SDK")
            }
        }

        // 熔断维度
        when {
            circuitOpen -> {
                suggestions.add("熔断已打开：近期调用失败过多，已暂停直连，冷却后自动恢复")
            }
            circuitHalfOpen -> {
                score += 10
                suggestions.add("熔断半开：正在试探恢复，请降低调用频率")
            }
            else -> score += 25
        }

        // 配额维度
        when {
            quotaExceeded -> {
                suggestions.add("会话配额已满：请先关闭部分实况通知再继续")
            }
            nearQuota -> {
                score += 15
                suggestions.add("会话数接近上限，建议清理不再使用的实况通知")
            }
            else -> score += 25
        }

        // 限流维度
        if (rateLimited) {
            score -= 10
            suggestions.add("请求触发限流，已自动降频，稍后恢复")
        }

        val status = when {
            score >= 80 -> Status.HEALTHY
            score >= 40 -> Status.DEGRADED
            else -> Status.CRITICAL
        }
        val summary = when (status) {
            Status.HEALTHY -> "SDK 链路健康，可正常调用"
            Status.DEGRADED -> "SDK 可用但存在降级/受限"
            Status.CRITICAL -> "SDK 链路异常，需要处理"
        }
        return Report(score = score, status = status, summary = summary, suggestions = suggestions)
    }

    companion object {
        const val SCORE_HEALTHY = 100
    }
}
