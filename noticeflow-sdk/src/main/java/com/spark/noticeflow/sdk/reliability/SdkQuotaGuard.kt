package com.spark.noticeflow.sdk.reliability

import com.spark.noticeflow.sdk.SdkConstants
import java.util.concurrent.ConcurrentHashMap

/**
 * 本地配额守卫：在客户端侧预估「本应用在宿主上的活跃会话数」，
 * 在接近宿主配额（默认 20）时提前限速/提示，减少往返被拒（错误码 8）。
 *
 * 与宿主配额的关系：守卫是**软约束**（预估值可能因其他设备/进程偏差），
 * 宿主侧仍是权威；守卫只做提前预警与节流。
 */
class SdkQuotaGuard(
    private val hardLimit: Int = SdkConstants.HOST_DEFAULT_MAX_ACTIVE_SESSIONS,
    private val softRatio: Double = SOFT_RATIO,
) {

    private class Session(@Volatile var atMillis: Long)

    private val sessions = ConcurrentHashMap<String, Session>()
    private val rejectedLocal = ConcurrentHashMap.newKeySet<String>()

    /** 登记一个新会话（postCustom 成功后）。 */
    fun onSessionCreated(sessionId: String) {
        sessions[sessionId] = Session(System.currentTimeMillis())
        rejectedLocal.remove(sessionId)
    }

    /** 会话关闭/移除后释放配额。 */
    fun onSessionClosed(sessionId: String) {
        sessions.remove(sessionId)
    }

    /** 查询当前预估值。 */
    fun activeCount(): Int = sessions.size

    /** 是否已超过软阈值（建议提示用户清理，但仍允许尝试）。 */
    fun isNearLimit(): Boolean = sessions.size >= (hardLimit * softRatio).toInt()

    /** 是否已超过硬上限（客户端直接拒绝本地提交）。 */
    fun isAtHardLimit(): Boolean = sessions.size >= hardLimit

    /**
     * 提交前守卫：返回 true 放行；false 表示本地已超硬上限。
     * 对已存在会话（更新）总是放行。
     */
    fun guardSubmit(sessionId: String, isUpdate: Boolean): Boolean {
        if (isUpdate) return true
        if (sessions.containsKey(sessionId)) return true
        return !isAtHardLimit()
    }

    /** 清空（解绑/切换宿主时）。 */
    fun clear() {
        sessions.clear()
        rejectedLocal.clear()
    }

    /** 诊断信息。 */
    fun describe(): String =
        "active=${sessions.size}/$hardLimit nearLimit=${isNearLimit()}"

    companion object {
        /** 软阈值比例：达到硬上限的 80% 即提示。 */
        private const val SOFT_RATIO = 0.8
    }
}
