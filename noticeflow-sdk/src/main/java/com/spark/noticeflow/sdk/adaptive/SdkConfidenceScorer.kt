package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkEma

/**
 * 置信度评分器：评估「某条通知内容适不适合无感上岛」的置信度（0~1）。
 *
 * 输入维度（加权求和）：
 * - 内容完整度：标题+文本齐全度高 → 高分；
 * - 持续性强：isOngoing 通知 → 高分（短期通知置信度低）；
 * - 分类匹配：媒体/计时类 → 高分，社交类 → 低分；
 * - 进度可提取：有百分比 → 加分；
 * - 历史成功率（EMA）：过去类似内容上岛后被用户保留的比例 → 自适应调整。
 */
class SdkConfidenceScorer {

    data class Input(
        val titleLength: Int,
        val textLength: Int,
        val isOngoing: Boolean,
        val category: String,
        val progressExtracted: Boolean,
    )

    private val categoryBase = mapOf(
        "MEDIA" to 0.9,
        "TIMER" to 0.85,
        "UTILITY" to 0.7,
        "GAME" to 0.6,
        "SOCIAL" to 0.2,
        "OTHER" to 0.4,
    )

    /** 历史成功率自适应（EMA）。 */
    private val historyEma = SdkEma(alpha = 0.2)

    /**
     * 计算置信度。
     */
    fun score(input: Input): Double {
        var score = 0.0

        // 内容完整度（最高 0.3）
        val completeness = (
            (if (input.titleLength > 0) 0.5 else 0.0) +
                (if (input.textLength > 0) 0.5 else 0.0)
            )
        score += 0.3 * completeness

        // 持续性（最高 0.2）
        score += if (input.isOngoing) 0.2 else 0.05

        // 分类基准（最高 0.3）
        score += 0.3 * (categoryBase[input.category] ?: 0.4)

        // 进度可提取（最高 0.1）
        score += if (input.progressExtracted) 0.1 else 0.0

        // 历史自适应（最高 0.1）
        if (historyEma.hasValue) {
            score += 0.1 * historyEma.current()
        }

        return score.coerceIn(0.0, 1.0)
    }

    /** 记录一次上岛结果（用户保留/关闭），更新历史 EMA。 */
    fun recordOutcome(kept: Boolean) {
        historyEma.update(if (kept) 1.0 else 0.0)
    }

    /** 历史成功率（0~1；无历史返回 0.5 中性值）。 */
    fun historySuccessRate(): Double =
        if (historyEma.hasValue) historyEma.current() else 0.5

    fun resetHistory() = historyEma.reset()
}
