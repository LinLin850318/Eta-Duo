package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkRingBuffer
import java.util.concurrent.atomic.AtomicLong

/**
 * 自适应统计：记录自适应能力的运行统计（探测次数、捕获次数、上岛次数、
 * 被拒次数、置信度分布），支持快照导出与复位。
 */
class SdkAdaptiveStats {

    // ── 计数 ──────────────────────────────────────────────────────────────

    private val probes = AtomicLong(0)
    private val captures = AtomicLong(0)
    private val islandsCreated = AtomicLong(0)
    private val islandsUpdated = AtomicLong(0)
    private val rejected = AtomicLong(0)
    private val policyBlocked = AtomicLong(0)
    private val lowConfidence = AtomicLong(0)

    // ── 分布 ──────────────────────────────────────────────────────────────

    private val confidenceHistory = SdkRingBuffer<Int>(128)
    private val recentIslands = SdkRingBuffer<String>(32)

    // ── 记录 ──────────────────────────────────────────────────────────────

    fun onProbe() = probes.incrementAndGet()

    fun onCapture() = captures.incrementAndGet()

    fun onIslandCreated(sessionId: String) {
        islandsCreated.incrementAndGet()
        recentIslands.add(sessionId)
    }

    fun onIslandUpdated() = islandsUpdated.incrementAndGet()

    fun onRejected(reason: String) = rejected.incrementAndGet()

    fun onPolicyBlocked() = policyBlocked.incrementAndGet()

    fun onLowConfidence() = lowConfidence.incrementAndGet()

    /** 记录一条置信度（0~100 整数）。 */
    fun recordConfidence(confidence: Double) {
        confidenceHistory.add((confidence * 100).toInt().coerceIn(0, 100))
    }

    // ── 查询 ──────────────────────────────────────────────────────────────

    val probeCount: Long get() = probes.get()
    val captureCount: Long get() = captures.get()
    val islandCreatedCount: Long get() = islandsCreated.get()
    val islandUpdatedCount: Long get() = islandsUpdated.get()
    val rejectedCount: Long get() = rejected.get()
    val policyBlockedCount: Long get() = policyBlocked.get()
    val lowConfidenceCount: Long get() = lowConfidence.get()

    /** 捕获→上岛转化率（上岛/捕获）。 */
    fun conversionRate(): Double {
        val total = captures.get()
        if (total == 0L) return 0.0
        return islandsCreated.get().toDouble() / total
    }

    /** 平均置信度（0~1；无样本返回 0）。 */
    fun averageConfidence(): Double {
        val values = confidenceHistory.snapshot()
        if (values.isEmpty()) return 0.0
        return values.average() / 100.0
    }

    /** 最近上岛的 sessionId 列表（诊断用）。 */
    fun recentIslandSessions(): List<String> = recentIslands.snapshot().reversed()

    /** 全量快照（诊断/导出用）。 */
    fun snapshot(): Map<String, Any> = linkedMapOf(
        "probes" to probeCount,
        "captures" to captureCount,
        "islandsCreated" to islandCreatedCount,
        "islandsUpdated" to islandUpdatedCount,
        "rejected" to rejectedCount,
        "policyBlocked" to policyBlockedCount,
        "lowConfidence" to lowConfidenceCount,
        "conversionRate" to conversionRate(),
        "averageConfidence" to averageConfidence(),
        "recentIslands" to recentIslandSessions(),
    )

    fun reset() {
        probes.set(0)
        captures.set(0)
        islandsCreated.set(0)
        islandsUpdated.set(0)
        rejected.set(0)
        policyBlocked.set(0)
        lowConfidence.set(0)
        confidenceHistory.clear()
        recentIslands.clear()
    }
}
