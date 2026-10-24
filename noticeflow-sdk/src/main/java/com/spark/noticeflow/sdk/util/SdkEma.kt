package com.spark.noticeflow.sdk.util

/**
 * 指数移动平均（EMA）：轻量平滑器，用于延迟/成功率等时序指标的自适应平滑。
 */
class SdkEma(private val alpha: Double = DEFAULT_ALPHA) {

    private var value: Double = Double.NaN

    init {
        require(alpha in 0.0..1.0) { "alpha must be in [0,1]" }
    }

    /** 输入一个新样本，返回更新后的均值。 */
    fun update(sample: Double): Double {
        value = if (value.isNaN()) sample else alpha * sample + (1 - alpha) * value
        return value
    }

    /** 当前均值（无样本返回 NaN）。 */
    fun current(): Double = value

    val hasValue: Boolean get() = !value.isNaN()

    fun reset() {
        value = Double.NaN
    }

    companion object {
        private const val DEFAULT_ALPHA = 0.3
    }
}
