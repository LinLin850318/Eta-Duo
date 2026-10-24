package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkRingBuffer

/**
 * 捕获审计日志：记录自适应流水线中每次「捕获 → 决策 → 动作」的完整链路，
 * 用于管理页展示"为什么这个应用上岛了/被忽略了"，提升可解释性。
 */
class SdkCaptureAuditLog(private val capacity: Int = DEFAULT_CAPACITY) {

    /** 一条审计记录。 */
    data class AuditEntry(
        val atMillis: Long,
        val packageName: String,
        val title: String?,
        val decision: Decision,
        val reason: String,
        val confidence: Double?,
        val sessionId: String?,
    )

    enum class Decision { CAPTURED, ISLAND_CREATED, ISLAND_UPDATED, REJECTED_POLICY, REJECTED_CONFIDENCE, IGNORED }

    private val buffer = SdkRingBuffer<AuditEntry>(capacity)

    fun record(
        packageName: String,
        title: String?,
        decision: Decision,
        reason: String,
        confidence: Double? = null,
        sessionId: String? = null,
    ) {
        buffer.add(
            AuditEntry(
                atMillis = System.currentTimeMillis(),
                packageName = packageName,
                title = title,
                decision = decision,
                reason = reason,
                confidence = confidence,
                sessionId = sessionId,
            ),
        )
    }

    /** 最近审计（新→旧）。 */
    fun recent(): List<AuditEntry> = buffer.snapshot().reversed()

    /** 某应用的审计历史。 */
    fun forPackage(packageName: String): List<AuditEntry> =
        buffer.snapshot().filter { it.packageName == packageName }.reversed()

    /** 各决策类型计数（诊断用）。 */
    fun decisionCounts(): Map<Decision, Int> {
        val counts = HashMap<Decision, Int>()
        buffer.snapshot().forEach { counts[it.decision] = (counts[it.decision] ?: 0) + 1 }
        return counts
    }

    fun clear() = buffer.clear()

    companion object {
        private const val DEFAULT_CAPACITY = 200
    }
}
